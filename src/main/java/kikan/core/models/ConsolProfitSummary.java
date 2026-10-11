package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;

/** 連結損益計算書の要約。 */
public final class ConsolProfitSummary {
    public BigDecimal sales = BigDecimal.ZERO;
    public BigDecimal costOfSales = BigDecimal.ZERO;
    public BigDecimal sga = BigDecimal.ZERO;
    public BigDecimal nonOperatingIncome = BigDecimal.ZERO;
    public BigDecimal nonOperatingExpense = BigDecimal.ZERO;
    public BigDecimal extraordinaryIncome = BigDecimal.ZERO;
    public BigDecimal extraordinaryExpense = BigDecimal.ZERO;
    public BigDecimal incomeTax = BigDecimal.ZERO;
    public BigDecimal minorityProfit = BigDecimal.ZERO;

    public BigDecimal grossProfit() { return sales.subtract(costOfSales); }
    public BigDecimal operatingProfit() { return grossProfit().subtract(sga); }
    public BigDecimal ordinaryProfit() { return operatingProfit().add(nonOperatingIncome).subtract(nonOperatingExpense); }
    public BigDecimal pretaxProfit() { return ordinaryProfit().add(extraordinaryIncome).subtract(extraordinaryExpense); }
    public BigDecimal netProfit() { return pretaxProfit().subtract(incomeTax); }

    /** 親会社株主に帰属する当期純利益。 */
    public BigDecimal parentNetProfit() { return netProfit().subtract(minorityProfit); }

    public BigDecimal grossMarginRate() {
        return sales.signum() == 0 ? BigDecimal.ZERO : Dec.round(Dec.div(grossProfit().multiply(Dec.HUNDRED), sales), 1);
    }
    public BigDecimal operatingMarginRate() {
        return sales.signum() == 0 ? BigDecimal.ZERO : Dec.round(Dec.div(operatingProfit().multiply(Dec.HUNDRED), sales), 1);
    }
}
