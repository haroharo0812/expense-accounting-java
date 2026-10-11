package kikan.core.services;

import kikan.core.models.Codes;
import kikan.core.models.JobShard;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * シャードを取り出して処理する働き手。
 *
 * このクラス自身は「何をするか」を知らない。処理の中身は呼び出し側が
 * 渡す。1 つのジョブを複数のノードが同時に処理してよく、
 * 取り合いにはならない (ClusterService.tryPickShard が 1 件ずつ確保する)。
 *
 * 同じ PC の中では MaxParallel の数だけ並行して動かす。
 *
 * C# の CancellationToken は {@link AtomicBoolean} (true にすると止まる) で渡す。
 */
public final class DistributedJobRunner {
    private final ClusterService cluster;

    public DistributedJobRunner(ClusterService cluster) {
        this.cluster = cluster;
    }

    /** 進み具合の通知 (完了シャード数, 全シャード数, 直近のラベル)。C# の Action&lt;int, int, string&gt;。 */
    @FunctionalInterface
    public interface ProgressHandler {
        void accept(int done, int total, String label);
    }

    /** 進み具合の通知 (完了シャード数, 全シャード数, 直近のラベル)。 */
    public ProgressHandler progress;

    public JobRunResult run(int jobId, Function<JobShard, ShardOutcome> handler) {
        return run(jobId, handler, null, null);
    }

    public JobRunResult run(int jobId, Function<JobShard, ShardOutcome> handler, Integer maxParallel) {
        return run(jobId, handler, maxParallel, null);
    }

    /**
     * ジョブのシャードを、無くなるまで処理する。
     * handler はシャード 1 件を処理し、扱った行数を返す。
     * 例外を投げたシャードは失敗として記録し、他のシャードは続行する。
     */
    public JobRunResult run(int jobId, Function<JobShard, ShardOutcome> handler,
                            Integer maxParallel, AtomicBoolean cancel) {
        var parallel = Math.max(1, maxParallel != null ? maxParallel : cluster.maxParallel());
        var result = new JobRunResult();
        result.jobId = jobId;
        long watch = System.nanoTime();

        cluster.registerNode();
        cluster.startJob(jobId);
        cluster.heartbeat(Codes.NodeBusy);

        var job = cluster.getJob(jobId);
        var total = job != null ? job.totalShards : 0;
        var lockObj = new Object();
        var doneCount = new int[] {0};
        final var canceled = cancel != null ? cancel : new AtomicBoolean(false);

        var executor = Executors.newFixedThreadPool(parallel);
        try {
            var workers = new ArrayList<Future<?>>();
            for (var i = 0; i < parallel; i++) {
                workers.add(executor.submit(() -> {
                    while (!canceled.get()) {
                        JobShard shard;
                        synchronized (lockObj) {
                            shard = cluster.tryPickShard(jobId);
                        }
                        if (shard == null) break;

                        long sw = System.nanoTime();
                        try {
                            var outcome = handler.apply(shard);
                            int ms = (int) ((System.nanoTime() - sw) / 1_000_000);

                            var status = outcome.isEmpty() ? Codes.ShardSkipped : Codes.ShardDone;
                            cluster.completeShard(shard.shardId, outcome.rowCount(), ms, status);

                            synchronized (lockObj) {
                                if (outcome.isEmpty()) result.skippedShards++;
                                else result.doneShards++;
                                result.totalRows += outcome.rowCount();
                                doneCount[0]++;
                                if (progress != null) progress.accept(doneCount[0], total, shard.label());
                            }
                        } catch (Exception ex) {
                            int ms = (int) ((System.nanoTime() - sw) / 1_000_000);
                            cluster.failShard(shard.shardId, message(ex), ms);
                            cluster.log(jobId, shard.shardId, "ERROR", shard.label() + " : " + message(ex));

                            synchronized (lockObj) {
                                result.failedShards++;
                                result.errors.add(shard.label() + " : " + message(ex));
                                doneCount[0]++;
                                if (progress != null) progress.accept(doneCount[0], total, shard.label());
                            }
                        }
                    }
                }));
            }

            var errors = new ArrayList<Throwable>();
            for (var w : workers) {
                try {
                    w.get();
                } catch (ExecutionException ex) {
                    errors.add(ex.getCause() != null ? ex.getCause() : ex);
                } catch (CancellationException ex) {
                    // 中断は下でまとめて記録する
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    canceled.set(true);
                }
            }

            if (canceled.get()) {
                cluster.log(jobId, null, "WARN", "処理を中断しました。");
            }
            for (var inner : errors) {
                result.errors.add(message(inner));
                cluster.log(jobId, null, "ERROR", message(inner));
            }
        } finally {
            executor.shutdownNow();
            result.elapsedMs = (int) ((System.nanoTime() - watch) / 1_000_000);
            cluster.refreshJobStatus(jobId);
            cluster.heartbeat(Codes.NodeOnline);
            cluster.log(jobId, null, result.success() ? "INFO" : "WARN",
                    "このノードの処理を終えました。" + result.summary());
        }

        return result;
    }

    private static String message(Throwable ex) {
        return ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
    }

    public JobRunResult createAndRun(String jobType, String title, String companyCode,
                                     List<ClusterService.KeyLabel> keys,
                                     Function<JobShard, ShardOutcome> handler) {
        return createAndRun(jobType, title, companyCode, keys, handler, null, null, null);
    }

    public JobRunResult createAndRun(String jobType, String title, String companyCode,
                                     List<ClusterService.KeyLabel> keys,
                                     Function<JobShard, ShardOutcome> handler,
                                     String requestedBy, Integer maxParallel) {
        return createAndRun(jobType, title, companyCode, keys, handler, requestedBy, maxParallel, null);
    }

    /**
     * ジョブを作って、そのまま実行する。
     * 1 回で済ませたい呼び出し側のための短縮形。
     */
    public JobRunResult createAndRun(String jobType, String title, String companyCode,
                                     List<ClusterService.KeyLabel> keys,
                                     Function<JobShard, ShardOutcome> handler,
                                     String requestedBy, Integer maxParallel,
                                     AtomicBoolean cancel) {
        var jobId = cluster.createJob(jobType, title, companyCode, keys, requestedBy);
        return run(jobId, handler, maxParallel, cancel);
    }
}
