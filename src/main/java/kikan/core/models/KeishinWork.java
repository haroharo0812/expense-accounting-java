package kikan.core.models;

import java.math.BigDecimal;

/** 業種別・年度別の完成工事高。 */
public final class KeishinWork {
    public int keishinWorkId;
    public int keishinId;
    public String constTypeCode = "";
    public String constTypeName;
    public int fiscalYear;
    public BigDecimal primePublicAmount = BigDecimal.ZERO;
    public BigDecimal primePrivateAmount = BigDecimal.ZERO;
    public BigDecimal subAmount = BigDecimal.ZERO;
    public int projectCount;
    public boolean isManual;

    public BigDecimal primeAmount() { return primePublicAmount.add(primePrivateAmount); }
    public BigDecimal totalAmount() { return primeAmount().add(subAmount); }
}
