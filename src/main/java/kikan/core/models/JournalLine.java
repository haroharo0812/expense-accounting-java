package kikan.core.models;

import java.math.BigDecimal;

public class JournalLine implements Cloneable {
    public int journalLineId;
    public int journalId;
    public int lineNo;
    public char drCr = Codes.Debit;
    public String accountCode = "";
    public String accountName;
    public String deptCode = Codes.DeptCommon;
    public String deptName;
    public String partnerCode;
    public String partnerName;

    /** 原価を集める工事 (工事業)。指定すると工事別の原価集計に載る。 */
    public Integer projectId;
    public String projectCode;
    public String projectName;

    public BigDecimal amount = BigDecimal.ZERO;
    public String taxCode;
    public BigDecimal taxAmount = BigDecimal.ZERO;
    public String description;

    public boolean isDebit() {
        return drCr == Codes.Debit;
    }
    public BigDecimal debitAmount() {
        return isDebit() ? amount : BigDecimal.ZERO;
    }
    public BigDecimal creditAmount() {
        return isDebit() ? BigDecimal.ZERO : amount;
    }
    public String drCrName() {
        return isDebit() ? "借方" : "貸方";
    }

    /** C# の MemberwiseClone と同じ浅いコピー。 */
    @Override
    public JournalLine clone() {
        try {
            return (JournalLine) super.clone();
        } catch (CloneNotSupportedException ex) {
            throw new AssertionError(ex);
        }
    }
}
