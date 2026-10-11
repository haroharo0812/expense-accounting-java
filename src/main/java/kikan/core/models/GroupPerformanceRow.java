package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;

/** 統合 BI の 1 行 (会社ごとの実績)。 */
public final class GroupPerformanceRow {
    public String companyCode = "";
    public String companyName = "";
    public BigDecimal sales = BigDecimal.ZERO;
    public BigDecimal costOfSales = BigDecimal.ZERO;
    public BigDecimal sga = BigDecimal.ZERO;
    public BigDecimal budgetSales = BigDecimal.ZERO;
    public String error;

    public BigDecimal grossProfit() { return sales.subtract(costOfSales); }
    public BigDecimal operatingProfit() { return grossProfit().subtract(sga); }
    public BigDecimal grossMarginRate() {
        return sales.signum() == 0 ? BigDecimal.ZERO : Dec.round(Dec.div(grossProfit().multiply(Dec.HUNDRED), sales), 1);
    }
    public BigDecimal operatingMarginRate() {
        return sales.signum() == 0 ? BigDecimal.ZERO : Dec.round(Dec.div(operatingProfit().multiply(Dec.HUNDRED), sales), 1);
    }

    public BigDecimal salesAchievementRate() {
        return budgetSales.signum() == 0 ? BigDecimal.ZERO : Dec.round(Dec.div(sales.multiply(Dec.HUNDRED), budgetSales), 1);
    }

    public BigDecimal salesVariance() { return sales.subtract(budgetSales); }
}
