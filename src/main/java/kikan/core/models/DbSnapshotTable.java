package kikan.core.models;

import java.time.LocalDateTime;

/** 記録した時点の、テーブル 1 つの値。 */
public final class DbSnapshotTable {
    public int snapshotId;
    public String tableName = "";
    public long rowCount;
    public long dataKb;
    public long indexKb;
    public long totalKb;
    public long reads;
    public long writes;
    public LocalDateTime lastAccessAt;
}
