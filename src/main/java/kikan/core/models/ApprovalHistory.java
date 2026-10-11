package kikan.core.models;

import java.time.LocalDateTime;

public class ApprovalHistory {
    public int historyId;
    public int requestId;
    public int stepNo;
    public String actionCode = "";
    public int actorUserId;
    public String actorName;
    public String comment;
    public LocalDateTime actedAt;

    public String actionName() {
        return Codes.actionName(actionCode);
    }
}
