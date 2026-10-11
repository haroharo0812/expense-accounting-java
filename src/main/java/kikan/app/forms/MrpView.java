package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.MrpRun;
import kikan.core.models.ProductionPlan;
import kikan.core.services.ClusterService;
import kikan.core.services.DistributedJobRunner;
import kikan.core.services.ShardOutcome;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 所要量計算 (MRP)。部品表を展開し、在庫と入荷予定を引いて
 * 足りない分を製造・購買・外注へ振り分ける。
 *
 * 品目が多いときは、品目をいくつかに分けて分散処理で流せる。
 */
public final class MrpView extends ViewBase {

    private final ComboBox plan = Ui.combo(320);
    private final DataGridView runs = Ui.grid();
    private final DataGridView results = Ui.grid();
    private final JCheckBox shortageOnly = new JCheckBox("手配が要るものだけ", true);
    private final JCheckBox distributed = new JCheckBox("分散処理で流す");
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel progress = Ui.label("", Ui.FontSub, Ui.TextSub);

    private List<ProductionPlan> plans = new ArrayList<>();
    private List<MrpRun> runRows = new ArrayList<>();
    private MrpRun current;

    public MrpView(Session session) {
        super(session);
        for (var c : new JCheckBox[] {shortageOnly, distributed}) {
            c.setFont(Ui.FontBase);
            c.setOpaque(false);
        }
        Win.size(progress, 420, 18);   // Java 版: 最小幅でも右端からはみ出さないよう C# の 500 から縮めた

        var header = Ui.pageHeader("所要量計算",
                "部品表を展開して、足りない分を製造・購買・外注へ振り分けます。品目が多いときは分散処理で流せます。");

        runs.columns.addRange(
                Ui.col("No", "実行番号", 130),
                Ui.col("Plan", "生産計画", 130),
                Ui.col("At", "実行日時", 140),
                Ui.col("By", "実行者", 100),
                Ui.col("Status", "状態", 80),
                Ui.col("Products", "品目数", 80, true),
                Ui.col("Shortage", "手配要", 80, true),
                Ui.col("Elapsed", "所要", 90, true),
                Ui.col("Job", "分散", 60));
        runs.onSelectionChanged(this::showResults);

        var top = Ui.card("実行履歴");
        top.dock(Dock.TOP);
        top.height(210);
        top.add(runs);

        results.columns.addRange(
                Ui.col("Level", "階層", 60, true),
                Ui.col("Product", "品目", 120),
                Ui.col("Name", "品名", 220),
                Ui.col("Due", "必要日", 100),
                Ui.col("Gross", "総所要", 100, true),
                Ui.col("OnHand", "在庫", 90, true),
                Ui.col("Scheduled", "入荷予定", 90, true),
                Ui.col("Safety", "安全在庫", 90, true),
                Ui.col("Net", "正味所要", 100, true),
                Ui.col("Order", "手配数量", 100, true),
                Ui.col("Source", "手配区分", 90),
                Ui.col("Start", "着手日", 100),
                Ui.col("Partner", "手配先", 160),
                Ui.col("Released", "手配", 70));

        var card = Ui.card("計算結果");
        card.dock(Dock.FILL);
        card.add(results);

        add(card);
        add(buildBottom());
        add(top);
        add(buildFilter());
        add(header);
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);

        var l = Ui.caption("生産計画");
        Win.add(panel, l, 0, 14);
        Win.add(panel, plan, 64, 10);
        plan.onSelectedIndexChanged(this::reloadData);

        shortageOnly.addItemListener(e -> showResults());
        Win.add(panel, shortageOnly, 400, 14);

        Win.add(panel, distributed, 550, 14);

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(70).back(Ui.Surface).padding(0, 8, 0, 0);

        var run = Ui.primaryButton("所要量を計算", 130);
        run.addActionListener(e -> runMrp());

        var release = Ui.normalButton("製造ロットを起こす", 150);
        release.addActionListener(e -> releaseMake());

        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> export());

        var x = 0;
        for (var b : new JButton[] {run, release, csv}) {
            Win.add(bottom, b, x, 4);
            x += Win.widthOf(b) + 8;
        }

        Win.add(bottom, progress, x + 12, 10);

        Win.add(bottom, summary, 0, 42);
        return bottom;
    }

    @Override
    public void reloadData() {
        if (plan.itemCount() == 0) {
            plans = new ArrayList<>(session.production.listPlans().stream()
                    .filter(p -> p.canRunMrp() || Codes.PlanClosed.equals(p.status)).toList());
            for (var p : plans) plan.addItems(p.planNo + "  " + p.title);
            if (!plans.isEmpty()) {
                plan.setSelectedIndex(0);
                return;   // 選択の変更で、もう一度ここへ来る (C# の SelectedIndexChanged と同じ)
            }
        }

        Integer planId = plan.getSelectedIndex() >= 0 && plan.getSelectedIndex() < plans.size()
                ? plans.get(plan.getSelectedIndex()).planId
                : null;

        runRows = session.production.listMrpRuns(planId);
        runs.rows.clear();

        for (var r : runRows) {
            var i = Ui.addRow(runs, r.runNo, r.planNo != null ? r.planNo : "", Fmt.d(r.runAt, "yyyy/MM/dd HH:mm"),
                    r.runByName != null ? r.runByName : "",
                    Codes.MrpDone.equals(r.status) ? "完了" : Codes.MrpFailed.equals(r.status) ? "失敗" : "実行中",
                    r.productCount, r.shortageCount, r.elapsedText(), r.isDistributed() ? "あり" : "");
            runs.rows.get(i).tag = r.mrpRunId;

            if (Codes.MrpFailed.equals(r.status)) runs.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
            if (r.shortageCount > 0) runs.rows.get(i).cells("Shortage").style().foreColor = Ui.Warning;
        }

        if (runs.rows.count() > 0) runs.rows.get(0).setSelected(true);
        showResults();

        summary.setText(plans.isEmpty()
                ? "確定した生産計画がありません。先に生産計画を作って確定してください。"
                : "実行履歴 " + runRows.size() + " 件");
    }

    private void showResults() {
        current = runs.currentTag() instanceof Integer id ? session.production.getMrpRun(id) : null;
        results.rows.clear();
        if (current == null) return;

        var rows = session.production.listMrpResults(current.mrpRunId, shortageOnly.isSelected());

        for (var r : rows) {
            var i = Ui.addRow(results, r.bomLevel, r.productCode, r.levelIndent() + (r.productName != null ? r.productName : ""),
                    Fmt.d(r.dueDate, "yyyy/MM/dd"),
                    Fmt.n0(r.grossQty), Fmt.n0(r.onHandQty), Fmt.n0(r.scheduledQty),
                    Fmt.n0(r.safetyQty), Fmt.n0(r.netQty), Fmt.n0(r.orderQty),
                    r.sourceTypeName(), r.startDate == null ? "" : Fmt.d(r.startDate, "yyyy/MM/dd"),
                    r.partnerName != null ? r.partnerName : "", r.isReleased ? "済" : "");

            if (r.isLate()) {
                results.rows.get(i).cells("Start").style().foreColor = Ui.Danger;
                results.rows.get(i).cells("Start").style().font = Ui.FontBold;
            }
            if (r.hasShortage()) results.rows.get(i).cells("Net").style().foreColor = Ui.Warning;
            if (r.isReleased) results.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }

        var late = rows.stream().filter(r -> r.isLate()).count();
        summary.setText(current.runNo + " ／ " + rows.size() + " 行 ／ 手配が要るもの " + current.shortageCount + " 件"
                + (late > 0 ? " ／ 着手日が過ぎているもの " + late + " 件" : "")
                + " ／ 所要 " + current.elapsedText());
    }

    /**
     * 所要量計算を実行する。
     * 「分散処理で流す」に印を付けると、品目をいくつかに分けてシャードにし、
     * この PC の空いている分だけ並行して処理する。
     */
    private void runMrp() {
        if (plan.getSelectedIndex() < 0 || plan.getSelectedIndex() >= plans.size()) {
            Ui.warn(this, "生産計画を選んでください。");
            return;
        }

        var p = plans.get(plan.getSelectedIndex());

        if (!distributed.isSelected()) {
            if (tryRun(() -> session.production.runMrp(session.currentUser(), p.planId)))
                reloadData();
            return;
        }

        /*--- 分散処理 : 品目をまとめてシャードにする ---*/
        run(() -> {
            var rule = session.cluster.getShardRule(Codes.JobMrp);
            var size = Math.max(1, rule != null ? rule.maxShardSize : 20);

            var products = session.production.getPlan(p.planId).lines.stream()
                    .map(l -> l.productCode).distinct().toList();

            var shards = new ArrayList<ClusterService.KeyLabel>();
            for (int start = 0; start < products.size(); start += size) {
                int end = Math.min(products.size(), start + size);
                shards.add(new ClusterService.KeyLabel(String.join(",", products.subList(start, end)),
                        "品目 " + (start + 1) + "〜" + end));
            }

            var runner = new DistributedJobRunner(session.cluster);
            runner.progress = (done, total, label) -> updateProgress("所要量計算 " + done + "/" + total + " : " + label);

            var result = runner.createAndRun(
                    Codes.JobMrp, p.planNo + " 所要量計算", null, shards,
                    shard -> {
                        var codes = Arrays.stream(shard.shardKey.split(",")).filter(s -> !s.isEmpty()).toList();
                        var r = session.production.runMrp(session.currentUser(), p.planId, shard.jobId, codes);
                        return ShardOutcome.rows(r.results.size());
                    },
                    session.currentUser().loginId, null);

            updateProgress(result.summary());
        });

        reloadData();
    }

    private void releaseMake() {
        if (current == null) {
            Ui.warn(this, "計算結果を選んでください。");
            return;
        }
        var r = current;

        var dept = session.currentUser().deptCode;
        if (!Ui.confirm(this, "自社製造の手配が必要な品目について、製造ロットを起こします。\n"
                + "部門 : " + dept)) return;

        var n = new int[1];
        if (tryRun(() -> n[0] = session.production.releaseMakeOrders(session.currentUser(), r.mrpRunId, dept))) {
            Ui.info(this, "製造ロットを " + n[0] + " 件作成しました。\n「製造ロット」の画面で確認してください。");
            reloadData();
        }
    }

    private void export() {
        if (results.rows.count() == 0) {
            Ui.warn(this, "出力するデータがありません。");
            return;
        }

        Path file = FileDialogs.save(this, null, "CSV ファイル (*.csv)|*.csv",
                "所要量計算_" + Fmt.d(LocalDate.now(), "yyyyMMdd") + ".csv", (String) null);
        if (file == null) return;

        run(() -> Ui.exportGridToCsv(results, file));
        Ui.info(this, "CSV を出力しました。" + System.lineSeparator() + file);
    }

    private void updateProgress(String text) {
        if (SwingUtilities.isEventDispatchThread()) progress.setText(text);
        else SwingUtilities.invokeLater(() -> progress.setText(text));
    }
}
