package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import kikan.core.Fmt;

/** 発注。承認済みの申請 (と採用見積) を根拠に発行し、検収で費用計上する。 */
public class PurchaseOrder {
    public int purchaseOrderId;
    public String orderNo = "";

    public Integer requestId;
    public String requestNo;
    public String requestStatus;

    public Integer quotationId;
    public String quotationNo;

    /** 展開元の販売見積 (物販)。 */
    public Integer salesQuotationId;
    public String salesQuoteNo;

    public String partnerCode = "";
    public String partnerName;

    public String deptCode = "";
    public String deptName;

    public String title = "";
    public LocalDate orderDate = LocalDate.now();
    public LocalDate deliveryDate;
    public String deliveryPlace;
    public String paymentTerms;

    public BigDecimal amount = BigDecimal.ZERO;
    public BigDecimal taxAmount = BigDecimal.ZERO;
    public BigDecimal netAmount = BigDecimal.ZERO;
    public BigDecimal deductibleTax = BigDecimal.ZERO;
    public BigDecimal nonDeductibleTax = BigDecimal.ZERO;

    public String status = Codes.PoDraft;

    public LocalDateTime orderedAt;
    public Integer orderedByUserId;
    public String orderedByName;

    public LocalDate receivedDate;
    public Integer receivedByUserId;
    public String receivedByName;
    public String receiptNote;

    public Integer journalId;
    public String journalNo;
    public Integer payableId;
    public String payableNo;

    public String remarks;

    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<PurchaseOrderLine> lines = new ArrayList<>();

    public String statusName() {
        return Codes.orderStatusName(status);
    }

    /** 発注確定前のみ内容を変更できる。 */
    public boolean isEditable() {
        return Codes.PoDraft.equals(status);
    }

    /** 検収できるのは発注確定済みのものだけ。 */
    public boolean canReceive() {
        return Codes.PoOrdered.equals(status);
    }

    /** 費用として計上する額 (税抜 + 控除対象外消費税)。 */
    public BigDecimal expenseCharge() {
        return netAmount.add(nonDeductibleTax);
    }

    @Override
    public String toString() {
        return orderNo + " " + Objects.toString(partnerName, "") + " " + Fmt.n0(amount) + "円";
    }
}
