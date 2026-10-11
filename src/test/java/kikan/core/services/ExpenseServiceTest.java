package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.models.Codes;
import kikan.core.models.ExpenseLine;
import kikan.core.models.ExpenseRequest;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.data.Database.p;
import static kikan.core.services.G1aTestData.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 経費精算ワークフロー (ExpenseService)。
 * C# の DomainTests (InvoiceNumberTests / ExpenseModelTests) と DatabaseIntegrationTests の経費の部分、
 * およびテスト用 DB での 作成 → 申請 → 多段承認 / 差戻し / 却下 / 取下げ の流れ。
 */
class ExpenseServiceTest {

    private static void assertAmount(long expected, BigDecimal actual) {
        assertEquals(0, BigDecimal.valueOf(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    /*================================================================
     * C# DomainTests.InvoiceNumberTests
     *==============================================================*/

    @Nested
    class InvoiceNumberTests {
        @ParameterizedTest
        @CsvSource({
                "T1234567890123, true",
                "t1234567890123, true",
                "T123456789012, false",     // 12桁
                "T12345678901234, false",   // 14桁
                "1234567890123, false",     // T なし
                "TABCDEFGHIJKLM, false",
        })
        void 適格請求書発行事業者の登録番号を検証する(String value, boolean expected) {
            assertEquals(expected, ExpenseService.isValidInvoiceRegNo(value));
        }

        @ParameterizedTest
        @NullAndEmptySource
        void 空の登録番号は無効(String value) {
            assertFalse(ExpenseService.isValidInvoiceRegNo(value));
        }
    }

    /*================================================================
     * C# DomainTests.ExpenseModelTests
     *==============================================================*/

    private static ExpenseRequest req(String status) {
        var r = new ExpenseRequest();
        r.status = status;
        return r;
    }

    @Nested
    class ExpenseModelTests {
        @Test
        void 下書きと差戻しのみ編集できる() {
            assertTrue(req(Codes.ReqDraft).isEditable());
            assertTrue(req(Codes.ReqReturned).isEditable());
            assertFalse(req(Codes.ReqPending).isEditable());
            assertFalse(req(Codes.ReqApproved).isEditable());
            assertFalse(req(Codes.ReqPaid).isEditable());
        }

        @Test
        void 却下と取下げと支払済はワークフロー終了とみなす() {
            assertTrue(req(Codes.ReqRejected).isClosed());
            assertTrue(req(Codes.ReqCanceled).isClosed());
            assertTrue(req(Codes.ReqPaid).isClosed());
            assertFalse(req(Codes.ReqPending).isClosed());
        }

        @ParameterizedTest
        @CsvSource({
                "95180, 120000, -24820",   // 仮払が余る → 返金
                "150000, 120000, 30000",   // 仮払を超える → 追加支給
                "120000, 120000, 0",
        })
        void 仮払精算の差額を求める(long total, long advance, long expected) {
            var r = new ExpenseRequest();
            r.totalAmount = BigDecimal.valueOf(total);
            r.advanceAmount = BigDecimal.valueOf(advance);
            assertAmount(expected, r.advanceDifference());
        }

        @Test
        void 費用計上額は税抜額と控除対象外消費税の合計になる() {
            var line = new ExpenseLine();
            line.netAmount = new BigDecimal("8000");
            line.nonDeductibleTax = new BigDecimal("160");
            assertAmount(8160, line.expenseChargeAmount());
        }
    }

    /*================================================================
     * C# DatabaseIntegrationTests (経費の部分。本番 DB を読むだけ)
     *==============================================================*/

    @Nested
    class DatabaseIntegrationTests {
        @Test
        void 経費申請の合計金額が明細の合計と一致する() {
            var mismatched = TestDb.production().query("""
                    SELECT r.RequestNo
                    FROM dbo.t_expense_request r
                    OUTER APPLY (
                        SELECT SUM(l.Amount) AS Total FROM dbo.t_expense_line l WHERE l.RequestId = r.RequestId
                    ) x
                    WHERE r.TotalAmount <> ISNULL(x.Total, 0);""", r -> r.getString(0));
            assertEquals(List.of(), mismatched);
        }

        @Test
        void 起票済みの経費申請には仕訳が紐づいている() {
            var broken = TestDb.production().query("""
                    SELECT RequestNo FROM dbo.t_expense_request
                    WHERE Status IN (N'JOURNALIZED', N'PAID') AND JournalId IS NULL;""", r -> r.getString(0));
            assertEquals(List.of(), broken);
        }

        @Test
        void 承認済み申請の承認ステップがすべて処理済みになっている() {
            var broken = TestDb.production().query("""
                    SELECT r.RequestNo
                    FROM dbo.t_expense_request r
                    INNER JOIN dbo.t_approval_task t ON t.RequestId = r.RequestId
                    WHERE r.Status IN (N'APPROVED', N'JOURNALIZED', N'PAID')
                      AND t.Status = N'WAITING';""", r -> r.getString(0));
            assertEquals(List.of(), broken);
        }

        @Test
        void 経費精算の承認ルートが金額帯を隙間なく覆っている() {
            var prod = TestDb.production();
            var rules = new MasterService(prod, new AuditService(prod)).listApprovalRules(true, "EXPENSE");
            assertFalse(rules.isEmpty());
            for (var amount : new long[] {1, 49_999, 50_000, 299_999, 300_000, 1_000_000}) {
                var a = BigDecimal.valueOf(amount);
                var matched = rules.stream().filter(r -> a.compareTo(r.minAmount) >= 0 && a.compareTo(r.maxAmount) <= 0).count();
                assertTrue(matched > 0, amount + " 円に該当する承認ルートがありません。");
            }
        }

        @Test
        void 本番の申請を読み込める() {
            var prod = TestDb.production();
            var svc = new ExpenseService(prod, new AuditService(prod), new MasterService(prod, new AuditService(prod)));
            var f = new ExpenseFilter();
            var list = svc.search(f);
            assertFalse(list.isEmpty());
            var full = svc.get(list.get(0).requestId);
            assertNotNull(full);
            assertEquals(list.get(0).requestNo, full.requestNo);
            assertNotNull(full.createdAt);
            assertNotNull(svc.getHistory(full.requestId));
        }
    }

    /*================================================================
     * テスト用 DB でのワークフロー
     *==============================================================*/

    @Test
    void 下書きを保存すると採番され明細の税額と合計が計算される() {
        var id = newExpenseDraft("G1a 下書き", 3300, 1100);
        var r = expense().get(id);
        assertEquals(Codes.ReqDraft, r.status);
        assertTrue(r.requestNo.startsWith("EXP-"), r.requestNo);
        assertEquals(2, r.lines.size());
        assertEquals(1, r.lines.get(0).lineNo);
        assertAmount(4400, r.totalAmount);
        assertAmount(400, r.totalTax);        // 10% 税込 3,300 → 税 300、1,100 → 100
        assertAmount(4000, r.totalNet);
        assertAmount(300, r.lines.get(0).taxAmount);
        assertEquals("消耗品", r.lines.get(0).categoryName);
        assertNotNull(r.rowVer);

        var audit = Conv.toInt(db().scalar("SELECT COUNT(*) FROM dbo.t_audit_log WHERE EventType = N'EXPENSE_CREATED' AND TargetId = @Id;",
                p("@Id", String.valueOf(id))));
        assertEquals(1, audit);
    }

    @Test
    void 少額の申請は部門長と経理の承認で承認済みになる() {
        var id = newExpenseDraft("G1a 少額", 3300);
        expense().submit(user("yamada"), id, "よろしくお願いします");

        var r = expense().get(id);
        assertEquals(Codes.ReqPending, r.status);
        assertEquals(1, r.currentStepNo);
        assertNotNull(r.submittedAt);
        assertEquals(2, r.tasks.size());
        assertEquals("部門長承認", r.tasks.get(0).stepName);
        assertEquals(user("suzuki").userId, r.tasks.get(0).approverUserId);
        assertEquals(Codes.ApproverRole, r.tasks.get(1).approverType);

        // 承認待ちの一覧 : 鈴木部長に出る。経理にはまだ出ない (ステップ 2)
        assertTrue(expense().getApprovalInbox(user("suzuki")).stream().anyMatch(i -> i.requestId == id));
        assertFalse(expense().getApprovalInbox(user("keiri")).stream().anyMatch(i -> i.requestId == id));

        expense().approve(user("suzuki"), id, null);
        assertEquals(Codes.ReqPending, expenseStatus(id));
        assertEquals(2, expenseStep(id));
        assertTrue(expense().getApprovalInbox(user("keiri")).stream().anyMatch(i -> i.requestId == id));

        expense().approve(user("keiri"), id, "確認しました");
        var done = expense().get(id);
        assertEquals(Codes.ReqApproved, done.status);
        assertEquals(0, done.currentStepNo);
        assertNotNull(done.completedAt);
        assertTrue(done.tasks.stream().allMatch(t -> Codes.TaskApproved.equals(t.status)));
        assertEquals("経理 三郎", done.tasks.get(1).actedByName);

        var hist = expense().getHistory(id);
        assertEquals(List.of(Codes.ActSubmit, Codes.ActApprove, Codes.ActApprove), hist.stream().map(h -> h.actionCode).toList());
        assertEquals("よろしくお願いします", hist.get(0).comment);
        assertEquals("確認しました", hist.get(2).comment);
    }

    @Test
    void 高額の申請は4段階の承認を経て承認済みになる() {
        var id = newExpenseDraft("G1a 高額", 330_000);
        expense().submit(user("yamada"), id);

        var r = expense().get(id);
        assertEquals(4, r.tasks.size());
        assertEquals(List.of("部門長承認", "経理確認", "経理部長承認", "役員承認"), r.tasks.stream().map(t -> t.stepName).toList());

        expense().approve(user("suzuki"), id, null);
        expense().approve(user("keiri"), id, null);
        assertEquals(3, expenseStep(id));

        // 経理部長のステップは指名 (kbucho) のみ。経理担当では承認できない
        var ex = assertThrows(BusinessException.class, () -> expense().approve(user("keiri"), id, null));
        assertEquals("「経理部長承認」を承認する権限がありません。", ex.getMessage());

        expense().approve(user("kbucho"), id, null);
        assertEquals(4, expenseStep(id));
        expense().approve(user("yakuin"), id, null);
        assertEquals(Codes.ReqApproved, expenseStatus(id));
    }

    @Test
    void 中額の申請は管理者が代行して承認できる() {
        var id = newExpenseDraft("G1a 中額", 60_000);
        expense().submit(user("yamada"), id);
        assertEquals(3, expense().get(id).tasks.size());

        var admin = user("admin");
        expense().approve(admin, id, "代行");
        expense().approve(admin, id, "代行");
        expense().approve(admin, id, "代行");
        assertEquals(Codes.ReqApproved, expenseStatus(id));
    }

    @Test
    void 差戻すと申請者が修正して再申請できる() {
        var id = newExpenseDraft("G1a 差戻し", 2200);
        expense().submit(user("yamada"), id);

        var ex = assertThrows(BusinessException.class, () -> expense().returnRequest(user("suzuki"), id, " "));
        assertEquals("差戻しの場合は理由を入力してください。", ex.getMessage());

        expense().returnRequest(user("suzuki"), id, "領収書の但書を確認してください");
        var r = expense().get(id);
        assertEquals(Codes.ReqReturned, r.status);
        assertEquals(0, r.currentStepNo);
        assertTrue(r.isEditable());

        // 修正して保存 → 再申請
        r.title = "G1a 差戻し (修正)";
        expense().save(user("yamada"), r);
        expense().submit(user("yamada"), id);
        var again = expense().get(id);
        assertEquals(Codes.ReqPending, again.status);
        assertEquals(1, again.currentStepNo);
        assertTrue(again.tasks.stream().allMatch(t -> Codes.TaskWaiting.equals(t.status)));

        var actions = expense().getHistory(id).stream().map(h -> h.actionCode).toList();
        assertEquals(List.of(Codes.ActSubmit, Codes.ActReturn, Codes.ActSubmit), actions);
    }

    @Test
    void 却下するとワークフローが終了する() {
        var id = newExpenseDraft("G1a 却下", 2200);
        expense().submit(user("yamada"), id);

        var ex = assertThrows(BusinessException.class, () -> expense().reject(user("suzuki"), id, ""));
        assertEquals("却下する場合は理由を入力してください。", ex.getMessage());

        expense().reject(user("suzuki"), id, "対象外の経費です");
        var r = expense().get(id);
        assertEquals(Codes.ReqRejected, r.status);
        assertNotNull(r.completedAt);
        assertEquals(Codes.TaskRejected, r.tasks.get(0).status);

        var ex2 = assertThrows(BusinessException.class, () -> expense().approve(user("keiri"), id, null));
        assertEquals("ステータスが「却下」のため承認操作はできません。画面を再表示してください。", ex2.getMessage());
    }

    @Test
    void 取下げると承認待ちのステップはスキップになる() {
        var id = newExpenseDraft("G1a 取下げ", 2200);
        expense().submit(user("yamada"), id);

        var ex = assertThrows(BusinessException.class, () -> expense().cancel(user("tanaka"), id, "取下げ"));
        assertEquals("他の利用者の申請は取下げできません。", ex.getMessage());

        expense().cancel(user("yamada"), id, "二重申請のため");
        var r = expense().get(id);
        assertEquals(Codes.ReqCanceled, r.status);
        assertTrue(r.tasks.stream().allMatch(t -> Codes.TaskSkipped.equals(t.status)));
        assertEquals(Codes.ActCancel, expense().getHistory(id).getLast().actionCode);

        var ex2 = assertThrows(BusinessException.class, () -> expense().cancel(user("yamada"), id, "再度"));
        assertEquals("ステータスが「取下げ」の申請は取下げできません。", ex2.getMessage());
    }

    @Test
    void 自分の申請と権限のない承認は拒否される() {
        var id = newExpenseDraft("G1a 権限", 2200);
        expense().submit(user("yamada"), id);

        var self = assertThrows(BusinessException.class, () -> expense().approve(user("yamada"), id, null));
        assertEquals("自分自身の申請は承認できません。", self.getMessage());

        var other = assertThrows(BusinessException.class, () -> expense().approve(user("tanaka"), id, null));
        assertEquals("「部門長承認」を承認する権限がありません。", other.getMessage());
    }

    @Test
    void 申請中の申請は編集も削除もできない() {
        var id = newExpenseDraft("G1a 編集不可", 2200);
        expense().submit(user("yamada"), id);
        var r = expense().get(id);

        var ex = assertThrows(BusinessException.class, () -> expense().save(user("yamada"), r));
        assertEquals("ステータスが「承認待ち」の申請は編集できません。", ex.getMessage());

        var ex2 = assertThrows(BusinessException.class, () -> expense().delete(user("yamada"), id));
        assertEquals("下書きの申請のみ削除できます。申請済みのものは取下げてください。", ex2.getMessage());
    }

    @Test
    void 下書きは削除でき他人の申請は編集できない() {
        var id = newExpenseDraft("G1a 削除", 2200);
        var r = expense().get(id);

        var ex = assertThrows(BusinessException.class, () -> expense().save(user("tanaka"), r));
        assertEquals("他の利用者の申請は編集できません。", ex.getMessage());

        expense().delete(user("yamada"), id);
        assertNull(expense().get(id));
    }

    @Test
    void 他の利用者が更新した申請は保存できない() {
        var id = newExpenseDraft("G1a 楽観排他", 2200);
        var a = expense().get(id);
        var b = expense().get(id);

        a.title = "先に保存";
        expense().save(user("yamada"), a);

        b.title = "後から保存";
        var ex = assertThrows(BusinessException.class, () -> expense().save(user("yamada"), b));
        assertEquals("他の利用者がこの申請を更新しました。画面を再表示してからやり直してください。", ex.getMessage());
    }

    @Test
    void 入力エラーがあると申請できない() {
        var yamada = user("yamada");
        var req = new ExpenseRequest();
        req.applicantUserId = yamada.userId;
        req.deptCode = yamada.deptCode;
        req.title = "G1a エラー";
        var l = line(2200);
        l.description = "";
        req.lines.add(l);
        var id = expense().save(yamada, req);

        var ex = assertThrows(BusinessException.class, () -> expense().submit(yamada, id));
        assertEquals("入力内容にエラーがあります。\n\n・明細1 : 摘要を入力してください。", ex.getMessage());
        assertEquals(Codes.ReqDraft, expenseStatus(id));
    }

    @Test
    void 入力チェックの内容() {
        var svc = expense();
        var req = new ExpenseRequest();
        req.title = " ";
        req.paymentMethod = Codes.PayCard;
        var issues = svc.validate(req);
        assertEquals(List.of(
                "[エラー] 件名 : 件名を入力してください。",
                "[エラー] 明細 : 明細を1件以上入力してください。",
                "[エラー] カード会社 : 法人カードの場合はカード会社 (取引先) を指定してください。"),
                issues.stream().map(Object::toString).toList());

        // 仮払精算 : 仮払額の過不足は警告
        req.title = "仮払";
        req.paymentMethod = Codes.PayAdvance;
        req.advanceAmount = new BigDecimal("10000");
        var l = line(33000);
        l.lineNo = 1;
        req.lines.add(l);
        svc.recalculate(req);
        var adv = svc.validate(req);
        assertTrue(adv.stream().anyMatch(i -> !i.isError && i.target.equals("仮払精算")
                && i.message.equals("仮払額を 23,000 円超過しています。差額は未払金として追加支給します。")), adv.toString());

        // 上限超過・領収書なし・未来日・インボイスなし
        var line = line(40000);
        line.lineNo = 1;
        line.categoryCode = "E130";   // 社内会議費 : 上限 5,000 円・参加者必須
        line.hasReceipt = false;
        line.hasInvoiceReg = false;
        line.invoiceRegNo = null;
        line.expenseDate = LocalDate.now().plusDays(1);
        var r2 = new ExpenseRequest();
        r2.title = "会議";
        r2.lines.add(line);
        svc.recalculate(r2);
        var texts = svc.validate(r2).stream().map(Object::toString).toList();
        assertTrue(texts.contains("[エラー] 明細1 : 費目 '社内会議費' の上限 5,000 円を超えています (申請額 40,000 円)。"), texts.toString());
        assertTrue(texts.contains("[エラー] 明細1 : 領収書が必要です (費目 '社内会議費' は 0 円超で領収書必須)。"), texts.toString());
        assertTrue(texts.contains("[エラー] 明細1 : 費目 '社内会議費' は参加者・相手先の記載が必要です。"), texts.toString());
        assertTrue(texts.stream().anyMatch(t -> t.startsWith("[エラー] 明細1 : 発生日 ") && t.endsWith(" が未来日です。")), texts.toString());
        assertTrue(texts.stream().anyMatch(t -> t.startsWith("[警告] 明細1 : 適格請求書 (インボイス) なしとして計上します。控除対象外消費税 ")), texts.toString());
    }

    @Test
    void 検索条件で絞り込める() {
        var id = newExpenseDraft("G1a 検索キーワードXYZ", 1100);
        var f = new ExpenseFilter();
        f.keyword = "検索キーワードXYZ";
        f.applicantUserId = user("yamada").userId;
        f.status = Codes.ReqDraft;
        f.from = LocalDate.now().minusDays(1);
        f.to = LocalDate.now();
        var list = expense().search(f);
        assertEquals(List.of(id), list.stream().map(r -> r.requestId).toList());

        f.status = Codes.ReqPending;
        assertEquals(List.of(), expense().search(f));
    }

    @Test
    void 保存した画面のままもう一度保存できる() {
        var id = newExpenseDraft("G1a 再保存", 2200);
        var r = expense().get(id);
        r.title = "1 回目";
        expense().save(user("yamada"), r);
        r.title = "2 回目";   // C# 版はここで「他の利用者がこの申請を更新しました」になっていた
        expense().save(user("yamada"), r);
        assertEquals("2 回目", expense().get(id).title);
    }

    @Test
    void 下書きを削除すると証憑の登録も消える() throws Exception {
        var id = newExpenseDraft("G1a 削除 証憑", 2200);
        var store = tempDir("g1a_del");
        try {
            var f = store.resolve("a.pdf");
            java.nio.file.Files.writeString(f, "a");
            var ev = evidence(store);
            ev.register(user("yamada"), kikan.core.models.EvidenceSource.ExpenseRequest, id, null, f.toString(),
                    kikan.core.models.EvidenceStorage.Link);
            assertEquals(1, ev.countFor(kikan.core.models.EvidenceSource.ExpenseRequest, id));
            expense().delete(user("yamada"), id);
            assertEquals(0, ev.countFor(kikan.core.models.EvidenceSource.ExpenseRequest, id));
        } finally {
            deleteTree(store);
        }
    }
}
