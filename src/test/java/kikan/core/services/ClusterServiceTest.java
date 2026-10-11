package kikan.core.services;

import kikan.core.models.Codes;
import kikan.core.models.Job;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 分散処理 (C# の GroupTests.cs の「分散処理」と、GroupModelTests のジョブの計算)。
 *
 * 本番の統制データベースには書き込まない。G9bControlDb が作る使い捨ての統制データベースで確かめる。
 */
class ClusterServiceTest {

    @BeforeAll
    static void setUp() {
        G9bControlDb.create();
    }

    @AfterAll
    static void tearDown() {
        G9bControlDb.drop();
    }

    private static ClusterService cluster() {
        var c = new ClusterService(G9bControlDb.settings());
        G9bControlDb.assertSafe(c);
        return c;
    }

    private static List<ClusterService.KeyLabel> keys(int n) {
        return IntStream.rangeClosed(1, n).mapToObj(i -> new ClusterService.KeyLabel("K" + i, "対象" + i)).toList();
    }

    /*================================================================
     * 分散処理 (GroupIntegrationTests)
     *==============================================================*/

    @Test
    void シャードは1つのノードしか掴めない() {
        var cluster = cluster();

        cluster.registerNode();

        var jobId = cluster.createJob("TEST_PICK", "取り出しの検証", null, keys(5));

        try {
            var picked = new ArrayList<Integer>();
            for (var shard = cluster.tryPickShard(jobId); shard != null; shard = cluster.tryPickShard(jobId)) {
                picked.add(shard.shardId);
                cluster.completeShard(shard.shardId, 1, 1);
            }

            // 5 件すべてを 1 回ずつ取り出せる
            assertEquals(5, picked.size());
            assertEquals(5, picked.stream().distinct().count());

            // もう取り出せない
            assertNull(cluster.tryPickShard(jobId));
        } finally {
            cluster.control().execute("DELETE FROM dbo.t_job WHERE JobId = @Id;", p("@Id", jobId));
        }
    }

    @Test
    void 分散実行はすべてのシャードを処理して完了になる() {
        var cluster = cluster();
        var runner = new DistributedJobRunner(cluster);

        var processed = new AtomicInteger();

        var result = runner.createAndRun("TEST_RUN", "分散実行の検証", null, keys(12),
                shard -> {
                    processed.incrementAndGet();
                    return ShardOutcome.rows(Integer.parseInt(shard.shardKey.substring(1)));
                });

        try {
            assertTrue(result.success());
            assertEquals(12, result.doneShards);
            assertEquals(12, processed.get());

            // 1 + 2 + ... + 12 = 78
            assertEquals(78, result.totalRows);

            var job = cluster.getJob(result.jobId);
            assertEquals(Codes.JobDone, job.status);
            assertEquals(0, new BigDecimal("100").compareTo(job.progressRate()));
        } finally {
            cluster.control().execute("DELETE FROM dbo.t_job WHERE JobId = @Id;", p("@Id", result.jobId));
        }
    }

    @Test
    void 失敗したシャードは記録され他のシャードは続行する() {
        var cluster = cluster();
        var runner = new DistributedJobRunner(cluster);

        var result = runner.createAndRun("TEST_FAIL", "失敗の扱いの検証", null, keys(6),
                shard -> {
                    if (shard.shardKey.equals("K3")) throw new IllegalStateException("わざと失敗させる");
                    return ShardOutcome.rows(1);
                });

        try {
            assertFalse(result.success());
            assertEquals(5, result.doneShards);
            assertEquals(1, result.failedShards);

            var job = cluster.getJob(result.jobId);
            assertEquals(Codes.JobFailed, job.status);

            var failed = job.shards.stream().filter(s -> Codes.ShardFailed.equals(s.status)).toList();
            assertEquals(1, failed.size());
            assertTrue(failed.get(0).errorMessage.contains("わざと失敗"));

            // 失敗した分だけ待機に戻せる
            assertEquals(1, cluster.retryFailedShards(result.jobId));
        } finally {
            cluster.control().execute("DELETE FROM dbo.t_job WHERE JobId = @Id;", p("@Id", result.jobId));
        }
    }

    @Test
    void 中止したジョブの未処理シャードは対象なしになる() {
        var cluster = cluster();

        var jobId = cluster.createJob("TEST_CANCEL", "中止の検証", null, keys(4));

        try {
            // 1 件だけ処理してから中止する
            var shard = cluster.tryPickShard(jobId);
            cluster.completeShard(shard.shardId, 1, 1);

            cluster.cancelJob(jobId);

            var job = cluster.getJob(jobId);
            assertEquals(Codes.JobCanceled, job.status);
            assertEquals(3, job.shards.stream().filter(s -> Codes.ShardSkipped.equals(s.status)).count());
            assertNull(cluster.tryPickShard(jobId));
        } finally {
            cluster.control().execute("DELETE FROM dbo.t_job WHERE JobId = @Id;", p("@Id", jobId));
        }
    }

    @Test
    void ノードは生存通知が途絶えると停止扱いになる() {
        // 他のテストが使うノード行と混ざらないよう、このテスト専用の名前を使う
        var nodeId = ("TEST-NODE-" + UUID.randomUUID().toString().replace("-", "")).substring(0, 40);
        var cluster = new ClusterService(G9bControlDb.settings(), nodeId);
        G9bControlDb.assertSafe(cluster);

        try {
            cluster.registerNode();
            assertEquals(Codes.NodeOnline,
                    cluster.listNodes().stream().filter(n -> n.nodeId.equals(nodeId)).findFirst().orElseThrow().status);

            // すべてのノードを停止扱いにする。
            // DATETIME2(0) は秒に丸められるため、登録直後の経過秒は -1 にも 0 にもなる。
            // 境界で揺れないよう、十分に小さい値を渡す。
            cluster.markStaleNodesOffline(-10);
            assertEquals(Codes.NodeOffline,
                    cluster.listNodes().stream().filter(n -> n.nodeId.equals(nodeId)).findFirst().orElseThrow().status);

            // 通知を出すと元に戻る
            cluster.heartbeat();
            assertEquals(Codes.NodeOnline,
                    cluster.listNodes().stream().filter(n -> n.nodeId.equals(nodeId)).findFirst().orElseThrow().status);
        } finally {
            cluster.control().execute("DELETE FROM dbo.t_cluster_node WHERE NodeId = @Id;", p("@Id", nodeId));
        }
    }

    @Test
    void 処理する対象が無いジョブは作れない() {
        var cluster = cluster();

        assertThrows(BusinessException.class,
                () -> cluster.createJob("TEST_EMPTY", "空のジョブ", null, List.of()));
    }

    /*--- 移植で足した確認 ---*/

    @Test
    void ノード名を省略するとマシン名とプロセスIDになる() {
        var cluster = cluster();
        assertEquals(ClusterService.machineName() + ":" + ProcessHandle.current().pid(), cluster.nodeId());
        assertTrue(cluster.maxParallel() >= 2 && cluster.maxParallel() <= 8 || G9bControlDb.settings().clusterMaxParallel > 0);
    }

    @Test
    void 分割の規則とジョブの一覧とログが読める() {
        var cluster = cluster();
        var rules = cluster.listShardRules();
        assertEquals(6, rules.size());
        assertEquals("会社ごと", cluster.getShardRule(Codes.JobConsolImport).splitByName());

        var jobId = cluster.createJob("TEST_LIST", "一覧の検証", "C001", keys(3), "tester", "{}");
        try {
            var filter = new kikan.core.models.JobFilter();
            filter.companyCode = "C001";
            var list = cluster.listJobs(filter);
            assertTrue(list.stream().anyMatch(j -> j.jobId == jobId));
            filter.status = Codes.JobDone;
            assertTrue(cluster.listJobs(filter).stream().noneMatch(j -> j.jobId == jobId));

            cluster.startJob(jobId);
            var job = cluster.refreshJobStatus(jobId);
            assertEquals(Codes.JobQueued, job.status);   // シャードが 1 件も動いていなければ待機のまま
            assertEquals(3, job.shards.size());
            assertEquals("tester", job.requestedBy);

            cluster.setJobError(jobId, "エラーの検証");
            assertEquals(Codes.JobFailed, cluster.getJob(jobId).status);

            var logs = cluster.listLogs(jobId);
            assertTrue(logs.stream().anyMatch(l -> l.message.equals("ジョブを作成しました。シャード 3 件")));
        } finally {
            cluster.control().execute("DELETE FROM dbo.t_job WHERE JobId = @Id;", p("@Id", jobId));
        }
    }

    @Test
    void 古いジョブは30日を過ぎると消える() {
        var cluster = cluster();
        var jobId = cluster.createJob("TEST_PURGE", "削除の検証", null, keys(1));
        cluster.control().execute("UPDATE dbo.t_job SET Status = N'DONE', FinishedAt = DATEADD(DAY, -40, SYSDATETIME()) WHERE JobId = @Id;",
                p("@Id", jobId));

        assertTrue(cluster.purgeOldJobs() >= 1);
        assertNull(cluster.getJob(jobId));
    }

    /*================================================================
     * データベースに依存しない計算 (GroupModelTests)
     *==============================================================*/

    @Test
    void ジョブの進み具合は完了と失敗の合計で決まる() {
        var job = new Job();
        job.totalShards = 10;
        job.doneShards = 6;
        job.failedShards = 2;
        assertEquals(0, new BigDecimal("80").compareTo(job.progressRate()));

        assertFalse(jobWith(Codes.JobRunning).isFinished());
        assertTrue(jobWith(Codes.JobDone).isFinished());
        assertTrue(jobWith(Codes.JobFailed).isFinished());
        assertTrue(jobWith(Codes.JobCanceled).isFinished());
    }

    @Test
    void シャードが0件のジョブは進捗0で割り算しない() {
        var job = new Job();
        job.totalShards = 0;
        job.doneShards = 0;
        assertEquals(0, BigDecimal.ZERO.compareTo(job.progressRate()));
    }

    private static Job jobWith(String status) {
        var j = new Job();
        j.status = status;
        return j;
    }

    @Test
    void 実行結果のまとめはCと同じ書式() {
        var r = new JobRunResult();
        r.doneShards = 5;
        r.failedShards = 1;
        r.skippedShards = 2;
        r.totalRows = 12345;
        r.elapsedMs = 1250;
        assertEquals("完了 5 件 / 失敗 1 件 / 対象なし 2 件 / 12,345 行 / 1.3 秒", r.summary());
    }
}
