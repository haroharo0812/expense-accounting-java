package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

public class ExpenseLine implements Cloneable {
    public int lineId;
    public int requestId;
    public int lineNo;
    public LocalDate expenseDate = LocalDate.now();
    public String categoryCode = "";
    public String categoryName;
    public String accountCode = "";
    public String accountName;
    public String deptCode = "";
    public String deptName;
    public String partnerCode;
    public String partnerName;
    public String description = "";
    public String attendees;
    public BigDecimal amount = BigDecimal.ZERO;
    public String taxCode = "";
    public String taxName;
    public BigDecimal taxAmount = BigDecimal.ZERO;
    public BigDecimal netAmount = BigDecimal.ZERO;
    public BigDecimal deductibleTax = BigDecimal.ZERO;
    public BigDecimal nonDeductibleTax = BigDecimal.ZERO;
    public boolean hasReceipt;
    public boolean hasInvoiceReg;
    public String invoiceRegNo;
    public String receiptFileName;

    /** 費用計上額 = 税抜額 + 控除対象外消費税。 */
    public BigDecimal expenseChargeAmount() {
        return netAmount.add(nonDeductibleTax);
    }

    /** C# の MemberwiseClone と同じ浅いコピー。 */
    @Override
    public ExpenseLine clone() {
        try {
            return (ExpenseLine) super.clone();
        } catch (CloneNotSupportedException ex) {
            throw new AssertionError(ex);
        }
    }
}
