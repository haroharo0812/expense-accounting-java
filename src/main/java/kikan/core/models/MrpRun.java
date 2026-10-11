package kikan.core.models;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Fmt;

/** 所要量計算の実行 1 回。 */
public final class MrpRun {
    public int mrpRunId;
    public int planId;
    public String planNo;
    public String runNo = "";
    public LocalDateTime runAt;
    public int runByUserId;
    public String runByName;
    public Integer jobId;
    public String status = Codes.MrpRunning;
    public int productCount;
    public int shortageCount;
    public int elapsedMs;
    public String errorMessage;

    public List<MrpResult> results = new ArrayList<>();

    public String elapsedText() {
        return elapsedMs >= 1000 ? Fmt.n(elapsedMs / 1000.0, "0.0") + " 秒" : elapsedMs + " ミリ秒";
    }

    /** 分散処理で流したか。 */
    public boolean isDistributed() { return jobId != null; }
}
