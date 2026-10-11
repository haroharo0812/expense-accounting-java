package kikan.core.services;

import kikan.core.Dec;
import kikan.core.models.Codes;
import kikan.core.models.DetailFilter;
import kikan.core.models.DueScheduleRow;
import kikan.core.models.DueSummaryRow;
import kikan.core.models.Note;
import kikan.core.models.NoteEvent;
import kikan.core.models.NoteTarget;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 期日管理 (手形・でんさい・ファクタリング) と明細検索の検証 (C# 版 NoteTests.cs)。
 *
 * データベースに触らず確かめられるところ ——
 * コード値の名前、状態の判定、期日の計算 —— を対象にする。
 * データベースを使う通しの確認は NoteServiceTest 側で行う。
 */
class NoteTests {

    private static void assertDec(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    private static Note note(String status) {
        var n = new Note();
        n.status = status;
        return n;
    }

    /*================================================================
     * コード値と表示名
     *
     * 画面はここが返す名前をそのまま出すため、
     * 抜けがあると「RECEIVABLE」のような生の値が画面に出てしまう。
     *==============================================================*/

    @Test
    void 区分と種類と状態とできごとに_すべて日本語の名前がある() {
        for (var v : new String[] { Codes.NoteReceivable, Codes.NotePayable })
            assertNotEquals(v, Codes.noteKindName(v));

        for (var v : new String[] { Codes.InstBill, Codes.InstDensai, Codes.InstFactoring, Codes.InstCheck })
            assertNotEquals(v, Codes.instrumentName(v));

        for (var v : new String[] {
            Codes.NoteHeld, Codes.NoteEndorsed, Codes.NoteDiscounted, Codes.NoteFactored,
            Codes.NoteSettled, Codes.NoteDishonored, Codes.NoteCanceled,
        })
            assertNotEquals(v, Codes.noteStatusName(v));

        for (var v : new String[] {
            Codes.NoteEvReceive, Codes.NoteEvIssue, Codes.NoteEvEndorse, Codes.NoteEvDiscount,
            Codes.NoteEvFactor, Codes.NoteEvSettle, Codes.NoteEvDishonor, Codes.NoteEvJump,
        })
            assertNotEquals(v, Codes.noteEventName(v));
    }

    @Test
    void 知らないコードが来ても_そのまま返して落ちない() {
        assertEquals("UNKNOWN", Codes.noteKindName("UNKNOWN"));
        assertEquals("XXX", Codes.noteStatusName("XXX"));
        assertEquals("", Codes.settlementTypeName(null));
        assertEquals("", Codes.settlementTypeName(""));
    }

    @Test
    void 状態の名前は取り違えていない() {
        assertEquals("保有", Codes.noteStatusName(Codes.NoteHeld));
        assertEquals("決済済", Codes.noteStatusName(Codes.NoteSettled));
        assertEquals("不渡", Codes.noteStatusName(Codes.NoteDishonored));
        assertEquals("受取", Codes.noteKindName(Codes.NoteReceivable));
        assertEquals("支払", Codes.noteKindName(Codes.NotePayable));
        assertEquals("でんさい", Codes.instrumentName(Codes.InstDensai));
    }

    /*================================================================
     * 証書の状態
     *==============================================================*/

    @Test
    void 保有中のものだけが動かせる() {
        assertTrue(note(Codes.NoteHeld).isOpen());

        for (var s : new String[] {
            Codes.NoteEndorsed, Codes.NoteDiscounted, Codes.NoteFactored,
            Codes.NoteSettled, Codes.NoteDishonored, Codes.NoteCanceled,
        }) {
            assertFalse(note(s).isOpen(), s + " が動かせる扱いになっている");
        }
    }

    @Test
    void 期日を過ぎていても_決済済みなら注意の対象にしない() {
        var yesterday = LocalDate.now().plusDays(-1);

        var a = note(Codes.NoteHeld);
        a.dueDate = yesterday;
        assertTrue(a.isOverdue());

        var b = note(Codes.NoteSettled);
        b.dueDate = yesterday;
        assertFalse(b.isOverdue());

        var c = note(Codes.NoteHeld);
        c.dueDate = LocalDate.now();
        assertFalse(c.isOverdue());
    }

    @Test
    void 振出日から期日までの日数がサイトになる() {
        var n = new Note();
        n.issueDate = LocalDate.of(2026, 9, 30);
        n.dueDate = LocalDate.of(2027, 1, 28);

        assertEquals(120, n.siteDays());
    }

    @Test
    void 受取と支払を取り違えない() {
        var r = new Note();
        r.noteKind = Codes.NoteReceivable;
        assertTrue(r.isReceivable());

        var p = new Note();
        p.noteKind = Codes.NotePayable;
        assertFalse(p.isReceivable());
    }

    /*================================================================
     * 消し込み
     *==============================================================*/

    @Test
    void 残額は金額から消し込み済みを引いたもの() {
        var t = new NoteTarget();
        t.amount = new BigDecimal("231000");
        t.settledAmount = new BigDecimal("100000");
        assertDec("131000", t.outstanding());

        var paid = new NoteTarget();
        paid.amount = new BigDecimal("231000");
        paid.settledAmount = new BigDecimal("231000");
        assertDec("0", paid.outstanding());
    }

    /*================================================================
     * できごとの金額
     *==============================================================*/

    @Test
    void 手取りは金額から手数料を引いたもの() {
        var e = new NoteEvent();
        e.amount = new BigDecimal("1000000");
        e.feeAmount = new BigDecimal("5917");
        assertDec("994083", e.netAmount());
    }

    /*================================================================
     * 期日の集計
     *==============================================================*/

    @Test
    void 資金の増減は_入金を正_支払を負として数える() {
        var inRow = new DueScheduleRow();
        inRow.direction = Codes.DueIn;
        inRow.amount = new BigDecimal("500000");
        var outRow = new DueScheduleRow();
        outRow.direction = Codes.DueOut;
        outRow.amount = new BigDecimal("300000");

        assertDec("500000", inRow.signedAmount());
        assertDec("-300000", outRow.signedAmount());
        assertDec("200000", inRow.signedAmount().add(outRow.signedAmount()));
    }

    @Test
    void 月別のまとめは_入金から支払を引いた差を出す() {
        var row = new DueSummaryRow();
        row.bucket = LocalDate.of(2026, 10, 1);
        row.inAmount = new BigDecimal("2162600");
        row.outAmount = new BigDecimal("80300");

        assertDec("2082300", row.netAmount());
        assertEquals("2026年10月", row.bucketName());
    }

    @Test
    void 週別のまとめは_その週の始まりで表す() {
        var row = new DueSummaryRow();
        row.bucket = LocalDate.of(2026, 10, 5);
        row.unit = "WEEK";
        assertEquals("10/05 の週", row.bucketName());
    }

    /*================================================================
     * 明細検索
     *==============================================================*/

    @Test
    void 探せる明細の種類は7つで_値と名前が揃っている() {
        assertEquals(7, Codes.DetailSources.size());

        for (var s : Codes.DetailSources) {
            assertFalse(s.value() == null || s.value().isBlank());
            assertFalse(s.label() == null || s.label().isBlank());
            assertEquals(s.value().toUpperCase(java.util.Locale.ROOT), s.value());
            assertEquals(s.label(), Codes.detailSourceName(s.value()));
        }

        var values = Codes.DetailSources.stream().map(Codes.ValueLabel::value).toList();
        assertEquals(values.size(), values.stream().distinct().count());
    }

    @Test
    void 明細の種類は_ブラウザ版と同じ並び() {
        assertEquals(
                List.of("EXPENSE", "INVOICE", "JOURNAL", "NOTE", "ORDER", "PAYMENT", "RECEIPT"),
                Codes.DetailSources.stream().map(Codes.ValueLabel::value).sorted().toList());
    }

    @Test
    void 明細検索の条件は_未指定なら素通しになる() {
        var f = new DetailFilter();

        assertNull(f.accountCode);
        assertNull(f.partnerCode);
        assertNull(f.minAmount);
        assertTrue(f.sources.isEmpty());   // 空なら全部を探す
        assertEquals(500, f.limit);        // 既定の上限
    }

    /*================================================================
     * 手形サイトと割引料
     *
     * 期日と割引料は間違えると金額に直結するため、境目を確かめておく。
     *==============================================================*/

    /** 支払日にサイト (日数) を足して期日を出す。 */
    private static LocalDate dueFromSite(LocalDate payDate, int siteDays) {
        return payDate.plusDays(siteDays);
    }

    @Test
    void 手形サイトから期日を出す() {
        assertEquals(LocalDate.of(2027, 1, 28), dueFromSite(LocalDate.of(2026, 9, 30), 120));
        assertEquals(LocalDate.of(2026, 12, 29), dueFromSite(LocalDate.of(2026, 9, 30), 90));
        assertEquals(LocalDate.of(2027, 3, 1), dueFromSite(LocalDate.of(2026, 12, 31), 60));
    }

    @Test
    void うるう年をまたいでも日数どおりに進む() {
        assertEquals(LocalDate.of(2028, 3, 1), dueFromSite(LocalDate.of(2028, 1, 31), 30));
        assertEquals(LocalDate.of(2027, 3, 2), dueFromSite(LocalDate.of(2027, 1, 31), 30));
    }

    /** 券面額・年利・残日数から割引料を出す (日割り・1 円未満切り捨て)。 */
    private static BigDecimal discountFee(BigDecimal face, BigDecimal annualRate, int days) {
        return Dec.floor(Dec.div(face.multiply(annualRate).multiply(BigDecimal.valueOf(days)), new BigDecimal("365")));
    }

    @Test
    void 割引料は日割りで出し_1円未満は切り捨てる() {
        assertDec("5917", discountFee(new BigDecimal("1000000"), new BigDecimal("0.024"), 90));
        assertDec("1232", discountFee(new BigDecimal("500000"), new BigDecimal("0.03"), 30));
    }

    @Test
    void 割引料は券面額を超えず_手取りは正になる() {
        var face = new BigDecimal("231000");
        var fee = discountFee(face, new BigDecimal("0.024"), 84);

        assertTrue(fee.signum() > 0);
        assertTrue(fee.compareTo(face) < 0);
        assertDec("1275", fee);
        assertDec("229725", face.subtract(fee));
    }

    @Test
    void 十進数で持っているので_率を掛けても桁落ちしない() {
        /* JavaScript 版はここで浮動小数点の誤差が出るため、
           率を整数に直してから掛けている。Java は BigDecimal なのでそのまま書ける。 */
        assertDec("100", Dec.floor(Dec.div(new BigDecimal("1100").multiply(new BigDecimal("0.10")), new BigDecimal("1.10"))));
        assertDec("102100", Dec.floor(Dec.div(new BigDecimal("100000").multiply(new BigDecimal("1.021")), new BigDecimal("100")))
                .multiply(new BigDecimal("100")));
    }
}
