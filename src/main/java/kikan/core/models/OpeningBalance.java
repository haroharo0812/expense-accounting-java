package kikan.core.models;

import java.math.BigDecimal;

public class OpeningBalance {
    public int fiscalYear;
    public String accountCode = "";
    public String accountName;
    public String deptCode = Codes.DeptCommon;
    public BigDecimal debitAmount = BigDecimal.ZERO;
    public BigDecimal creditAmount = BigDecimal.ZERO;
}
