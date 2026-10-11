package kikan.core.models;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;
import kikan.core.Fmt;

public final class Job {
    public int jobId;
    public String jobType = "";
    public String title = "";
    public String companyCode;
    public String parameters;
    public String status = Codes.JobQueued;
    public int totalShards;
    public int doneShards;
    public int failedShards;
    public long totalRows;
    public String requestedBy;
    public LocalDateTime queuedAt;
    public LocalDateTime startedAt;
    public LocalDateTime finishedAt;
    public String errorMessage;

    public List<JobShard> shards = new ArrayList<>();

    public String statusName() { return Codes.jobStatusName(status); }

    public boolean isFinished() {
        return Codes.JobDone.equals(status) || Codes.JobFailed.equals(status) || Codes.JobCanceled.equals(status);
    }

    /** 進み具合 (0〜100)。 */
    public BigDecimal progressRate() {
        return totalShards <= 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(BigDecimal.valueOf((long) (doneShards + failedShards) * 100), totalShards), 1);
    }

    public Duration elapsed() {
        return startedAt == null ? null : Duration.between(startedAt, finishedAt != null ? finishedAt : LocalDateTime.now());
    }

    public String elapsedText() {
        var e = elapsed();
        if (e == null) return "";
        double totalMinutes = e.toNanos() / 60_000_000_000.0;
        double totalSeconds = e.toNanos() / 1_000_000_000.0;
        return totalMinutes >= 1 ? (int) totalMinutes + "分" + e.toSecondsPart() + "秒" : Fmt.n(totalSeconds, "0.0") + "秒";
    }
}
