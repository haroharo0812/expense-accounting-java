package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class Payment {
    public int paymentId;
    public String paymentNo = "";
    public LocalDate paymentDate = LocalDate.now();
    public String payFromAccount = "";
    public String payFromAccountName;
    public BigDecimal totalAmount = BigDecimal.ZERO;
    public String status = Codes.PaymentDraft;
    public Integer journalId;
    public String journalNo;
    public String fbFileName;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public String createdByName;

    public List<PaymentDetail> details = new ArrayList<>();

    public String statusName() {
        if (status == null) return null;
        return switch (status) {
            case Codes.PaymentDraft     -> "作成中";
            case Codes.PaymentConfirmed -> "確定";
            case Codes.PaymentCanceled  -> "取消";
            default                     -> status;
        };
    }
}
