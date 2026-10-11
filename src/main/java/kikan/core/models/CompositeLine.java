package kikan.core.models;

import java.math.BigDecimal;

public final class CompositeLine {
    public int compositeLineId;
    public int compositeId;
    public int lineNo;
    public String priceCode;
    public String itemName = "";
    public String costType = Codes.CostMaterial;
    public String unitName;

    /** 歩掛 (1 単位あたりの数量)。 */
    public BigDecimal quantity = BigDecimal.ZERO;

    public BigDecimal unitPrice = BigDecimal.ZERO;
    public BigDecimal amount = BigDecimal.ZERO;

    public String costTypeName() { return Codes.costTypeName(costType); }
}
