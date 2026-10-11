package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;

/** 月ごとの推移 (グラフの元データ)。 */
public class MonthlyTrend {
    public int periodNo;
    public String periodName = "";
    public BigDecimal revenue = BigDecimal.ZERO;
    public BigDecimal expense = BigDecimal.ZERO;
    public BigDecimal budgetRevenue = BigDecimal.ZERO;
    public BigDecimal budgetExpense = BigDecimal.ZERO;

    public BigDecimal profit() {
        return revenue.subtract(expense);
    }
    public BigDecimal budgetProfit() {
        return budgetRevenue.subtract(budgetExpense);
    }

    /** 売上の予算達成率 (%)。 */
    public BigDecimal revenueRate() {
        return budgetRevenue.signum() == 0 ? BigDecimal.ZERO : Dec.round(Dec.div(revenue, budgetRevenue).multiply(Dec.HUNDRED), 1);
    }
}
