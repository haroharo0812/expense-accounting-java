package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 汎用申請。 */
public class GeneralRequest {
    public int requestId;
    public String requestNo = "";
    public String requestTypeCode = "";
    public String typeName;
    public int applicantUserId;
    public String applicantName;
    public String deptCode = "";
    public String deptName;
    public LocalDate requestDate = LocalDate.now();
    public String title = "";
    public BigDecimal amount = BigDecimal.ZERO;
    public String body;
    public String status = Codes.ReqDraft;
    public int currentStepNo;
    public LocalDateTime submittedAt;
    public LocalDateTime completedAt;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    /** FieldNo → 入力値。 */
    public Map<Integer, String> values = new LinkedHashMap<>();

    public List<ApprovalTask> tasks = new ArrayList<>();

    public String statusName() {
        return Codes.requestStatusName(status);
    }

    public boolean isEditable() {
        return Codes.ReqDraft.equals(status) || Codes.ReqReturned.equals(status);
    }

    public boolean isClosed() {
        return Codes.ReqRejected.equals(status) || Codes.ReqCanceled.equals(status) || Codes.ReqApproved.equals(status);
    }

    @Override
    public String toString() {
        return requestNo + "  " + title + "  (" + statusName() + ")";
    }
}
