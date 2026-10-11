package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Database;
import kikan.core.models.Codes;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.Payable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * C# 版 DomainTests.cs の JournalModelTests / PayableModelTests と、
 * DatabaseIntegrationTests.cs のうち仕訳・債務に関する検証の移植。
 * DB の検証は、本番 (読むだけ) と、この班のテストで書き込んだテスト用 DB の両方で行う。
 */
class JournalPayableDomainTest {

    private static JournalLine line(char drCr, String account, String amount) {
        var l = new JournalLine();
        l.drCr = drCr;
        l.accountCode = account;
        l.amount = new BigDecimal(amount);
        return l;
    }

    @Nested
    class JournalModelTests {
        @Test
        void 明細から貸借合計を再計算できる() {
            var j = new Journal();
            j.lines.add(line(Codes.Debit, "6210", "8475"));
            j.lines.add(line(Codes.Debit, "1210", "845"));
            j.lines.add(line(Codes.Credit, "2120", "9320"));

            j.recalculate();

            assertEquals(0, new BigDecimal("9320").compareTo(j.totalDebit));
            assertEquals(0, new BigDecimal("9320").compareTo(j.totalCredit));
            assertTrue(j.isBalanced());
        }

        @Test
        void 貸借が一致しない仕訳を検出できる() {
            var j = new Journal();
            j.lines.add(line(Codes.Debit, "6210", "1000"));
            j.lines.add(line(Codes.Credit, "2120", "900"));

            j.recalculate();
            assertFalse(j.isBalanced());
        }

        @Test
        void 未転記の仕訳のみ編集できる() {
            var a = new Journal();
            a.status = Codes.JnlDraft;
            var b = new Journal();
            b.status = Codes.JnlPosted;
            var c = new Journal();
            c.status = Codes.JnlReversed;
            assertTrue(a.isEditable());
            assertFalse(b.isEditable());
            assertFalse(c.isEditable());
        }
    }

    @Nested
    class PayableModelTests {
        @Test
        void 未払残額を求める() {
            var p = new Payable();
            p.amount = new BigDecimal("100000");
            p.paidAmount = new BigDecimal("30000");
            assertEquals(0, new BigDecimal("70000").compareTo(p.remainingAmount()));
        }

        @Test
        void 支払期日を過ぎた未払を検出する() {
            var overdue = new Payable();
            overdue.status = Codes.PayableOpen;
            overdue.dueDate = LocalDate.now().plusDays(-1);
            var future = new Payable();
            future.status = Codes.PayableOpen;
            future.dueDate = LocalDate.now().plusDays(1);
            var paid = new Payable();
            paid.status = Codes.PayablePaid;
            paid.dueDate = LocalDate.now().plusDays(-30);

            assertTrue(overdue.isOverdue());
            assertFalse(future.isOverdue());
            assertFalse(paid.isOverdue());
        }

        @Test
        void 振込先の登録有無を判定する() {
            var full = new Payable();
            full.bankCode = "0001";
            full.branchCode = "001";
            full.bankAccountType = "1";
            full.bankAccountNo = "1234567";
            full.bankAccountKana = "ﾔﾏﾀﾞ ｲﾁﾛｳ";
            assertTrue(full.hasBankAccount());

            var missing = new Payable();
            missing.bankCode = "0001";
            missing.branchCode = "001";
            assertFalse(missing.hasBankAccount());
        }
    }

    /*================================================================
     * DatabaseIntegrationTests (仕訳・債務)
     *==============================================================*/

    private static List<Database> databases() {
        return List.of(TestDb.production(), TestDb.database());
    }

    @Test
    void 転記済み仕訳の借方合計と貸方合計が一致する() {
        for (var db : databases()) {
            var row = db.queryFirst("""
                    SELECT SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE 0 END) AS Dr,
                           SUM(CASE WHEN l.DrCr = N'C' THEN l.Amount ELSE 0 END) AS Cr
                    FROM dbo.t_journal_line l
                    INNER JOIN dbo.t_journal j ON j.JournalId = l.JournalId
                    WHERE j.Status = N'POSTED';""",
                    r -> new BigDecimal[] {r.isDBNull(0) ? BigDecimal.ZERO : r.getDecimal(0), r.isDBNull(1) ? BigDecimal.ZERO : r.getDecimal(1)});
            assertNotNull(row);
            assertEquals(0, row[0].compareTo(row[1]));
        }
    }

    @Test
    void 個々の仕訳がすべて貸借一致している() {
        for (var db : databases()) {
            var unbalanced = db.query("""
                    SELECT j.JournalNo,
                           SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE 0 END) AS Dr,
                           SUM(CASE WHEN l.DrCr = N'C' THEN l.Amount ELSE 0 END) AS Cr
                    FROM dbo.t_journal j
                    INNER JOIN dbo.t_journal_line l ON l.JournalId = j.JournalId
                    GROUP BY j.JournalNo
                    HAVING SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE 0 END)
                         <> SUM(CASE WHEN l.DrCr = N'C' THEN l.Amount ELSE 0 END);""",
                    r -> r.getString(0));
            assertEquals(List.of(), unbalanced);
        }
    }

    @Test
    void 起票済みの経費申請には仕訳が紐づいている() {
        for (var db : databases()) {
            var broken = db.query("""
                    SELECT RequestNo FROM dbo.t_expense_request
                    WHERE Status IN (N'JOURNALIZED', N'PAID') AND JournalId IS NULL;""", r -> r.getString(0));
            assertEquals(List.of(), broken);
        }
    }

    @Test
    void 債務の支払済額が債務額を超えない() {
        for (var db : databases()) {
            var broken = db.query(
                    "SELECT PayableNo FROM dbo.t_payable WHERE PaidAmount > Amount OR PaidAmount < 0;",
                    r -> r.getString(0));
            assertEquals(List.of(), broken);
        }
    }
}
