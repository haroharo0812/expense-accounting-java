package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import kikan.core.Fmt;

/**
 * 見積。購買・稟議などの申請に紐づけて相見積を記録し、1件を採用する。
 * 単価・金額は本システム共通の扱いに合わせて税込。
 */
public class Quotation {
    public int quotationId;
    public String quotationNo = "";

    /** 紐づく汎用申請。単独の見積収集なら null。 */
    public Integer requestId;
    public String requestNo;
    public String requestTitle;
    public String requestStatus;

    public String partnerCode = "";
    public String partnerName;

    /** 取引先が採番した見積番号。 */
    public String partnerQuoteNo;

    public String title = "";
    public LocalDate quotationDate = LocalDate.now();
    public LocalDate validUntil;

    /** 納期 (日数)。 */
    public Integer deliveryDays;
    public String paymentTerms;

    public BigDecimal amount = BigDecimal.ZERO;
    public BigDecimal taxAmount = BigDecimal.ZERO;
    public BigDecimal netAmount = BigDecimal.ZERO;

    public String status = Codes.QuoDraft;
    public LocalDateTime decidedAt;
    public Integer decidedByUserId;
    public String decidedByName;
    public String decisionReason;

    public String remarks;

    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<QuotationLine> lines = new ArrayList<>();

    public String statusName() {
        return Codes.quotationStatusName(status);
    }

    /** 採用が決まる前 (下書き・入手済) のみ編集できる。 */
    public boolean isEditable() {
        return Codes.QuoDraft.equals(status) || Codes.QuoReceived.equals(status);
    }

    public boolean isAdopted() {
        return Codes.QuoAdopted.equals(status);
    }

    /** 有効期限を過ぎているか (期限なしは常に false)。 */
    public boolean isExpired() {
        return validUntil != null && validUntil.isBefore(LocalDate.now());
    }

    public String validUntilText() {
        return validUntil != null
            ? Fmt.d(validUntil, "yyyy/MM/dd") + (isExpired() ? " (期限切れ)" : "")
            : "";
    }

    public String deliveryText() {
        return deliveryDays != null ? deliveryDays + " 日" : "";
    }

    @Override
    public String toString() {
        return quotationNo + " " + Objects.toString(partnerName, "") + " " + Fmt.n0(amount) + "円";
    }
}
