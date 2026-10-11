package kikan.core.models;

import java.time.LocalDateTime;

public final class JobShard {
    public int shardId;
    public int jobId;
    public int shardNo;
    public String shardKey = "";
    public String shardLabel;
    public String status = Codes.ShardQueued;
    public String nodeId;
    public int attempt;
    public long rowCountValue;
    public int elapsedMs;
    public LocalDateTime startedAt;
    public LocalDateTime finishedAt;
    public String errorMessage;

    public String statusName() { return Codes.shardStatusName(status); }
    public String label() { return shardLabel == null || shardLabel.isBlank() ? shardKey : shardLabel; }
}
