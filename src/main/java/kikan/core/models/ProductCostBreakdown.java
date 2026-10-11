package kikan.core.models;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 商品の原価計算の内訳。
 * セット品・加工品は、構成品の原価を積み上げたうえで加工費を足す。
 */
public final class ProductCostBreakdown {
    public String productCode = "";
    public String productName = "";
    public String productType = Codes.ProductSingle;

    /** 構成品の原価合計 (税込)。単品なら 0。 */
    public BigDecimal componentCost = BigDecimal.ZERO;

    /** 加工費 (税込)。 */
    public BigDecimal processingCost = BigDecimal.ZERO;

    /** 単品として登録されている原価 (税込)。 */
    public BigDecimal ownCost = BigDecimal.ZERO;

    public List<ProductComponent> components = new ArrayList<>();

    /** 計算した原価 (税込)。 */
    public BigDecimal totalCost() {
        return Codes.ProductSingle.equals(productType) ? ownCost : componentCost.add(processingCost);
    }

    public String typeName() { return Codes.productTypeName(productType); }
}
