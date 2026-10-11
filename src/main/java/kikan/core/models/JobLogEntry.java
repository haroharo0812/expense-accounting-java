package kikan.core.models;

import java.time.LocalDateTime;

public final class JobLogEntry {
    public int jobLogId;
    public int jobId;
    public Integer shardId;
    public LocalDateTime loggedAt;
    public String level = "INFO";
    public String nodeId;
    public String message = "";
}
