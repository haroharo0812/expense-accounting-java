package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Database;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.ManagementProfit;
import kikan.core.models.MonthlyTrend;
import kikan.core.models.VarianceFilter;
import kikan.core.models.VarianceRow;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static kikan.core.data.Database.p;

/**
 * 管理会計。
 *
 * 財務会計 (試算表・財務諸表) が「制度に沿って外へ出す数字」なのに対し、
 * こちらは「社内で判断するための数字」を出す。
 *
 *   ・予実対比      : 予算と実績を並べ、差異と達成率を見る
 *   ・限界利益      : 費用を変動費と固定費に分け、売上に対する伸びしろを見る
 *   ・損益分岐点    : 固定費を賄うのに必要な売上高を求める
 *   ・月次の推移    : グラフに載せる 12 か月分の数字
 *
 * 実績は転記済みの仕訳だけを集計する。
 * 決算振替 (TRANSFER) と繰越 (CARRY) は、期中の損益を二重に数えないため除く。
 */
public final class ManagementAccountingService {
    private final Database db;
    private final MasterService master;

    /** 費用の内訳の 1 行 (C# のタプル (string Name, decimal Amount))。 */
    public record NameAmount(String name, BigDecimal amount) { }

    public ManagementAccountingService(Database db, MasterService master) {
        this.db = db;
        this.master = master;
    }

    /** 勘定科目区分から見た表示上の符号 (収益は貸方プラス、費用は借方プラス)。 */
    private static BigDecimal signed(int accountType, BigDecimal debitMinusCredit) {
        return accountType == Codes.TypeAsset || accountType == Codes.TypeExpense ? debitMinusCredit : debitMinusCredit.negate();
    }

    /** 期中の損益を集める共通の条件。 */
    private static final String ActualWhere = """

            WHERE v.Status = @Posted
              AND v.FiscalYear = @Year
              AND v.JournalType NOT IN (@Transfer, @Carry)
              AND v.StatementType = N'PL'
              AND (v.PlCategory IS NULL OR v.PlCategory <> N'SUMM')
              AND (@FromP IS NULL OR v.PeriodNo >= @FromP)
              AND (@ToP IS NULL OR v.PeriodNo <= @ToP)
              AND (@Dept IS NULL OR v.DeptCode = @Dept)""";

    private Database.Param[] actualParams(VarianceFilter f) {
        return new Database.Param[] {
            p("@Posted", Codes.JnlPosted), p("@Year", f.fiscalYear),
            p("@Transfer", Codes.JnlTransfer), p("@Carry", Codes.JnlCarry),
            p("@FromP", f.fromPeriod), p("@ToP", f.toPeriod), p("@Dept", f.deptCode),
        };
    }

    /*================================================================
     * 予実対比
     *==============================================================*/

    /**
     * 予算と実績を突き合わせる。
     *
     * 予算は月ごとの列を持つので、指定された期間の列だけを足す。
     * 予算にしかない科目・実績にしかない科目のどちらも落とさないよう、
     * 科目コードで突き合わせてから片側が無い分を 0 として扱う。
     */
    public List<VarianceRow> getVariance(VarianceFilter f) {
        var months = monthColumns(f.fromPeriod, f.toPeriod);

        var budget = db.query("""

                SELECT b.DeptCode, d.DeptName, l.AccountCode, a.AccountName, a.AccountType, a.CostBehavior,
                       %s AS Amount
                FROM dbo.t_budget_line l
                INNER JOIN dbo.t_budget b ON b.BudgetId = l.BudgetId
                INNER JOIN dbo.m_department d ON d.DeptCode = b.DeptCode
                INNER JOIN dbo.m_account a ON a.AccountCode = l.AccountCode
                WHERE b.FiscalYear = @Year
                  AND (@Dept IS NULL OR b.DeptCode = @Dept);""".formatted(months),
                r -> {
                    var v = new VarianceRow();
                    v.deptCode = r.getString("DeptCode");
                    v.deptName = r.getString("DeptName");
                    v.accountCode = r.getString("AccountCode");
                    v.accountName = r.getString("AccountName");
                    v.accountType = r.getByte("AccountType");
                    v.costBehavior = r.getStringOrNull("CostBehavior");
                    v.budgetAmount = r.getDecimal("Amount");
                    return v;
                }, p("@Year", f.fiscalYear), p("@Dept", f.deptCode));

        var actual = db.query("""

                SELECT v.DeptCode, d.DeptName, v.AccountCode, v.AccountName, v.AccountType, v.CostBehavior,
                       SUM(v.DebitAmount) - SUM(v.CreditAmount) AS Raw
                FROM dbo.v_journal_line_ext v
                INNER JOIN dbo.m_department d ON d.DeptCode = v.DeptCode
                """ + ActualWhere + """

                GROUP BY v.DeptCode, d.DeptName, v.AccountCode, v.AccountName, v.AccountType, v.CostBehavior;""",
                r -> {
                    var v = new VarianceRow();
                    v.deptCode = r.getString("DeptCode");
                    v.deptName = r.getString("DeptName");
                    v.accountCode = r.getString("AccountCode");
                    v.accountName = r.getString("AccountName");
                    v.accountType = r.getByte("AccountType");
                    v.costBehavior = r.getStringOrNull("CostBehavior");
                    v.actualAmount = signed(r.getByte("AccountType"), r.getDecimal("Raw"));
                    return v;
                }, actualParams(f));

        return f.groupByDept ? mergeByDept(budget, actual) : mergeByAccount(budget, actual);
    }

    /** 部門 × 科目で突き合わせる。 */
    private static List<VarianceRow> mergeByAccount(List<VarianceRow> budget, List<VarianceRow> actual) {
        var map = new LinkedHashMap<List<String>, VarianceRow>();

        for (var b : budget) {
            map.put(List.of(b.deptCode, b.accountCode), b);
        }

        for (var a : actual) {
            var key = List.of(a.deptCode, a.accountCode);
            var row = map.get(key);
            if (row != null) row.actualAmount = a.actualAmount;
            else map.put(key, a);
        }

        return map.values().stream()
                .filter(r -> r.budgetAmount.signum() != 0 || r.actualAmount.signum() != 0)
                .sorted(Comparator.comparing((VarianceRow r) -> r.deptCode).thenComparing(r -> r.accountCode))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    /** 部門ごとにまとめる (科目は「収益」「費用」の 2 行に集約する)。 */
    private static List<VarianceRow> mergeByDept(List<VarianceRow> budget, List<VarianceRow> actual) {
        var map = new LinkedHashMap<List<Object>, VarianceRow>();

        java.util.function.BiFunction<VarianceRow, Integer, VarianceRow> rowOf = (src, type) -> {
            var key = List.<Object>of(src.deptCode, type);
            var existing = map.get(key);
            if (existing != null) return existing;

            var row = new VarianceRow();
            row.deptCode = src.deptCode;
            row.deptName = src.deptName;
            row.accountCode = type == Codes.TypeRevenue ? "REVENUE" : "EXPENSE";
            row.accountName = type == Codes.TypeRevenue ? "収益" : "費用";
            row.accountType = type;
            map.put(key, row);
            return row;
        };

        for (var b : budget) {
            var row = rowOf.apply(b, b.accountType);
            row.budgetAmount = row.budgetAmount.add(b.budgetAmount);
        }
        for (var a : actual) {
            var row = rowOf.apply(a, a.accountType);
            row.actualAmount = row.actualAmount.add(a.actualAmount);
        }

        return map.values().stream()
                .filter(r -> r.budgetAmount.signum() != 0 || r.actualAmount.signum() != 0)
                .sorted(Comparator.comparing((VarianceRow r) -> r.deptCode).thenComparingInt(r -> r.accountType))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    /** 期間に当たる予算の月列を足し合わせる SQL 式を作る。 */
    private static String monthColumns(Integer fromPeriod, Integer toPeriod) {
        int from = Math.clamp(fromPeriod == null ? 1 : fromPeriod, 1, 12);
        int to = Math.clamp(toPeriod == null ? 12 : toPeriod, 1, 12);
        if (to < from) {
            int t = from;
            from = to;
            to = t;
        }

        return String.join(" + ", IntStream.rangeClosed(from, to).mapToObj(i -> String.format("l.M%02d", i)).toList());
    }

    /*================================================================
     * 限界利益・損益分岐点
     *==============================================================*/

    private record ProfitRow(String deptCode, String deptName, int type, String behavior, BigDecimal amount) { }

    /**
     * 部門ごとの採算。売上高・変動費・固定費を集計し、
     * 限界利益と損益分岐点売上高を求める。
     */
    public List<ManagementProfit> getProfitByDept(int fiscalYear, Integer fromPeriod, Integer toPeriod) {
        var f = new VarianceFilter();
        f.fiscalYear = fiscalYear;
        f.fromPeriod = fromPeriod;
        f.toPeriod = toPeriod;

        var rows = db.query("""

                SELECT v.DeptCode, d.DeptName, v.AccountType, v.CostBehavior,
                       SUM(v.DebitAmount) - SUM(v.CreditAmount) AS Raw
                FROM dbo.v_journal_line_ext v
                INNER JOIN dbo.m_department d ON d.DeptCode = v.DeptCode
                """ + ActualWhere + """

                GROUP BY v.DeptCode, d.DeptName, v.AccountType, v.CostBehavior
                ORDER BY v.DeptCode;""",
                r -> new ProfitRow(
                        r.getString("DeptCode"),
                        r.getString("DeptName"),
                        r.getByte("AccountType"),
                        r.getStringOrNull("CostBehavior"),
                        signed(r.getByte("AccountType"), r.getDecimal("Raw"))), actualParams(f));

        var map = new LinkedHashMap<String, ManagementProfit>();

        for (var r : rows) {
            var p = map.get(r.deptCode());
            if (p == null) {
                p = new ManagementProfit();
                p.deptCode = r.deptCode();
                p.deptName = r.deptName();
                map.put(r.deptCode(), p);
            }

            if (r.type() == Codes.TypeRevenue) p.revenue = p.revenue.add(r.amount());
            else if (Codes.CostVariable.equals(r.behavior())) p.variableCost = p.variableCost.add(r.amount());
            else if (Codes.CostFixed.equals(r.behavior())) p.fixedCost = p.fixedCost.add(r.amount());
            else p.unclassifiedCost = p.unclassifiedCost.add(r.amount());
        }

        return map.values().stream().sorted(Comparator.comparing(p -> p.deptCode))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    /** 全社の採算 (部門別を合算したもの)。 */
    public ManagementProfit getProfitTotal(int fiscalYear, Integer fromPeriod, Integer toPeriod) {
        var byDept = getProfitByDept(fiscalYear, fromPeriod, toPeriod);

        var t = new ManagementProfit();
        t.deptCode = Codes.DeptCommon;
        t.deptName = "全社";
        t.revenue = Dec.sum(byDept, p -> p.revenue);
        t.variableCost = Dec.sum(byDept, p -> p.variableCost);
        t.fixedCost = Dec.sum(byDept, p -> p.fixedCost);
        t.unclassifiedCost = Dec.sum(byDept, p -> p.unclassifiedCost);
        return t;
    }

    /** 変動費・固定費に区分していない費用科目 (画面で注意を出すのに使う)。 */
    public List<Account> listUnclassifiedAccounts() {
        return master.listAccounts().stream()
                .filter(a -> a.accountType == Codes.TypeExpense
                        && Codes.CostNone.equals(a.costBehavior)
                        && !"TAX".equals(a.plCategory))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    /*================================================================
     * 月次の推移 (グラフの元データ)
     *==============================================================*/

    private record TrendActual(int period, int type, BigDecimal amount) { }

    private record TrendBudget(int type, BigDecimal[] months) { }

    private record PeriodName(int no, String name) { }

    public List<MonthlyTrend> getMonthlyTrend(int fiscalYear) {
        return getMonthlyTrend(fiscalYear, null);
    }

    /** 年度 12 か月分の収益・費用と、その月の予算。 */
    public List<MonthlyTrend> getMonthlyTrend(int fiscalYear, String deptCode) {
        var actual = db.query("""

                SELECT v.PeriodNo, v.AccountType, SUM(v.DebitAmount) - SUM(v.CreditAmount) AS Raw
                FROM dbo.v_journal_line_ext v
                WHERE v.Status = @Posted
                  AND v.FiscalYear = @Year
                  AND v.JournalType NOT IN (@Transfer, @Carry)
                  AND v.StatementType = N'PL'
                  AND (v.PlCategory IS NULL OR v.PlCategory <> N'SUMM')
                  AND v.PeriodNo BETWEEN 1 AND 12
                  AND (@Dept IS NULL OR v.DeptCode = @Dept)
                GROUP BY v.PeriodNo, v.AccountType;""",
                r -> new TrendActual(
                        r.getInt("PeriodNo"),
                        r.getByte("AccountType"),
                        signed(r.getByte("AccountType"), r.getDecimal("Raw"))),
                p("@Posted", Codes.JnlPosted), p("@Year", fiscalYear),
                p("@Transfer", Codes.JnlTransfer), p("@Carry", Codes.JnlCarry), p("@Dept", deptCode));

        var budget = db.query("""

                SELECT a.AccountType,
                       SUM(l.M01) AS M01, SUM(l.M02) AS M02, SUM(l.M03) AS M03, SUM(l.M04) AS M04,
                       SUM(l.M05) AS M05, SUM(l.M06) AS M06, SUM(l.M07) AS M07, SUM(l.M08) AS M08,
                       SUM(l.M09) AS M09, SUM(l.M10) AS M10, SUM(l.M11) AS M11, SUM(l.M12) AS M12
                FROM dbo.t_budget_line l
                INNER JOIN dbo.t_budget b ON b.BudgetId = l.BudgetId
                INNER JOIN dbo.m_account a ON a.AccountCode = l.AccountCode
                WHERE b.FiscalYear = @Year AND (@Dept IS NULL OR b.DeptCode = @Dept)
                GROUP BY a.AccountType;""",
                r -> {
                    var months = new BigDecimal[12];
                    for (int i = 0; i < 12; i++) months[i] = r.getDecimal(String.format("M%02d", i + 1));
                    return new TrendBudget(r.getByte("AccountType"), months);
                }, p("@Year", fiscalYear), p("@Dept", deptCode));

        var periods = db.query("""

                SELECT PeriodNo, StartDate FROM dbo.m_fiscal_period
                WHERE FiscalYear = @Year AND PeriodNo BETWEEN 1 AND 12
                ORDER BY PeriodNo;""",
                r -> new PeriodName(
                        r.getInt("PeriodNo"),
                        // 期首が 4 月とは限らないので、期間の開始日から「n月」を作る
                        Fmt.d(r.getDate("StartDate"), "M月")), p("@Year", fiscalYear));

        var list = new ArrayList<MonthlyTrend>();

        for (int no = 1; no <= 12; no++) {
            final int n = no;
            var found = periods.stream().filter(x -> x.no() == n).findFirst().orElse(null);
            var name = found != null ? found.name() : "第" + no + "期間";

            var t = new MonthlyTrend();
            t.periodNo = no;
            t.periodName = name;
            t.revenue = Dec.sum(actual.stream().filter(a -> a.period() == n && a.type() == Codes.TypeRevenue).toList(), TrendActual::amount);
            t.expense = Dec.sum(actual.stream().filter(a -> a.period() == n && a.type() == Codes.TypeExpense).toList(), TrendActual::amount);
            t.budgetRevenue = Dec.sum(budget.stream().filter(b -> b.type() == Codes.TypeRevenue).toList(), b -> b.months()[n - 1]);
            t.budgetExpense = Dec.sum(budget.stream().filter(b -> b.type() == Codes.TypeExpense).toList(), b -> b.months()[n - 1]);
            list.add(t);
        }

        return list;
    }

    public List<NameAmount> getExpenseBreakdown(int fiscalYear, Integer fromPeriod, Integer toPeriod, String deptCode) {
        return getExpenseBreakdown(fiscalYear, fromPeriod, toPeriod, deptCode, 8);
    }

    /** 費用の内訳 (円グラフ用)。金額の大きい順に返す。 */
    public List<NameAmount> getExpenseBreakdown(int fiscalYear, Integer fromPeriod, Integer toPeriod, String deptCode, int topCount) {
        var f = new VarianceFilter();
        f.fiscalYear = fiscalYear;
        f.fromPeriod = fromPeriod;
        f.toPeriod = toPeriod;
        f.deptCode = deptCode;

        var rows = db.query("""

                SELECT v.AccountName, SUM(v.DebitAmount) - SUM(v.CreditAmount) AS Raw
                FROM dbo.v_journal_line_ext v
                """ + ActualWhere + """

                  AND v.AccountType = 5
                GROUP BY v.AccountName
                ORDER BY SUM(v.DebitAmount) - SUM(v.CreditAmount) DESC;""",
                r -> new NameAmount(r.getString("AccountName"), r.getDecimal("Raw")),
                actualParams(f));

        var positive = rows.stream().filter(x -> x.amount().signum() > 0).collect(Collectors.toCollection(ArrayList::new));
        if (positive.size() <= topCount) return positive;

        var top = new ArrayList<>(positive.subList(0, topCount));
        top.add(new NameAmount("その他", Dec.sum(positive.subList(topCount, positive.size()), NameAmount::amount)));
        return top;
    }

    /** 目標限界利益率(%)。設定から読む。 */
    public BigDecimal targetMarginRate() {
        var v = master.getConfig(Codes.CfgBiMarginRate, "35.0");
        try {
            return new BigDecimal(v.strip());
        } catch (Exception ex) {
            return new BigDecimal("35.0");
        }
    }
}
