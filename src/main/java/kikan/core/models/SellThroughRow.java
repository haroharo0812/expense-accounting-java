package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;
import kikan.core.Fmt;

/** 店舗別・商品別の売上と消化率のまとめ。 */
public final class SellThroughRow {
    public String key = "";
    public String label = "";
    public String subLabel;

    public BigDecimal receivedQty = BigDecimal.ZERO;
    public BigDecimal soldQty = BigDecimal.ZERO;
    public BigDecimal remainQty() { return receivedQty.subtract(soldQty); }
    public BigDecimal salesAmount = BigDecimal.ZERO;
    public BigDecimal costAmount = BigDecimal.ZERO;
    public BigDecimal stockAmount = BigDecimal.ZERO;

    public BigDecimal grossProfit() { return salesAmount.subtract(costAmount); }

    public BigDecimal grossMarginRate() {
        return salesAmount.signum() == 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(grossProfit().multiply(Dec.HUNDRED), salesAmount), 1);
    }

    public BigDecimal sellThroughRate() {
        return receivedQty.signum() == 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(soldQty.multiply(Dec.HUNDRED), receivedQty), 1);
    }

    /** 注意すべき行か (消化率が基準を下回っている)。 */
    public boolean isWarning(BigDecimal warnPercent) {
        return receivedQty.signum() > 0 && sellThroughRate().compareTo(warnPercent) < 0;
    }

    @Override
    public String toString() { return label + " 消化率 " + Fmt.n1(sellThroughRate()) + "%"; }
}
