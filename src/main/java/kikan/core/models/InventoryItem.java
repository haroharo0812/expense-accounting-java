package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import kikan.core.Fmt;

/** 在庫。商品と状態 (材料 / 仕掛品 / 半製品 / 製品) の組で持つ。 */
public final class InventoryItem {
    public String productCode = "";
    public String productName;
    public String unitName;
    public String stockState = Codes.StockMaterial;
    public BigDecimal quantity = BigDecimal.ZERO;

    /** 移動平均単価 (税抜)。 */
    public BigDecimal unitCost = BigDecimal.ZERO;

    public BigDecimal amount = BigDecimal.ZERO;
    public LocalDateTime updatedAt;

    public String stockStateName() { return Codes.stockStateName(stockState); }

    @Override
    public String toString() {
        return (productName != null ? productName : productCode) + " " + stockStateName() + " " + Fmt.n0(quantity);
    }
}
