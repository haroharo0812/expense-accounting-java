package kikan.core.services;

import kikan.core.data.Conv;
import kikan.core.models.Codes;
import kikan.core.models.JournalLine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.data.Database.p;
import static kikan.core.services.G1bTestData.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 経費精算 → 仕訳・債務の自動起票 (ExpenseJournalService) をテスト用 DB で確かめる。
 * 写し元の申請 (EXP-202609-0004) : 明細 3 行 税抜 77,000 円 + 控除対象税 7,700 円 = 84,700 円、承認完了 2026/09/15。
 */
class ExpenseJournalServiceTest {

    private static BigDecimal d(long v) {
        return BigDecimal.valueOf(v);
    }

    private static void assertAmount(long expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    private static List<String> lineKeys(List<JournalLine> lines) {
        return lines.stream().map(l -> l.drCr + ":" + l.accountCode + ":" + l.amount.stripTrailingZeros().toPlainString()).toList();
    }

    @Test
    void 法人カードの承認済み申請を起票すると未払金_カード会社と債務ができる() {
        var reqId = copyApprovedRequest(Codes.PayCard, BigDecimal.ZERO, null);
        var jid = expenseJournal().journalize(keiri(), reqId);

        var j = journal().get(jid);
        assertEquals(Codes.JnlDraft, j.status);
        assertEquals(Codes.JnlExpense, j.journalType);
        assertEquals("EXPENSE_REQUEST", j.sourceType);
        assertEquals(reqId, j.sourceId);
        assertEquals(LocalDate.of(2026, 9, 15), j.journalDate);   // 承認完了日
        assertEquals(List.of("D:6220:17000", "D:6250:39000", "D:6260:21000", "D:1210:7700", "C:2120:84700"), lineKeys(j.lines));
        assertAmount(84700, j.totalDebit);
        assertTrue(j.isBalanced());

        var credit = j.lines.get(4);
        assertEquals("P0070", credit.partnerCode);
        assertEquals("法人カード利用分", credit.description);
        // 費用科目 : 取引先が 1 種類なら引き継ぐ。税区分・控除対象税も付く
        assertNull(j.lines.get(0).partnerCode);
        assertEquals("P0020", j.lines.get(1).partnerCode);
        assertEquals("T10", j.lines.get(0).taxCode);
        assertAmount(1700, j.lines.get(0).taxAmount);

        assertEquals(Codes.ReqJournalized, requestStatus(reqId));
        var payable = payment().getPayable(requestPayableId(reqId));
        assertEquals(Codes.PayeePartner, payable.payeeType);
        assertEquals("P0070", payable.payeePartnerCode);
        assertNull(payable.payeeUserId);
        assertAmount(84700, payable.amount);
        assertEquals(LocalDate.of(2026, 10, 31), payable.dueDate);   // 翌月末
        assertEquals("2120", payable.accountCode);
        assertEquals(Codes.PayableOpen, payable.status);

        // 承認履歴に「仕訳起票」が残る
        var comment = Conv.asString(db().scalar(
                "SELECT TOP 1 Comment FROM dbo.t_approval_history WHERE RequestId = @Id AND ActionCode = @A ORDER BY HistoryId DESC;",
                p("@Id", reqId), p("@A", Codes.ActJournal)));
        assertEquals("仕訳 " + j.journalNo + " を起票 (計上日 2026/09/15)", comment);
    }

    @Test
    void 立替精算は未払金_従業員の債務になる() {
        var reqId = copyApprovedRequest(Codes.PayReimburse, BigDecimal.ZERO, "yamada");
        var jid = expenseJournal().journalize(keiri(), reqId, LocalDate.of(2026, 9, 30));

        var j = journal().get(jid);
        assertEquals(LocalDate.of(2026, 9, 30), j.journalDate);
        assertEquals("C:2120:84700", lineKeys(j.lines).get(4));
        assertNull(j.lines.get(4).partnerCode);
        assertTrue(j.lines.get(4).description.endsWith(" 立替分"));

        var payable = payment().getPayable(requestPayableId(reqId));
        assertEquals(Codes.PayeeEmployee, payable.payeeType);
        assertEquals(user("yamada").userId, payable.payeeUserId);
        assertAmount(84700, payable.amount);
        assertTrue(payable.hasBankAccount());
    }

    @Test
    void 仮払が不足した仮払精算は仮払金と追加支給の未払金になる() {
        var reqId = copyApprovedRequest(Codes.PayAdvance, d(50000), "yamada");
        var jid = expenseJournal().journalize(keiri(), reqId);

        var j = journal().get(jid);
        assertEquals(List.of("D:6220:17000", "D:6250:39000", "D:6260:21000", "D:1210:7700", "C:1160:50000", "C:2120:34700"),
                lineKeys(j.lines));
        assertEquals("D300", j.lines.get(4).deptCode);   // 仮払金は申請部門
        assertTrue(j.lines.get(5).description.endsWith(" 仮払超過分 (追加支給)"));

        var payable = payment().getPayable(requestPayableId(reqId));
        assertAmount(34700, payable.amount);
        assertEquals(Codes.PayeeEmployee, payable.payeeType);
    }

    @Test
    void 仮払が余った仮払精算は未収入金になり債務は作らない() {
        var reqId = copyApprovedRequest(Codes.PayAdvance, d(100000), "yamada");
        var jid = expenseJournal().journalize(keiri(), reqId);

        var j = journal().get(jid);
        assertEquals(List.of("D:6220:17000", "D:6250:39000", "D:6260:21000", "D:1210:7700", "C:1160:100000", "D:1180:15300"),
                lineKeys(j.lines));
        assertTrue(j.isBalanced());
        assertNull(requestPayableId(reqId));
        assertEquals(Codes.ReqJournalized, requestStatus(reqId));
    }

    @Test
    void プレビューは起票と同じ明細になりDBを変えない() {
        var reqId = copyApprovedRequest(Codes.PayAdvance, d(50000), "yamada");
        var before = Conv.toInt(db().scalar("SELECT COUNT(*) FROM dbo.t_journal;"));

        var preview = expenseJournal().previewJournal(reqId, LocalDate.of(2026, 9, 20));
        assertEquals(LocalDate.of(2026, 9, 20), preview.journalDate);
        assertEquals(List.of("D:6220:17000", "D:6250:39000", "D:6260:21000", "D:1210:7700", "C:1160:50000", "C:2120:34700"),
                lineKeys(preview.lines));
        assertEquals("消費税", preview.lines.get(3).description);
        assertEquals("仮払金精算", preview.lines.get(4).description);
        assertNotNull(preview.lines.get(3).accountName);   // 科目名を補完する
        assertTrue(preview.isBalanced());
        assertEquals(before, Conv.toInt(db().scalar("SELECT COUNT(*) FROM dbo.t_journal;")));
        assertEquals(Codes.ReqApproved, requestStatus(reqId));
    }

    @Test
    void 未転記の起票を取消すと承認済に戻り仕訳は削除され債務は取消になる() {
        var reqId = copyApprovedRequest(Codes.PayReimburse, BigDecimal.ZERO, "yamada");
        var jid = expenseJournal().journalize(keiri(), reqId);
        var pid = requestPayableId(reqId);

        expenseJournal().unjournalize(keiri(), reqId, "テストの取消");

        assertEquals(Codes.ReqApproved, requestStatus(reqId));
        assertNull(journal().get(jid));
        assertEquals(Codes.PayableCanceled, payment().getPayable(pid).status);
        assertNull(requestPayableId(reqId));
    }

    @Test
    void 転記済みの起票を取消すと赤伝が作られる() {
        var reqId = copyApprovedRequest(Codes.PayCard, BigDecimal.ZERO, null);
        var jid = expenseJournal().journalize(keiri(), reqId);
        journal().post(keiri(), jid);

        expenseJournal().unjournalize(keiri(), reqId, "金額誤り");

        assertEquals(Codes.JnlReversed, journal().get(jid).status);
        var revId = Conv.toInt(db().scalar("SELECT JournalId FROM dbo.t_journal WHERE ReversalOfId = @Id;", p("@Id", jid)));
        var rev = journal().get(revId);
        assertEquals(Codes.JnlPosted, rev.status);
        assertEquals(LocalDate.now(), rev.journalDate);
        assertTrue(rev.description.startsWith("【取消】"));
        assertTrue(rev.description.endsWith(" / 理由: 金額誤り"));
        assertEquals(List.of("C:6220:17000", "C:6250:39000", "C:6260:21000", "C:1210:7700", "D:2120:84700"), lineKeys(rev.lines));
        assertAmount(-1700, rev.lines.get(0).taxAmount);
        assertEquals(Codes.ReqApproved, requestStatus(reqId));
    }

    @Test
    void 承認済み以外と起票済みは起票できない() {
        var reqId = copyApprovedRequest(Codes.PayCard, BigDecimal.ZERO, null);
        expenseJournal().journalize(keiri(), reqId);

        var ex = assertThrows(BusinessException.class, () -> expenseJournal().journalize(keiri(), reqId));
        assertTrue(ex.getMessage().contains("ステータスが「仕訳起票済」です。承認済みの申請のみ起票できます。"), ex.getMessage());
    }

    @Test
    void 法人カードでカード会社が無い申請は起票できない() {
        var reqId = copyApprovedRequest(Codes.PayCard, BigDecimal.ZERO, null);
        db().execute("UPDATE dbo.t_expense_request SET PartnerCode = NULL WHERE RequestId = @Id;", p("@Id", reqId));

        var ex = assertThrows(BusinessException.class, () -> expenseJournal().journalize(keiri(), reqId));
        assertTrue(ex.getMessage().endsWith(" : 法人カードの取引先 (カード会社) が設定されていません。"), ex.getMessage());
        assertEquals(Codes.ReqApproved, requestStatus(reqId));   // ロールバックされる
    }

    @Test
    void 経理担当者以外は起票できない() {
        var reqId = copyApprovedRequest(Codes.PayCard, BigDecimal.ZERO, null);
        var ex = assertThrows(BusinessException.class, () -> expenseJournal().journalize(user("yamada"), reqId));
        assertEquals("仕訳を起票する権限がありません。経理担当者に依頼してください。", ex.getMessage());
    }

    @Test
    void まとめて起票すると失敗した申請だけ理由が返る() {
        var ok1 = copyApprovedRequest(Codes.PayCard, BigDecimal.ZERO, null);
        var ok2 = copyApprovedRequest(Codes.PayReimburse, BigDecimal.ZERO, "yamada");
        var bad = copyApprovedRequest(Codes.PayCard, BigDecimal.ZERO, null);
        expenseJournal().journalize(keiri(), bad);

        var r = expenseJournal().journalizeMany(keiri(), List.of(ok1, bad, ok2), LocalDate.of(2026, 9, 25));
        assertEquals(2, r.journalIds().size());
        assertEquals(1, r.errors().size());
        assertTrue(r.errors().get(0).startsWith("申請ID " + bad + ": "));
    }
}
