package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.TextArea;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.BillingFilter;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.GeneralRequestFilter;
import kikan.core.models.ManufacturingFilter;
import kikan.core.models.ProcurementFilter;
import kikan.core.models.ProjectFilter;
import kikan.core.models.User;
import kikan.core.models.WorkTask;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTextField;
import java.awt.Color;
import java.awt.Container;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Objects;

/**
 * 作業依頼の登録・編集と、対応履歴の閲覧。
 * 上半分で内容を編集し、下半分で経過 (状態・進捗・担当の変更とコメント) を追う。
 */
public final class TaskEditForm extends FormBase {
    private final Session session;
    private final WorkTask task;

    private final JLabel taskNo = Ui.value("(保存時に採番)");
    private final JLabel status = Ui.label("", Ui.FontBold, Ui.TextMain);
    private final TextBox title = Ui.text(520);
    private final TextArea description = new TextArea();
    private final ComboBox assignee = Ui.combo(200);
    private final ComboBox requester = Ui.combo(200);
    private final ComboBox dept = Ui.combo(160);
    private final ComboBox priority = Ui.combo(120);
    private final ComboBox statusCombo = Ui.combo(140);
    private final DatePicker start = Ui.datePicker();
    private final DatePicker due = Ui.datePicker();
    private final TextBox estimated = Ui.text(80);
    private final TextBox progress = Ui.text(70);
    private final ComboBox relatedType = Ui.combo(130);
    private final ComboBox relatedItem = Ui.combo(300);
    private final DataGridView history = Ui.grid();
    private final TextBox newComment = Ui.text(520);
    private final TextBox spentHours = Ui.text(70);

    public TaskEditForm(Session session, WorkTask task) {
        this.session = session;
        this.task = task;

        setText(task.taskId == 0 ? "作業依頼の作成" : "作業依頼 - " + task.taskNo);
        size(1120, 800);
        minimumSize(960, 700);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        description.setFont(Ui.FontBase);
        description.setBorder(BorderFactory.createEmptyBorder());
        Win.dock(description, Dock.FILL);

        add(buildDescription());
        add(buildBottom());
        add(buildHistory());
        add(buildHeader());
        add(Ui.pageHeader("作業依頼",
                "担当者・期限・進捗を決めて作業を追いかけます。状態や担当を変えると履歴に残ります。"));

        loadMasters();
        loadTask();
    }

    private WPanel buildHeader() {
        var top = new WPanel().dock(Dock.TOP).height(180).back(Color.WHITE).padding(14, 10, 14, 10);
        top.border(Ui.Border);

        var y = 12;
        add(top, Ui.caption("番号"), 16, y + 4);
        add(top, taskNo, 90, y + 4);
        add(top, Ui.caption("状態"), 260, y + 4);
        add(top, status, 310, y + 4);
        add(top, Ui.caption("優先度"), 430, y + 4);
        priority.addItems(Codes.PrioUrgent, Codes.PrioHigh, Codes.PrioNormal, Codes.PrioLow);
        priority.displayMember(o -> Codes.priorityName((String) o));
        add(top, priority, 490, y);
        add(top, Ui.caption("進捗"), 630, y + 4);
        progress.setHorizontalAlignment(JTextField.RIGHT);
        add(top, progress, 680, y);
        add(top, Ui.value("%"), 758, y + 4);
        y += 32;

        add(top, Ui.caption("件名"), 16, y + 4);
        add(top, title, 90, y);
        y += 32;

        add(top, Ui.caption("依頼者"), 16, y + 4);
        add(top, requester, 90, y);
        add(top, Ui.caption("担当者"), 310, y + 4);
        add(top, assignee, 370, y);
        add(top, Ui.caption("担当部門"), 590, y + 4);
        add(top, dept, 660, y);
        y += 32;

        add(top, Ui.caption("開始"), 16, y + 4);
        add(top, start, 90, y);
        add(top, Ui.caption("期限"), 240, y + 4);
        add(top, due, 290, y);
        add(top, Ui.caption("見積工数"), 440, y + 4);
        estimated.setHorizontalAlignment(JTextField.RIGHT);
        add(top, estimated, 510, y);
        add(top, Ui.value("時間"), 598, y + 4);
        add(top, Ui.caption("状態を変更"), 650, y + 4);
        statusCombo.addItems(Codes.WorkNew, Codes.WorkAssigned, Codes.WorkInProgress,
                Codes.WorkReview, Codes.WorkDone, Codes.WorkClosed);
        statusCombo.displayMember(o -> Codes.workTaskStatusName((String) o));
        add(top, statusCombo, 730, y);
        y += 32;

        add(top, Ui.caption("関連"), 16, y + 4);
        relatedType.addItems("(なし)", "工事", "申請", "発注", "請求", "ロット");
        relatedType.onSelectedIndexChanged(this::loadRelatedItems);
        add(top, relatedType, 90, y);
        add(top, relatedItem, 230, y);

        return top;
    }

    private WPanel buildDescription() {
        var card = Ui.card("内容");
        card.dock(Dock.FILL);
        card.add(description);
        return card;
    }

    private WPanel buildHistory() {
        var card = Ui.card("対応履歴");
        card.dock(Dock.BOTTOM);
        card.height(250);

        history.columns.addRange(
                Ui.col("At", "日時", 130),
                Ui.col("User", "記録者", 110),
                Ui.col("Change", "変更内容", 300),
                Ui.col("Hours", "作業時間", 84, true),
                Ui.col("Comment", "コメント", 420));
        card.add(history);

        var input = new WPanel().dock(Dock.BOTTOM).height(44).back(Color.WHITE);
        Win.add(input, Ui.caption("コメント"), 6, 14);

        Win.add(input, newComment, 76, 10);

        Win.add(input, Ui.caption("作業時間"), 610, 14);

        spentHours.setHorizontalAlignment(JTextField.RIGHT);
        spentHours.setText("0");
        Win.add(input, spentHours, 680, 10);

        var addBtn = Ui.normalButton("履歴に追加", 120);
        addBtn.addActionListener(e -> addComment());
        Win.add(input, addBtn, 766, 8);

        card.add(input);
        return card;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(12, 10, 12, 0);

        var save = Ui.primaryButton("保存", 110);
        save.addActionListener(e -> save());

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> setDialogResult(DialogResult.OK));

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(save, close);
        bottom.add(flow);
        return bottom;
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadMasters() {
        assignee.addItems("(未割当)");
        for (var u : session.master.listUsers()) {
            assignee.addItems(u);
            requester.addItems(u);
        }

        dept.addItems("(指定なし)");
        for (var d : session.master.listDepartments()) dept.addItems(d);
    }

    private void loadTask() {
        taskNo.setText(task.taskNo == null || task.taskNo.isEmpty() ? "(保存時に採番)" : task.taskNo);
        status.setText(task.statusName());
        status.setForeground(TaskListView.statusColor(task.status));

        title.setText(task.title);
        description.setText(task.description != null ? task.description : "");
        priority.setSelectedItem(task.priority);
        if (priority.getSelectedIndex() < 0) priority.setSelectedIndex(2);
        statusCombo.setSelectedItem(task.status);
        if (statusCombo.getSelectedIndex() < 0) statusCombo.setSelectedIndex(0);
        progress.setText(Integer.toString(task.progressRate));
        estimated.setText(Fmt.n(task.estimatedHours, "0.##"));
        start.setValue(task.startDate != null ? task.startDate : LocalDate.now());
        due.setValue(task.dueDate != null ? task.dueDate : LocalDate.now().plusDays(7));

        assignee.setSelectedIndex(0);
        for (var item : assignee.items())
            if (item instanceof User u && Objects.equals(u.userId, task.assigneeUserId)) assignee.setSelectedItem(item);

        for (var item : requester.items())
            if (item instanceof User u && u.userId == task.requesterUserId) requester.setSelectedItem(item);
        if (requester.getSelectedIndex() < 0 && requester.itemCount() > 0) requester.setSelectedIndex(0);

        dept.setSelectedIndex(0);
        for (var item : dept.items())
            if (item instanceof Department d && Objects.equals(d.deptCode, task.deptCode)) dept.setSelectedItem(item);

        var rt = task.relatedType == null ? null : task.relatedType.toUpperCase(Locale.ROOT);
        relatedType.setSelectedIndex(rt == null ? 0 : switch (rt) {
            case "PROJECT" -> 1;
            case "REQUEST" -> 2;
            case "ORDER" -> 3;
            case "INVOICE" -> 4;
            case "LOT" -> 5;
            default -> 0;
        });

        loadRelatedItems();
        loadHistory();
    }

    private void loadRelatedItems() {
        relatedItem.clearItems();
        relatedItem.setEnabled(relatedType.getSelectedIndex() > 0);
        if (!relatedItem.isEnabled()) return;

        switch (relatedType.getSelectedIndex()) {
            case 1 -> {
                var f = new ProjectFilter();
                f.activeOnly = true;
                for (var p : session.projects.search(f))
                    relatedItem.addItems(new RelatedItem(p.projectId, p.projectCode + " " + p.projectName));
            }
            case 2 -> {
                for (var r : session.general.search(new GeneralRequestFilter()))
                    relatedItem.addItems(new RelatedItem(r.requestId, r.requestNo + " " + r.title));
            }
            case 3 -> {
                for (var o : session.order.search(new ProcurementFilter()))
                    relatedItem.addItems(new RelatedItem(o.purchaseOrderId, o.orderNo + " " + o.title));
            }
            case 4 -> {
                for (var i : session.invoice.search(new BillingFilter()))
                    relatedItem.addItems(new RelatedItem(i.invoiceId, i.invoiceNo + " " + i.title));
            }
            case 5 -> {
                for (var l : session.manufacturing.searchLots(new ManufacturingFilter()))
                    relatedItem.addItems(new RelatedItem(l.lotId, l.lotNo + " " + (l.productName != null ? l.productName : "")));
            }
            default -> { }
        }

        for (var item : relatedItem.items())
            if (item instanceof RelatedItem r && Objects.equals(r.id(), task.relatedId)) relatedItem.setSelectedItem(item);
    }

    private void loadHistory() {
        history.rows.clear();
        if (task.taskId == 0) return;

        for (var c : session.tasks.listComments(task.taskId)) {
            var i = history.rows.add(
                    Fmt.d(c.createdAt, "MM/dd HH:mm"), c.createdByName != null ? c.createdByName : "",
                    c.changeText(), c.spentHours.signum() > 0 ? Fmt.n(c.spentHours, "0.##") + "h" : "",
                    c.comment != null ? c.comment : "");

            if (c.hasChange()) history.rows.get(i).cells("Change").style().foreColor = Ui.Primary;
        }
        history.refresh();

        if (history.rows.count() > 0)
            history.setFirstDisplayedScrollingRowIndex(history.rows.count() - 1);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void save() {
        try {
            if (!(requester.getSelectedItem() instanceof User req)) {
                Ui.warn(this, "依頼者を選択してください。");
                return;
            }

            task.title = title.getText().strip();
            task.description = description.getText() == null || description.getText().isBlank() ? null : description.getText().strip();
            task.priority = priority.getSelectedItem() instanceof String s ? s : Codes.PrioNormal;
            task.status = statusCombo.getSelectedItem() instanceof String s ? s : Codes.WorkNew;
            task.progressRate = tryInt(progress.getText());
            task.requesterUserId = req.userId;
            task.assigneeUserId = assignee.getSelectedItem() instanceof User u ? u.userId : null;
            task.deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : null;
            task.startDate = start.getValue();
            task.dueDate = due.getValue();
            task.estimatedHours = TaskProgressForm.tryDecimal(estimated.getText());

            task.relatedType = switch (relatedType.getSelectedIndex()) {
                case 1 -> "PROJECT";
                case 2 -> "REQUEST";
                case 3 -> "ORDER";
                case 4 -> "INVOICE";
                case 5 -> "LOT";
                default -> null;
            };
            task.relatedId = relatedItem.getSelectedItem() instanceof RelatedItem r ? r.id() : null;

            if (Codes.WorkDone.equals(task.status) || Codes.WorkClosed.equals(task.status)) {
                task.progressRate = 100;
                if (task.doneDate == null) task.doneDate = LocalDate.now();
            }

            var issues = session.tasks.validate(task);
            if (issues.stream().anyMatch(i -> i.isError)) {
                Ui.warn(this, String.join("\n",
                        issues.stream().filter(i -> i.isError).map(i -> "[" + i.target + "] " + i.message).toList()));
                return;
            }

            var warnings = issues.stream().filter(i -> !i.isError).toList();
            if (!warnings.isEmpty() && !Ui.confirm(this,
                    String.join("\n", warnings.stream().map(i -> "[" + i.target + "] " + i.message).toList())
                            + "\n\n" + "このまま保存しますか?")) {
                return;
            }

            Ui.busy(this, () -> session.tasks.save(session.currentUser(), task));

            var saved = session.tasks.get(task.taskId);
            if (saved != null) {
                task.taskNo = saved.taskNo;
                task.rowVer = saved.rowVer;
                task.actualHours = saved.actualHours;
            }

            loadTask();
            Ui.info(this, "保存しました。番号 : " + task.taskNo);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void addComment() {
        if (task.taskId == 0) {
            Ui.warn(this, "先に保存してください。");
            return;
        }

        try {
            var hours = TaskProgressForm.tryDecimal(spentHours.getText());

            Ui.busy(this, () -> session.tasks.addComment(
                    session.currentUser(), task.taskId, newComment.getText().strip(), hours));

            newComment.setText("");
            spentHours.setText("0");

            var saved = session.tasks.get(task.taskId);
            if (saved != null) task.actualHours = saved.actualHours;

            loadHistory();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private static int tryInt(String s) {
        if (s == null) return 0;
        try {
            return Integer.parseInt(s.strip());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    /** 関連伝票の候補 (コンボに詰める値)。 */
    private record RelatedItem(int id, String name) {
        @Override
        public String toString() {
            return name;
        }
    }

    /*--- テスト用 ---*/

    void fill(String titleText, int assigneeUserId, String statusCode) {
        title.setText(titleText);
        for (var item : assignee.items())
            if (item instanceof User u && u.userId == assigneeUserId) assignee.setSelectedItem(item);
        statusCombo.setSelectedItem(statusCode);
    }

    void fillComment(String text, String hours) {
        newComment.setText(text);
        spentHours.setText(hours);
    }

    void clickSave() { save(); }
    void clickAddComment() { addComment(); }
    int historyCount() { return history.rows.count(); }
    WorkTask task() { return task; }
}
