package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 取引先ごとのまとめ 1 行。 */
public final class DuePartnerRow {
    public String partnerCode;
    public String partnerName = "";
    public BigDecimal inAmount = BigDecimal.ZERO;
    public BigDecimal outAmount = BigDecimal.ZERO;
    public LocalDate nextDueDate;
    public int count;

    public BigDecimal netAmount() { return inAmount.subtract(outAmount); }
}
