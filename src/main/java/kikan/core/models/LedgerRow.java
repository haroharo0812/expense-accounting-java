package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 総勘定元帳の1行。 */
public class LedgerRow {
    public LocalDate journalDate;
    public int journalId;
    public String journalNo = "";
    public String journalType = "";
    public int lineNo;
    public String description = "";
    public String counterAccount = "";
    public String deptCode = "";
    public String deptName;
    public String partnerName;
    public BigDecimal debitAmount = BigDecimal.ZERO;
    public BigDecimal creditAmount = BigDecimal.ZERO;

    /** 累計残高 (借方 − 貸方)。ReportService で設定する。 */
    public BigDecimal runningBalance = BigDecimal.ZERO;

    /** 科目の正常残高側で見た累計残高。 */
    public BigDecimal displayBalance = BigDecimal.ZERO;
}
