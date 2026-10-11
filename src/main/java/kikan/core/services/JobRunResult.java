package kikan.core.services;

import kikan.core.Fmt;

import java.util.ArrayList;
import java.util.List;

/** ジョブ全体の実行結果。 */
public final class JobRunResult {
    public int jobId;
    public int doneShards;
    public int failedShards;
    public int skippedShards;
    public long totalRows;
    public int elapsedMs;
    public final List<String> errors = new ArrayList<>();

    public boolean success() {
        return failedShards == 0;
    }

    public String summary() {
        return "完了 " + doneShards + " 件 / 失敗 " + failedShards + " 件 / 対象なし " + skippedShards + " 件 "
                + "/ " + Fmt.n0(totalRows) + " 行 / " + Fmt.n(elapsedMs / 1000.0, "0.0") + " 秒";
    }
}
