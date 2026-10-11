package kikan.core.models;

import java.time.LocalDateTime;

/** 失敗通知の記録。 */
public final class EdiNotification {
    public int notificationId;
    public int jobLogId;
    public String toAddress = "";
    public String subject = "";
    public String body = "";
    public String status = EdiCodes.NotifySkipped;
    public LocalDateTime sentAt;
    public String errorMessage;
    public LocalDateTime createdAt;

    public String statusName() { return EdiCodes.notifyStatusName(status); }
}
