package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Fmt;

/** 科目 × 部門の残高 1 行。 */
public final class OpeningAccountLine {
    public int lineId;
    public int openingId;
    public int lineNo;
    public String accountCode = "";
    public String accountName;
    public String deptCode = "";
    public String deptName;
    public BigDecimal debitAmount = BigDecimal.ZERO;
    public BigDecimal creditAmount = BigDecimal.ZERO;
    public String remarks;

    /** 借方 − 貸方。科目の性質にかかわらず、この向きで足し合わせる。 */
    public BigDecimal netAmount() { return debitAmount.subtract(creditAmount); }

    @Override
    public String toString() {
        return (accountName != null ? accountName : accountCode) + " "
            + (deptName != null ? deptName : deptCode) + " " + Fmt.n0(netAmount());
    }
}
