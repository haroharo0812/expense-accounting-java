package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * C# の DatabaseIntegrationTests.cs のうち「見積・発注」「請求・入金」の部分を移したもの。
 * 実データベースに対する参照系の検証 (テスト用 DB = 本番の複製で行う)。
 * 各検証は static メソッドにして、業務の流れのテスト (G3FlowTest) の後にも同じ検証をかける。
 */
class ProcurementBillingIntegrationTest {

    static Database db() {
        return TestDb.database();
    }

    private static List<String> names(Database db, String sql) {
        return db.query(sql, r -> r.getString(0));
    }

    /*================================================================
     * 見積・発注
     *==============================================================*/

    static void checkQuotationTotals(Database db) {
        var mismatched = names(db, """
                SELECT q.QuotationNo
                FROM dbo.t_quotation q
                OUTER APPLY (
                    SELECT SUM(l.Amount) AS Amount, SUM(l.TaxAmount) AS Tax, SUM(l.NetAmount) AS Net
                    FROM dbo.t_quotation_line l WHERE l.QuotationId = q.QuotationId
                ) x
                WHERE q.Amount <> ISNULL(x.Amount, 0) OR q.TaxAmount <> ISNULL(x.Tax, 0) OR q.NetAmount <> ISNULL(x.Net, 0);""");
        assertEquals(List.of(), mismatched);
    }

    static void checkOneAdoptedPerRequest(Database db) {
        var broken = names(db, """
                SELECT CONVERT(NVARCHAR(20), RequestId)
                FROM dbo.t_quotation
                WHERE RequestId IS NOT NULL AND Status = N'ADOPTED'
                GROUP BY RequestId HAVING COUNT(*) > 1;""");
        assertEquals(List.of(), broken);
    }

    static void checkOrderTotals(Database db) {
        var mismatched = names(db, """
                SELECT o.OrderNo
                FROM dbo.t_purchase_order o
                OUTER APPLY (
                    SELECT SUM(l.Amount) AS Amount, SUM(l.NetAmount) AS Net,
                           SUM(l.DeductibleTax) AS DTax, SUM(l.NonDeductibleTax) AS NDTax
                    FROM dbo.t_purchase_order_line l WHERE l.PurchaseOrderId = o.PurchaseOrderId
                ) x
                WHERE o.Amount <> ISNULL(x.Amount, 0) OR o.NetAmount <> ISNULL(x.Net, 0)
                   OR o.DeductibleTax <> ISNULL(x.DTax, 0) OR o.NonDeductibleTax <> ISNULL(x.NDTax, 0);""");
        assertEquals(List.of(), mismatched);
    }

    static void checkReceivedOrdersLinked(Database db) {
        var broken = names(db, """
                SELECT OrderNo FROM dbo.t_purchase_order
                WHERE Status = N'RECEIVED' AND (JournalId IS NULL OR PayableId IS NULL OR ReceivedDate IS NULL);""");
        assertEquals(List.of(), broken);

        // 未検収の発注には検収仕訳・債務が付いていない
        var premature = names(db, """
                SELECT OrderNo FROM dbo.t_purchase_order
                WHERE Status IN (N'DRAFT', N'ORDERED') AND (JournalId IS NOT NULL OR PayableId IS NOT NULL);""");
        assertEquals(List.of(), premature);
    }

    static void checkReceiptJournalCredit(Database db) {
        var mismatched = names(db, """
                SELECT o.OrderNo
                FROM dbo.t_purchase_order o
                INNER JOIN dbo.t_journal_line l ON l.JournalId = o.JournalId
                WHERE o.Status = N'RECEIVED'
                GROUP BY o.OrderNo, o.Amount
                HAVING SUM(CASE WHEN l.DrCr = N'C' THEN l.Amount ELSE 0 END) <> o.Amount;""");
        assertEquals(List.of(), mismatched);
    }

    static void checkPayablePayee(Database db) {
        var broken = names(db, """
                SELECT o.OrderNo
                FROM dbo.t_purchase_order o
                INNER JOIN dbo.t_payable p ON p.PayableId = o.PayableId
                WHERE p.PayeeType <> N'PARTNER' OR p.PayeePartnerCode <> o.PartnerCode
                   OR p.Amount <> o.Amount OR p.SourceType <> N'PURCHASE_ORDER' OR p.SourceId <> o.PurchaseOrderId;""");
        assertEquals(List.of(), broken);
    }

    static void checkOrderRequestApproved(Database db) {
        var broken = names(db, """
                SELECT o.OrderNo
                FROM dbo.t_purchase_order o
                INNER JOIN dbo.t_general_request r ON r.RequestId = o.RequestId
                WHERE o.Status IN (N'ORDERED', N'RECEIVED') AND r.Status <> N'APPROVED';""");
        assertEquals(List.of(), broken);
    }

    static void checkOrderQuotationAdopted(Database db) {
        var broken = names(db, """
                SELECT o.OrderNo
                FROM dbo.t_purchase_order o
                INNER JOIN dbo.t_quotation q ON q.QuotationId = o.QuotationId
                WHERE o.Status IN (N'ORDERED', N'RECEIVED') AND q.Status <> N'ADOPTED';""");
        assertEquals(List.of(), broken);
    }

    /*================================================================
     * 請求・入金
     *==============================================================*/

    static void checkInvoiceTotals(Database db) {
        var mismatched = names(db, """
                SELECT i.InvoiceNo
                FROM dbo.t_invoice i
                OUTER APPLY (
                    SELECT SUM(l.Amount) AS Amount, SUM(l.TaxAmount) AS Tax, SUM(l.NetAmount) AS Net
                    FROM dbo.t_invoice_line l WHERE l.InvoiceId = i.InvoiceId
                ) x
                WHERE i.Amount <> ISNULL(x.Amount, 0) OR i.TaxAmount <> ISNULL(x.Tax, 0) OR i.NetAmount <> ISNULL(x.Net, 0);""");
        assertEquals(List.of(), mismatched);
    }

    static void checkIssuedInvoicesLinked(Database db) {
        var broken = names(db, """
                SELECT InvoiceNo FROM dbo.t_invoice
                WHERE Status IN (N'ISSUED', N'PARTIAL', N'PAID') AND (JournalId IS NULL OR IssuedAt IS NULL);""");
        assertEquals(List.of(), broken);

        var premature = names(db, """
                SELECT InvoiceNo FROM dbo.t_invoice
                WHERE Status IN (N'DRAFT', N'CANCELED') AND JournalId IS NOT NULL;""");
        assertEquals(List.of(), premature);
    }

    static void checkSalesJournalDebit(Database db) {
        var mismatched = names(db, """
                SELECT i.InvoiceNo
                FROM dbo.t_invoice i
                INNER JOIN dbo.t_journal_line l ON l.JournalId = i.JournalId
                WHERE i.Status IN (N'ISSUED', N'PARTIAL', N'PAID')
                GROUP BY i.InvoiceNo, i.Amount
                HAVING SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE 0 END) <> i.Amount;""");
        assertEquals(List.of(), mismatched);
    }

    static void checkInvoiceReceived(Database db) {
        // 請求書は 2 通りで消し込まれる。
        //   ・入金 (t_receipt)         … 振込などで回収した
        //   ・証書 (t_note_application) … 手形・でんさいで回収した
        // 片方だけを数えると、手形で回収した請求書が食い違って見える。
        var hasNotes = Conv.toInt(db.scalar(
                "SELECT COUNT(*) FROM sys.tables WHERE name = N't_note_application';")) > 0;

        var noteApplied = hasNotes
                ? """

                OUTER APPLY (
                    SELECT SUM(a.AppliedAmount) AS Applied
                    FROM dbo.t_note_application a
                    INNER JOIN dbo.t_note n ON n.NoteId = a.NoteId
                    WHERE a.TargetType = N'INVOICE' AND a.TargetId = i.InvoiceId
                      AND n.Status <> N'CANCELED'
                ) y"""
                : """

                OUTER APPLY (SELECT CAST(NULL AS DECIMAL(18,2)) AS Applied) y""";

        var mismatched = names(db, """

                SELECT i.InvoiceNo
                FROM dbo.t_invoice i
                OUTER APPLY (
                    SELECT SUM(d.AppliedAmount) AS Applied
                    FROM dbo.t_receipt_detail d
                    INNER JOIN dbo.t_receipt r ON r.ReceiptId = d.ReceiptId
                    WHERE d.InvoiceId = i.InvoiceId AND r.Status = N'CONFIRMED'
                ) x""" + noteApplied + """

                WHERE i.ReceivedAmount <> ISNULL(x.Applied, 0) + ISNULL(y.Applied, 0);""");
        assertEquals(List.of(), mismatched);
    }

    static void checkInvoiceStatus(Database db) {
        var broken = names(db, """
                SELECT InvoiceNo FROM dbo.t_invoice
                WHERE (Status = N'PAID'    AND ReceivedAmount < Amount)
                   OR (Status = N'PARTIAL' AND (ReceivedAmount <= 0 OR ReceivedAmount >= Amount))
                   OR (Status = N'ISSUED'  AND ReceivedAmount <> 0);""");
        assertEquals(List.of(), broken);
    }

    static void checkReceiptApplied(Database db) {
        var broken = names(db, """
                SELECT r.ReceiptNo
                FROM dbo.t_receipt r
                OUTER APPLY (
                    SELECT SUM(d.AppliedAmount) AS Applied FROM dbo.t_receipt_detail d WHERE d.ReceiptId = r.ReceiptId
                ) x
                WHERE ISNULL(x.Applied, 0) > r.Amount + r.FeeAmount;""");
        assertEquals(List.of(), broken);
    }

    static void checkConfirmedReceiptsLinked(Database db) {
        var broken = names(db, """
                SELECT ReceiptNo FROM dbo.t_receipt
                WHERE Status = N'CONFIRMED' AND (JournalId IS NULL OR ConfirmedAt IS NULL);""");
        assertEquals(List.of(), broken);

        var premature = names(db, """
                SELECT ReceiptNo FROM dbo.t_receipt
                WHERE Status = N'DRAFT' AND JournalId IS NOT NULL;""");
        assertEquals(List.of(), premature);
    }

    static void checkReceiptJournalDebit(Database db) {
        var mismatched = names(db, """
                SELECT r.ReceiptNo
                FROM dbo.t_receipt r
                INNER JOIN dbo.t_journal_line l ON l.JournalId = r.JournalId
                WHERE r.Status = N'CONFIRMED'
                GROUP BY r.ReceiptNo, r.Amount, r.FeeAmount
                HAVING SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE 0 END) <> r.Amount + r.FeeAmount;""");
        assertEquals(List.of(), mismatched);
    }

    /** すべての整合性検証。 */
    static void checkAll(Database db) {
        checkQuotationTotals(db);
        checkOneAdoptedPerRequest(db);
        checkOrderTotals(db);
        checkReceivedOrdersLinked(db);
        checkReceiptJournalCredit(db);
        checkPayablePayee(db);
        checkOrderRequestApproved(db);
        checkOrderQuotationAdopted(db);
        checkInvoiceTotals(db);
        checkIssuedInvoicesLinked(db);
        checkSalesJournalDebit(db);
        checkInvoiceReceived(db);
        checkInvoiceStatus(db);
        checkReceiptApplied(db);
        checkConfirmedReceiptsLinked(db);
        checkReceiptJournalDebit(db);
    }

    /*================================================================
     * テスト (C# と同じ名前)
     *==============================================================*/

    @Test
    void 見積の合計が明細の合計と一致する() {
        checkQuotationTotals(db());
    }

    @Test
    void 同じ申請で採用された見積は1件だけになる() {
        checkOneAdoptedPerRequest(db());
    }

    @Test
    void 発注の合計が明細の合計と一致する() {
        checkOrderTotals(db());
    }

    @Test
    void 検収済みの発注には仕訳と債務が紐づいている() {
        checkReceivedOrdersLinked(db());
    }

    @Test
    void 検収仕訳の貸方合計が発注の税込金額と一致する() {
        checkReceiptJournalCredit(db());
    }

    @Test
    void 検収で作られた債務の支払先が発注先と一致する() {
        checkPayablePayee(db());
    }

    @Test
    void 発注が根拠とする申請は承認済みになっている() {
        checkOrderRequestApproved(db());
    }

    @Test
    void 発注が参照する見積は採用されたものになっている() {
        checkOrderQuotationAdopted(db());
    }

    @Test
    void 見積管理と発注管理の機能がマスタに登録されている() {
        var db = db();
        var keys = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (var f : new FeatureService(db, new AuditService(db)).listFeatures()) keys.add(f.featureKey);

        assertTrue(keys.contains(Codes.Features.ProcQuotation));
        assertTrue(keys.contains(Codes.Features.ProcOrder));
    }

    @Test
    void 発注に申請の紐づけを求める金額がシステム設定にある() {
        var db = db();
        var master = new MasterService(db, new AuditService(db));

        var value = master.getConfig(Codes.CfgOrderRequestRequired, "");
        BigDecimal amount;
        try {
            amount = new BigDecimal(value.strip());
        } catch (NumberFormatException ex) {
            fail("設定値 '" + value + "' を金額として解釈できません。");
            return;
        }
        assertTrue(amount.signum() > 0);
    }

    @Test
    void 請求の合計が明細の合計と一致する() {
        checkInvoiceTotals(db());
    }

    @Test
    void 発行済みの請求には売上仕訳が紐づいている() {
        checkIssuedInvoicesLinked(db());
    }

    @Test
    void 売上仕訳の借方が請求の税込金額と一致する() {
        checkSalesJournalDebit(db());
    }

    @Test
    void 請求の入金済額が確定した入金と証書の充当額と一致する() {
        checkInvoiceReceived(db());
    }

    @Test
    void 請求のステータスが入金状況と整合している() {
        checkInvoiceStatus(db());
    }

    @Test
    void 入金の消込額が入金額と手数料の合計を超えない() {
        checkReceiptApplied(db());
    }

    @Test
    void 確定した入金には仕訳が紐づいている() {
        checkConfirmedReceiptsLinked(db());
    }

    @Test
    void 入金仕訳の借方が入金額と手数料の合計と一致する() {
        checkReceiptJournalDebit(db());
    }

    @Test
    void 請求業務と入金業務の機能がマスタに登録されている() {
        var db = db();
        var keys = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (var f : new FeatureService(db, new AuditService(db)).listFeatures()) keys.add(f.featureKey);

        assertTrue(keys.contains(Codes.Features.ArInvoice));
        assertTrue(keys.contains(Codes.Features.ArReceipt));
    }

    @Test
    void 売上側の既定勘定科目がシステム設定に登録されている() {
        var db = db();
        var master = new MasterService(db, new AuditService(db));

        Map<String, Account> accounts = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (var a : master.listAccounts(false, true)) accounts.putIfAbsent(a.accountCode, a);

        for (var key : new String[] {
                Codes.CfgAccReceivable, Codes.CfgAccSales, Codes.CfgAccOutputTax,
                Codes.CfgAccBankFee, Codes.CfgAccSuspenseReceipt,
        }) {
            var code = master.getConfig(key, "");
            assertFalse(code == null || code.isBlank(), "設定 " + key + " が未登録です。");
            assertTrue(accounts.containsKey(code), "設定 " + key + " の勘定科目 '" + code + "' が存在しません。");
        }
    }

    /** C# の DomainTests.InvoiceNumberTests (適格請求書発行事業者の登録番号の検証)。 */
    @Test
    void 適格請求書発行事業者の登録番号を検証する() {
        assertTrue(ExpenseService.isValidInvoiceRegNo("T1234567890123"));
        assertTrue(ExpenseService.isValidInvoiceRegNo("t1234567890123"));
        assertFalse(ExpenseService.isValidInvoiceRegNo("T123456789012"));     // 12桁
        assertFalse(ExpenseService.isValidInvoiceRegNo("T12345678901234"));   // 14桁
        assertFalse(ExpenseService.isValidInvoiceRegNo("1234567890123"));     // T なし
        assertFalse(ExpenseService.isValidInvoiceRegNo("TABCDEFGHIJKLM"));
        assertFalse(ExpenseService.isValidInvoiceRegNo(""));
        assertFalse(ExpenseService.isValidInvoiceRegNo(null));
    }
}
