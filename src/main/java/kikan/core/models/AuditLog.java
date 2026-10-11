package kikan.core.models;

import java.time.LocalDateTime;

public class AuditLog {
    public long logId;
    public LocalDateTime loggedAt;
    public Integer userId;
    public String loginId;
    public String eventType = "";
    public String targetType;
    public String targetId;
    public String detail;
}
