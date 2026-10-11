package kikan.core.services;

import kikan.TestDb;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 購買 (見積 → 採用 → 発注 → 確定 → 検収) と販売 (請求 → 発行 → 入金 → 消込) の流れを
 * テスト用 DB (本番の複製) で通しで確かめる。状態の移り変わりと、起票される仕訳・債務が
 * C# 版と同じであること (同じ SQL・同じ計算) を、金額・科目・摘要まで見る。
 */
class G3FlowTest {

    private static final LocalDate Today = LocalDate.now();

    /*================================================================
     * 準備
     *==============================================================*/

    private static Database db() {
        return TestDb.database();
    }

    private static AuditService audit() {
        return new AuditService(db());
    }

    private static MasterService master() {
        return new MasterService(db(), audit());
    }

    private static QuotationService quotation() {
        return new QuotationService(db(), audit(), master());
    }

    private static PurchaseOrderService order() {
        return new PurchaseOrderService(db(), audit(), master(), quotation());
    }

    private static InvoiceService invoice() {
        return new InvoiceService(db(), audit(), master());
    }

    private static ReceiptService receipt() {
        return new ReceiptService(db(), audit(), master(), invoice());
    }

    private static User user(String loginId) {
        return master().listUsers(false).stream().filter(u -> u.loginId.equalsIgnoreCase(loginId)).findFirst().orElseThrow();
    }

    private static BigDecimal d(long v) {
        return BigDecimal.valueOf(v);
    }

    private static void assertDec(long expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    private static void assertBusiness(String message, Executable body) {
        var ex = assertThrows(BusinessException.class, body);
        assertEquals(message, ex.getMessage());
    }

    private static int requestId(String requestNo) {
        return Conv.toInt(db().scalar("SELECT RequestId FROM dbo.t_general_request WHERE RequestNo = @No;", p("@No", requestNo)));
    }

    private static String scalarString(String sql, Object id) {
        return Conv.asString(db().scalar(sql, p("@Id", id)));
    }

    private static String ym() {
        return Fmt.d(Today, "yyyyMM");
    }

    private static QuotationLine qline(String item, long qty, long price, String tax) {
        var l = new QuotationLine();
        l.itemName = item;
        l.quantity = d(qty);
        l.unitPrice = d(price);
        l.taxCode = tax;
        return l;
    }

    private static Quotation newQuotation(String partner, Integer requestId, String title, QuotationLine... lines) {
        var q = new Quotation();
        q.partnerCode = partner;
        q.requestId = requestId;
        q.title = title;
        q.quotationDate = Today;
        q.status = Codes.QuoReceived;
        q.validUntil = Today.plusDays(30);
        q.deliveryDays = 10;
        q.paymentTerms = "月末締め翌月末払い";
        q.lines.addAll(List.of(lines));
        return q;
    }

    /** 仕訳の明細を "貸借:科目:部門:取引先:金額:税区分:税額:摘要" の文字列にする。 */
    private static List<String> keys(Journal j) {
        return j.lines.stream().map(l -> l.drCr + ":" + l.accountCode + ":" + l.deptCode + ":" + (l.partnerCode == null ? "" : l.partnerCode)
                + ":" + l.amount.stripTrailingZeros().toPlainString() + ":" + (l.taxCode == null ? "" : l.taxCode)
                + ":" + l.taxAmount.stripTrailingZeros().toPlainString() + ":" + (l.description == null ? "" : l.description)).toList();
    }

    /** DB に入った仕訳の明細 (同じ形の文字列)。 */
    private static List<String> journalKeys(int journalId) {
        return db().query("""
                SELECT DrCr, AccountCode, DeptCode, PartnerCode, Amount, TaxCode, TaxAmount, Description
                FROM dbo.t_journal_line WHERE JournalId = @Id ORDER BY [LineNo];""",
                r -> r.getString(0) + ":" + r.getString(1) + ":" + r.getString(2) + ":" + (r.isDBNull(3) ? "" : r.getString(3))
                        + ":" + r.getDecimal(4).stripTrailingZeros().toPlainString() + ":" + (r.isDBNull(5) ? "" : r.getString(5))
                        + ":" + r.getDecimal(6).stripTrailingZeros().toPlainString() + ":" + (r.isDBNull(7) ? "" : r.getString(7)),
                p("@Id", journalId));
    }

    private static String journalStatus(int journalId) {
        return scalarString("SELECT Status FROM dbo.t_journal WHERE JournalId = @Id;", journalId);
    }

    private static String lastAuditDetail(String eventType, int targetId) {
        return Conv.asString(db().scalar("""
                SELECT TOP 1 Detail FROM dbo.t_audit_log WHERE EventType = @E AND TargetId = @T ORDER BY LogId DESC;""",
                p("@E", eventType), p("@T", Integer.toString(targetId))));
    }

    /*================================================================
     * 購買
     *==============================================================*/

    @Test
    void 見積を採用して発注し検収すると費用の仕訳と債務ができる() {
        var yamada = user("yamada");
        var suzuki = user("suzuki");
        var tanaka = user("tanaka");
        var keiri = user("keiri");
        var reqId = requestId("LVE-202609-0001");   // 承認済み・部門 D300

        /*--- 見積の登録 (相見積 2 件) ---*/
        var qa = newQuotation("P0010", reqId, "G3 ノートPC の購入", qline("ノートPC", 2, 110_000, "T10"));
        var qaId = quotation().save(yamada, qa);
        var a = quotation().get(qaId);
        assertTrue(a.quotationNo.startsWith("QUO-" + ym() + "-"), a.quotationNo);
        assertEquals(Codes.QuoReceived, a.status);
        assertDec(220_000, a.amount);
        assertDec(20_000, a.taxAmount);
        assertDec(200_000, a.netAmount);
        assertEquals(1, a.lines.size());
        assertEquals(1, a.lines.get(0).lineNo);
        assertDec(220_000, a.lines.get(0).amount);
        assertEquals("LVE-202609-0001", a.requestNo);
        assertEquals("株式会社ミライ商事", a.partnerName);
        assertEquals(a.quotationNo + "  220,000円", lastAuditDetail("QUOTATION_CREATED", qaId));   // 登録時は取引先名を持たない (C# と同じ)

        var qb = newQuotation("P0050", reqId, "G3 ノートPC の購入 (別見積)", qline("ノートPC 一式", 1, 209_000, "T10"));
        var warnings = quotation().validate(qb).stream().filter(i -> !i.isError).map(i -> i.target + ":" + i.message).toList();
        assertTrue(warnings.contains("インボイス:割烹 さくら は適格請求書発行事業者として登録されていません。仕入税額控除は経過措置の割合が適用されます。"), warnings.toString());
        var qbId = quotation().save(yamada, qb);
        assertDec(19_000, quotation().get(qbId).taxAmount);

        // 申請内の比較 : 採用前は金額の安い順
        var compare = quotation().listByRequest(reqId).stream().map(x -> x.quotationId).toList();
        assertTrue(compare.indexOf(qbId) < compare.indexOf(qaId));

        /*--- 採用 ---*/
        assertBusiness("見積の採用・不採用を決める権限がありません。", () -> quotation().adopt(tanaka, qaId, ""));
        quotation().adopt(suzuki, qaId, "");
        a = quotation().get(qaId);
        var b = quotation().get(qbId);
        assertEquals(Codes.QuoAdopted, a.status);
        assertEquals(suzuki.userId, a.decidedByUserId);
        assertNotNull(a.decidedAt);
        assertNull(a.decisionReason);
        assertEquals(Codes.QuoRejected, b.status);
        assertEquals(a.quotationNo + " を採用したため", b.decisionReason);
        assertTrue(lastAuditDetail("QUOTATION_ADOPTED", qaId).startsWith(a.quotationNo + " を採用 (他 "));
        assertEquals(qaId, quotation().listByRequest(reqId).get(0).quotationId);   // 採用が先頭

        assertBusiness("この見積は既に採用済みです。", () -> quotation().adopt(suzuki, qaId, ""));
        assertBusiness("不採用の理由を入力してください。", () -> quotation().reject(suzuki, qaId, "  "));
        var adopted = quotation().get(qaId);
        assertBusiness("ステータスが「採用」の見積は編集できません。", () -> quotation().save(yamada, adopted));

        /*--- 発注の作成 ---*/
        assertBusiness("「不採用」の見積からは発注できません。先に採用してください。",
                () -> order().createFromQuotation(keiri, qbId, "6250"));
        var o = order().createFromQuotation(keiri, qaId, "6250");
        assertEquals("D300", o.deptCode);   // 申請の部門
        assertEquals("見積 " + a.quotationNo + " より作成", o.remarks);
        assertEquals(Today.plusDays(10), o.deliveryDate);
        assertEquals(Codes.PoDraft, o.status);
        assertEquals("6250", o.lines.get(0).accountCode);
        assertEquals("D300", o.lines.get(0).deptCode);
        assertDec(20_000, o.deductibleTax);
        assertDec(0, o.nonDeductibleTax);

        var orderId = order().save(keiri, o);
        var saved = order().get(orderId);
        assertTrue(saved.orderNo.startsWith("PO-" + ym() + "-"), saved.orderNo);
        assertEquals(a.quotationNo, saved.quotationNo);
        assertEquals("LVE-202609-0001", saved.requestNo);
        assertDec(220_000, saved.amount);
        assertEquals("消耗品費", saved.lines.get(0).accountName);

        /*--- 発注確定 ---*/
        assertBusiness("発注の確定・検収を行う権限がありません。経理担当者に依頼してください。",
                () -> order().placeOrder(yamada, orderId));
        order().placeOrder(keiri, orderId);
        var placed = order().get(orderId);
        assertEquals(Codes.PoOrdered, placed.status);
        assertEquals(keiri.userId, placed.orderedByUserId);
        assertEquals(placed.orderNo + " を発注確定 (220,000円)", lastAuditDetail("ORDER_PLACED", orderId));

        assertBusiness("この見積から発注が作成されています。先に発注を取り消してください。",
                () -> quotation().resetDecision(suzuki, qaId));
        assertBusiness("ステータスが「発注済」の発注は削除できません。", () -> order().delete(keiri, orderId));

        /*--- 検収のプレビュー ---*/
        var preview = order().previewReceiptJournal(orderId, Today);
        var expected = List.of(
                "D:6250:D300:P0010:200000:T10:20000:ノートPC",
                "D:1210:*::20000::0:発注 " + placed.orderNo + " 消費税",
                "C:2120:*:P0010:220000::0:株式会社ミライ商事 発注 " + placed.orderNo);
        assertEquals(expected, keys(preview));
        assertEquals("発注検収 " + placed.orderNo + " G3 ノートPC の購入 (株式会社ミライ商事)", preview.description);

        /*--- 検収 (転記まで) ---*/
        assertBusiness("検収日は発注日以降の日付にしてください。", () -> order().receive(keiri, orderId, Today.minusDays(1), null, true));
        var journalId = order().receive(keiri, orderId, Today, "納品確認済み", true);
        var received = order().get(orderId);
        assertEquals(Codes.PoReceived, received.status);
        assertEquals(Today, received.receivedDate);
        assertEquals(keiri.userId, received.receivedByUserId);
        assertEquals("納品確認済み", received.receiptNote);
        assertEquals(journalId, received.journalId);
        assertNotNull(received.payableNo);
        assertEquals(Codes.JnlPosted, journalStatus(journalId));
        assertEquals(expected, journalKeys(journalId));
        assertEquals(Today, db().queryFirst("SELECT JournalDate FROM dbo.t_journal WHERE JournalId = @Id;", r -> r.getDate(0), p("@Id", journalId)));
        assertTrue(lastAuditDetail("ORDER_RECEIVED", orderId).startsWith(received.orderNo + " を検収 (計上日 " + Fmt.d(Today, "yyyy/MM/dd") + ") → 仕訳 JNL-"));

        // 債務 : 取引先の支払条件 (末日締め翌月末払い) から期日を求める
        var payable = db().queryFirst("""
                SELECT PayeeType, PayeePartnerCode, SourceType, SourceId, AccountCode, DueDate, Amount, PaidAmount, Status, Description
                FROM dbo.t_payable WHERE PayableId = @Id;""",
                r -> r.getString(0) + "|" + r.getString(1) + "|" + r.getString(2) + "|" + r.getInt(3) + "|" + r.getString(4)
                        + "|" + r.getDate(5) + "|" + r.getDecimal(6).stripTrailingZeros().toPlainString()
                        + "|" + r.getDecimal(7).stripTrailingZeros().toPlainString() + "|" + r.getString(8) + "|" + r.getString(9),
                p("@Id", received.payableId));
        var due = master().getPartner("P0010").calculateDueDate(Today);
        assertEquals("PARTNER|P0010|PURCHASE_ORDER|" + orderId + "|2120|" + due + "|220000|0|OPEN|発注 " + received.orderNo + " G3 ノートPC の購入", payable);

        assertBusiness("ステータスが「検収済」の発注は検収できません。発注確定してから検収してください。",
                () -> order().receive(keiri, orderId, Today, null, true));

        /*--- 検収取消 (転記済み → 赤伝) ---*/
        assertBusiness("検収を取り消す理由を入力してください。", () -> order().cancelReceipt(keiri, orderId, ""));
        var payableId = received.payableId;
        order().cancelReceipt(keiri, orderId, "数量違い");
        var canceled = order().get(orderId);
        assertEquals(Codes.PoOrdered, canceled.status);
        assertNull(canceled.journalId);
        assertNull(canceled.payableId);
        assertNull(canceled.receivedDate);
        assertEquals("納品確認済み / 検収取消 : 数量違い", canceled.receiptNote);
        assertEquals(Codes.PayableCanceled, scalarString("SELECT Status FROM dbo.t_payable WHERE PayableId = @Id;", payableId));
        assertEquals(Codes.JnlReversed, journalStatus(journalId));
        assertEquals(1, Conv.toInt(db().scalar("SELECT COUNT(*) FROM dbo.t_journal WHERE ReversalOfId = @Id;", p("@Id", journalId))));

        /*--- 検収 (下書きのまま) → 取消すと仕訳は消える ---*/
        var draftJournalId = order().receive(keiri, orderId, Today, null, false);
        assertEquals(Codes.JnlDraft, journalStatus(draftJournalId));
        order().cancelReceipt(keiri, orderId, "再検収");
        assertNull(db().scalar("SELECT 1 FROM dbo.t_journal WHERE JournalId = @Id;", p("@Id", draftJournalId)));

        /*--- 最終的に検収済みにしておく ---*/
        order().receive(keiri, orderId, Today, null, true);
        assertEquals(Codes.PoReceived, order().get(orderId).status);

        assertBusiness("検収済みの発注は取り消せません。先に検収取消を行ってください。", () -> order().cancel(keiri, orderId, "x"));

        ProcurementBillingIntegrationTest.checkAll(db());
    }

    @Test
    void 適格請求書のない取引先の消費税は控除割合を超えた分を費用に算入する() {
        var keiri = user("keiri");

        // 申請に紐づかない見積は単独で採用できる (他の見積は不採用にしない)
        var q = newQuotation("P0050", null, "G3 会議用弁当", qline("弁当", 1, 110_000, "T10"));
        var qId = quotation().save(keiri, q);
        quotation().adopt(keiri, qId, "単独見積");
        assertEquals("単独見積", quotation().get(qId).decisionReason);
        assertTrue(lastAuditDetail("QUOTATION_ADOPTED", qId).endsWith("を採用 (他 0 件を不採用)"));

        var o = order().createFromQuotation(keiri, qId, "6250");
        assertEquals(keiri.deptCode, o.deptCode);
        // 2026/10/01 以降は経過措置 50%
        var rate = TaxCalculator.findTransitionRate(master().listInvoiceTransitions(), Today);
        var deductible = BigDecimal.valueOf(10_000).multiply(rate).setScale(0, java.math.RoundingMode.FLOOR).longValue();
        assertDec(10_000, o.taxAmount);
        assertDec(deductible, o.deductibleTax);
        assertDec(10_000 - deductible, o.nonDeductibleTax);

        var issues = order().validate(o).stream().map(i -> (i.isError ? "E:" : "W:") + i.target + ":" + i.message).toList();
        assertEquals(List.of("W:インボイス:割烹 さくら は適格請求書発行事業者ではないため、消費税 "
                + Fmt.n0(BigDecimal.valueOf(10_000 - deductible)) + " 円は控除できず費用に算入されます。"), issues);

        var orderId = order().save(keiri, o);

        // 申請に紐づかない 100,000 円以上の発注は確定できない
        assertBusiness("100,000 円以上の発注には、承認済みの申請への紐づけが必要です。\n"
                + "購買申請・稟議申請を作成して承認を得てから、発注に紐づけてください。", () -> order().placeOrder(keiri, orderId));

        var no = order().get(orderId).orderNo;
        assertEquals(List.of(
                "D:6250:" + keiri.deptCode + ":P0050:" + (110_000 - 10_000 + (10_000 - deductible)) + ":T10:" + deductible + ":弁当",
                "D:1210:*::" + deductible + "::0:発注 " + no + " 消費税",
                "C:2120:*:P0050:110000::0:割烹 さくら 発注 " + no), keys(order().previewReceiptJournal(orderId, Today)));

        assertBusiness("ステータスが「未発注」の発注は取り消せません。", () -> order().withdrawOrder(keiri, orderId, "x"));

        /*--- 発注取消 → 見積の判断を戻す → 削除 ---*/
        order().cancel(keiri, orderId, "見積やり直し");
        var canceled = order().get(orderId);
        assertEquals(Codes.PoCanceled, canceled.status);
        assertEquals("見積 " + quotation().get(qId).quotationNo + " より作成 / 取消 : 見積やり直し", canceled.remarks);
        assertBusiness("この発注は既に取消済みです。", () -> order().cancel(keiri, orderId, "x"));

        quotation().resetDecision(keiri, qId);   // 取消済みの発注は数えない
        var reset = quotation().get(qId);
        assertEquals(Codes.QuoReceived, reset.status);
        assertNull(reset.decidedByUserId);
        assertBusiness("この見積はまだ採用・不採用が決まっていません。", () -> quotation().resetDecision(keiri, qId));
        assertBusiness("この見積を参照している発注があるため削除できません。", () -> quotation().delete(keiri, qId));

        order().delete(keiri, orderId);
        assertNull(order().get(orderId));
        quotation().delete(keiri, qId);
        assertNull(quotation().get(qId));
    }

    @Test
    void 少額の発注は申請なしで確定でき発注確定を戻せる() {
        var yamada = user("yamada");
        var tanaka = user("tanaka");
        var keiri = user("keiri");

        var o = new PurchaseOrder();
        o.partnerCode = "P0010";
        o.deptCode = "D100";
        o.title = "G3 文具";
        o.orderDate = Today;
        var l = new PurchaseOrderLine();
        l.itemName = "コピー用紙";
        l.quantity = d(3);
        l.unitName = "箱";
        l.unitPrice = d(11_000);
        l.accountCode = "6250";
        l.taxCode = "T10";
        o.lines.add(l);
        var id = order().save(yamada, o);
        var saved = order().get(id);
        assertDec(33_000, saved.amount);
        assertEquals("D100", saved.lines.get(0).deptCode);   // 明細の部門が空ならヘッダの部門

        // 他人の発注は編集できない / 同時更新は検出する
        var other = order().get(id);
        assertBusiness("他の利用者が作成した発注は編集できません。", () -> order().save(tanaka, other));
        var first = order().get(id);
        var second = order().get(id);
        first.title = "G3 文具 (修正)";
        order().save(yamada, first);
        assertBusiness("他の利用者がこの発注を更新しました。画面を再表示してからやり直してください。", () -> order().save(yamada, second));

        order().placeOrder(keiri, id);
        assertEquals(Codes.PoOrdered, order().get(id).status);

        assertBusiness("発注を取り消す理由を入力してください。", () -> order().withdrawOrder(keiri, id, " "));
        order().withdrawOrder(keiri, id, "仕様変更");
        var back = order().get(id);
        assertEquals(Codes.PoDraft, back.status);
        assertNull(back.orderedAt);
        assertEquals("発注取消 : 仕様変更", back.remarks);

        // 入力チェック
        var bad = new PurchaseOrder();
        bad.orderDate = Today;
        bad.deliveryDate = Today.minusDays(1);
        var bl = new PurchaseOrderLine();
        bl.itemName = "";
        bl.quantity = d(0);
        bl.accountCode = "9999";
        bl.taxCode = "T10";
        bad.lines.add(bl);
        var bl2 = new PurchaseOrderLine();
        bl2.itemName = "売上を誤って選択";
        bl2.accountCode = "4120";
        bl2.taxCode = "T10";
        bad.lines.add(bl2);
        order().recalculate(bad);
        var issues = order().validate(bad).stream().map(i -> (i.isError ? "E:" : "W:") + i.target + ":" + i.message).toList();
        assertEquals(List.of(
                "E:件名:件名を入力してください。",
                "E:取引先:発注先を選択してください。",
                "E:納期:納期は発注日以降の日付にしてください。",
                "E:明細1:品名を入力してください。",
                "E:明細1:数量は 0 より大きい値にしてください。",
                "E:明細1:勘定科目 '9999' が存在しません。",
                "W:明細2:売上高 は費用・資産科目ではありません。検収仕訳の借方に計上されます。",
                "E:金額:発注金額が 0 円です。"), issues);

        var unknownTax = new PurchaseOrder();
        var ul = new PurchaseOrderLine();
        ul.taxCode = "XXX";
        unknownTax.lines.add(ul);
        assertBusiness("税区分 'XXX' が存在しません。", () -> order().recalculate(unknownTax));

        assertDec(100_000, order().requestRequiredAmount());

        order().delete(yamada, id);
        assertNull(order().get(id));
    }

    @Test
    void 見積の入力チェック() {
        var q = new Quotation();
        q.quotationDate = Today;
        q.validUntil = Today.minusDays(1);
        q.lines.add(qline("", 0, -1, "T10"));
        quotation().recalculate(q);
        var issues = quotation().validate(q).stream().map(i -> (i.isError ? "E:" : "W:") + i.target + ":" + i.message).toList();
        assertEquals(List.of(
                "E:件名:件名を入力してください。",
                "E:取引先:見積の提出元となる取引先を選択してください。",
                "E:有効期限:有効期限は見積日以降の日付にしてください。",
                "E:明細1:品名を入力してください。",
                "E:明細1:数量は 0 より大きい値にしてください。",
                "E:明細1:単価に負の値は入力できません。",
                "W:金額:見積金額が 0 円です。内容を確認してください。"), issues);

        var empty = new Quotation();
        assertTrue(quotation().validate(empty).stream().anyMatch(i -> i.isError && i.message.equals("明細を1件以上入力してください。")));

        // 数量 × 単価は四捨五入 (AwayFromZero)
        var r = newQuotation("P0010", null, "端数", qline("端数", 1, 0, "T10"));
        r.lines.get(0).quantity = new BigDecimal("1.5");
        r.lines.get(0).unitPrice = new BigDecimal("101");
        quotation().recalculate(r);
        assertDec(152, r.amount);   // 151.5 → 152
        assertDec(13, r.taxAmount); // 152 × 10/110 = 13.8 → 切り捨て 13

        // 検索
        var f = new ProcurementFilter();
        f.from = LocalDate.of(2026, 8, 1);
        f.to = LocalDate.of(2026, 8, 31);
        f.keyword = "QUO-202608";
        assertTrue(quotation().search(f).size() >= 5);
        f.status = Codes.QuoAdopted;
        assertTrue(quotation().search(f).stream().allMatch(x -> Codes.QuoAdopted.equals(x.status)));
    }

    /*================================================================
     * 販売
     *==============================================================*/

    private static InvoiceLine iline(String item, long qty, long price, long cost, String tax, String account) {
        var l = new InvoiceLine();
        l.itemName = item;
        l.quantity = d(qty);
        l.unitPrice = d(price);
        l.costUnitPrice = d(cost);
        l.taxCode = tax;
        l.accountCode = account;
        return l;
    }

    private static Invoice newInvoice(String partner, String dept, String title, InvoiceLine... lines) {
        var inv = new Invoice();
        inv.partnerCode = partner;
        inv.deptCode = dept;
        inv.title = title;
        inv.invoiceDate = Today;
        inv.dueDate = invoice().calculateDueDate(partner, Today);
        inv.lines.addAll(List.of(lines));
        return inv;
    }

    private static Receipt newReceipt(String partner, long amount, long fee, List<ReceiptDetail> details) {
        var r = new Receipt();
        r.partnerCode = partner;
        r.receiptDate = Today;
        r.depositAccountCode = "1120";
        r.amount = d(amount);
        r.feeAmount = d(fee);
        r.details.addAll(details);
        return r;
    }

    private static ReceiptDetail applied(int invoiceId, long amount) {
        var dt = new ReceiptDetail();
        dt.invoiceId = invoiceId;
        dt.appliedAmount = d(amount);
        return dt;
    }

    @Test
    void 請求を発行して入金で消し込むと売上と入金の仕訳ができる() {
        var yamada = user("yamada");
        var keiri = user("keiri");

        /*--- 請求書 ---*/
        var inv = newInvoice("P0010", "D100", "G3 保守料 10月分",
                iline("保守サービス", 1, 330_000, 0, "T10S", "4120"),
                iline("部品", 2, 5_500, 3_300, "T10S", "4120"));
        assertEquals(master().getPartner("P0010").calculateDueDate(Today), inv.dueDate);
        var invId = invoice().save(yamada, inv);
        var saved = invoice().get(invId);
        assertTrue(saved.invoiceNo.startsWith("INV-" + ym() + "-"), saved.invoiceNo);
        assertEquals(Codes.InvDraft, saved.status);
        assertDec(341_000, saved.amount);
        assertDec(31_000, saved.taxAmount);
        assertDec(310_000, saved.netAmount);
        assertDec(6_600, saved.costAmount);       // 2 × 3,300
        assertDec(6_000, saved.costNetAmount);    // 課税仕入 10% で税抜
        assertDec(304_000, saved.grossProfit);
        assertDec(0, saved.lines.get(0).costNetAmount);
        assertEquals(0, new BigDecimal("98.1").compareTo(saved.marginRate()));

        /*--- 発行 ---*/
        assertBusiness("請求書を発行する権限がありません。経理担当者に依頼してください。", () -> invoice().issue(yamada, invId, true));
        var expectedSales = List.of(
                "D:1140:*:P0010:341000::0:株式会社ミライ商事 請求 " + saved.invoiceNo,
                "C:4120:D100:P0010:310000:T10S:31000:保守サービス / 部品",
                "C:2210:*::31000::0:請求 " + saved.invoiceNo + " 消費税");
        assertEquals(expectedSales, keys(invoice().previewSalesJournal(invId)));

        var salesJournalId = invoice().issue(keiri, invId, true);
        var issued = invoice().get(invId);
        assertEquals(Codes.InvIssued, issued.status);
        assertEquals(keiri.userId, issued.issuedByUserId);
        assertEquals(salesJournalId, issued.journalId);
        assertEquals(Codes.JnlPosted, journalStatus(salesJournalId));
        assertEquals(expectedSales, journalKeys(salesJournalId));
        assertTrue(lastAuditDetail("INVOICE_ISSUED", invId).startsWith(issued.invoiceNo + " 株式会社ミライ商事 341,000円 → 仕訳 JNL-"));

        assertBusiness("ステータスが「発行済」の請求書は編集できません。", () -> invoice().save(keiri, issued));
        assertBusiness("ステータスが「発行済」の請求書は取り消せません。先に発行取消を行ってください。", () -> invoice().cancel(keiri, invId, "x"));
        assertBusiness("ステータスが「発行済」の請求書は発行できません。",
                () -> invoice().issue(keiri, invId, true));
        assertTrue(invoice().listOpenByPartner("P0010").stream().anyMatch(x -> x.invoiceId == invId));

        /*--- 消込の候補 (期日の古い順に充当) ---*/
        var candidates = receipt().buildCandidates("P0010", d(200_000));
        var mine = candidates.stream().filter(c -> c.invoiceId == invId).findFirst().orElseThrow();
        assertDec(341_000, mine.invoiceAmount);
        assertDec(0, mine.alreadyReceived);

        /*--- 1 回目の入金 (一部入金) ---*/
        var r1 = newReceipt("P0010", 200_000, 0, List.of(applied(invId, 200_000)));
        assertEquals(List.of(), receipt().validate(r1).stream().map(i -> i.message).toList());
        assertBusiness("入金を登録・確定する権限がありません。経理担当者に依頼してください。", () -> receipt().save(yamada, r1));
        var r1Id = receipt().save(keiri, r1);
        var r1Saved = receipt().get(r1Id);
        assertTrue(r1Saved.receiptNo.startsWith("RCP-" + ym() + "-"), r1Saved.receiptNo);
        assertEquals(Codes.RcpDraft, r1Saved.status);
        assertEquals("普通預金", r1Saved.depositAccountName);
        assertEquals(1, r1Saved.details.size());
        assertEquals(saved.invoiceNo, r1Saved.details.get(0).invoiceNo);

        // 未確定の入金が押さえている額を差し引いて候補を作る
        var reserved = receipt().buildCandidates("P0010", d(500_000), Map.of(invId, d(200_000)));
        assertDec(141_000, reserved.stream().filter(c -> c.invoiceId == invId).findFirst().orElseThrow().appliedAmount);

        var r1Journal = receipt().confirm(keiri, r1Id, true);
        assertEquals(Codes.RcpConfirmed, receipt().get(r1Id).status);
        var partial = invoice().get(invId);
        assertEquals(Codes.InvPartial, partial.status);
        assertDec(200_000, partial.receivedAmount);
        assertEquals(List.of(
                "D:1120:*::200000::0:株式会社ミライ商事 入金",
                "C:1140:*:P0010:200000::0:株式会社ミライ商事 売掛金の消込"), journalKeys(r1Journal));
        assertBusiness("ステータスが「確定」の入金は確定できません。", () -> receipt().confirm(keiri, r1Id, true));

        assertBusiness("この請求書には入金があります。先に入金を取り消してください。", () -> invoice().cancelIssue(keiri, invId, "x"));

        /*--- 2 回目の入金 (振込手数料を先方が差し引いた) ---*/
        var r2 = newReceipt("P0010", 140_340, 660, List.of(applied(invId, 141_000)));
        assertEquals(List.of(), receipt().validate(r2).stream().map(i -> i.message).toList());
        var r2Id = receipt().save(keiri, r2);
        var r2No = receipt().get(r2Id).receiptNo;
        var r2Journal = receipt().confirm(keiri, r2Id, true);
        var paid = invoice().get(invId);
        assertEquals(Codes.InvPaid, paid.status);
        assertDec(341_000, paid.receivedAmount);
        assertEquals(List.of(
                "D:1120:*::140340::0:株式会社ミライ商事 入金",
                "D:6290:*::600:T10:60:振込手数料 (株式会社ミライ商事 負担分の当社控除)",
                "D:1210:*::60::0:入金 " + r2No + " 手数料消費税",
                "C:1140:*:P0010:141000::0:株式会社ミライ商事 売掛金の消込"), journalKeys(r2Journal));
        assertEquals(r2No + " 140,340円 / 消込 1 件 → 仕訳 " + scalarString("SELECT JournalNo FROM dbo.t_journal WHERE JournalId = @Id;", r2Journal),
                lastAuditDetail("RECEIPT_CONFIRMED", r2Id));

        // 確定済みの入金の明細 : 入金済額から自分の充当分を除いて見せる
        var det = receipt().listDetails(r2Id).get(0);
        assertDec(200_000, det.alreadyReceived);
        assertDec(0, det.remainingAmount());

        /*--- 入金済みの請求書には充当できない ---*/
        var r3 = newReceipt("P0010", 1_000, 0, List.of(applied(invId, 1_000)));
        assertTrue(receipt().validate(r3).stream().anyMatch(i -> i.isError
                && i.target.equals(saved.invoiceNo) && i.message.equals("ステータスが「入金済」のため消し込めません。")));

        /*--- 充当先のない入金は仮受金 ---*/
        var r4 = newReceipt("P0010", 50_000, 0, List.of());
        var r4Issues = receipt().validate(r4).stream().map(i -> (i.isError ? "E:" : "W:") + i.target + ":" + i.message).toList();
        assertEquals(List.of(
                "W:消込:充当する請求書がありません。入金額の全額が仮受金に計上されます。",
                "W:過入金:充当しきれない 50,000 円は仮受金に計上されます。"), r4Issues);
        var r4Id = receipt().save(keiri, r4);
        var r4Journal = receipt().confirm(keiri, r4Id, true);
        assertEquals(List.of(
                "D:1120:*::50000::0:株式会社ミライ商事 入金",
                "C:2150:*:P0010:50000::0:株式会社ミライ商事 過入金 (充当先未定)"), journalKeys(r4Journal));
        assertBusiness("ステータスが「確定」の入金は削除できません。先に確定を取り消してください。", () -> receipt().delete(keiri, r4Id));
        receipt().cancelConfirm(keiri, r4Id, "誤入金");
        assertEquals(Codes.JnlReversed, journalStatus(r4Journal));
        receipt().delete(keiri, r4Id);
        assertNull(receipt().get(r4Id));

        // 仕訳を転記せずに確定 → 確定取消で下書きの仕訳は消える
        var r5Id = receipt().save(keiri, newReceipt("P0010", 30_000, 0, List.of()));
        var r5Journal = receipt().confirm(keiri, r5Id, false);
        assertEquals(Codes.JnlDraft, journalStatus(r5Journal));
        receipt().cancelConfirm(keiri, r5Id, "取り直し");
        assertNull(db().scalar("SELECT 1 FROM dbo.t_journal WHERE JournalId = @Id;", p("@Id", r5Journal)));
        receipt().delete(keiri, r5Id);

        /*--- 確定取消 → 再確定 ---*/
        assertBusiness("確定を取り消す理由を入力してください。", () -> receipt().cancelConfirm(keiri, r2Id, ""));
        receipt().cancelConfirm(keiri, r2Id, "入金日訂正");
        var r2Back = receipt().get(r2Id);
        assertEquals(Codes.RcpDraft, r2Back.status);
        assertNull(r2Back.journalId);
        assertEquals("確定取消 : 入金日訂正", r2Back.remarks);
        assertEquals(Codes.JnlReversed, journalStatus(r2Journal));
        var back = invoice().get(invId);
        assertEquals(Codes.InvPartial, back.status);
        assertDec(200_000, back.receivedAmount);

        // 充当額が残額を超えると確定できない (入金額は足りていても)
        r2Back.details.get(0).appliedAmount = d(150_000);
        r2Back.amount = d(150_000);
        r2Back.feeAmount = BigDecimal.ZERO;
        assertTrue(receipt().validate(r2Back).stream().anyMatch(i -> i.isError
                && i.message.equals("充当額 150,000 円が残額 141,000 円を超えています。")));

        receipt().confirm(keiri, r2Id, true);
        assertEquals(Codes.InvPaid, invoice().get(invId).status);

        /*--- 検索 ---*/
        var f = new BillingFilter();
        f.partnerCode = "P0010";
        f.keyword = "G3 保守料";
        assertEquals(List.of(invId), invoice().search(f).stream().map(x -> x.invoiceId).toList());
        f.openOnly = true;
        assertEquals(List.of(), invoice().search(f));
        var rf = new BillingFilter();
        rf.partnerCode = "P0010";
        rf.status = Codes.RcpConfirmed;
        assertTrue(receipt().search(rf).stream().anyMatch(x -> x.receiptId == r2Id));

        ProcurementBillingIntegrationTest.checkAll(db());
    }

    @Test
    void 請求の発行取消と取消と削除() {
        var yamada = user("yamada");
        var keiri = user("keiri");

        var inv = newInvoice("P0030", "D200", "G3 点検費用", iline("定期点検", 1, 110_000, 0, "T10S", "4120"));
        var id = invoice().save(yamada, inv);

        /*--- 発行 (仕訳は下書き) → 発行取消で仕訳を消す ---*/
        var j1 = invoice().issue(keiri, id, false);
        assertEquals(Codes.JnlDraft, journalStatus(j1));
        assertBusiness("発行を取り消す理由を入力してください。", () -> invoice().cancelIssue(keiri, id, ""));
        invoice().cancelIssue(keiri, id, "宛名誤り");
        var back = invoice().get(id);
        assertEquals(Codes.InvDraft, back.status);
        assertNull(back.journalId);
        assertNull(back.issuedAt);
        assertEquals("発行取消 : 宛名誤り", back.remarks);
        assertNull(db().scalar("SELECT 1 FROM dbo.t_journal WHERE JournalId = @Id;", p("@Id", j1)));

        /*--- 発行 (転記) → 発行取消で赤伝 ---*/
        var j2 = invoice().issue(keiri, id, true);
        invoice().cancelIssue(keiri, id, "金額誤り");
        assertEquals(Codes.JnlReversed, journalStatus(j2));
        assertBusiness("ステータスが「未発行」の請求書は発行取消できません。", () -> invoice().cancelIssue(keiri, id, "x"));

        /*--- 取消 → 削除 ---*/
        assertBusiness("取消理由を入力してください。", () -> invoice().cancel(yamada, id, " "));
        invoice().cancel(yamada, id, "不要");
        var canceled = invoice().get(id);
        assertEquals(Codes.InvCanceled, canceled.status);
        assertEquals("発行取消 : 宛名誤り / 発行取消 : 金額誤り / 取消 : 不要", canceled.remarks);
        assertBusiness("他の利用者が作成した請求書は編集できません。", () -> invoice().delete(user("tanaka"), id));
        invoice().delete(yamada, id);
        assertNull(invoice().get(id));

        /*--- 入力チェック ---*/
        var bad = new Invoice();
        bad.invoiceDate = Today;
        bad.dueDate = Today.minusDays(1);
        bad.periodFrom = LocalDate.of(2026, 9, 30);
        bad.periodTo = LocalDate.of(2026, 9, 1);
        bad.lines.add(iline("", 0, 0, 0, "T10S", ""));
        bad.lines.add(iline("誤り", 1, 1_000, 0, "T10S", "6250"));
        invoice().recalculate(bad);
        var issues = invoice().validate(bad).stream().map(i -> (i.isError ? "E:" : "W:") + i.target + ":" + i.message).toList();
        assertEquals(List.of(
                "E:件名:件名を入力してください。",
                "E:得意先:請求先の得意先を選択してください。",
                "E:入金期日:入金期日は請求日以降の日付にしてください。",
                "E:請求対象期間:終了日は開始日以降の日付にしてください。",
                "E:明細1:品名を入力してください。",
                "E:明細1:数量は 0 より大きい値にしてください。",
                "E:明細1:売上科目を選択してください。",
                "W:明細2:消耗品費 は収益科目ではありません。売上仕訳の貸方に計上されます。"), issues);

        var unknownTax = new Invoice();
        unknownTax.lines.add(iline("x", 1, 1, 0, "XXX", "4120"));
        assertBusiness("税区分 'XXX' が存在しません。", () -> invoice().recalculate(unknownTax));

        // 支払条件の無い得意先は翌月末
        var noTerms = invoice().calculateDueDate("P0050", LocalDate.of(2026, 9, 12));
        assertEquals(LocalDate.of(2026, 10, 31), noTerms);
        assertEquals(LocalDate.of(2026, 10, 31), invoice().calculateDueDate("", LocalDate.of(2026, 9, 12)));
    }
}
