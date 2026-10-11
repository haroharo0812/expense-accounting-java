package kikan.core.services;

import kikan.core.Dec;
import kikan.core.data.Conv;
import kikan.core.models.Codes;
import kikan.core.models.Company;
import kikan.core.models.GroupMonthlyRow;
import kikan.core.models.GroupPerformanceRow;
import kikan.core.models.GroupTaxResult;
import kikan.core.models.GroupTaxRow;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;

/**
 * 統合 BI と連結税務。
 *
 * 会社ごとに接続を開き直して読み、アプリケーション側で合算する。
 * 連結パッケージ (消去仕訳まで入れたもの) とは別に、
 * 「グループ全体の商売がどうなっているか」を素早く見るための道具。
 */
public final class GroupBiService {
    private final CompanyService companies;

    public GroupBiService(CompanyService companies) {
        this.companies = companies;
    }

    /*================================================================
     * 統合 BI
     *==============================================================*/

    private record Pl(BigDecimal sales, BigDecimal cogs, BigDecimal sga) { }

    private record MonthRow(int month, BigDecimal sales, BigDecimal profit) { }

    public List<GroupPerformanceRow> getPerformance(int fiscalYear) {
        return getPerformance(fiscalYear, null);
    }

    /**
     * 会社ごとの売上・原価・販管費と、予算に対する達成率。
     * 1 社でも読めない会社があれば、その行の Error に理由を入れて他は続ける。
     */
    public List<GroupPerformanceRow> getPerformance(int fiscalYear, Integer periodNo) {
        var rows = new ArrayList<GroupPerformanceRow>();

        for (var c : companies.listCompanies().stream().filter(Company::isConsolidated).toList()) {
            var row = new GroupPerformanceRow();
            row.companyCode = c.companyCode;
            row.companyName = c.companyName;

            try {
                var db = companies.databaseFor(c);

                var pl = db.queryFirst("""

                        SELECT
                            SUM(CASE WHEN PlCategory = N'SALES' THEN CreditAmount - DebitAmount ELSE 0 END) AS Sales,
                            SUM(CASE WHEN PlCategory = N'COGS'  THEN DebitAmount - CreditAmount ELSE 0 END) AS Cogs,
                            SUM(CASE WHEN PlCategory = N'SGA'   THEN DebitAmount - CreditAmount ELSE 0 END) AS Sga
                        FROM dbo.v_journal_line_ext
                        WHERE FiscalYear = @Year
                          AND Status = @Posted
                          AND JournalType NOT IN (@Carry, @Transfer)
                          AND (@Period IS NULL OR PeriodNo <= @Period);""",
                        r -> new Pl(
                                r.isDBNull(0) ? BigDecimal.ZERO : r.getDecimal(0),
                                r.isDBNull(1) ? BigDecimal.ZERO : r.getDecimal(1),
                                r.isDBNull(2) ? BigDecimal.ZERO : r.getDecimal(2)),
                        p("@Year", fiscalYear), p("@Posted", Codes.JnlPosted),
                        p("@Carry", Codes.JnlCarry), p("@Transfer", Codes.JnlTransfer),
                        p("@Period", periodNo));

                row.sales = pl.sales();
                row.costOfSales = pl.cogs();
                row.sga = pl.sga();

                // 予算 (確定しているものだけ)
                var budget = db.scalar("""

                        SELECT SUM(l.TotalAmount)
                        FROM dbo.t_budget_line l
                        INNER JOIN dbo.t_budget b ON b.BudgetId = l.BudgetId
                        INNER JOIN dbo.m_account a ON a.AccountCode = l.AccountCode
                        WHERE b.FiscalYear = @Year AND b.Status = @Fixed AND a.PlCategory = N'SALES';""",
                        p("@Year", fiscalYear), p("@Fixed", Codes.BudgetFixed));

                row.budgetSales = budget == null ? BigDecimal.ZERO : Conv.toDecimal(budget);
            } catch (Exception ex) {
                row.error = ex.getMessage();
            }

            rows.add(row);
        }

        return rows;
    }

    /** 会社ごと・月ごとの売上の推移。 */
    public List<GroupMonthlyRow> getMonthlyTrend(int fiscalYear) {
        var byMonth = new LinkedHashMap<Integer, GroupMonthlyRow>();

        for (var c : companies.listCompanies().stream().filter(Company::isConsolidated).toList()) {
            try {
                var db = companies.databaseFor(c);

                var rows = db.query("""

                        SELECT MONTH(JournalDate) AS M,
                               SUM(CASE WHEN PlCategory = N'SALES' THEN CreditAmount - DebitAmount ELSE 0 END) AS Sales,
                               SUM(CASE WHEN PlCategory = N'SALES' THEN CreditAmount - DebitAmount
                                        WHEN PlCategory IN (N'COGS', N'SGA') THEN -(DebitAmount - CreditAmount)
                                        ELSE 0 END) AS Profit
                        FROM dbo.v_journal_line_ext
                        WHERE FiscalYear = @Year AND Status = @Posted AND JournalType NOT IN (@Carry, @Transfer)
                        GROUP BY MONTH(JournalDate);""",
                        r -> new MonthRow(
                                r.getInt(0),
                                r.isDBNull(1) ? BigDecimal.ZERO : r.getDecimal(1),
                                r.isDBNull(2) ? BigDecimal.ZERO : r.getDecimal(2)),
                        p("@Year", fiscalYear), p("@Posted", Codes.JnlPosted),
                        p("@Carry", Codes.JnlCarry), p("@Transfer", Codes.JnlTransfer));

                for (var r : rows) {
                    var row = byMonth.get(r.month());
                    if (row == null) {
                        row = new GroupMonthlyRow();
                        row.fiscalYear = fiscalYear;
                        row.month = r.month();
                        byMonth.put(r.month(), row);
                    }
                    row.salesByCompany.put(c.companyCode, r.sales());
                    row.totalSales = row.totalSales.add(r.sales());
                    row.totalProfit = row.totalProfit.add(r.profit());
                }
            } catch (Exception ex) {
                // 読めない会社は飛ばす。GetPerformance 側で理由が分かる
            }
        }

        // 会計年度は 4 月始まりを想定して並べ替える
        return byMonth.values().stream()
                .sorted(Comparator.comparingInt(r -> r.month >= 4 ? r.month - 4 : r.month + 8))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    /*================================================================
     * 連結税務 (グループ通算の試算)
     *==============================================================*/

    public GroupTaxResult calculateGroupTax(int fiscalYear) {
        return calculateGroupTax(fiscalYear, new BigDecimal("23.2"));
    }

    /**
     * グループ通算を前提にした所得と税額の試算。
     *
     * 黒字会社の所得と赤字会社の欠損を通算し、グループ全体での
     * 課税所得を求める。欠損は黒字会社へ所得の比で配分する。
     *
     * ※ 実際のグループ通算には、通算前の欠損金の切捨てや、
     *   投資簿価修正など多くの決まりがある。ここで出すのは
     *   「通算するとどれだけ変わるか」を掴むための試算である。
     */
    public GroupTaxResult calculateGroupTax(int fiscalYear, BigDecimal taxRate) {
        var result = new GroupTaxResult();
        result.fiscalYear = fiscalYear;
        result.taxRate = taxRate;

        for (var c : companies.listCompanies().stream().filter(Company::isConsolidated).toList()) {
            var row = new GroupTaxRow();
            row.companyCode = c.companyCode;
            row.companyName = c.companyName;

            try {
                var db = companies.databaseFor(c);

                // 税引前当期純利益 = 収益 - 費用 (法人税等を除く)
                var profit = db.queryFirst("""

                        SELECT
                            SUM(CASE WHEN AccountType = 4 THEN CreditAmount - DebitAmount ELSE 0 END)
                          - SUM(CASE WHEN AccountType = 5 AND ISNULL(PlCategory, N'') <> N'TAX'
                                     THEN DebitAmount - CreditAmount ELSE 0 END) AS Pretax
                        FROM dbo.v_journal_line_ext
                        WHERE FiscalYear = @Year AND Status = @Posted AND JournalType NOT IN (@Carry, @Transfer);""",
                        r -> r.isDBNull(0) ? BigDecimal.ZERO : r.getDecimal(0),
                        p("@Year", fiscalYear), p("@Posted", Codes.JnlPosted),
                        p("@Carry", Codes.JnlCarry), p("@Transfer", Codes.JnlTransfer));

                row.pretaxProfit = profit;

                // 税務調整 (交際費の損金不算入など) は税務申告の機能から引く
                var adjust = db.scalar("""

                        SELECT SUM(CASE WHEN i.AdjustType = N'ADD' THEN a.Amount ELSE -a.Amount END)
                        FROM dbo.t_tax_adjustment a
                        INNER JOIN dbo.m_tax_adjust_item i ON i.AdjustItemCode = a.AdjustItemCode
                        WHERE a.FiscalYear = @Year;""", p("@Year", fiscalYear));

                var adjustAmount = adjust == null ? BigDecimal.ZERO : Conv.toDecimal(adjust);
                row.taxableIncome = profit.add(adjustAmount);
            } catch (Exception ex) {
                row.error = ex.getMessage();
            }

            result.rows.add(row);
        }

        /*--- 欠損を黒字会社へ配分する --------------------------------
           黒字会社の所得の比で、赤字会社の欠損を割り振る。
           欠損の合計が黒字の合計を超える場合は、黒字をすべて消す。 */
        var profitRows = result.rows.stream().filter(r -> r.taxableIncome.signum() > 0).toList();
        var lossTotal = Dec.sum(result.rows.stream().filter(r -> r.taxableIncome.signum() < 0).toList(), r -> r.taxableIncome.negate());
        var profitTotal = Dec.sum(profitRows, r -> r.taxableIncome);

        var usableLoss = Dec.min(lossTotal, profitTotal);

        for (var r : result.rows) {
            if (r.taxableIncome.signum() > 0 && profitTotal.signum() > 0) {
                r.allocatedLoss = Dec.roundHalfUp(usableLoss.multiply(Dec.div(r.taxableIncome, profitTotal)), 0);
                r.adjustedIncome = Dec.max(BigDecimal.ZERO, r.taxableIncome.subtract(r.allocatedLoss));
            } else if (r.taxableIncome.signum() < 0) {
                // 赤字会社は、使われた分だけ欠損が減る (残りは繰り越す)
                r.allocatedLoss = lossTotal.signum() == 0 ? BigDecimal.ZERO
                        : Dec.roundHalfUp(usableLoss.multiply(Dec.div(r.taxableIncome.negate(), lossTotal)), 0).negate();
                r.adjustedIncome = BigDecimal.ZERO;
                r.carriedLoss = r.taxableIncome.negate().add(r.allocatedLoss);
            } else {
                r.adjustedIncome = BigDecimal.ZERO;
            }

            r.corporateTax = Dec.roundHalfUp(Dec.div(r.adjustedIncome.multiply(taxRate), 100), 0);
        }

        return result;
    }
}
