package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Project;
import kikan.core.models.ProjectFilter;
import kikan.core.models.ProjectProgress;
import kikan.core.models.ProjectRevenue;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 出来高査定。月ごとに累計の進捗率と出来高金額を確定する。
 * 工事進行基準の工事は、確定した進捗率をもとに当期の収益と原価を計上する。
 */
public final class ProjectProgressView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final DataGridView revenueGrid = Ui.grid();
    private final ComboBox project = Ui.combo(300);
    private final TextBox period = Ui.text(90);
    private final JLabel summary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    private List<ProjectProgress> rows = new ArrayList<>();
    private List<ProjectRevenue> revenues = new ArrayList<>();

    public ProjectProgressView(Session session) {
        super(session);
        var header = Ui.pageHeader("出来高査定",
                "月ごとに累計の出来高を査定して確定します。工事進行基準の工事は、確定した進捗率から当期の収益と原価を計上できます。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        add(filter, Ui.caption("工事"), x, 14); x += 40;
        project.onSelectedIndexChanged(this::reloadData);
        add(filter, project, x, 10); x += 312;

        add(filter, Ui.caption("対象年月"), x, 14); x += 66;
        period.setPlaceholderText("yyyyMM");
        period.setText(Fmt.d(LocalDate.now(), "yyyyMM"));
        add(filter, period, x, 10); x += 102;

        var search = Ui.primaryButton("表示", 80);
        search.addActionListener(e -> reloadData());
        Win.add(filter, search, x, 9);

        var card = Ui.card("出来高査定");
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("Period", "対象年月", 96),
                Ui.col("Project", "工事", 300),
                Ui.col("Date", "査定日", 96),
                Ui.col("Rate", "出来高率", 84, true),
                Ui.moneyCol("Cumulative", "累計出来高 (税抜)", 136),
                Ui.moneyCol("Monthly", "当月出来高", 124),
                Ui.col("AssessedBy", "査定者", 110),
                Ui.col("Status", "状態", 72),
                Ui.col("Remarks", "備考", 200));
        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) edit(); });
        card.add(grid);

        var revenueCard = Ui.card("工事進行基準の計上");
        revenueCard.dock(Dock.BOTTOM);
        revenueCard.height(190);
        revenueGrid.columns.addRange(
                Ui.col("Period", "年度・期", 110),
                Ui.col("Project", "工事", 300),
                Ui.col("Rate", "進捗率", 84, true),
                Ui.moneyCol("Revenue", "計上収益", 130),
                Ui.moneyCol("Cost", "計上原価", 130),
                Ui.moneyCol("Profit", "利益", 120),
                Ui.col("Journal", "仕訳", 130),
                Ui.col("Status", "状態", 80));
        revenueCard.add(revenueGrid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("査定を作成", 110);
        newBtn.addActionListener(e -> newProgress());

        var editBtn = Ui.normalButton("編集", 80);
        editBtn.addActionListener(e -> edit());

        var fixBtn = Ui.normalButton("確定", 80);
        fixBtn.addActionListener(e -> fixProgress());

        var revenueBtn = Ui.normalButton("収益を計上", 110);
        revenueBtn.addActionListener(e -> postRevenue());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> delete());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, editBtn, fixBtn, revenueBtn, deleteBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(560).back(Ui.Surface);
        Win.add(right, summary, 0, 14);

        bottom.add(flow);
        bottom.add(right);
        // 狭い窓 (メイン画面の最小幅) では集計を下へ回して、ボタンと重ならないようにする
        G6Layout.wrapRight(bottom, flow, right, 560, 40);

        add(card);
        add(bottom);
        add(revenueCard);
        add(filter);
        add(header);
    }

    private static void add(WPanel parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    @Override
    public void reloadData() {
        if (project.itemCount() == 0) {
            project.addItems("すべて");
            var f = new ProjectFilter();
            f.activeOnly = true;
            for (var p : session.projects.search(f))
                project.addItems(p);
            // C# と同じく、ここで SelectedIndexChanged が起きて reloadData が入れ子で走る
            project.setSelectedIndex(0);
        }

        var projectId = project.getSelectedItem() instanceof Project p ? p.projectId : null;

        rows = session.projectBudget.listProgress(projectId, null);
        grid.rows.clear();

        for (var g : rows) {
            var i = grid.rows.add(
                    g.periodText(), g.projectCode + " " + g.projectName, Fmt.d(g.assessmentDate, "yyyy/MM/dd"),
                    Fmt.n(g.progressRate, "0.##") + "%", g.assessedAmount, g.monthlyAmount(),
                    g.assessedByName == null ? "" : g.assessedByName, g.statusName(), g.remarks == null ? "" : g.remarks);
            grid.rows.get(i).tag = g.progressId;

            grid.rows.get(i).cells("Status").style().foreColor = g.isFixed() ? Ui.Accent : Ui.Warning;
        }
        grid.refresh();

        revenues = session.projectBudget.listRevenue(projectId, null);
        revenueGrid.rows.clear();

        for (var r : revenues) {
            var i = revenueGrid.rows.add(
                    r.fiscalYear + "年度 第" + r.periodNo + "期", r.projectCode + " " + r.projectName,
                    Fmt.n(r.recognizedRate, "0.##") + "%", r.revenueAmount, r.costAmount, r.grossProfit(),
                    r.journalNo == null ? "" : r.journalNo, r.statusName());
            revenueGrid.rows.get(i).tag = r.projectRevenueId;

            if (r.grossProfit().signum() < 0) revenueGrid.rows.get(i).cells("Profit").style().foreColor = Ui.Danger;
        }
        revenueGrid.refresh();

        var fixedCount = rows.stream().filter(ProjectProgress::isFixed).count();
        summary.setText("査定 " + rows.size() + " 件 (確定 " + fixedCount + ")   "
                + "収益計上 " + revenues.size() + " 件 / " + Fmt.n0(Dec.sum(revenues, r -> r.revenueAmount)) + " 円");
    }

    private ProjectProgress selected() {
        if (!(grid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の査定を選択してください。");
            return null;
        }
        return rows.stream().filter(r -> r.progressId == id).findFirst().orElse(null);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void newProgress() {
        if (!(project.getSelectedItem() instanceof Project p)) {
            Ui.warn(this, "対象の工事を選んでください。");
            return;
        }

        var ym = period.getText().strip();
        if (ym.length() != 6 || !isInt(ym)) {
            Ui.warn(this, "対象年月を yyyyMM の形式で入力してください。");
            return;
        }

        run(() -> {
            var progress = session.projectBudget.createProgress(p.projectId, ym);
            var f = new ProgressEditForm(session, p, progress);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private static boolean isInt(String s) {
        try {
            Integer.parseInt(s);
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private void edit() {
        var row = selected();
        if (row == null) return;

        if (row.isFixed()) {
            Ui.warn(this, "確定した査定は編集できません。");
            return;
        }

        run(() -> {
            var p = session.projects.get(row.projectId, false);
            if (p == null) {
                Ui.warn(this, "工事が見つかりません。");
                return;
            }

            var f = new ProgressEditForm(session, p, row);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void fixProgress() {
        var row = selected();
        if (row == null) return;

        if (row.isFixed()) {
            Ui.warn(this, "この査定は既に確定しています。");
            return;
        }

        if (!Ui.confirm(this,
                row.periodText() + " の出来高 " + Fmt.n(row.progressRate, "0.##") + "% (" + Fmt.n0(row.assessedAmount) + " 円) を確定します。"
                        + "\r\n" + "確定後は編集できません。よろしいですか?")) return;

        run(() -> {
            session.projectBudget.fixProgress(session.currentUser(), row.progressId);
            reloadData();
        });
    }

    private void postRevenue() {
        var row = selected();
        if (row == null) return;

        if (!row.isFixed()) {
            Ui.warn(this, "確定した査定からのみ収益を計上できます。");
            return;
        }

        run(() -> {
            var p = session.projects.get(row.projectId, false);
            if (p == null) {
                Ui.warn(this, "工事が見つかりません。");
                return;
            }

            if (!p.isPercentage()) {
                Ui.warn(this, "この工事は工事完成基準です。完成時に完成工事振替を行ってください。");
                return;
            }

            var fp = session.master.findPeriodByDate(row.assessmentDate);
            if (fp == null) {
                Ui.warn(this, "査定日を含む会計期間が登録されていません。");
                return;
            }

            var revenue = session.projectBudget.calculateRevenue(
                    row.projectId, fp.fiscalYear, fp.periodNo, row.progressRate);

            if (!Ui.confirm(this,
                    p.projectCode + " " + p.projectName + "\r\n"
                            + fp.fiscalYear + "年度 第" + fp.periodNo + "期 / 進捗 " + Fmt.n(row.progressRate, "0.##") + "%"
                            + "\r\n" + "\r\n"
                            + "　計上収益 : " + Fmt.n0(revenue.revenueAmount) + " 円" + "\r\n"
                            + "　計上原価 : " + Fmt.n0(revenue.costAmount) + " 円" + "\r\n"
                            + "　利益     : " + Fmt.n0(revenue.revenueAmount.subtract(revenue.costAmount)) + " 円"
                            + "\r\n" + "\r\n"
                            + "この内容で仕訳を起票して転記します。よろしいですか?")) {
                return;
            }

            session.projectBudget.postRevenue(session.currentUser(), revenue, row.assessmentDate, true);
            reloadData();
            Ui.info(this, "収益と原価を計上しました。");
        });
    }

    private void delete() {
        var row = selected();
        if (row == null) return;
        if (!Ui.confirm(this, row.periodText() + " の査定を削除します。よろしいですか?")) return;

        run(() -> {
            session.projectBudget.deleteProgress(session.currentUser(), row.progressId);
            reloadData();
        });
    }

    /*--- テスト用 (ボタンの処理を呼ぶ) ---*/

    /** 工事を選ぶ。 */
    public void selectProject(int projectId) {
        for (var item : project.items())
            if (item instanceof Project p && p.projectId == projectId) project.setSelectedItem(item);
    }

    /** 査定の表で行を選ぶ。 */
    public void selectProgress(int progressId) {
        for (var r : grid.rows) {
            if (r.tag instanceof Integer id && id == progressId) {
                grid.selectRow(r.index());
                return;
            }
        }
    }

    /** 「確定」ボタン。 */
    public void clickFix() {
        fixProgress();
    }

    /** 「収益を計上」ボタン。 */
    public void clickPostRevenue() {
        postRevenue();
    }

    public DataGridView progressGrid() { return grid; }
    public DataGridView revenueGrid() { return revenueGrid; }
}
