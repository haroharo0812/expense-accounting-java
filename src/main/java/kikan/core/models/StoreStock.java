package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import kikan.core.Dec;
import kikan.core.Fmt;

/** 店舗ごと・商品ごとの在庫と、消化率のもとになる累計。 */
public final class StoreStock {
    public String storeCode = "";
    public String storeName;
    public String productCode = "";
    public String productName;
    public String categoryName;

    public BigDecimal quantity = BigDecimal.ZERO;
    public BigDecimal unitCost = BigDecimal.ZERO;
    public BigDecimal amount = BigDecimal.ZERO;

    public BigDecimal receivedQty = BigDecimal.ZERO;
    public BigDecimal soldQty = BigDecimal.ZERO;
    public BigDecimal salesAmount = BigDecimal.ZERO;
    public BigDecimal costAmount = BigDecimal.ZERO;

    public LocalDate firstReceivedAt;
    public LocalDate lastSoldAt;

    /** 粗利 = 売上 − 原価。 */
    public BigDecimal grossProfit() { return salesAmount.subtract(costAmount); }

    /** 粗利率 (%)。売上が 0 のときは 0。 */
    public BigDecimal grossMarginRate() {
        return salesAmount.signum() == 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(grossProfit().multiply(Dec.HUNDRED), salesAmount), 1);
    }

    /**
     * 消化率 (%) = 売れた数 ÷ 店に入れた数。
     * 入れた数が 0 のときは、まだ判断の材料が無いので 0 を返す。
     */
    public BigDecimal sellThroughRate() {
        return receivedQty.signum() == 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(soldQty.multiply(Dec.HUNDRED), receivedQty), 1);
    }

    /** 売れ残っている数。 */
    public BigDecimal remainQty() { return receivedQty.subtract(soldQty); }

    @Override
    public String toString() {
        return (storeName != null ? storeName : storeCode) + " "
            + (productName != null ? productName : productCode) + " " + Fmt.n0(quantity);
    }
}
