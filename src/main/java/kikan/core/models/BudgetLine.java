package kikan.core.models;

import java.math.BigDecimal;
import java.util.Arrays;
import kikan.core.Dec;

/** 予算明細。勘定科目 1 つにつき 1 行で、12 か月分の金額を持つ。 */
public class BudgetLine {
    public int budgetLineId;
    public int budgetId;
    public String accountCode = "";
    public String accountName;

    /** 勘定科目の区分 (1=資産 … 5=費用)。収益か費用かの判定に使う。 */
    public int accountType;

    public String costBehavior;

    /** 会計期間 1〜12 か月分の金額。添字 0 が第 1 期間 (期首の月)。 */
    public BigDecimal[] months = zeros(12);

    private static BigDecimal[] zeros(int n) {
        var a = new BigDecimal[n];
        Arrays.fill(a, BigDecimal.ZERO);
        return a;
    }

    public BigDecimal totalAmount = BigDecimal.ZERO;
    public String remarks;

    public boolean isRevenue() {
        return accountType == Codes.TypeRevenue;
    }
    public boolean isExpense() {
        return accountType == Codes.TypeExpense;
    }
    public boolean isVariable() {
        return Codes.CostVariable.equals(costBehavior);
    }
    public boolean isFixedCost() {
        return Codes.CostFixed.equals(costBehavior);
    }

    public String costBehaviorName() {
        return Codes.costBehaviorName(costBehavior);
    }

    /** 12 か月の合計を計算し直す。 */
    public BigDecimal recalculate() {
        totalAmount = Dec.sum(Arrays.asList(months));
        return totalAmount;
    }

    /** 月額を 12 か月へ均等に割り振る。端数は最後の月で調整する。 */
    public void spreadEvenly(BigDecimal annualAmount) {
        var monthly = Dec.floor(Dec.div(annualAmount, 12));
        for (int i = 0; i < 12; i++) months[i] = monthly;
        months[11] = annualAmount.subtract(monthly.multiply(BigDecimal.valueOf(11)));
        recalculate();
    }
}
