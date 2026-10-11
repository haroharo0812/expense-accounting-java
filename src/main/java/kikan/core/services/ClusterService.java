package kikan.core.services;

import kikan.core.data.AppSettings;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.ClusterNode;
import kikan.core.models.Codes;
import kikan.core.models.Job;
import kikan.core.models.JobFilter;
import kikan.core.models.JobLogEntry;
import kikan.core.models.JobShard;
import kikan.core.models.ShardRule;

import java.net.InetAddress;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static kikan.core.data.Database.p;

/**
 * データクラスタリングと処理分散。
 *
 * 重い集計を「シャード」という単位に切り、統制データベースの
 * t_job_shard に並べる。処理する側 (ノード) は、待機中のシャードを
 * 1 件ずつ取り出して片づける。
 *
 * 取り出しは UPDATE ... OUTPUT の 1 文で行うため、複数のノードが
 * 同時に取りにきても同じシャードを 2 度処理することはない。
 * ノードは別プロセスでも別の PC でもよく、増やせばそのまま速くなる。
 */
public final class ClusterService {
    private final Database control;
    private final String nodeId;
    private final int maxParallel;

    /** シャード 1 件の対象 (C# のタプル (string Key, string Label))。 */
    public record KeyLabel(String key, String label) { }

    public ClusterService(AppSettings settings) {
        this(settings, null);
    }

    /**
     * @param nodeId このノードの名前。省略すると「マシン名:プロセス ID」になる。
     *               1 台の PC で複数のワーカーを立てるときは、別の名前を渡して区別する。
     */
    public ClusterService(AppSettings settings, String nodeId) {
        control = new Database(settings.controlConnectionString());

        this.nodeId = nodeId == null || nodeId.isBlank()
                ? machineName() + ":" + processId()
                : nodeId;

        maxParallel = settings.clusterMaxParallel > 0
                ? settings.clusterMaxParallel
                : Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors()));
    }

    /** C# の Environment.MachineName。 */
    static String machineName() {
        var name = System.getenv("COMPUTERNAME");
        if (name != null && !name.isBlank()) return name;
        try {
            var host = InetAddress.getLocalHost().getHostName();
            int dot = host.indexOf('.');
            return (dot > 0 ? host.substring(0, dot) : host).toUpperCase();
        } catch (Exception ex) {
            return "LOCALHOST";
        }
    }

    /** C# の Environment.ProcessId。 */
    static int processId() {
        return (int) ProcessHandle.current().pid();
    }

    /** C# の Environment.UserName。 */
    static String userName() {
        var name = System.getenv("USERNAME");
        return name != null && !name.isBlank() ? name : System.getProperty("user.name");
    }

    public String nodeId() {
        return nodeId;
    }

    /** この PC が同時に処理するシャードの数。 */
    public int maxParallel() {
        return maxParallel;
    }

    public Database control() {
        return control;
    }

    /*================================================================
     * ノード
     *==============================================================*/

    /** このプロセスをノードとして登録する。既に居れば生存時刻だけ更新する。 */
    public void registerNode() {
        control.execute("""

                MERGE dbo.t_cluster_node WITH (HOLDLOCK) AS t
                USING (SELECT @Id AS NodeId) AS s ON t.NodeId = s.NodeId
                WHEN MATCHED THEN UPDATE SET
                    LastHeartbeat = SYSDATETIME(), Status = @Status, MaxParallel = @Par
                WHEN NOT MATCHED THEN INSERT (NodeId, MachineName, ProcessId, UserName, MaxParallel, Status)
                    VALUES (@Id, @Machine, @Pid, @User, @Par, @Status);""",
                p("@Id", nodeId),
                p("@Machine", machineName()),
                p("@Pid", processId()),
                p("@User", userName()),
                p("@Par", maxParallel),
                p("@Status", Codes.NodeOnline));
    }

    public void heartbeat() {
        heartbeat(Codes.NodeOnline);
    }

    public void heartbeat(String status) {
        control.execute(
                "UPDATE dbo.t_cluster_node SET LastHeartbeat = SYSDATETIME(), Status = @Status WHERE NodeId = @Id;",
                p("@Id", nodeId), p("@Status", status));
    }

    public void unregisterNode() {
        try {
            control.execute(
                    "UPDATE dbo.t_cluster_node SET Status = @Status, LastHeartbeat = SYSDATETIME() WHERE NodeId = @Id;",
                    p("@Id", nodeId), p("@Status", Codes.NodeOffline));
        } catch (Exception ex) {
            /* 終了処理なので、失敗しても無視する */
        }
    }

    public int markStaleNodesOffline() {
        return markStaleNodesOffline(120);
    }

    /** 生存通知が途絶えたノードを停止扱いにする。 */
    public int markStaleNodesOffline(int timeoutSeconds) {
        return control.execute("""

                UPDATE dbo.t_cluster_node
                SET Status = @Offline
                WHERE Status <> @Offline
                  AND DATEDIFF(SECOND, LastHeartbeat, SYSDATETIME()) > @Timeout;""",
                p("@Offline", Codes.NodeOffline), p("@Timeout", timeoutSeconds));
    }

    public List<ClusterNode> listNodes() {
        return control.query("""

                SELECT NodeId, MachineName, ProcessId, UserName, MaxParallel, Status,
                       StartedAt, LastHeartbeat, DoneShards
                FROM dbo.t_cluster_node
                ORDER BY Status, MachineName, ProcessId;""",
                r -> {
                    var n = new ClusterNode();
                    n.nodeId = r.getString("NodeId");
                    n.machineName = r.getString("MachineName");
                    n.processId = r.getInt("ProcessId");
                    n.userName = r.getStringOrNull("UserName");
                    n.maxParallel = r.getInt("MaxParallel");
                    n.status = r.getString("Status");
                    n.startedAt = r.getDateTime("StartedAt");
                    n.lastHeartbeat = r.getDateTime("LastHeartbeat");
                    n.doneShards = r.getInt("DoneShards");
                    return n;
                });
    }

    /*================================================================
     * 分割規則
     *==============================================================*/

    public List<ShardRule> listShardRules() {
        return control.query("""

                SELECT JobType, JobName, SplitBy, MaxShardSize, DefaultParallel, Description, IsActive
                FROM dbo.m_shard_rule ORDER BY JobType;""",
                r -> {
                    var x = new ShardRule();
                    x.jobType = r.getString("JobType");
                    x.jobName = r.getString("JobName");
                    x.splitBy = r.getString("SplitBy");
                    x.maxShardSize = r.getInt("MaxShardSize");
                    x.defaultParallel = r.getInt("DefaultParallel");
                    x.description = r.getStringOrNull("Description");
                    x.isActive = r.getBool("IsActive");
                    return x;
                });
    }

    public ShardRule getShardRule(String jobType) {
        return listShardRules().stream().filter(r -> r.jobType.equals(jobType)).findFirst().orElse(null);
    }

    /*================================================================
     * ジョブ
     *==============================================================*/

    public int createJob(String jobType, String title, String companyCode, List<KeyLabel> keys) {
        return createJob(jobType, title, companyCode, keys, null, null);
    }

    public int createJob(String jobType, String title, String companyCode, List<KeyLabel> keys, String requestedBy) {
        return createJob(jobType, title, companyCode, keys, requestedBy, null);
    }

    /**
     * ジョブを作り、シャードを並べる。
     * keys は「シャード 1 件が処理する対象」を表す文字列 (会社コード・期・テーブル名など)。
     */
    public int createJob(String jobType, String title, String companyCode,
                         List<KeyLabel> keys, String requestedBy, String parameters) {
        var list = new ArrayList<>(keys);
        if (list.isEmpty())
            throw new BusinessException("処理する対象がありません。");

        return control.inTransaction((DbTx tx) -> {
            var jobId = Conv.toInt(Database.scalar(tx, """

                    INSERT INTO dbo.t_job (JobType, Title, CompanyCode, Parameters, Status, TotalShards, RequestedBy)
                    OUTPUT INSERTED.JobId
                    VALUES (@Type, @Title, @Company, @Params, @Status, @Total, @By);""",
                    p("@Type", jobType), p("@Title", title),
                    p("@Company", companyCode == null || companyCode.isBlank() ? null : companyCode),
                    p("@Params", parameters), p("@Status", Codes.JobQueued),
                    p("@Total", list.size()), p("@By", requestedBy)));

            var no = 0;
            for (var k : list) {
                no++;
                Database.execute(tx, """

                        INSERT INTO dbo.t_job_shard (JobId, ShardNo, ShardKey, ShardLabel, Status)
                        VALUES (@JobId, @No, @Key, @Label, @Status);""",
                        p("@JobId", jobId), p("@No", no), p("@Key", k.key()),
                        p("@Label", k.label()), p("@Status", Codes.ShardQueued));
            }

            Database.execute(tx,
                    "INSERT INTO dbo.t_job_log (JobId, Level, NodeId, Message) VALUES (@JobId, N'INFO', @Node, @Msg);",
                    p("@JobId", jobId), p("@Node", nodeId),
                    p("@Msg", "ジョブを作成しました。シャード " + list.size() + " 件"));

            return jobId;
        });
    }

    /**
     * 待機中のシャードを 1 件だけ確保する。
     * UPDATE ... OUTPUT なので、同時に呼ばれても 1 つのノードしか取れない。
     */
    public JobShard tryPickShard(int jobId) {
        return control.queryFirst("""

                UPDATE TOP (1) s
                SET Status = @Running, NodeId = @Node, Attempt = s.Attempt + 1, StartedAt = SYSDATETIME()
                OUTPUT INSERTED.ShardId, INSERTED.JobId, INSERTED.ShardNo, INSERTED.ShardKey,
                       INSERTED.ShardLabel, INSERTED.Status, INSERTED.NodeId, INSERTED.Attempt
                FROM dbo.t_job_shard s WITH (READPAST, UPDLOCK)
                WHERE s.JobId = @JobId AND s.Status = @Queued;""",
                r -> {
                    var s = new JobShard();
                    s.shardId = r.getInt("ShardId");
                    s.jobId = r.getInt("JobId");
                    s.shardNo = r.getInt("ShardNo");
                    s.shardKey = r.getString("ShardKey");
                    s.shardLabel = r.getStringOrNull("ShardLabel");
                    s.status = r.getString("Status");
                    s.nodeId = r.getStringOrNull("NodeId");
                    s.attempt = r.getInt("Attempt");
                    return s;
                },
                p("@Running", Codes.ShardRunning), p("@Queued", Codes.ShardQueued),
                p("@Node", nodeId), p("@JobId", jobId));
    }

    public void completeShard(int shardId, long rows, int elapsedMs) {
        completeShard(shardId, rows, elapsedMs, Codes.ShardDone);
    }

    public void completeShard(int shardId, long rows, int elapsedMs, String status) {
        control.execute("""

                UPDATE dbo.t_job_shard
                SET Status = @Status, RowCountValue = @Rows, ElapsedMs = @Ms,
                    FinishedAt = SYSDATETIME(), ErrorMessage = NULL
                WHERE ShardId = @Id;""",
                p("@Id", shardId), p("@Status", status), p("@Rows", rows), p("@Ms", elapsedMs));

        control.execute(
                "UPDATE dbo.t_cluster_node SET DoneShards = DoneShards + 1 WHERE NodeId = @Node;",
                p("@Node", nodeId));
    }

    public void failShard(int shardId, String message, int elapsedMs) {
        control.execute("""

                UPDATE dbo.t_job_shard
                SET Status = @Status, ElapsedMs = @Ms, FinishedAt = SYSDATETIME(), ErrorMessage = @Msg
                WHERE ShardId = @Id;""",
                p("@Id", shardId), p("@Status", Codes.ShardFailed), p("@Ms", elapsedMs),
                p("@Msg", truncate(message, 1000)));
    }

    /** 失敗したシャードを待機中に戻して、もう一度流せるようにする。 */
    public int retryFailedShards(int jobId) {
        var n = control.execute("""

                UPDATE dbo.t_job_shard
                SET Status = @Queued, NodeId = NULL, StartedAt = NULL, FinishedAt = NULL, ErrorMessage = NULL
                WHERE JobId = @JobId AND Status = @Failed;""",
                p("@JobId", jobId), p("@Queued", Codes.ShardQueued), p("@Failed", Codes.ShardFailed));

        if (n > 0) {
            control.execute("""

                    UPDATE dbo.t_job SET Status = @Queued, FinishedAt = NULL, ErrorMessage = NULL WHERE JobId = @JobId;""",
                    p("@JobId", jobId), p("@Queued", Codes.JobQueued));
            log(jobId, null, "INFO", "失敗した " + n + " 件を待機に戻しました。");
        }
        return n;
    }

    public void startJob(int jobId) {
        control.execute("""

                UPDATE dbo.t_job
                SET Status = @Running, StartedAt = ISNULL(StartedAt, SYSDATETIME())
                WHERE JobId = @Id AND Status IN (@Queued, @Running);""",
                p("@Id", jobId), p("@Running", Codes.JobRunning), p("@Queued", Codes.JobQueued));
    }

    /** シャードの状況からジョブの進捗と状態を求め直す。 */
    public Job refreshJobStatus(int jobId) {
        control.execute("""

                UPDATE j
                SET DoneShards   = x.DoneCount,
                    FailedShards = x.FailCount,
                    TotalRows    = x.Rows,
                    Status = CASE
                        WHEN j.Status = @Canceled THEN @Canceled
                        WHEN x.DoneCount + x.FailCount + x.SkipCount >= j.TotalShards AND x.FailCount > 0 THEN @Failed
                        WHEN x.DoneCount + x.FailCount + x.SkipCount >= j.TotalShards THEN @Done
                        WHEN x.RunCount > 0 OR x.DoneCount > 0 OR x.FailCount > 0 THEN @Running
                        ELSE @Queued END,
                    FinishedAt = CASE
                        WHEN x.DoneCount + x.FailCount + x.SkipCount >= j.TotalShards THEN ISNULL(j.FinishedAt, SYSDATETIME())
                        ELSE NULL END
                FROM dbo.t_job j
                CROSS APPLY (
                    SELECT
                        SUM(CASE WHEN Status = @ShDone    THEN 1 ELSE 0 END) AS DoneCount,
                        SUM(CASE WHEN Status = @ShFailed  THEN 1 ELSE 0 END) AS FailCount,
                        SUM(CASE WHEN Status = @ShSkipped THEN 1 ELSE 0 END) AS SkipCount,
                        SUM(CASE WHEN Status = @ShRunning THEN 1 ELSE 0 END) AS RunCount,
                        ISNULL(SUM(CAST(RowCountValue AS BIGINT)), 0)        AS Rows
                    FROM dbo.t_job_shard WHERE JobId = j.JobId
                ) x
                WHERE j.JobId = @Id;""",
                p("@Id", jobId),
                p("@Queued", Codes.JobQueued), p("@Running", Codes.JobRunning),
                p("@Done", Codes.JobDone), p("@Failed", Codes.JobFailed), p("@Canceled", Codes.JobCanceled),
                p("@ShDone", Codes.ShardDone), p("@ShFailed", Codes.ShardFailed),
                p("@ShSkipped", Codes.ShardSkipped), p("@ShRunning", Codes.ShardRunning));

        var job = getJob(jobId);
        if (job == null) throw new BusinessException("ジョブが見つかりません。");
        return job;
    }

    public void cancelJob(int jobId) {
        control.inTransaction(tx -> {
            Database.execute(tx, """

                    UPDATE dbo.t_job_shard SET Status = @Skipped, FinishedAt = SYSDATETIME()
                    WHERE JobId = @Id AND Status = @Queued;""",
                    p("@Id", jobId), p("@Skipped", Codes.ShardSkipped), p("@Queued", Codes.ShardQueued));

            Database.execute(tx, """

                    UPDATE dbo.t_job SET Status = @Canceled, FinishedAt = SYSDATETIME() WHERE JobId = @Id;""",
                    p("@Id", jobId), p("@Canceled", Codes.JobCanceled));
        });
        log(jobId, null, "WARN", "利用者の操作で中止しました。");
    }

    public void setJobError(int jobId, String message) {
        control.execute("""

                UPDATE dbo.t_job SET Status = @Failed, ErrorMessage = @Msg, FinishedAt = SYSDATETIME()
                WHERE JobId = @Id;""",
                p("@Id", jobId), p("@Failed", Codes.JobFailed), p("@Msg", truncate(message, 1000)));
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String JobSelect = """

            SELECT JobId, JobType, Title, CompanyCode, Parameters, Status, TotalShards, DoneShards,
                   FailedShards, TotalRows, RequestedBy, QueuedAt, StartedAt, FinishedAt, ErrorMessage
            FROM dbo.t_job""";

    private static Job mapJob(Row r) throws SQLException {
        var j = new Job();
        j.jobId = r.getInt("JobId");
        j.jobType = r.getString("JobType");
        j.title = r.getString("Title");
        j.companyCode = r.getStringOrNull("CompanyCode");
        j.parameters = r.getStringOrNull("Parameters");
        j.status = r.getString("Status");
        j.totalShards = r.getInt("TotalShards");
        j.doneShards = r.getInt("DoneShards");
        j.failedShards = r.getInt("FailedShards");
        j.totalRows = r.getLong("TotalRows");
        j.requestedBy = r.getStringOrNull("RequestedBy");
        j.queuedAt = r.getDateTime("QueuedAt");
        j.startedAt = r.getDateTimeOrNull("StartedAt");
        j.finishedAt = r.getDateTimeOrNull("FinishedAt");
        j.errorMessage = r.getStringOrNull("ErrorMessage");
        return j;
    }

    public List<Job> listJobs(JobFilter f) {
        return control.query(JobSelect + """

                WHERE (@Type IS NULL OR JobType = @Type)
                  AND (@Status IS NULL OR Status = @Status)
                  AND (@Company IS NULL OR CompanyCode = @Company)
                ORDER BY JobId DESC
                OFFSET 0 ROWS FETCH NEXT\s""" + Math.clamp(f.maxRows, 1, 2000) + " ROWS ONLY;", ClusterService::mapJob,
                p("@Type", f.jobType == null || f.jobType.isBlank() ? null : f.jobType),
                p("@Status", f.status == null || f.status.isBlank() ? null : f.status),
                p("@Company", f.companyCode == null || f.companyCode.isBlank() ? null : f.companyCode));
    }

    public Job getJob(int jobId) {
        var job = control.queryFirst(JobSelect + " WHERE JobId = @Id;", ClusterService::mapJob, p("@Id", jobId));
        if (job == null) return null;
        job.shards = listShards(jobId);
        return job;
    }

    public List<JobShard> listShards(int jobId) {
        return control.query("""

                SELECT ShardId, JobId, ShardNo, ShardKey, ShardLabel, Status, NodeId, Attempt,
                       RowCountValue, ElapsedMs, StartedAt, FinishedAt, ErrorMessage
                FROM dbo.t_job_shard WHERE JobId = @Id ORDER BY ShardNo;""",
                r -> {
                    var s = new JobShard();
                    s.shardId = r.getInt("ShardId");
                    s.jobId = r.getInt("JobId");
                    s.shardNo = r.getInt("ShardNo");
                    s.shardKey = r.getString("ShardKey");
                    s.shardLabel = r.getStringOrNull("ShardLabel");
                    s.status = r.getString("Status");
                    s.nodeId = r.getStringOrNull("NodeId");
                    s.attempt = r.getInt("Attempt");
                    s.rowCountValue = r.getLong("RowCountValue");
                    s.elapsedMs = r.getInt("ElapsedMs");
                    s.startedAt = r.getDateTimeOrNull("StartedAt");
                    s.finishedAt = r.getDateTimeOrNull("FinishedAt");
                    s.errorMessage = r.getStringOrNull("ErrorMessage");
                    return s;
                }, p("@Id", jobId));
    }

    public List<JobLogEntry> listLogs(int jobId) {
        return listLogs(jobId, 300);
    }

    public List<JobLogEntry> listLogs(int jobId, int maxRows) {
        return control.query("\nSELECT TOP (" + Math.clamp(maxRows, 1, 2000) + ")\n"
                + "       JobLogId, JobId, ShardId, LoggedAt, Level, NodeId, Message\n"
                + "FROM dbo.t_job_log WHERE JobId = @Id ORDER BY JobLogId DESC;",
                r -> {
                    var l = new JobLogEntry();
                    l.jobLogId = r.getInt("JobLogId");
                    l.jobId = r.getInt("JobId");
                    l.shardId = r.getIntOrNull("ShardId");
                    l.loggedAt = r.getDateTime("LoggedAt");
                    l.level = r.getString("Level");
                    l.nodeId = r.getStringOrNull("NodeId");
                    l.message = r.getString("Message");
                    return l;
                }, p("@Id", jobId));
    }

    public void log(int jobId, Integer shardId, String level, String message) {
        try {
            control.execute("""

                    INSERT INTO dbo.t_job_log (JobId, ShardId, Level, NodeId, Message)
                    VALUES (@JobId, @ShardId, @Level, @Node, @Msg);""",
                    p("@JobId", jobId), p("@ShardId", shardId), p("@Level", level),
                    p("@Node", nodeId), p("@Msg", truncate(message, 1000)));
        } catch (Exception ex) {
            /* ログの失敗で処理を止めない */
        }
    }

    public int purgeOldJobs() {
        return purgeOldJobs(30);
    }

    /** 古いジョブを消す。既定では 30 日より前のもの。 */
    public int purgeOldJobs(int keepDays) {
        return control.execute("""

                DELETE FROM dbo.t_job
                WHERE Status IN (@Done, @Canceled)
                  AND FinishedAt IS NOT NULL
                  AND DATEDIFF(DAY, FinishedAt, SYSDATETIME()) > @Days;""",
                p("@Done", Codes.JobDone), p("@Canceled", Codes.JobCanceled), p("@Days", keepDays));
    }

    private static String truncate(String s, int max) {
        return s == null || s.isEmpty() ? "" : (s.length() <= max ? s : s.substring(0, max));
    }
}
