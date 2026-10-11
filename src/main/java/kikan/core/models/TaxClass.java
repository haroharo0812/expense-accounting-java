package kikan.core.models;

import java.math.BigDecimal;

public class TaxClass {
    public String taxCode = "";
    public String taxName = "";
    public int taxType;
    public BigDecimal taxRate = BigDecimal.ZERO;

    /** 消費税申告で国税分を求めるための税率 (10% なら 0.078)。 */
    public BigDecimal nationalRate = BigDecimal.ZERO;

    public boolean isIncluded = true;
    public boolean isDeductible;
    public int displayOrder;
    public boolean isActive = true;

    @Override
    public String toString() {
        return taxCode + " " + taxName;
    }
}
