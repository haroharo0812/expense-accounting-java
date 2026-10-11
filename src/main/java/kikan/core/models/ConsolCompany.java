package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import kikan.core.Dec;

/** 連結の対象になった会社と、その取込状況。 */
public final class ConsolCompany {
    public int consolCompanyId;
    public int consolidationId;
    public String companyCode = "";
    public String companyName = "";
    public boolean isParent;
    public BigDecimal ownershipRatio = new BigDecimal("100");
    public String consolidationScope = Codes.ConsolFull;
    public String importStatus = Codes.ImpPending;
    public LocalDateTime importedAt;
    public int accountCount;
    public BigDecimal totalDebit = BigDecimal.ZERO;
    public BigDecimal totalCredit = BigDecimal.ZERO;
    public String errorMessage;

    public String scopeName() { return Codes.consolScopeName(consolidationScope); }
    public String importStatusName() { return Codes.importStatusName(importStatus); }

    /** 非支配株主に帰属する割合 (%)。 */
    public BigDecimal minorityRatio() {
        return isParent ? BigDecimal.ZERO : Dec.max(BigDecimal.ZERO, Dec.HUNDRED.subtract(ownershipRatio));
    }

    public boolean isBalanced() { return Dec.eq(totalDebit, totalCredit); }
}
