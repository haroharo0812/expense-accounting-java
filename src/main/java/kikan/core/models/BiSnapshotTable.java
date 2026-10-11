package kikan.core.models;

import kikan.core.Fmt;

/** コピーしたテーブル 1 つの記録。 */
public class BiSnapshotTable {
    public int snapshotTableId;
    public int snapshotId;
    public String tableName = "";
    public long rowCountCopied;
    public int elapsedMs;
    public String errorMessage;

    public boolean isSuccess() {
        return errorMessage == null;
    }
    public String resultText() {
        return isSuccess() ? Fmt.n0(rowCountCopied) + " 行" : "失敗";
    }
}
