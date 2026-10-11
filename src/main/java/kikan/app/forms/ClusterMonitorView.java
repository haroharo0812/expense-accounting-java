package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Job;
import kikan.core.models.JobFilter;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import javax.swing.Timer;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/**
 * 分散処理モニタ。
 *
 * 重い集計は「シャード」という単位に切って統制データベースに並べ、
 * 処理する側 (ノード) が 1 件ずつ取り出して片づける。
 * この画面では、いま動いているノードと、ジョブの進み具合を見る。
 *
 * ノードは別プロセス・別 PC でもよい。同じジョブを別の PC で開けば、
 * そのまま分担して処理が進む。
 */
public final class ClusterMonitorView extends ViewBase {
    private final DataGridView nodes = Ui.grid();
    private final DataGridView jobs = Ui.grid();
    private final DataGridView shards = Ui.grid();
    private final DataGridView rules = Ui.grid();
    private final DataGridView logs = Ui.grid();
    private final ComboBox status = Ui.combo(120);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel thisNode = Ui.label("", Ui.FontSub, Ui.TextSub);
    private final Timer timer = new Timer(3000, e -> refreshQuiet());
    private final JCheckBox auto = new JCheckBox("自動更新", false);

    private kikan.app.win.WPanel nodeCard;
    private kikan.app.win.WPanel detailCard;

    private List<Job> jobRows = new ArrayList<>();

    public ClusterMonitorView(Session session) {
        super(session);
        var header = Ui.pageHeader("分散処理モニタ",
                "重い集計をシャードに分けて、複数のノードで手分けして処理します。ノードは別の PC でも構いません。");

        /*--- ノード ---*/
        nodes.columns.addRange(
                Ui.col("Node", "ノード", 200),
                Ui.col("Machine", "マシン", 140),
                Ui.col("User", "利用者", 120),
                Ui.col("Par", "同時処理数", 110, true),
                Ui.col("Status", "状態", 80),
                Ui.col("Done", "処理済", 80, true),
                Ui.col("Heartbeat", "最終通知", 160));

        nodeCard = Ui.card("ノード (処理を実行しているプロセス)");
        Win.dock(nodeCard, Dock.TOP);
        Win.height(nodeCard, 190);
        nodeCard.add(nodes);

        /*--- ジョブ ---*/
        jobs.columns.addRange(
                Ui.col("Id", "番号", 60, true),
                Ui.col("Type", "種類", 140),
                Ui.col("Title", "内容", 280),
                Ui.col("Status", "状態", 80),
                Ui.col("Progress", "進捗", 120),
                Ui.col("Rows", "処理行数", 110, true),
                Ui.col("Elapsed", "所要", 90, true),
                Ui.col("By", "実行者", 100),
                Ui.col("Queued", "受付", 140));
        jobs.onSelectionChanged(this::showDetail);

        var jobCard = Ui.card("ジョブ");
        Win.dock(jobCard, Dock.FILL);
        jobCard.add(jobs);

        /*--- 明細 ---*/
        shards.columns.addRange(
                Ui.col("No", "No", 50, true),
                Ui.col("Label", "対象", 240),
                Ui.col("Status", "状態", 80),
                Ui.col("Node", "処理したノード", 180),
                Ui.col("Rows", "行数", 90, true),
                Ui.col("Ms", "所要(ms)", 90, true),
                Ui.col("Error", "エラー", 320));

        rules.columns.addRange(
                Ui.col("Type", "ジョブ種別", 150),
                Ui.col("Name", "内容", 240),
                Ui.col("Split", "分割の軸", 110),
                Ui.col("Size", "1シャードの単位数", 130, true),
                Ui.col("Par", "既定の並列数", 110, true),
                Ui.col("Desc", "説明", 320));

        logs.columns.addRange(
                Ui.col("At", "日時", 150),
                Ui.col("Level", "区分", 70),
                Ui.col("Node", "ノード", 180),
                Ui.col("Message", "メッセージ", 600));

        var tabs = new JTabbedPane();
        Win.dock(tabs, Dock.FILL);
        tabs.setFont(Ui.FontBase);
        tabs.addTab("シャード", tab(shards));
        tabs.addTab("実行ログ", tab(logs));
        tabs.addTab("分割の規則", tab(rules));

        detailCard = Ui.card("内訳");
        Win.dock(detailCard, Dock.BOTTOM);
        Win.height(detailCard, 300);
        detailCard.add(tabs);

        add(jobCard);
        add(buildBottom());
        add(detailCard);
        add(nodeCard);
        add(buildFilter());
        add(header);
    }

    /** 幅に合わせて組み替える処理 (doLayout の前に呼ぶ)。 */
    private final java.util.List<java.util.function.IntConsumer> relayouts = new java.util.ArrayList<>();

    @Override
    public void doLayout() {
        var in = getInsets();
        if (relayouts != null) for (var r : relayouts) r.accept(getWidth() - in.left - in.right);
        /* 高さが足りないとき (メイン画面が最小のとき) は、上の段を縮めて下の一覧が見えるようにする */
        if (relayouts != null) {
            int h = getHeight() - in.top - in.bottom;
            G9bLayout.setHeight(nodeCard, G9bLayout.scale(h, 578, 125, 828, 190));
            G9bLayout.setHeight(detailCard, G9bLayout.scale(h, 578, 155, 828, 300));
        }
        super.doLayout();
    }

    /** 画面から外れたら自動更新を止める (C# の Disposed で Timer を捨てる)。 */
    @Override
    public void removeNotify() {
        timer.stop();
        super.removeNotify();
    }

    private static WPanel tab(JComponent content) {
        var page = new WPanel().back(Color.WHITE).padding(6, 6, 6, 6);
        Win.dock(content, Dock.FILL);
        page.add(content);
        return page;
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);

        var l = Ui.caption("状態");
        Win.add(panel, l, 0, 14);

        status.addItems("すべて", "待機", "実行中", "完了", "失敗あり", "中止");
        status.setSelectedIndex(0);
        status.onSelectedIndexChanged(this::reloadData);
        Win.add(panel, status, 40, 10);

        Win.add(panel, thisNode, 190, 15);

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var refresh = Ui.primaryButton("更新", 90);
        refresh.addActionListener(e -> reloadData());

        var resume = Ui.normalButton("残りを処理", 110);
        resume.addActionListener(e -> resumeJob());

        var retry = Ui.normalButton("失敗を再実行", 120);
        retry.addActionListener(e -> retryFailed());

        var cancel = Ui.dangerButton("中止", 90);
        cancel.addActionListener(e -> cancelJob());

        var purge = Ui.normalButton("古い記録を削除", 130);
        purge.addActionListener(e -> purge());

        auto.setFont(Ui.FontBase);
        auto.setOpaque(false);
        auto.addItemListener(e -> {
            if (auto.isSelected()) timer.start();
            else timer.stop();
        });

        var x = 0;
        for (var b : new JComponent[] {refresh, resume, retry, cancel, purge}) {
            Win.add(bottom, b, x, 6);
            x += Win.widthOf(b) + 8;
        }

        Win.add(bottom, auto, x + 8, 14);

        Win.add(bottom, summary, x + 100, 14);

        /* C# 版の不具合を修正: 狭い画面では集計の文が右にはみ出していた。収まらないときは 2 段目へ移す */
        final var sx = x + 100;
        relayouts.add(width -> {
                boolean one = sx + Math.max(260, summary.getPreferredSize().width) <= width;
                G9bLayout.moveTo(summary, one ? sx : 0, one ? 14 : 50);
                int h = one ? 48 : 72;
                if (Win.heightOf(bottom) != h) Win.height(bottom, h);
        });
        return bottom;
    }

    @Override
    public void reloadData() {
        session.cluster.markStaleNodesOffline();
        refreshQuiet();
    }

    private void refreshQuiet() {
        try {
            /*--- ノード ---*/
            nodes.rows.clear();
            for (var n : session.cluster.listNodes()) {
                var i = Ui.addRow(nodes, n.nodeId, n.machineName, n.userName != null ? n.userName : "",
                        n.maxParallel, n.statusName(), n.doneShards,
                        Fmt.d(n.lastHeartbeat, "yyyy/MM/dd HH:mm:ss"));

                nodes.rows.get(i).cells("Status").style().foreColor = switch (n.status) {
                    case Codes.NodeBusy -> Ui.Primary;
                    case Codes.NodeOnline -> Ui.Accent;
                    default -> Ui.TextSub;
                };
                if (n.nodeId.equals(session.cluster.nodeId()))
                    nodes.rows.get(i).cells("Node").style().font = Ui.FontBold;
            }
            nodes.refresh();

            thisNode.setText("この PC のノード : " + session.cluster.nodeId() + " ／ 同時処理数 " + session.cluster.maxParallel());

            /*--- ジョブ ---*/
            var filter = new JobFilter();
            filter.status = selectedStatus();
            filter.maxRows = 200;
            jobRows = session.cluster.listJobs(filter);

            var keep = jobs.currentTag() instanceof Integer id ? id : null;
            jobs.rows.clear();

            for (var j : jobRows) {
                var i = Ui.addRow(jobs, j.jobId, j.jobType, j.title, j.statusName(),
                        (j.doneShards + j.failedShards) + " / " + j.totalShards + "  (" + Fmt.n(j.progressRate(), "0.#") + "%)",
                        j.totalRows, j.elapsedText(), j.requestedBy != null ? j.requestedBy : "",
                        Fmt.d(j.queuedAt, "yyyy/MM/dd HH:mm"));
                jobs.rows.get(i).tag = j.jobId;

                jobs.rows.get(i).cells("Status").style().foreColor = switch (j.status) {
                    case Codes.JobDone -> Ui.Accent;
                    case Codes.JobFailed -> Ui.Danger;
                    case Codes.JobRunning -> Ui.Primary;
                    case Codes.JobCanceled -> Ui.TextSub;
                    default -> Ui.TextMain;
                };
            }
            jobs.refresh();

            if (keep != null) {
                for (var row : jobs.rows) {
                    if (row.tag instanceof Integer t && t.equals(keep)) {
                        jobs.selectRow(row.index());
                        break;
                    }
                }
            } else if (jobs.rows.count() > 0) {
                jobs.selectRow(0);
            }

            showDetail();
            loadRules();

            var running = jobRows.stream().filter(j -> Codes.JobRunning.equals(j.status)).count();
            var failed = jobRows.stream().filter(j -> Codes.JobFailed.equals(j.status)).count();
            summary.setText("ジョブ " + jobRows.size() + " 件 ／ 実行中 " + running + " 件 ／ 失敗あり " + failed + " 件");
        } catch (Exception ex) {
            summary.setText("統制データベースを読めません : " + ex.getMessage());
            summary.setForeground(Ui.Danger);
        }
    }

    private String selectedStatus() {
        return switch (status.getSelectedIndex()) {
            case 1 -> Codes.JobQueued;
            case 2 -> Codes.JobRunning;
            case 3 -> Codes.JobDone;
            case 4 -> Codes.JobFailed;
            case 5 -> Codes.JobCanceled;
            default -> null;
        };
    }

    private Job current() {
        return jobs.currentTag() instanceof Integer id
                ? jobRows.stream().filter(j -> j.jobId == id).findFirst().orElse(null)
                : null;
    }

    private void showDetail() {
        shards.rows.clear();
        logs.rows.clear();
        var job = current();
        if (job == null) return;

        for (var s : session.cluster.listShards(job.jobId)) {
            var i = Ui.addRow(shards, s.shardNo, s.label(), s.statusName(), s.nodeId != null ? s.nodeId : "",
                    s.rowCountValue, s.elapsedMs, s.errorMessage != null ? s.errorMessage : "");

            shards.rows.get(i).cells("Status").style().foreColor = switch (s.status) {
                case Codes.ShardDone -> Ui.Accent;
                case Codes.ShardFailed -> Ui.Danger;
                case Codes.ShardRunning -> Ui.Primary;
                default -> Ui.TextSub;
            };
        }
        shards.refresh();

        for (var l : session.cluster.listLogs(job.jobId)) {
            var i = Ui.addRow(logs, Fmt.d(l.loggedAt, "yyyy/MM/dd HH:mm:ss"),
                    l.level, l.nodeId != null ? l.nodeId : "", l.message);

            logs.rows.get(i).cells("Level").style().foreColor = switch (l.level) {
                case "ERROR" -> Ui.Danger;
                case "WARN" -> Ui.Warning;
                default -> Ui.TextSub;
            };
        }
        logs.refresh();
    }

    private void loadRules() {
        if (rules.rows.count() > 0) return;

        for (var r : session.cluster.listShardRules()) {
            Ui.addRow(rules, r.jobType, r.jobName, r.splitByName(),
                    r.maxShardSize, r.defaultParallel, r.description != null ? r.description : "");
        }
        rules.refresh();
    }

    /**
     * 待機中のシャードが残っているジョブを、この PC で引き受けて処理する。
     * 他の PC が同時に処理していても、同じシャードを二重に処理することはない。
     */
    private void resumeJob() {
        var job = current();
        if (job == null) {
            Ui.warn(this, "ジョブを選んでください。");
            return;
        }
        if (job.isFinished() && job.failedShards == 0) {
            Ui.info(this, "このジョブは既に終わっています。");
            return;
        }

        var nl = System.lineSeparator();
        Ui.warn(this,
                "この画面から処理できるのは、処理の中身をこのアプリが知っているジョブだけです。"
                        + nl
                        + "連結の取込は「連結パッケージ」、所要量計算は「所要量計算」の画面から実行してください。"
                        + nl + nl
                        + "この画面は、実行中の様子と失敗したシャードを確かめるためのものです。",
                "処理の再開について");
    }

    private void retryFailed() {
        var job = current();
        if (job == null) {
            Ui.warn(this, "ジョブを選んでください。");
            return;
        }
        if (job.failedShards == 0) {
            Ui.info(this, "失敗したシャードはありません。");
            return;
        }

        if (!Ui.confirm(this, "失敗した " + job.failedShards + " 件を待機に戻します。\n"
                + "元の画面からもう一度実行すると、戻した分だけが処理されます。")) return;

        int[] n = {0};
        if (tryRun(() -> n[0] = session.cluster.retryFailedShards(job.jobId))) {
            Ui.info(this, n[0] + " 件を待機に戻しました。");
            reloadData();
        }
    }

    private void cancelJob() {
        var job = current();
        if (job == null) {
            Ui.warn(this, "ジョブを選んでください。");
            return;
        }
        if (job.isFinished()) {
            Ui.info(this, "このジョブは既に終わっています。");
            return;
        }
        if (!Ui.confirm(this, "ジョブ " + job.jobId + " を中止します。\n未処理のシャードは「対象なし」になります。")) return;

        if (tryRun(() -> session.cluster.cancelJob(job.jobId))) reloadData();
    }

    private void purge() {
        if (!Ui.confirm(this, "30 日より前に終わったジョブの記録を削除します。")) return;

        int[] n = {0};
        if (tryRun(() -> n[0] = session.cluster.purgeOldJobs())) {
            Ui.info(this, n[0] + " 件を削除しました。");
            reloadData();
        }
    }

    /*--- テストから使う ---*/

    public DataGridView nodeGrid() { return nodes; }

    public DataGridView jobGrid() { return jobs; }

    public DataGridView shardGrid() { return shards; }

    public DataGridView logGrid() { return logs; }

    public DataGridView ruleGrid() { return rules; }

    public ComboBox statusBox() { return status; }

    public String summaryText() { return summary.getText(); }

    /** 失敗を再実行 (テストから使う)。 */
    public void retryFailedForTest() { retryFailed(); }

    /** 中止 (テストから使う)。 */
    public void cancelJobForTest() { cancelJob(); }

    /** 残りを処理 (テストから使う)。 */
    public void resumeJobForTest() { resumeJob(); }
}
