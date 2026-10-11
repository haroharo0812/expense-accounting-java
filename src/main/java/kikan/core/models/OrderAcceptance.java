package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import kikan.core.Fmt;

/*====================================================================
 * 発注書と請書
 *==================================================================*/

/** 注文請書の受領管理。 */
public final class OrderAcceptance {
    public int acceptanceId;
    public int purchaseOrderId;

    /*--- 発注側の情報 (一覧に出すために持つ) ---*/
    public String orderNo;
    public String partnerCode;
    public String partnerName;
    public String orderTitle;
    public LocalDate orderDate;
    public BigDecimal orderAmount = BigDecimal.ZERO;

    public String sendMethod = Codes.SendPrint;
    public LocalDate sentDate;
    public Integer sentByUserId;
    public String status = Codes.AccWaiting;
    public LocalDate dueDate;
    public LocalDate receivedDate;
    public Integer receivedByUserId;
    public String receiveMethod;
    public BigDecimal acceptedAmount = BigDecimal.ZERO;
    public BigDecimal amountDiff = BigDecimal.ZERO;
    public Integer evidenceId;
    public int reminderCount;
    public LocalDateTime lastReminderAt;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public String statusName() { return Codes.acceptanceStatusName(status); }
    public String sendMethodName() { return Codes.sendMethodName(sendMethod); }
    public String receiveMethodName() { return Codes.receiveMethodName(receiveMethod); }

    /** 返送期限を過ぎているか。 */
    public boolean isOverdue() {
        return Codes.AccWaiting.equals(status) && dueDate != null && dueDate.isBefore(LocalDate.now());
    }

    public int overdueDays() {
        return !isOverdue() || dueDate == null ? 0 : (int) ChronoUnit.DAYS.between(dueDate, LocalDate.now());
    }

    /** 請書の金額が発注額と違う。 */
    public boolean hasAmountGap() {
        return Codes.AccReceived.equals(status) && amountDiff.abs().compareTo(BigDecimal.ONE) >= 0;
    }

    public String dueText() {
        if (dueDate == null) return "";
        return isOverdue() ? Fmt.d(dueDate, "yyyy/MM/dd") + " (" + overdueDays() + "日超過)" : Fmt.d(dueDate, "yyyy/MM/dd");
    }
}
