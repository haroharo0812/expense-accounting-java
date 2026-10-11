package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 入金の消込明細。 */
public class ReceiptDetail {
    public int receiptDetailId;
    public int receiptId;
    public int invoiceId;

    public String invoiceNo;
    public String invoiceTitle;
    public LocalDate invoiceDate;
    public LocalDate dueDate;

    /** 請求の税込金額。 */
    public BigDecimal invoiceAmount = BigDecimal.ZERO;

    /** この入金より前の入金済額。 */
    public BigDecimal alreadyReceived = BigDecimal.ZERO;

    /** この入金で充当する額。 */
    public BigDecimal appliedAmount = BigDecimal.ZERO;

    /** 充当後の残額。 */
    public BigDecimal remainingAmount() {
        return invoiceAmount.subtract(alreadyReceived).subtract(appliedAmount);
    }
}
