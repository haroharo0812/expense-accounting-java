package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 単価マスタ。 */
public final class UnitPrice {
    public int unitPriceId;
    public String priceCode = "";
    public String priceName = "";
    public String spec;
    public String costType = Codes.CostMaterial;
    public String unitName = "式";
    public BigDecimal price = BigDecimal.ZERO;
    public String areaCode = "STD";
    public LocalDate effectiveFrom = LocalDate.of(2020, 4, 1);
    public LocalDate effectiveTo;
    public String sourceName;
    public boolean isActive = true;

    public String costTypeName() { return Codes.costTypeName(costType); }
    public String display() { return spec == null || spec.isBlank() ? priceName : priceName + " (" + spec + ")"; }

    public boolean isEffectiveAt(LocalDate date) {
        return !effectiveFrom.isAfter(date) && (effectiveTo == null || !date.isAfter(effectiveTo));
    }
}
