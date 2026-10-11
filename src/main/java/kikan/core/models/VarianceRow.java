package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;

/*====================================================================
 * 予実対比
 *==================================================================*/

/**
 * 予実対比の 1 行。予算と実績を並べ、差異と達成率を出す。
 *
 * 差異の符号は科目の性質で意味が変わるため、
 * 「良い方向か」を {@code IsFavorable} で持たせている
 * (収益は実績が多いほど良く、費用は少ないほど良い)。
 */
public class VarianceRow {
    public String deptCode = "";
    public String deptName = "";
    public String accountCode = "";
    public String accountName = "";
    public int accountType;
    public String costBehavior;

    public BigDecimal budgetAmount = BigDecimal.ZERO;
    public BigDecimal actualAmount = BigDecimal.ZERO;

    public boolean isRevenue() {
        return accountType == Codes.TypeRevenue;
    }
    public boolean isExpense() {
        return accountType == Codes.TypeExpense;
    }

    /** 実績 − 予算。 */
    public BigDecimal difference() {
        return actualAmount.subtract(budgetAmount);
    }

    /** 予算に対する実績の割合 (%)。予算が 0 なら 0 とする。 */
    public BigDecimal achievementRate() {
        return budgetAmount.signum() == 0 ? BigDecimal.ZERO : Dec.round(Dec.div(actualAmount, budgetAmount).multiply(Dec.HUNDRED), 1);
    }

    /** 望ましい方向の差異か。収益は超過が良く、費用は未消化が良い。 */
    public boolean isFavorable() {
        return isRevenue() ? difference().signum() >= 0 : difference().signum() <= 0;
    }

    /** 注意して見るべき行か (予算があり、望ましくない方向に 10% 以上ずれている)。 */
    public boolean needsAttention() {
        return budgetAmount.signum() != 0 && !isFavorable()
            && difference().abs().compareTo(budgetAmount.abs().multiply(new BigDecimal("0.1"))) > 0;
    }
}
