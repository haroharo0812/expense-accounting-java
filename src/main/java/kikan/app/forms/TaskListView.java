package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.TaskFilter;
import kikan.core.models.User;
import kikan.core.models.WorkTask;
import kikan.core.services.TaskService;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Container;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 作業依頼。担当者を割り当てて進捗を追う。
 * 「自分の担当」「自分が依頼したもの」を切り替えて見られる。
 */
public final class TaskListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox scope = Ui.combo(140);
    private final ComboBox status = Ui.combo(110);
    private final ComboBox priority = Ui.combo(90);
    private final TextBox keyword = Ui.text(130);
    private final JCheckBox openOnly = BulletinView.checkBox("未完了のみ");
    private final JCheckBox overdueOnly = BulletinView.checkBox("期限超過のみ");
    private final JLabel summary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel workload = Ui.label("", Ui.FontSub, Ui.TextSub);

    private List<WorkTask> rows = new ArrayList<>();

    public TaskListView(Session session) {
        super(session);
        openOnly.setSelected(true);

        var header = Ui.pageHeader("作業依頼",
                "作業を依頼し、担当者と期限を決めて進捗を追います。状態・進捗・担当の変更はすべて履歴に残ります。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8);
        filter.border(Ui.Border);

        // 最小の窓 (中の画面の幅 約 890) に収まるよう、C# 版より入力欄を少し狭め、2 つのチェックを縦に並べた
        var x = 14;
        add(filter, Ui.caption("表示"), x, 14); x += 40;
        scope.addItems("自分の担当", "自分が依頼", "自部門", "すべて");
        scope.setSelectedIndex(0);
        scope.onSelectedIndexChanged(this::reloadData);
        add(filter, scope, x, 10); x += 152;

        add(filter, Ui.caption("状態"), x, 14); x += 40;
        status.addItems("すべて", "新規", "担当割当", "対応中", "確認待ち", "完了", "終了", "取消");
        status.setSelectedIndex(0);
        status.onSelectedIndexChanged(this::reloadData);
        add(filter, status, x, 10); x += 122;

        add(filter, Ui.caption("優先度"), x, 14); x += 52;
        priority.addItems("すべて", "緊急", "高", "通常", "低");
        priority.setSelectedIndex(0);
        priority.onSelectedIndexChanged(this::reloadData);
        add(filter, priority, x, 10); x += 102;

        add(filter, Ui.caption("キーワード"), x, 14); x += 70;
        keyword.setPlaceholderText("件名・番号");
        keyword.onEnter(this::reloadData);
        add(filter, keyword, x, 10); x += 142;

        openOnly.addItemListener(e -> reloadData());
        add(filter, openOnly, x, 6);

        overdueOnly.addItemListener(e -> reloadData());
        add(filter, overdueOnly, x, 30);

        var card = Ui.card();
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("TaskNo", "番号", 130),
                Ui.col("Priority", "優先度", 66),
                Ui.col("Title", "件名", 300),
                Ui.col("Assignee", "担当者", 110),
                Ui.col("Requester", "依頼者", 110),
                Ui.col("Due", "期限", 96),
                Ui.col("Progress", "進捗", 70, true),
                Ui.col("Hours", "実績/見積", 110, true),
                Ui.col("Related", "関連", 180),
                Ui.col("Status", "状態", 84));
        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) openDetail(); });
        card.add(grid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(64).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("依頼を作成", 110);
        newBtn.addActionListener(e -> newTask());

        var openBtn = Ui.normalButton("開く", 80);
        openBtn.addActionListener(e -> openDetail());

        var progressBtn = Ui.normalButton("進捗を更新", 110);
        progressBtn.addActionListener(e -> updateProgress());

        var assignBtn = Ui.normalButton("担当を変更", 110);
        assignBtn.addActionListener(e -> assign());

        var cancelBtn = Ui.normalButton("取消", 80);
        cancelBtn.addActionListener(e -> cancelTask());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> delete());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, openBtn, progressBtn, assignBtn, cancelBtn, deleteBtn, csvBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(620).back(Ui.Surface);
        Win.add(right, summary, 0, 6);
        Win.add(right, workload, 0, 32);

        bottom.add(flow);
        bottom.add(right);
        // 狭い窓ではボタンと件数の表示が重なっていた (C# 版の不具合を修正)。並びきらなければ表示を下の行へ回す
        G7Responsive.wrapInfo(bottom, flow, right, 620, 64, 54);

        add(card);
        add(bottom);
        add(filter);
        add(header);
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    private String selectedScopeName() {
        return switch (scope.getSelectedIndex()) {
            case 0 -> "自分が担当";
            case 1 -> "自分が依頼";
            case 2 -> "自部門";
            default -> "すべて";
        };
    }

    private String selectedStatus() {
        return switch (status.getSelectedIndex()) {
            case 1 -> Codes.WorkNew;
            case 2 -> Codes.WorkAssigned;
            case 3 -> Codes.WorkInProgress;
            case 4 -> Codes.WorkReview;
            case 5 -> Codes.WorkDone;
            case 6 -> Codes.WorkClosed;
            case 7 -> Codes.WorkCanceled;
            default -> null;
        };
    }

    private String selectedPriority() {
        return switch (priority.getSelectedIndex()) {
            case 1 -> Codes.PrioUrgent;
            case 2 -> Codes.PrioHigh;
            case 3 -> Codes.PrioNormal;
            case 4 -> Codes.PrioLow;
            default -> null;
        };
    }

    @Override
    public void reloadData() {
        var me = session.currentUser();

        var filter = new TaskFilter();
        filter.status = selectedStatus();
        filter.priority = selectedPriority();
        filter.keyword = keyword.getText().strip();
        filter.openOnly = openOnly.isSelected();
        filter.overdueOnly = overdueOnly.isSelected();

        switch (scope.getSelectedIndex()) {
            case 0 -> filter.assigneeUserId = me.userId;
            case 1 -> filter.requesterUserId = me.userId;
            case 2 -> filter.deptCode = me.deptCode;
            default -> { }
        }

        rows = session.tasks.search(filter);

        grid.rows.clear();
        for (var t : rows) {
            var full = session.tasks.get(t.taskId);
            var related = full != null && full.relatedName != null ? full.relatedName : "";

            var i = grid.rows.add(
                    t.taskNo, t.priorityName(), t.title, t.assigneeName != null ? t.assigneeName : "(未割当)",
                    t.requesterName != null ? t.requesterName : "",
                    t.dueText(), t.progressRate + "%",
                    Fmt.n(t.actualHours, "0.#") + " / " + Fmt.n(t.estimatedHours, "0.#"), related, t.statusName());
            var row = grid.rows.get(i);
            row.tag = t.taskId;

            row.cells("Priority").style().foreColor = switch (t.priority) {
                case Codes.PrioUrgent -> Ui.Danger;
                case Codes.PrioHigh -> Ui.Warning;
                case Codes.PrioLow -> Ui.TextSub;
                default -> Ui.TextMain;
            };

            row.cells("Status").style().foreColor = statusColor(t.status);

            if (t.isOverdue()) row.cells("Due").style().foreColor = Ui.Danger;
            if (t.assigneeUserId == null) row.cells("Assignee").style().foreColor = Ui.Warning;
            if (t.isOverEstimate()) row.cells("Hours").style().foreColor = Ui.Warning;
        }
        grid.refresh();

        var open = rows.stream().filter(WorkTask::isOpen).count();
        var overdue = rows.stream().filter(WorkTask::isOverdue).count();

        summary.setText(rows.isEmpty()
                ? selectedScopeName() + " の作業依頼はありません"
                : rows.size() + " 件   未完了 " + open + " 件" + (overdue > 0 ? " / 期限超過 " + overdue + " 件" : ""));
        summary.setForeground(overdue > 0 ? Ui.Danger : Ui.PrimaryDark);

        var wl = session.tasks.workloadSummary();
        workload.setText(wl.isEmpty()
                ? "未完了の作業はありません。"
                : "担当者ごとの未完了 : " + String.join(" / ", wl.stream().limit(6)
                        .map(w -> w.userName() + " " + w.open() + "件" + (w.overdue() > 0 ? "(超過" + w.overdue() + ")" : ""))
                        .toList()));
    }

    /** 状態の色 (一覧と編集画面で同じ)。 */
    static Color statusColor(String status) {
        if (status == null) return Ui.TextMain;
        return switch (status) {
            case Codes.WorkDone, Codes.WorkClosed -> Ui.Accent;
            case Codes.WorkInProgress, Codes.WorkReview -> Ui.Warning;
            case Codes.WorkCanceled -> Ui.TextSub;
            default -> Ui.TextMain;
        };
    }

    private WorkTask selected() {
        if (!(grid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の作業依頼を選択してください。");
            return null;
        }
        return rows.stream().filter(r -> r.taskId == id).findFirst().orElse(null);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void newTask() {
        run(() -> {
            var f = new TaskEditForm(session, TaskService.createNew(session.currentUser()));
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void openDetail() {
        var row = selected();
        if (row == null) return;

        run(() -> {
            var task = session.tasks.get(row.taskId);
            if (task == null) { Ui.warn(this, "作業依頼が見つかりません。"); return; }

            var f = new TaskEditForm(session, task);
            f.showDialog(this);
            reloadData();
        });
    }

    private void updateProgress() {
        var row = selected();
        if (row == null) return;

        var dlg = new TaskProgressForm(session, row);
        if (dlg.showDialog(this) != DialogResult.OK) return;

        run(() -> {
            session.tasks.updateProgress(session.currentUser(), row.taskId,
                    dlg.newStatus(), dlg.newProgress(), dlg.spentHours(), dlg.comment());
            reloadData();
        });
    }

    private void assign() {
        var row = selected();
        if (row == null) return;

        var users = session.master.listUsers();

        var dlg = new FormBase();
        dlg.setText("担当者の変更");
        dlg.sizable(false);
        dlg.clientSize(520, 220);
        dlg.backColor(Color.WHITE);
        dlg.font(Ui.FontBase);

        var heading = Ui.heading(row.taskNo + " " + row.title);
        Win.add(dlg.content(), heading, 24, 20);

        Win.add(dlg.content(), Ui.caption("担当者"), 24, 84);

        var combo = Ui.combo(300);
        Win.add(dlg.content(), combo, 100, 80);
        combo.addItems(users);
        for (var item : combo.items())
            if (item instanceof User u && Objects.equals(u.userId, row.assigneeUserId)) combo.setSelectedItem(item);
        if (combo.getSelectedIndex() < 0 && combo.itemCount() > 0) combo.setSelectedIndex(0);

        Win.add(dlg.content(), Ui.caption("コメント"), 24, 124);

        var comment = Ui.text(300);
        Win.add(dlg.content(), comment, 100, 120);

        var ok = Ui.primaryButton("変更", 110);
        ok.addActionListener(e -> dlg.setDialogResult(DialogResult.OK));
        Win.add(dlg.content(), ok, 280, 166);

        var cancel = Ui.normalButton("キャンセル", 110);
        cancel.addActionListener(e -> dlg.setDialogResult(DialogResult.CANCEL));
        Win.add(dlg.content(), cancel, 398, 166);

        dlg.acceptButton(ok);
        dlg.cancelButton(cancel);

        if (dlg.showDialog(this) != DialogResult.OK) return;
        if (!(combo.getSelectedItem() instanceof User assignee)) return;

        run(() -> {
            session.tasks.assign(session.currentUser(), row.taskId, assignee.userId,
                    comment.getText() == null || comment.getText().isBlank() ? null : comment.getText().strip());
            reloadData();
        });
    }

    private void cancelTask() {
        var row = selected();
        if (row == null) return;
        if (!Ui.confirm(this, row.taskNo + " " + row.title + " を取り消します。よろしいですか?")) return;

        run(() -> {
            session.tasks.cancel(session.currentUser(), row.taskId, "画面から取消");
            reloadData();
        });
    }

    private void delete() {
        var row = selected();
        if (row == null) return;
        if (!Ui.confirm(this, row.taskNo + " " + row.title + " を削除します。履歴も消えます。よろしいですか?")) return;

        run(() -> {
            session.tasks.delete(session.currentUser(), row.taskId);
            reloadData();
        });
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) { Ui.warn(this, "出力する明細がありません。"); return; }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "作業依頼_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv",
                session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。\n" + path);
    }

    /*--- テスト用 ---*/

    void setScope(int index) { scope.setSelectedIndex(index); }
    void setOpenOnly(boolean value) { openOnly.setSelected(value); }
    int rowCount() { return grid.rows.count(); }
    String summaryText() { return summary.getText(); }
    String workloadText() { return workload.getText(); }

    void selectTask(int taskId) {
        for (var r : grid.rows) {
            if (r.tag instanceof Integer id && id == taskId) {
                grid.selectRow(r.index());
                return;
            }
        }
    }

    void clickCancel() { cancelTask(); }
    void clickDelete() { delete(); }
}
