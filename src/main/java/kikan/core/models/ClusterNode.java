package kikan.core.models;

import java.time.Duration;
import java.time.LocalDateTime;

/*====================================================================
 * 分散処理
 *==================================================================*/

/** 処理を実行するプロセス。別の PC でも同じ表に登録する。 */
public final class ClusterNode {
    public String nodeId = "";
    public String machineName = "";
    public int processId;
    public String userName;
    public int maxParallel = 4;
    public String status = Codes.NodeOnline;
    public LocalDateTime startedAt;
    public LocalDateTime lastHeartbeat;
    public int doneShards;

    /** 生存通知が途絶えてからの秒数。 */
    public double silentSeconds() {
        // C# では未設定 (DateTime.MinValue) なら非常に大きな値になる
        if (lastHeartbeat == null) return Double.MAX_VALUE;
        return Duration.between(lastHeartbeat, LocalDateTime.now()).toNanos() / 1_000_000_000.0;
    }

    public String statusName() { return Codes.nodeStatusName(status); }
}
