package kikan.core.models;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Fmt;

/** コピーの実行記録。 */
public class BiSnapshot {
    public int snapshotId;
    public LocalDateTime startedAt;
    public LocalDateTime finishedAt;
    public String targetServer = "";
    public String targetDatabase = "";
    public Integer fiscalYear;
    public int tableCount;
    public long rowCountTotal;
    public String status = Codes.SnapRunning;
    public String errorMessage;
    public int createdByUserId;
    public String createdByName;

    public List<BiSnapshotTable> tables = new ArrayList<>();

    public String statusName() {
        return Codes.snapshotStatusName(status);
    }
    public boolean isSuccess() {
        return Codes.SnapSuccess.equals(status);
    }

    /** かかった時間。実行中なら null。 */
    public Duration elapsed() {
        return finishedAt != null && startedAt != null ? Duration.between(startedAt, finishedAt) : null;
    }

    public String elapsedText() {
        var e = elapsed();
        return e != null ? Fmt.n(e.toNanos() / 1_000_000_000.0, "0.0") + " 秒" : "実行中";
    }

    public String targetText() {
        return targetServer + " / " + targetDatabase;
    }
}
