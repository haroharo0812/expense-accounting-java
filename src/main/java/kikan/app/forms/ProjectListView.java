package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Partner;
import kikan.core.models.Project;
import kikan.core.models.ProjectFilter;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 工事マスタ。工事の登録と、実行予算・JV・完成工事振替の入口。
 */
public final class ProjectListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox status = Ui.combo(120);
    private final ComboBox partner = Ui.combo(200);
    private final TextBox keyword = Ui.text(180);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Project> rows = new ArrayList<>();

    public ProjectListView(Session session) {
        super(session);
        var header = Ui.pageHeader("工事マスタ",
                "工事を登録し、実行予算・JV の構成を設定します。原価は発注・経費・工数・配賦から工事別に集まります。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        add(filter, Ui.caption("状態"), x, 14); x += 40;
        status.addItems("すべて", "計画", "受注", "施工中", "完成", "精算済", "中止");
        status.setSelectedIndex(0);
        status.onSelectedIndexChanged(this::reloadData);
        add(filter, status, x, 10); x += 132;

        add(filter, Ui.caption("発注者"), x, 14); x += 52;
        add(filter, partner, x, 10); x += 212;

        add(filter, Ui.caption("キーワード"), x, 14); x += 70;
        keyword.setPlaceholderText("工事名・工事番号");
        keyword.onEnter(this::reloadData);
        add(filter, keyword, x, 10); x += 192;

        var search = Ui.primaryButton("検索", 80);
        search.addActionListener(e -> reloadData());
        Win.add(filter, search, x, 9);

        var card = Ui.card();
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("Code", "工事番号", 110),
                Ui.col("Name", "工事名", 240),
                Ui.col("Partner", "発注者", 160),
                Ui.moneyCol("Contract", "請負金額 (税込)", 128),
                Ui.col("Method", "収益認識", 100),
                Ui.col("Period", "工期", 176),
                Ui.col("Manager", "工事責任者", 110),
                Ui.col("Jv", "JV", 90),
                Ui.col("Status", "状態", 70));
        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) edit(); });
        card.add(grid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("工事を登録", 110);
        newBtn.addActionListener(e -> newProject());

        var editBtn = Ui.normalButton("編集", 80);
        editBtn.addActionListener(e -> edit());

        var budgetBtn = Ui.normalButton("実行予算", 100);
        budgetBtn.addActionListener(e -> openBudget());

        var statusBtn = Ui.normalButton("状態を変更", 110);
        statusBtn.addActionListener(e -> changeStatus());

        var completeBtn = Ui.normalButton("完成工事振替", 130);
        completeBtn.addActionListener(e -> complete());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> delete());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, editBtn, budgetBtn, statusBtn, completeBtn, deleteBtn, csvBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(400).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);
        // 狭い窓 (メイン画面の最小幅) では集計を下へ回して、ボタンと重ならないようにする
        G6Layout.wrapRight(bottom, flow, right, 400, 40);

        add(card);
        add(bottom);
        add(filter);
        add(header);
    }

    private static void add(WPanel parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    private String selectedStatus() {
        return switch (status.getSelectedIndex()) {
            case 1 -> Codes.PjPlanned;
            case 2 -> Codes.PjOrdered;
            case 3 -> Codes.PjActive;
            case 4 -> Codes.PjDone;
            case 5 -> Codes.PjClosed;
            case 6 -> Codes.PjCanceled;
            default -> null;
        };
    }

    @Override
    public void reloadData() {
        if (partner.itemCount() == 0) {
            partner.addItems("すべて");
            for (var p : session.master.listPartners()) partner.addItems(p);
            partner.setSelectedIndex(0);
        }

        var f = new ProjectFilter();
        f.status = selectedStatus();
        f.partnerCode = partner.getSelectedItem() instanceof Partner p ? p.partnerCode : null;
        f.keyword = keyword.getText().strip();
        rows = session.projects.search(f);

        grid.rows.clear();
        for (var p : rows) {
            var period = p.startDate == null && p.endDate == null
                    ? ""
                    : Fmt.d(p.startDate, "yyyy/MM/dd") + " 〜 " + Fmt.d(p.endDate, "yyyy/MM/dd");

            var jv = p.isJv ? "JV " + Fmt.n(p.jvShareRate, "0.##") + "%" : "";

            var i = grid.rows.add(
                    p.projectCode, p.projectName, p.partnerName == null ? "" : p.partnerName, p.contractAmount,
                    p.recognitionName(), period, p.managerName == null ? "" : p.managerName, jv, p.statusName());
            grid.rows.get(i).tag = p.projectId;

            grid.rows.get(i).cells("Status").style().foreColor = switch (p.status) {
                case Codes.PjActive -> Ui.Warning;
                case Codes.PjDone, Codes.PjClosed -> Ui.Accent;
                case Codes.PjCanceled -> Ui.TextSub;
                case null, default -> Ui.TextMain;
            };
            if (p.isJv) grid.rows.get(i).cells("Jv").style().foreColor = Ui.Primary;
            if (!p.isActive) grid.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }
        grid.refresh();

        var active = rows.stream().filter(r -> Codes.PjOrdered.equals(r.status) || Codes.PjActive.equals(r.status)).toList();
        summary.setText(rows.size() + " 件   施工中・受注 " + active.size() + " 件 / 請負 "
                + Fmt.n0(Dec.sum(active, r -> r.contractAmount)) + " 円");
    }

    private Project selected() {
        if (!(grid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の工事を選択してください。");
            return null;
        }
        return rows.stream().filter(r -> r.projectId == id).findFirst().orElse(null);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void newProject() {
        run(() -> {
            var p = session.projects.createNew(session.currentUser());
            var f = new ProjectEditForm(session, p, true);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void edit() {
        var row = selected();
        if (row == null) return;

        run(() -> {
            var p = session.projects.get(row.projectId);
            if (p == null) {
                Ui.warn(this, "工事が見つかりません。");
                return;
            }

            var f = new ProjectEditForm(session, p, false);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void openBudget() {
        var row = selected();
        if (row == null) return;

        run(() -> {
            var f = new ProjectBudgetForm(session, row.projectId);
            f.showDialog(this);
            reloadData();
        });
    }

    private void changeStatus() {
        var row = selected();
        if (row == null) return;

        var next = switch (row.status) {
            case Codes.PjPlanned -> Codes.PjOrdered;
            case Codes.PjOrdered -> Codes.PjActive;
            case Codes.PjDone -> Codes.PjClosed;
            case null, default -> null;
        };

        if (next == null) {
            Ui.warn(this, Codes.PjActive.equals(row.status)
                    ? "施工中の工事は「完成工事振替」で完成にします。"
                    : "「" + row.statusName() + "」からは状態を進められません。");
            return;
        }

        if (!Ui.confirm(this,
                row.projectCode + " " + row.projectName + "\r\n"
                        + "「" + row.statusName() + "」→「" + Codes.projectStatusName(next) + "」に変更します。よろしいですか?")) return;

        run(() -> {
            session.projects.changeStatus(session.currentUser(), row.projectId, next, null);
            reloadData();
        });
    }

    private void complete() {
        var row = selected();
        if (row == null) return;

        if (Codes.PjDone.equals(row.status)) {
            if (!Ui.confirm(this,
                    row.projectCode + " は完成済みです。完成工事振替を取り消しますか?")) return;

            run(() -> {
                session.projects.cancelCompletion(session.currentUser(), row.projectId, "画面から取消");
                reloadData();
                Ui.info(this, "完成工事振替を取り消しました。");
            });
            return;
        }

        run(() -> {
            var cost = session.projects.getCost(row.projectId);

            if (!Ui.confirm(this,
                    row.projectCode + " " + row.projectName + " を完成にします。" + "\r\n" + "\r\n"
                            + "　実行予算 : " + (cost == null ? "" : Fmt.n0(cost.budgetAmount)) + " 円" + "\r\n"
                            + "　実際原価 : " + (cost == null ? "" : Fmt.n0(cost.actualCost)) + " 円" + "\r\n" + "\r\n"
                            + "未成工事支出金の残高を完成工事原価へ振り替え、仕訳を転記します。よろしいですか?")) {
                return;
            }

            session.projects.completeProject(session.currentUser(), row.projectId, LocalDate.now(), true);
            reloadData();
            Ui.info(this, "完成工事振替を行いました。");
        });
    }

    private void delete() {
        var row = selected();
        if (row == null) return;
        if (!Ui.confirm(this, row.projectCode + " " + row.projectName + " を削除します。よろしいですか?")) return;

        run(() -> {
            session.projects.delete(session.currentUser(), row.projectId);
            reloadData();
        });
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "工事一覧_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。" + "\r\n" + path);
    }

    /*--- テスト用 (ボタンの処理を呼ぶ) ---*/

    /** 表で工事を選ぶ。 */
    public void selectProject(int projectId) {
        for (var r : grid.rows) {
            if (r.tag instanceof Integer id && id == projectId) {
                grid.selectRow(r.index());
                return;
            }
        }
    }

    /** 「状態を変更」ボタン。 */
    public void clickChangeStatus() {
        changeStatus();
    }

    /** 「完成工事振替」ボタン。 */
    public void clickComplete() {
        complete();
    }

    /** 表の行数。 */
    public int rowCount() {
        return grid.rows.count();
    }
}
