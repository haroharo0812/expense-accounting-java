package kikan.core.models;

import java.math.BigDecimal;

public final class EstimateLine {
    public int estimateLineId;
    public int estimateId;
    public int lineNo;

    /** 1 = 大科目 / 2 = 中科目 / 3 = 細目。 */
    public int itemLevel = 3;

    public String costItemCode;
    public String compositeCode;
    public String priceCode;
    public String itemName = "";
    public String spec;
    public String costType = Codes.CostMaterial;
    public String unitName;
    public BigDecimal quantity = BigDecimal.ZERO;
    public BigDecimal unitPrice = BigDecimal.ZERO;
    public BigDecimal amount = BigDecimal.ZERO;
    public String remarks;

    public String costTypeName() { return Codes.costTypeName(costType); }
    public boolean isDetail() { return itemLevel >= 3; }
    public String indented() { return "　".repeat(Math.max(0, itemLevel - 1)) + itemName; }
}
