package kikan.core.models;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Fmt;

/** EDI 実行のジョブログ。 */
public final class EdiJobLog {
    public int jobLogId;
    public String interfaceCode = "";
    public String interfaceName;
    public String triggeredBy = EdiCodes.TriggerManual;
    public LocalDateTime startedAt;
    public LocalDateTime finishedAt;
    public String status = EdiCodes.StatusRunning;
    public int fileCount;
    public int recordCount;
    public int successCount;
    public int errorCount;
    public String message;
    public Integer runByUserId;
    public String runByName;

    public List<EdiFileLog> files = new ArrayList<>();

    public String statusName() { return EdiCodes.statusName(status); }
    public String triggeredByName() { return EdiCodes.TriggerSchedule.equals(triggeredBy) ? "スケジュール" : "手動"; }
    public boolean isFailure() { return EdiCodes.StatusFailed.equals(status) || EdiCodes.StatusPartial.equals(status); }

    public String durationText() {
        if (finishedAt == null || startedAt == null) return "";
        double seconds = Duration.between(startedAt, finishedAt).toNanos() / 1_000_000_000.0;
        return Fmt.n(seconds, "0.0") + " 秒";
    }
}
