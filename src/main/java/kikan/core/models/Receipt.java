package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import kikan.core.Dec;
import kikan.core.Fmt;

/** 入金。得意先からの入金を登録し、請求書に充当する。 */
public class Receipt {
    public int receiptId;
    public String receiptNo = "";

    public String partnerCode = "";
    public String partnerName;

    public LocalDate receiptDate = LocalDate.now();

    /** 入金先の口座科目 (普通預金 など)。 */
    public String depositAccountCode = "";
    public String depositAccountName;

    /** 実際に入金された額。 */
    public BigDecimal amount = BigDecimal.ZERO;

    /** 先方が差し引いた振込手数料 (当社負担分)。 */
    public BigDecimal feeAmount = BigDecimal.ZERO;

    public String status = Codes.RcpDraft;

    public Integer journalId;
    public String journalNo;

    public LocalDateTime confirmedAt;
    public Integer confirmedByUserId;
    public String confirmedByName;

    public String remarks;

    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<ReceiptDetail> details = new ArrayList<>();

    public String statusName() {
        return Codes.receiptStatusName(status);
    }

    public boolean isEditable() {
        return Codes.RcpDraft.equals(status);
    }

    /** 消し込む売掛金の合計。 */
    public BigDecimal appliedTotal() {
        return Dec.sum(details, d -> d.appliedAmount);
    }

    /** 入金額と手数料の合計 (= 消し込める上限)。 */
    public BigDecimal availableAmount() {
        return amount.add(feeAmount);
    }

    /** 消し込みきれずに残った額 (過入金)。仮受金に計上する。 */
    public BigDecimal suspenseAmount() {
        return Dec.max(BigDecimal.ZERO, availableAmount().subtract(appliedTotal()));
    }

    @Override
    public String toString() {
        return receiptNo + "  " + Objects.toString(partnerName, "") + "  " + Fmt.n0(amount) + "円";
    }
}
