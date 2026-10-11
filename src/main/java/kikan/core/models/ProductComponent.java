package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Fmt;

/** セット品・加工品の構成 (子商品と数量)。 */
public final class ProductComponent {
    public int componentId;
    public String parentProductCode = "";
    public int lineNo;
    public String childProductCode = "";
    public String childProductName;
    public String childUnitName;
    public BigDecimal quantity = BigDecimal.ONE;
    public String remarks;

    /** 構成品 1 個あたりの原価 (税込)。原価計算のときに埋める。 */
    public BigDecimal unitCost = BigDecimal.ZERO;

    public BigDecimal amount() { return quantity.multiply(unitCost); }

    @Override
    public String toString() {
        return (childProductName != null ? childProductName : childProductCode) + " × " + Fmt.n(quantity, "0.###");
    }
}
