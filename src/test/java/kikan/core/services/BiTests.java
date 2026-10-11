package kikan.core.services;

import kikan.core.models.BiSnapshot;
import kikan.core.models.BiSnapshotTable;
import kikan.core.models.BiTarget;
import kikan.core.models.Budget;
import kikan.core.models.BudgetLine;
import kikan.core.models.Codes;
import kikan.core.models.ManagementProfit;
import kikan.core.models.MonthlyTrend;
import kikan.core.models.VarianceRow;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/** C# の BiTests.cs (予算・予実・管理会計・分析用コピーのモデル)。 */
class BiTests {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static BigDecimal d(long v) {
        return BigDecimal.valueOf(v);
    }

    private static void assertDec(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    @Nested
    class BudgetModelTests {
        private BudgetLine line(int accountType, long... months) {
            var line = new BudgetLine();
            line.accountCode = "6250";
            line.accountType = accountType;
            for (int i = 0; i < months.length && i < 12; i++) line.months[i] = d(months[i]);
            line.recalculate();
            return line;
        }

        @Test
        void 年間合計は12か月の合計になる() {
            var l = line(Codes.TypeExpense, 100, 200, 300);

            assertDec("600", l.totalAmount);
            assertDec("600", l.recalculate());
        }

        @Test
        void 年額を12か月へ均等に割り振る() {
            var l = new BudgetLine();
            l.spreadEvenly(d(1_000_000));

            // 1,000,000 ÷ 12 = 83,333.33… → 各月 83,333、端数は最後の月へ
            assertDec("83333", l.months[0]);
            assertDec("83337", l.months[11]);
            assertDec("1000000", l.totalAmount);
        }

        @Test
        void 割り切れる年額は全ての月が同じ額になる() {
            var l = new BudgetLine();
            l.spreadEvenly(d(1_200_000));

            for (var m : l.months) assertDec("100000", m);
            assertDec("1200000", l.totalAmount);
        }

        @Test
        void 収益と費用を分けて予算利益を出す() {
            var b = new Budget();
            b.lines.add(line(Codes.TypeRevenue, 1_000_000));
            b.lines.add(line(Codes.TypeExpense, 600_000));
            b.lines.add(line(Codes.TypeExpense, 100_000));

            assertDec("1000000", b.revenueTotal());
            assertDec("700000", b.expenseTotal());
            assertDec("300000", b.profitTotal());
        }

        @Test
        void 確定した予算は編集できない() {
            var draft = new Budget();
            draft.status = Codes.BudgetDraft;
            var fixedBudget = new Budget();
            fixedBudget.status = Codes.BudgetFixed;

            assertTrue(draft.isEditable());
            assertFalse(fixedBudget.isEditable());
            assertEquals("確定", Codes.budgetStatusName(Codes.BudgetFixed));
            assertEquals("編集中", Codes.budgetStatusName(Codes.BudgetDraft));
        }

        @Test
        void 費用の性質の表示名を返す() {
            assertEquals("変動費", Codes.costBehaviorName(Codes.CostVariable));
            assertEquals("固定費", Codes.costBehaviorName(Codes.CostFixed));
            assertEquals("", Codes.costBehaviorName(Codes.CostNone));
            assertEquals("", Codes.costBehaviorName(null));
        }
    }

    @Nested
    class VarianceRowTests {
        private VarianceRow row(int type, String budget, String actual) {
            var r = new VarianceRow();
            r.accountType = type;
            r.budgetAmount = d(budget);
            r.actualAmount = d(actual);
            return r;
        }

        @Test
        void 差異は実績から予算を引いた額になる() {
            assertDec("200", row(Codes.TypeRevenue, "1000", "1200").difference());
            assertDec("-300", row(Codes.TypeExpense, "1000", "700").difference());
        }

        @Test
        void 達成率は予算に対する実績の割合になる() {
            assertDec("120", row(Codes.TypeRevenue, "1000", "1200").achievementRate());
            assertDec("83.3", row(Codes.TypeExpense, "1200", "1000").achievementRate());
        }

        @Test
        void 予算が0なら達成率は0にする() {
            assertDec("0", row(Codes.TypeRevenue, "0", "500").achievementRate());
        }

        @Test
        void 収益は超過が良く費用は未消化が良い() {
            assertTrue(row(Codes.TypeRevenue, "1000", "1200").isFavorable());    // 売上が予算を超えた
            assertFalse(row(Codes.TypeRevenue, "1000", "800").isFavorable());    // 売上が届かなかった
            assertTrue(row(Codes.TypeExpense, "1000", "800").isFavorable());     // 費用が予算内に収まった
            assertFalse(row(Codes.TypeExpense, "1000", "1200").isFavorable());   // 費用が予算を超えた
        }

        @Test
        void 予算どおりも良い方向として扱う() {
            assertTrue(row(Codes.TypeRevenue, "1000", "1000").isFavorable());
            assertTrue(row(Codes.TypeExpense, "1000", "1000").isFavorable());
        }

        @Test
        void 望ましくない方向に1割以上ずれたら要注意にする() {
            assertFalse(row(Codes.TypeExpense, "1000", "1100").needsAttention());   // ちょうど 10% は含めない
            assertTrue(row(Codes.TypeExpense, "1000", "1101").needsAttention());
            assertTrue(row(Codes.TypeRevenue, "1000", "899").needsAttention());
            assertFalse(row(Codes.TypeRevenue, "1000", "2000").needsAttention());   // 良い方向のずれは要注意にしない
        }

        @Test
        void 予算のない実績は要注意にしない() {
            // 予算に無い科目で実績が出ることはある。差異としては見せるが、警告の対象にはしない
            assertFalse(row(Codes.TypeExpense, "0", "500000").needsAttention());
        }
    }

    @Nested
    class ManagementProfitTests {
        private ManagementProfit profit(long revenue, long variable, long fixedCost) {
            return profit(revenue, variable, fixedCost, 0);
        }

        private ManagementProfit profit(long revenue, long variable, long fixedCost, long unclassified) {
            var p = new ManagementProfit();
            p.deptName = "営業部";
            p.revenue = d(revenue);
            p.variableCost = d(variable);
            p.fixedCost = d(fixedCost);
            p.unclassifiedCost = d(unclassified);
            return p;
        }

        @Test
        void 限界利益は売上から変動費を引いた額になる() {
            var p = profit(10_000_000, 6_000_000, 3_000_000);

            assertDec("4000000", p.marginalProfit());
            assertDec("40", p.marginalRate());
        }

        @Test
        void 営業利益は限界利益から固定費を引いた額になる() {
            var p = profit(10_000_000, 6_000_000, 3_000_000);

            assertDec("1000000", p.operatingProfit());
            assertDec("10", p.operatingRate());
            assertTrue(p.isProfitable());
        }

        @Test
        void 未分類の費用も営業利益から引く() {
            var p = profit(10_000_000, 6_000_000, 3_000_000, 500_000);

            assertDec("4000000", p.marginalProfit());   // 限界利益は変わらない
            assertDec("500000", p.operatingProfit());
        }

        @Test
        void 損益分岐点売上高は固定費を限界利益率で割った額になる() {
            var p = profit(10_000_000, 6_000_000, 3_000_000);

            // 固定費 3,000,000 ÷ 限界利益率 0.4 = 7,500,000
            assertDec("7500000", p.breakEvenSales());
        }

        @Test
        void 安全余裕率は損益分岐点をどれだけ上回っているかになる() {
            var p = profit(10_000_000, 6_000_000, 3_000_000);

            // (10,000,000 − 7,500,000) ÷ 10,000,000 = 25%
            assertDec("25", p.safetyMarginRate());
        }

        @Test
        void 変動費が売上を超えたら損益分岐点は求めない() {
            var p = profit(10_000_000, 12_000_000, 1_000_000);

            assertTrue(p.marginalProfit().signum() < 0);
            assertNull(p.breakEvenSales());
            assertNull(p.safetyMarginRate());
            assertFalse(p.isProfitable());
        }

        @Test
        void 売上が0なら率は0にして損益分岐点も求めない() {
            var p = profit(0, 0, 1_000_000);

            assertDec("0", p.marginalRate());
            assertDec("0", p.operatingRate());
            assertNull(p.breakEvenSales());
            assertDec("-1000000", p.operatingProfit());
        }

        @Test
        void 損益分岐点ちょうどなら営業利益は0になる() {
            // 売上 7,500,000 / 変動費率 60% / 固定費 3,000,000
            var p = profit(7_500_000, 4_500_000, 3_000_000);

            assertDec("0", p.operatingProfit());
            assertDec("7500000", p.breakEvenSales());
            assertDec("0", p.safetyMarginRate());
        }
    }

    @Nested
    class MonthlyTrendTests {
        @Test
        void 利益は収益から費用を引いた額になる() {
            var t = new MonthlyTrend();
            t.revenue = d(1_000_000);
            t.expense = d(700_000);
            assertDec("300000", t.profit());
        }

        @Test
        void 売上の予算達成率を求める() {
            var t = new MonthlyTrend();
            t.revenue = d(900_000);
            t.budgetRevenue = d(1_000_000);

            assertDec("90", t.revenueRate());

            var noBudget = new MonthlyTrend();
            noBudget.revenue = d(900_000);
            assertDec("0", noBudget.revenueRate());
        }
    }

    @Nested
    class BiTargetTests {
        private BiTarget target() {
            var t = new BiTarget();
            t.server = "SRV01\\SQLEXPRESS";
            t.database = "AnalyticsDb";
            t.auth = "INTEGRATED";
            return t;
        }

        @Test
        void Windows認証の接続文字列を組み立てる() {
            var cs = target().connectionString();

            assertTrue(cs.contains("Server=SRV01\\SQLEXPRESS;"));
            assertTrue(cs.contains("Database=AnalyticsDb;"));
            assertTrue(cs.contains("Integrated Security=True;"));
            assertFalse(cs.contains("Password="));
        }

        @Test
        void SQLServer認証ではログイン名とパスワードを入れる() {
            var t = target();
            t.auth = "SQL";
            t.userId = "bi_reader";
            t.password = "secret";

            var cs = t.connectionString();

            assertTrue(cs.contains("User ID=bi_reader;"));
            assertTrue(cs.contains("Password=secret;"));
            assertFalse(cs.contains("Integrated Security"));
            assertFalse(t.isIntegrated());
        }

        @Test
        void データベース名を差し替えられる() {
            // コピー先がまだ無いときは master へつなぐため
            assertTrue(target().connectionString("master").contains("Database=master;"));
        }
    }

    @Nested
    class BiSnapshotTests {
        @Test
        void 実行中は所要時間を出さない() {
            var s = new BiSnapshot();
            s.startedAt = LocalDateTime.now();

            assertNull(s.elapsed());
            assertEquals("実行中", s.elapsedText());
        }

        @Test
        void 終わったら所要時間を秒で出す() {
            var start = LocalDateTime.of(2026, 9, 8, 10, 0, 0);
            var s = new BiSnapshot();
            s.startedAt = start;
            s.finishedAt = start.plusNanos(12_500_000_000L);

            assertEquals(12.5, s.elapsed().toMillis() / 1000.0, 0.1);
            assertEquals("12.5 秒", s.elapsedText());
        }

        @Test
        void 状態の表示名を返す() {
            assertEquals("成功", Codes.snapshotStatusName(Codes.SnapSuccess));
            assertEquals("失敗", Codes.snapshotStatusName(Codes.SnapFailed));
            assertEquals("実行中", Codes.snapshotStatusName(Codes.SnapRunning));

            var ok = new BiSnapshot();
            ok.status = Codes.SnapSuccess;
            var ng = new BiSnapshot();
            ng.status = Codes.SnapFailed;
            assertTrue(ok.isSuccess());
            assertFalse(ng.isSuccess());
        }

        @Test
        void 対象ごとの結果はエラーの有無で決まる() {
            var ok = new BiSnapshotTable();
            ok.tableName = "t_budget";
            ok.rowCountCopied = 5;
            var ng = new BiSnapshotTable();
            ng.tableName = "t_budget";
            ng.errorMessage = "権限がありません";

            assertTrue(ok.isSuccess());
            assertEquals("5 行", ok.resultText());
            assertFalse(ng.isSuccess());
            assertEquals("失敗", ng.resultText());
        }
    }
}
