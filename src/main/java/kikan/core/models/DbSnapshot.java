package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;

/** 使用状況の記録 1 回ぶん。 */
public final class DbSnapshot {
    public int snapshotId;
    public String snapshotNo = "";
    public LocalDateTime takenAt;
    public String databaseName = "";
    public String takenBy = DbStatCodes.TakenManual;

    public long dataSizeKb;
    public long dataUsedKb;
    public long logSizeKb;
    public long logUsedKb;
    public int dataFileCount;

    public int tableCount;
    public long totalRows;
    public long totalKb;

    public long totalReads;
    public long totalWrites;
    public LocalDateTime statsSinceAt;
    public boolean statsAvailable;

    public String note;
    public Integer takenByUserId;
    public String takenByUserName;

    public List<DbSnapshotTable> tables = new ArrayList<>();

    public String takenByName() { return DbStatCodes.takenByName(takenBy); }

    /** ファイルの大きさの合計 (データ + ログ)。 */
    public long fileSizeKb() { return dataSizeKb + logSizeKb; }

    /** データファイルの空き。確保済みのうち使っていないぶん。 */
    public long dataFreeKb() { return Math.max(0, dataSizeKb - dataUsedKb); }

    public BigDecimal dataUsedPercent() {
        return dataSizeKb > 0
            ? Dec.round(Dec.div(BigDecimal.valueOf(dataUsedKb).multiply(Dec.HUNDRED), dataSizeKb), 1)
            : BigDecimal.ZERO;
    }

    public BigDecimal logUsedPercent() {
        return logSizeKb > 0
            ? Dec.round(Dec.div(BigDecimal.valueOf(logUsedKb).multiply(Dec.HUNDRED), logSizeKb), 1)
            : BigDecimal.ZERO;
    }
}
