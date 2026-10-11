package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;

/*====================================================================
 * 管理会計
 *==================================================================*/

/**
 * 変動費と固定費に分けた損益。
 *
 *   売上高 − 変動費 = 限界利益
 *   限界利益 − 固定費 = 営業利益
 *   固定費 ÷ 限界利益率 = 損益分岐点売上高
 */
public class ManagementProfit {
    public String deptCode = "";
    public String deptName = "";

    public BigDecimal revenue = BigDecimal.ZERO;
    public BigDecimal variableCost = BigDecimal.ZERO;
    public BigDecimal fixedCost = BigDecimal.ZERO;

    /** 変動費にも固定費にも区分していない費用。 */
    public BigDecimal unclassifiedCost = BigDecimal.ZERO;

    /** 限界利益 = 売上高 − 変動費。 */
    public BigDecimal marginalProfit() {
        return revenue.subtract(variableCost);
    }

    /** 限界利益率 (%)。売上が 0 なら 0 とする。 */
    public BigDecimal marginalRate() {
        return revenue.signum() == 0 ? BigDecimal.ZERO : Dec.round(Dec.div(marginalProfit(), revenue).multiply(Dec.HUNDRED), 1);
    }

    /** 営業利益 = 限界利益 − 固定費 − 未分類の費用。 */
    public BigDecimal operatingProfit() {
        return marginalProfit().subtract(fixedCost).subtract(unclassifiedCost);
    }

    public BigDecimal operatingRate() {
        return revenue.signum() == 0 ? BigDecimal.ZERO : Dec.round(Dec.div(operatingProfit(), revenue).multiply(Dec.HUNDRED), 1);
    }

    /**
     * 損益分岐点売上高 = 固定費 ÷ 限界利益率。
     * 限界利益が出ていない (売上より変動費が多い) ときは求められないので null。
     */
    public BigDecimal breakEvenSales() {
        if (revenue.signum() <= 0 || marginalProfit().signum() <= 0) return null;
        return Dec.round(Dec.div(fixedCost.add(unclassifiedCost), Dec.div(marginalProfit(), revenue)), 0);
    }

    /**
     * 安全余裕率 (%)。売上が損益分岐点をどれだけ上回っているか。
     * 大きいほど売上が落ちても赤字になりにくい。
     */
    public BigDecimal safetyMarginRate() {
        var bep = breakEvenSales();
        if (bep == null || revenue.signum() <= 0) return null;
        return Dec.round(Dec.div(revenue.subtract(bep), revenue).multiply(Dec.HUNDRED), 1);
    }

    /** 黒字か。 */
    public boolean isProfitable() {
        return operatingProfit().signum() > 0;
    }
}
