package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class ExpenseRequest {
    public int requestId;
    public String requestNo = "";
    public int applicantUserId;
    public String applicantName;
    public String deptCode = "";
    public String deptName;
    public LocalDate requestDate = LocalDate.now();
    public String title = "";
    public String paymentMethod = Codes.PayReimburse;
    public BigDecimal advanceAmount = BigDecimal.ZERO;
    public String partnerCode;
    public String partnerName;
    public BigDecimal totalAmount = BigDecimal.ZERO;
    public BigDecimal totalTax = BigDecimal.ZERO;
    public BigDecimal totalNet = BigDecimal.ZERO;
    public String status = Codes.ReqDraft;
    public int currentStepNo;
    public LocalDateTime submittedAt;
    public LocalDateTime completedAt;
    public Integer journalId;
    public String journalNo;
    public Integer payableId;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<ExpenseLine> lines = new ArrayList<>();
    public List<ApprovalTask> tasks = new ArrayList<>();

    public String statusName() {
        return Codes.requestStatusName(status);
    }
    public String paymentMethodName() {
        return Codes.paymentMethodName(paymentMethod);
    }

    /** 申請者が編集できる状態か。 */
    public boolean isEditable() {
        return Codes.ReqDraft.equals(status) || Codes.ReqReturned.equals(status);
    }

    /** ワークフローが終了している状態か。 */
    public boolean isClosed() {
        return Codes.ReqRejected.equals(status) || Codes.ReqCanceled.equals(status) || Codes.ReqPaid.equals(status);
    }

    /** 仮払精算での差額 (正=追加支給 / 負=従業員からの返金)。 */
    public BigDecimal advanceDifference() {
        return totalAmount.subtract(advanceAmount);
    }
}
