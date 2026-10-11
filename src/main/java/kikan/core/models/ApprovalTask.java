package kikan.core.models;

import java.time.LocalDateTime;

public class ApprovalTask {
    public int taskId;
    public int requestId;
    public int stepNo;
    public String stepName = "";
    public String approverType = "";
    public String approverRole;
    public Integer approverUserId;
    public String approverName;
    public String status = Codes.TaskWaiting;
    public Integer actedByUserId;
    public String actedByName;
    public LocalDateTime actedAt;
    public String comment;

    public String statusName() {
        return Codes.taskStatusName(status);
    }

    public String approverDisplay() {
        if (approverType == null) return null;
        return switch (approverType) {
            case Codes.ApproverDeptManager -> approverName == null ? "部門長" : "部門長 (" + approverName + ")";
            case Codes.ApproverRole        -> Codes.roleName(approverRole != null ? approverRole : "") + " 担当";
            case Codes.ApproverUser        -> approverName != null ? approverName : "指定者";
            default                        -> approverType;
        };
    }
}
