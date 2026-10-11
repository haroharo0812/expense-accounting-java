package kikan.core.models;

import java.math.BigDecimal;

/** 取り込んだ 1 社 1 科目の残高。 */
public final class ConsolBalance {
    public int consolBalanceId;
    public int consolidationId;
    public String companyCode = "";
    public String consolAccountCode = "";
    public String sourceAccountCode;
    public String deptCode;
    public BigDecimal debitAmount = BigDecimal.ZERO;
    public BigDecimal creditAmount = BigDecimal.ZERO;
    public BigDecimal balance = BigDecimal.ZERO;
}
