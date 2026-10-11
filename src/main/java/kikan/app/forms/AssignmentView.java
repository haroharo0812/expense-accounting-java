package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Assignment;
import kikan.core.models.AssignmentFilter;
import kikan.core.models.Codes;
import kikan.core.models.Department;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 人員手配。工事・製造ロット・作業依頼に社員を割り当て、
 * 同じ人が同じ日に重ねて手配されていないかを確かめる。
 *
 * 上の一覧が手配、下の一覧が社員ごとの状況で、
 * 稼働率の合計が上限を超える日がある行には色を付ける。
 */
public final class AssignmentView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final DataGridView workload = Ui.grid();
    private final ComboBox type = Ui.combo(140);
    private final ComboBox dept = Ui.combo(150);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final JCheckBox overOnly = BulletinView.checkBox("重複だけ");
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Assignment> rows = new ArrayList<>();
    private int maxRate = 100;

    public AssignmentView(Session session) {
        super(session);

        var header = Ui.pageHeader("人員手配",
                "工事・製造ロット・作業依頼へ人員を割り当てます。稼働率の合計が上限を超える手配には色が付きます。");

        var card = Ui.card("手配");
        card.dock(Dock.FILL);

        grid.columns.addRange(
                Ui.col("Type", "対象", 90),
                Ui.col("Target", "手配先", 260),
                Ui.col("No", "社員番号", 90),
                Ui.col("Name", "氏名", 110),
                Ui.col("Dept", "所属", 100),
                Ui.col("Role", "役割", 110),
                Ui.col("Period", "期間", 190),
                Ui.col("Days", "日数", 60, true),
                Ui.col("Rate", "稼働率", 70, true),
                Ui.col("Overlap", "同日合計", 80, true),
                Ui.col("Hours", "予定工数", 84, true),
                Ui.col("Status", "状態", 70),
                Ui.col("Remarks", "備考", 200));

        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) edit(); });
        card.add(grid);

        var workCard = Ui.card("社員ごとの状況");
        workCard.dock(Dock.BOTTOM);
        workCard.height(220);

        workload.columns.addRange(
                Ui.col("No", "社員番号", 90),
                Ui.col("Name", "氏名", 130),
                Ui.col("Dept", "所属", 120),
                Ui.col("Count", "手配件数", 84, true),
                Ui.col("Hours", "予定工数", 100, true),
                Ui.col("Over", "超過日数", 90, true),
                Ui.col("Note", "備考", 260));
        workCard.add(workload);

        add(card);
        add(buildBottom());
        add(workCard);
        add(buildFilter());
        add(header);
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);

        var x = new int[] {0};
        java.util.function.BiConsumer<JComponent, Integer> add = (c, width) -> {
            Win.add(panel, c, x[0], c instanceof JCheckBox ? 14 : 10);
            x[0] += width;
        };

        add.accept(Ui.caption("対象"), 40);
        type.addItems("すべて", "工事", "製造ロット", "作業依頼");
        type.setSelectedIndex(0);
        type.onSelectedIndexChanged(this::reloadData);
        add.accept(type, 154);

        add.accept(Ui.caption("所属"), 40);
        dept.onSelectedIndexChanged(this::reloadData);
        add.accept(dept, 164);

        add.accept(Ui.caption("期間"), 40);
        var today = LocalDate.now();
        from.setValue(LocalDate.of(today.getYear(), today.getMonthValue(), 1));
        from.onValueChanged(this::reloadData);
        add.accept(from, 140);

        add.accept(Ui.value("〜"), 24);
        to.setValue(from.getValue().plusMonths(6).plusDays(-1));
        to.onValueChanged(this::reloadData);
        add.accept(to, 140);

        overOnly.addItemListener(e -> reloadData());
        add.accept(overOnly, 100);

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("手配を登録", 110);
        newBtn.addActionListener(e -> {
            var a = new Assignment();
            a.startDate = from.getValue();
            a.endDate = from.getValue().plusDays(6);
            edit(a);
        });

        var edit = Ui.normalButton("編集", 80);
        edit.addActionListener(e -> edit());

        var confirm = Ui.normalButton("確定", 80);
        confirm.addActionListener(e -> change(a -> session.assignments.confirm(session.currentUser(), a.assignmentId)));

        var complete = Ui.normalButton("完了", 80);
        complete.addActionListener(e -> change(a -> session.assignments.complete(session.currentUser(), a.assignmentId)));

        var cancel = Ui.normalButton("取消", 80);
        cancel.addActionListener(e -> change(a -> session.assignments.cancel(session.currentUser(), a.assignmentId)));

        var del = Ui.normalButton("削除", 80);
        del.addActionListener(e -> delete());

        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> export());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, edit, confirm, complete, cancel, del, csv);

        var right = new WPanel().dock(Dock.RIGHT).width(470).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);
        // 狭い窓ではボタンと件数の表示が重なっていた (C# 版の不具合を修正)。並びきらなければ表示を下の行へ回す
        G7Responsive.wrapInfo(bottom, flow, right, 470, 48, 36);
        return bottom;
    }

    @Override
    public void reloadData() {
        if (dept.itemCount() == 0) {
            dept.addItems("すべて");
            for (var d : session.master.listDepartments().stream().filter(d -> !Codes.DeptCommon.equals(d.deptCode)).toList())
                dept.addItems(d);
            dept.setSelectedIndex(0);
        }

        maxRate = session.assignments.maxRate();

        var filter = new AssignmentFilter();
        filter.targetType = switch (type.getSelectedIndex()) {
            case 1 -> Codes.AsgProject;
            case 2 -> Codes.AsgLot;
            case 3 -> Codes.AsgTask;
            default -> null;
        };
        filter.deptCode = dept.getSelectedItem() instanceof Department d2 ? d2.deptCode : null;
        filter.from = from.getValue();
        filter.to = to.getValue();

        rows = Ui.busyResult(this, () -> session.assignments.search(filter));
        if (overOnly.isSelected()) rows = new ArrayList<>(rows.stream().filter(a -> a.isOverBooked(maxRate)).toList());

        grid.rows.clear();
        for (var a : rows) {
            var i = grid.rows.add(
                    a.targetTypeName(), a.targetName != null ? a.targetName : "(対象なし)",
                    a.employeeNo != null ? a.employeeNo : "", a.employeeName != null ? a.employeeName : "",
                    a.deptName != null ? a.deptName : "", a.roleName != null ? a.roleName : "", a.periodText(), a.days(),
                    a.allocationRate + "%", a.overlapRate + "%", Fmt.n(a.plannedHours, "0.#"), a.statusName(),
                    a.remarks != null ? a.remarks : "");

            var row = grid.rows.get(i);
            row.tag = a.assignmentId;

            if (a.isOverBooked(maxRate)) {
                row.defaultCellStyle.backColor = new Color(255, 244, 232);
                row.defaultCellStyle.foreColor = Ui.Warning;
            } else if (!a.isActive()) {
                row.defaultCellStyle.foreColor = Ui.TextSub;
            }
        }
        grid.refresh();

        loadWorkload();

        var over = rows.stream().filter(a -> a.isOverBooked(maxRate)).count();
        summary.setText(rows.size() + " 件 / 予定工数 " + Fmt.n1(Dec.sum(rows, a -> a.plannedHours)) + " 時間"
                + (over > 0 ? " / 稼働率が上限 " + maxRate + "% を超える手配 " + over + " 件" : ""));
    }

    private void loadWorkload() {
        var deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : null;
        var list = session.assignments.workload(from.getValue(), to.getValue(), deptCode, maxRate);

        workload.rows.clear();
        for (var w : list) {
            var note = w.isFree() ? "この期間の手配なし"
                    : w.overBookedDays > 0 ? "稼働率が上限を超える日が " + w.overBookedDays + " 日あります"
                    : "";

            var i = workload.rows.add(w.employeeNo, w.employeeName, w.deptName,
                    w.count, Fmt.n1(w.plannedHours), w.overBookedDays, note);

            if (w.overBookedDays > 0) workload.rows.get(i).defaultCellStyle.foreColor = Ui.Warning;
            else if (w.isFree()) workload.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }
        workload.refresh();
    }

    private Assignment selected() {
        if (!(grid.currentTag() instanceof Integer id)) return null;
        return rows.stream().filter(a -> a.assignmentId == id).findFirst().orElse(null);
    }

    private void edit() {
        var a = selected();
        if (a == null) {
            Ui.warn(this, "編集する手配を選んでください。");
            return;
        }

        var full = session.assignments.get(a.assignmentId);
        edit(full != null ? full : a);
    }

    private void edit(Assignment assignment) {
        var form = new AssignmentEditForm(session, assignment);
        if (form.showDialog(this) == DialogResult.OK) reloadData();
    }

    private void change(Consumer<Assignment> action) {
        var a = selected();
        if (a == null) {
            Ui.warn(this, "対象の手配を選んでください。");
            return;
        }

        try {
            Ui.busy(this, () -> action.accept(a));
            reloadData();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void delete() {
        var a = selected();
        if (a == null) {
            Ui.warn(this, "削除する手配を選んでください。");
            return;
        }

        if (!Ui.confirm(this, a.employeeName + " の手配 (" + a.periodText() + ") を削除します。よろしいですか?")) return;

        change(x -> session.assignments.delete(session.currentUser(), x.assignmentId));
    }

    private void export() {
        if (rows.isEmpty()) {
            Ui.warn(this, "出力する手配がありません。");
            return;
        }

        var path = FileDialogs.save(this, "名前を付けて保存", "CSV ファイル (*.csv)|*.csv",
                "人員手配_" + Fmt.d(from.getValue(), "yyyyMMdd") + "-" + Fmt.d(to.getValue(), "yyyyMMdd") + ".csv", (String) null);

        if (path == null) return;

        Ui.exportGridToCsv(grid, path);
        Ui.info(this, "CSV に出力しました。");
    }

    /*--- テスト用 ---*/

    int rowCount() { return grid.rows.count(); }
    int workloadCount() { return workload.rows.count(); }
    String summaryText() { return summary.getText(); }

    void selectAssignment(int assignmentId) {
        for (var r : grid.rows) {
            if (r.tag instanceof Integer id && id == assignmentId) {
                grid.selectRow(r.index());
                return;
            }
        }
    }

    void clickConfirm() { change(a -> session.assignments.confirm(session.currentUser(), a.assignmentId)); }
    void clickComplete() { change(a -> session.assignments.complete(session.currentUser(), a.assignmentId)); }
    void clickDelete() { delete(); }
}
