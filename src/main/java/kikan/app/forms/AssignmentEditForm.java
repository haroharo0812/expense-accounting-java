package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.models.Assignment;
import kikan.core.models.Codes;
import kikan.core.models.Employee;
import kikan.core.models.EmployeeFilter;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/**
 * 人員手配の登録・編集。社員と期間を決めると、その期間に他の手配がどれだけ入っているかを
 * その場で表示する。重なっていても保存はできる (応援や掛け持ちは実務で起こるため)。
 */
public final class AssignmentEditForm extends FormBase {
    private final Session session;
    private final Assignment assignment;

    private final ComboBox type = Ui.combo(140);
    private final ComboBox target = Ui.combo(400);
    private final ComboBox employee = Ui.combo(240);
    private final TextBox role = Ui.text(180);
    private final DatePicker start = Ui.datePicker();
    private final DatePicker end = Ui.datePicker();
    private final NumericUpDown rate = new NumericUpDown();
    private final NumericUpDown hours = new NumericUpDown();
    private final ComboBox status = Ui.combo(120);
    private final TextBox remarks = Ui.text(400);
    private final JLabel overlap = Ui.label("", Ui.FontBase, Ui.TextMain);

    private List<Employee> employees = new ArrayList<>();

    public AssignmentEditForm(Session session, Assignment assignment) {
        this.session = session;
        this.assignment = assignment;

        Win.width(rate, 80);
        rate.setFont(Ui.FontBase);
        rate.setMinimum(1);
        rate.setMaximum(100);
        rate.setValue(100);
        rate.setTextAlignRight(true);

        Win.width(hours, 100);
        hours.setFont(Ui.FontBase);
        hours.setDecimalPlaces(1);
        hours.setMaximum(100000);
        hours.setTextAlignRight(true);

        setText(assignment.assignmentId == 0 ? "人員手配の登録" : "人員手配の編集");
        size(760, 480);
        sizable(false);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildBody());
        add(buildBottom());
        add(Ui.pageHeader("人員手配",
                "手配先と社員・期間・稼働率を決めます。同じ日に他の手配があるときは下に表示します。"));

        loadMasters();
        loadAssignment();
    }

    private WPanel buildBody() {
        var card = Ui.card("内容");
        card.dock(Dock.FILL);

        var panel = new WPanel().dock(Dock.FILL).back(Color.WHITE);
        var y = new int[] {14};

        java.util.function.Consumer<JComponent[]> row = items -> {
            var x = 12;
            for (var c : items) {
                Win.add(panel, c, x, c instanceof JLabel ? y[0] + 4 : y[0]);
                x += Win.widthOf(c) + 10;
            }
            y[0] += 34;
        };

        row.accept(new JComponent[] {Ui.caption("種別"), type, Ui.caption("状態"), status});
        row.accept(new JComponent[] {Ui.caption("手配先"), target});
        row.accept(new JComponent[] {Ui.caption("社員"), employee, Ui.caption("役割"), role});
        row.accept(new JComponent[] {Ui.caption("期間"), start, Ui.value("〜"), end});
        row.accept(new JComponent[] {Ui.caption("稼働率"), rate, Ui.value("%"), Ui.caption("予定工数"), hours, Ui.value("時間")});
        row.accept(new JComponent[] {Ui.caption("備考"), remarks});

        Win.add(panel, overlap, 12, y[0] + 6);

        employee.onSelectedIndexChanged(this::updateOverlap);
        start.onValueChanged(this::updateOverlap);
        end.onValueChanged(this::updateOverlap);
        rate.onValueChanged(this::updateOverlap);

        card.add(panel);
        return card;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(12, 10, 12, 0);

        var save = Ui.primaryButton("保存", 110);
        save.addActionListener(e -> save());

        var cancel = Ui.normalButton("閉じる", 90);
        cancel.addActionListener(e -> close());

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(save, cancel);
        bottom.add(flow);
        return bottom;
    }

    private void loadMasters() {
        type.addItems(Codes.AsgProject, Codes.AsgLot, Codes.AsgTask);
        type.displayMember(o -> Codes.assignTargetName((String) o));
        type.onSelectedIndexChanged(this::loadTargets);

        status.addItems(Codes.AsgPlanned, Codes.AsgConfirmed, Codes.AsgDone, Codes.AsgCanceled);
        status.displayMember(o -> Codes.assignStatusName((String) o));

        var f = new EmployeeFilter();
        f.status = Codes.EmpActive;
        employees = session.employees.search(f);
        for (var e : employees) employee.addItems(e);
    }

    private void loadTargets() {
        target.clearItems();
        if (!(type.getSelectedItem() instanceof String t)) return;

        for (var item : session.assignments.listTargets(t))
            target.addItems(new TargetItem(item.id(), item.name()));

        if (target.itemCount() > 0) target.setSelectedIndex(0);
    }

    private void loadAssignment() {
        var a = assignment;

        type.setSelectedItem(a.targetType);
        if (type.getSelectedIndex() < 0) type.setSelectedIndex(0);

        loadTargets();
        target.setSelectedItem(target.items().stream()
                .filter(x -> x instanceof TargetItem t && t.id() == a.targetId).findFirst().orElse(null));

        // 手配先が完成・終了して候補から外れている場合も、名前だけは残して示す
        if (target.getSelectedIndex() < 0 && a.targetId > 0 && a.targetName != null) {
            var item = new TargetItem(a.targetId, a.targetName);
            target.insertItemAt(item, 0);
            target.setSelectedItem(item);
        }

        employee.setSelectedItem(employees.stream().filter(e -> e.employeeId == a.employeeId).findFirst().orElse(null));
        role.setText(a.roleName != null ? a.roleName : "");
        start.setValue(a.startDate);
        end.setValue(a.endDate);
        rate.setValue(Math.max(1, Math.min(100, a.allocationRate)));
        hours.setValue(a.plannedHours);
        status.setSelectedItem(a.status);
        remarks.setText(a.remarks != null ? a.remarks : "");

        updateOverlap();
    }

    /** 選んだ社員のその期間の手配状況を表示する。 */
    private void updateOverlap() {
        if (!(employee.getSelectedItem() instanceof Employee e)) {
            overlap.setText("");
            return;
        }

        var exclude = assignment.assignmentId == 0 ? null : (Integer) assignment.assignmentId;
        var other = session.assignments.maxOverlapRate(e.employeeId, start.getValue(), end.getValue(), exclude);
        var max = session.assignments.maxRate();
        var total = other + rate.getValue().intValue();

        if (other == 0) {
            overlap.setForeground(Ui.TextSub);
            overlap.setText("この期間、" + e.fullName() + " に他の手配はありません。");
        } else if (total > max) {
            overlap.setForeground(Ui.Warning);
            overlap.setText("この期間は他の手配が最大 " + other + "% あり、合わせて " + total + "% になります (上限 " + max + "%)。");
        } else {
            overlap.setForeground(Ui.TextSub);
            overlap.setText("この期間は他の手配が最大 " + other + "% あり、合わせて " + total + "% です (上限 " + max + "%)。");
        }
    }

    private void save() {
        try {
            var a = assignment;

            a.targetType = (String) type.getSelectedItem();
            a.targetId = target.getSelectedItem() instanceof TargetItem t ? t.id() : 0;
            a.employeeId = employee.getSelectedItem() instanceof Employee e ? e.employeeId : 0;
            a.roleName = role.getText().strip();
            a.startDate = start.getValue();
            a.endDate = end.getValue();
            a.allocationRate = rate.getValue().intValue();
            a.plannedHours = hours.getValue();
            a.status = (String) status.getSelectedItem();
            a.remarks = remarks.getText().strip();

            var warnings = session.assignments.validateForSave(a).stream().filter(i -> !i.isError).toList();
            if (!warnings.isEmpty() && !Ui.confirm(this,
                    String.join("\n", warnings.stream().map(i -> "[" + i.target + "] " + i.message).toList())
                            + "\n\n" + "このまま保存しますか?")) {
                return;
            }

            Ui.busy(this, () -> session.assignments.save(session.currentUser(), a));

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** 手配先の候補 (コンボに詰める値)。 */
    private record TargetItem(int id, String name) {
        @Override
        public String toString() {
            return name;
        }
    }

    /*--- テスト用 ---*/

    void fill(String targetType, int employeeId, int allocationRate, java.math.BigDecimal plannedHours) {
        type.setSelectedItem(targetType);
        for (var item : employee.items())
            if (item instanceof Employee e && e.employeeId == employeeId) employee.setSelectedItem(item);
        rate.setValue(allocationRate);
        hours.setValue(plannedHours);
    }

    void selectFirstTarget() {
        if (target.itemCount() > 0) target.setSelectedIndex(0);
    }

    String overlapText() { return overlap.getText(); }
    int targetCount() { return target.itemCount(); }
    void clickSave() { save(); }
}
