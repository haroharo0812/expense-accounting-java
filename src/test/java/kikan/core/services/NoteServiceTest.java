package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.Codes;
import kikan.core.models.DueFilter;
import kikan.core.models.Note;
import kikan.core.models.NoteApplication;
import kikan.core.models.NoteFilter;
import kikan.core.models.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * (Java 版で追加) 手形・でんさい・ファクタリングの登録から決済までを、テスト用 DB で通して確かめる。
 * 受取 → 裏書 / 割引 / ファクタリング / 決済 / 不渡 / 期日の延期 / 取り消し、振出 → 決済。
 * 仕訳 (科目・金額)・消し込み・履歴・期日一覧への出方を C# 版と同じ規則で見る。
 */
class NoteServiceTest {

    private static Database db;
    private static NoteService notes;
    private static DueScheduleService due;
    private static User keiri;
    private static User yamada;

    @BeforeAll
    static void setUp() {
        db = TestDb.database();
        var audit = new AuditService(db);
        var master = new MasterService(db, audit);
        notes = new NoteService(db, audit, master);
        due = new DueScheduleService(db);
        keiri = master.listUsers().stream().filter(u -> u.loginId.equals("keiri")).findFirst().orElseThrow();
        yamada = master.listUsers().stream().filter(u -> u.loginId.equals("yamada")).findFirst().orElseThrow();
    }

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static void assertDec(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    private static Note newNote(String instrument, String partner, String amount, LocalDate due) {
        var n = new Note();
        n.instrumentType = instrument;
        n.partnerCode = partner;
        n.draftNo = "TEST-" + System.nanoTime() % 100000;
        n.issueDate = LocalDate.now();
        n.dueDate = due;
        n.amount = d(amount);
        n.drawerName = "テスト振出人";
        n.remarks = "Java 版テスト";
        return n;
    }

    private static NoteApplication app(int targetId, String amount) {
        var a = new NoteApplication();
        a.targetId = targetId;
        a.appliedAmount = d(amount);
        return a;
    }

    /** 仕訳の行 (科目 → 借方は正・貸方は負の合計)。 */
    private static Map<String, BigDecimal> journalLines(int journalId) {
        record L(String account, BigDecimal signed) { }
        var lines = db.query("""
                SELECT AccountCode, CASE WHEN DrCr = N'D' THEN Amount ELSE -Amount END AS Signed
                FROM dbo.t_journal_line WHERE JournalId = @Id;""",
                r -> new L(r.getString("AccountCode"), r.getDecimal("Signed")), p("@Id", journalId));
        return lines.stream().collect(Collectors.toMap(L::account, L::signed, BigDecimal::add));
    }

    private static String journalStatus(int journalId) {
        return Conv.asString(db.scalar("SELECT Status FROM dbo.t_journal WHERE JournalId = @Id;", p("@Id", journalId)));
    }

    private record Inv(BigDecimal received, String status) { }

    private static Inv invoice(int id) {
        return db.queryFirst("SELECT ReceivedAmount, Status FROM dbo.t_invoice WHERE InvoiceId = @Id;",
                r -> new Inv(r.getDecimal(0), r.getString(1)), p("@Id", id));
    }

    private static Inv payable(int id) {
        return db.queryFirst("SELECT PaidAmount, Status FROM dbo.t_payable WHERE PayableId = @Id;",
                r -> new Inv(r.getDecimal(0), r.getString(1)), p("@Id", id));
    }

    @Test
    void 受取を登録すると_受取手形と売掛金の仕訳ができ_請求書が消し込まれる() {
        var target = notes.openInvoices("P0040").getFirst();
        var before = invoice(target.targetId);

        var id = notes.receive(keiri, newNote(Codes.InstBill, "P0040", "100000", LocalDate.now().plusMonths(3)),
                List.of(app(target.targetId, "100000"), app(0, "5"), app(target.targetId, "0")));

        var n = notes.get(id);
        assertEquals(Codes.NoteReceivable, n.noteKind);
        assertEquals(Codes.NoteHeld, n.status);
        assertEquals("1145", n.custodyAccountCode);
        assertTrue(n.noteNo.startsWith("NTR-"), n.noteNo);
        assertNotNull(n.journalNo);
        assertEquals(1, n.events.size());
        assertEquals(Codes.NoteEvReceive, n.events.getFirst().eventType);
        assertEquals(1, n.events.getFirst().eventNo);
        assertEquals(1, n.applications.size());
        assertEquals(target.targetNo, n.applications.getFirst().targetNo);

        var lines = journalLines(n.journalId);
        assertDec("100000", lines.get("1145"));
        assertDec("-100000", lines.get("1140"));
        assertEquals(Codes.JnlPosted, journalStatus(n.journalId));

        var after = invoice(target.targetId);
        assertDec(before.received().add(d("100000")).toPlainString(), after.received());
        assertEquals("PARTIAL", after.status());

        /* 期日一覧に入金の予定として出る */
        var f = new DueFilter();
        f.from = n.dueDate;
        f.to = n.dueDate;
        assertTrue(due.list(f).stream().anyMatch(r -> r.sourceType.equals("NOTE") && r.sourceId == id && r.isIn()));
    }

    @Test
    void 割引すると_手取りが預金に入り割引料が手形売却損になる() {
        var id = notes.receive(keiri, newNote(Codes.InstBill, "P0030", "1000000", LocalDate.now().plusDays(90)), List.of());

        notes.discount(keiri, id, LocalDate.now(), "1130", d("5917.4"), "割引テスト");

        var n = notes.get(id);
        assertEquals(Codes.NoteDiscounted, n.status);
        var e = n.events.getLast();
        assertEquals(Codes.NoteEvDiscount, e.eventType);
        assertEquals(2, e.eventNo);
        assertDec("5917", e.feeAmount);
        assertEquals("1130", e.bankAccountCode);
        assertDec("994083", e.netAmount());

        var lines = journalLines(e.journalId);
        assertDec("994083", lines.get("1130"));
        assertDec("5917", lines.get("7120"));
        assertDec("-1000000", lines.get("1145"));

        /* 割り引いたものはもう動かせない */
        var ex = assertThrows(BusinessException.class, () -> notes.settle(keiri, id, LocalDate.now(), null, null));
        assertTrue(ex.getMessage().contains("割引"), ex.getMessage());
        var ex2 = assertThrows(BusinessException.class, () -> notes.cancel(keiri, id, null));
        assertTrue(ex2.getMessage().contains("のため、取り消しはできません"), ex2.getMessage());
    }

    @Test
    void 割引料が券面額以上なら止める() {
        var id = notes.receive(keiri, newNote(Codes.InstBill, "P0030", "1000", LocalDate.now().plusDays(30)), List.of());
        var ex = assertThrows(BusinessException.class,
                () -> notes.discount(keiri, id, LocalDate.now(), null, d("1000"), null));
        assertEquals("割引料が券面額以上になっています。", ex.getMessage());
        assertEquals(Codes.NoteHeld, notes.get(id).status);
    }

    @Test
    void でんさいを裏書すると_債務が消し込まれ電子記録債権が減る() {
        var payableId = notes.openPayables("P0020").stream()
                .filter(t -> t.outstanding().compareTo(d("88000")) >= 0).findFirst().orElseThrow().targetId;
        var before = payable(payableId);

        var id = notes.receive(keiri, newNote(Codes.InstDensai, "P0010", "88000", LocalDate.now().plusMonths(2)), List.of());
        assertEquals("1147", notes.get(id).custodyAccountCode);

        notes.endorse(keiri, id, LocalDate.now(), "P0020", payableId, "裏書テスト");

        var n = notes.get(id);
        assertEquals(Codes.NoteEndorsed, n.status);
        var e = n.events.getLast();
        assertEquals(Codes.NoteEvEndorse, e.eventType);
        assertEquals("P0020", e.counterPartnerCode);
        assertNotNull(e.counterPartnerName);

        var lines = journalLines(e.journalId);
        assertDec("88000", lines.get("2120"));
        assertDec("-88000", lines.get("1147"));

        var after = payable(payableId);
        assertDec(before.received().add(d("88000")).toPlainString(), after.received());
    }

    @Test
    void 裏書の相手先が無ければ止める() {
        var ex = assertThrows(BusinessException.class, () -> notes.endorse(keiri, 1, LocalDate.now(), " ", null, null));
        assertEquals("裏書の相手先を選んでください。", ex.getMessage());
    }

    @Test
    void ファクタリングは割引と同じ形の仕訳で_手数料と譲渡先を残す() {
        var id = notes.receive(keiri, newNote(Codes.InstFactoring, "P0040", "500000", LocalDate.now().plusDays(60)), List.of());

        notes.factor(keiri, id, LocalDate.now(), null, d("12000"), "P0010", null);

        var n = notes.get(id);
        assertEquals(Codes.NoteFactored, n.status);
        var e = n.events.getLast();
        assertEquals(Codes.NoteEvFactor, e.eventType);
        assertEquals("P0010", e.counterPartnerCode);
        assertEquals("1120", e.bankAccountCode);   // 指定が無ければ設定の預金口座
        var lines = journalLines(e.journalId);
        assertDec("488000", lines.get("1120"));
        assertDec("12000", lines.get("7120"));
        assertDec("-500000", lines.get("1145"));
    }

    @Test
    void 受取の決済で預金に入り_決済日が残る() {
        var id = notes.receive(keiri, newNote(Codes.InstBill, "P0040", "70000", LocalDate.now().plusDays(10)), List.of());

        notes.settle(keiri, id, LocalDate.now(), "1130", "決済テスト");

        var n = notes.get(id);
        assertEquals(Codes.NoteSettled, n.status);
        assertEquals(LocalDate.now(), n.settledDate);
        assertEquals("1130", n.settleAccountCode);
        var lines = journalLines(n.events.getLast().journalId);
        assertDec("70000", lines.get("1130"));
        assertDec("-70000", lines.get("1145"));

        /* 決済済みは期日一覧から消える */
        assertTrue(due.list(new DueFilter()).stream().noneMatch(r -> r.sourceType.equals("NOTE") && r.sourceId == id));
    }

    @Test
    void 振出は支払手形で債務を消し込み_決済で預金から出る() {
        var target = notes.openPayables("P0010").getFirst();

        var note = newNote(Codes.InstBill, "P0010", target.outstanding().toPlainString(), LocalDate.now().plusMonths(4));
        var id = notes.issue(keiri, note, List.of(app(target.targetId, target.outstanding().toPlainString())));

        var n = notes.get(id);
        assertEquals(Codes.NotePayable, n.noteKind);
        assertEquals("2105", n.custodyAccountCode);
        assertTrue(n.noteNo.startsWith("NTP-"), n.noteNo);
        assertEquals(Codes.NoteEvIssue, n.events.getFirst().eventType);
        var lines = journalLines(n.journalId);
        assertDec(target.outstanding().toPlainString(), lines.get("2120"));
        assertDec(target.outstanding().negate().toPlainString(), lines.get("2105"));
        assertEquals("PAID", payable(target.targetId).status());

        /* 支払の証書は割引・裏書できない */
        var ex = assertThrows(BusinessException.class, () -> notes.discount(keiri, id, LocalDate.now(), null, BigDecimal.ZERO, null));
        assertTrue(ex.getMessage().contains("受取の証書でないため、割引はできません"), ex.getMessage());

        notes.settle(keiri, id, LocalDate.now(), null, null);
        var settle = journalLines(notes.get(id).events.getLast().journalId);
        assertDec(target.outstanding().toPlainString(), settle.get("2105"));
        assertDec(target.outstanding().negate().toPlainString(), settle.get("1120"));
    }

    @Test
    void 不渡は不渡手形へ振り替える() {
        var id = notes.receive(keiri, newNote(Codes.InstBill, "P0030", "45000", LocalDate.now().plusDays(5)), List.of());

        notes.dishonor(keiri, id, LocalDate.now(), "不渡テスト");

        var n = notes.get(id);
        assertEquals(Codes.NoteDishonored, n.status);
        var lines = journalLines(n.events.getLast().journalId);
        assertDec("45000", lines.get("1146"));
        assertDec("-45000", lines.get("1145"));
    }

    @Test
    void 期日の延期は仕訳を作らず_期日だけを後ろへ動かす() {
        var dueDate = LocalDate.now().plusDays(20);
        var id = notes.receive(keiri, newNote(Codes.InstBill, "P0030", "33000", dueDate), List.of());

        var ex = assertThrows(BusinessException.class, () -> notes.jump(keiri, id, LocalDate.now(), dueDate, null));
        assertEquals("新しい期日は、いまの期日より後にしてください。", ex.getMessage());

        notes.jump(keiri, id, LocalDate.now(), dueDate.plusMonths(1), "延期テスト");

        var n = notes.get(id);
        assertEquals(Codes.NoteHeld, n.status);
        assertEquals(dueDate.plusMonths(1), n.dueDate);
        var e = n.events.getLast();
        assertEquals(Codes.NoteEvJump, e.eventType);
        assertEquals(dueDate.plusMonths(1), e.newDueDate);
        assertNull(e.journalId);

        /* 延期したものは取り消せない (動いたあとなので) */
        var ex2 = assertThrows(BusinessException.class, () -> notes.cancel(keiri, id, null));
        assertTrue(ex2.getMessage().startsWith("裏書・割引・決済などを行ったあとの証書は取り消せません。"), ex2.getMessage());
    }

    @Test
    void 取り消すと消し込みが戻り_発生の仕訳が赤伝で戻る() {
        var target = notes.openInvoices("P0040").getFirst();
        var before = invoice(target.targetId);

        var id = notes.receive(keiri, newNote(Codes.InstCheck, "P0040", "20000", LocalDate.now().plusDays(3)),
                List.of(app(target.targetId, "20000")));
        var journalId = notes.get(id).journalId;

        notes.cancel(keiri, id, null);

        var n = notes.get(id);
        assertEquals(Codes.NoteCanceled, n.status);
        assertTrue(n.applications.isEmpty());
        var after = invoice(target.targetId);
        assertDec(before.received().toPlainString(), after.received());

        var reversals = Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.t_journal WHERE ReversalOfId = @Id;", p("@Id", journalId)));
        assertEquals(1, reversals);
    }

    @Test
    void 経理でない人は動かせない_入力の誤りは登録前に止める() {
        var ex = assertThrows(BusinessException.class,
                () -> notes.receive(yamada, newNote(Codes.InstBill, "P0040", "1000", LocalDate.now()), List.of()));
        assertEquals("この操作は経理または管理者だけが行えます。", ex.getMessage());

        var zero = newNote(Codes.InstBill, "P0040", "0", LocalDate.now());
        assertEquals("金額を入れてください。",
                assertThrows(BusinessException.class, () -> notes.receive(keiri, zero, List.of())).getMessage());

        var noPartner = newNote(Codes.InstBill, "", "100", LocalDate.now());
        assertEquals("取引先を選んでください。",
                assertThrows(BusinessException.class, () -> notes.receive(keiri, noPartner, List.of())).getMessage());

        var back = newNote(Codes.InstBill, "P0040", "100", LocalDate.now().plusDays(-1));
        assertEquals("支払期日は、振出日以降にしてください。",
                assertThrows(BusinessException.class, () -> notes.receive(keiri, back, List.of())).getMessage());

        var bad = newNote("XXX", "P0040", "100", LocalDate.now());
        assertEquals("証書の種類が正しくありません。",
                assertThrows(BusinessException.class, () -> notes.receive(keiri, bad, List.of())).getMessage());

        var over = newNote(Codes.InstBill, "P0040", "100", LocalDate.now());
        var ex2 = assertThrows(BusinessException.class, () -> notes.receive(keiri, over, List.of(app(1, "101"))));
        assertEquals("消し込む合計 101 円が、券面額 100 円を超えています。", ex2.getMessage());
    }

    @Test
    void 検索は条件で絞れて_保有中だけも選べる() {
        var id = notes.receive(keiri, newNote(Codes.InstDensai, "P0030", "12345", LocalDate.now().plusDays(40)), List.of());
        var n = notes.get(id);

        var f = new NoteFilter();
        f.keyword = n.noteNo;
        assertEquals(List.of(id), notes.search(f).stream().map(x -> x.noteId).toList());

        f = new NoteFilter();
        f.noteKind = Codes.NoteReceivable;
        f.instrumentType = Codes.InstDensai;
        f.partnerCode = "P0030";
        f.openOnly = true;
        f.dueFrom = n.dueDate;
        f.dueTo = n.dueDate;
        var found = notes.search(f);
        assertTrue(found.stream().anyMatch(x -> x.noteId == id));
        assertTrue(found.stream().allMatch(x -> x.isOpen() && x.instrumentType.equals(Codes.InstDensai)));

        assertEquals(14, notes.alertDays());
    }
}
