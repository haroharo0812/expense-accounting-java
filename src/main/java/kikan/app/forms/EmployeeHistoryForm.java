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
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.Employee;
import kikan.core.models.EmployeeHistory;
import kikan.core.models.Position;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;

/**
 * 人事異動を手で登録する。所属・役職・基本給の変更は社員の保存時に自動で残るが、
 * 発令日をさかのぼって記録したいときや、休職・復職を記録したいときにこの画面を使う。
 */
public final class EmployeeHistoryForm extends FormBase {
    private final Session session;
    private final Employee employee;

    private final ComboBox type = Ui.combo(160);
    private final DatePicker date = Ui.datePicker();
    private final ComboBox dept = Ui.combo(180);
    private final ComboBox position = Ui.combo(180);
    private final NumericUpDown basic = Ui.money();
    private final JCheckBox hasBasic = BulletinView.checkBox("基本給を記録する");
    private final TextBox description = Ui.text(420);

    public EmployeeHistoryForm(Session session, Employee employee) {
        this.session = session;
        this.employee = employee;

        setText("人事異動の登録 - " + employee.displayName());
        // C# 版は 640×380 で「説明」の行が窓の外に出ていた。収まる高さにする
        size(640, 430);
        sizable(false);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildBottom());
        add(buildBody());
        add(Ui.pageHeader("人事異動",
                "発令日と種別を選んで記録します。異動後の所属・役職は必要なときだけ指定します。"));

        loadMasters();
    }

    private WPanel buildBody() {
        var card = Ui.card("内容");
        card.dock(Dock.FILL);

        var panel = new WPanel().dock(Dock.FILL).back(Color.WHITE);
        var y = new int[] {12};

        java.util.function.Consumer<JComponent[]> row = items -> {
            var x = 12;
            for (var c : items) {
                Win.add(panel, c, x, c instanceof JLabel || c instanceof JCheckBox ? y[0] + 4 : y[0]);
                x += Win.widthOf(c) + 12;
            }
            y[0] += 34;
        };

        row.accept(new JComponent[] {Ui.caption("発令日"), date, Ui.caption("種別"), type});
        row.accept(new JComponent[] {Ui.caption("異動後の所属"), dept});
        row.accept(new JComponent[] {Ui.caption("異動後の役職"), position});
        row.accept(new JComponent[] {Ui.caption("基本給"), basic, hasBasic});
        row.accept(new JComponent[] {Ui.caption("説明"), description});

        basic.setEnabled(false);
        hasBasic.addItemListener(e -> basic.setEnabled(hasBasic.isSelected()));

        card.add(panel);
        return card;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(12, 10, 12, 0);

        var save = Ui.primaryButton("登録", 110);
        save.addActionListener(e -> save());

        var cancel = Ui.normalButton("閉じる", 90);
        cancel.addActionListener(e -> close());

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(save, cancel);
        bottom.add(flow);
        return bottom;
    }

    private void loadMasters() {
        type.addItems(Codes.HrTransfer, Codes.HrPromote, Codes.HrDemote,
                Codes.HrLeave, Codes.HrReturn, Codes.HrRetire, Codes.HrSalary);
        type.displayMember(o -> Codes.hrEventName((String) o));
        type.setSelectedIndex(0);

        dept.addItems("(変更なし)");
        for (var d : session.master.listDepartments().stream().filter(d -> !Codes.DeptCommon.equals(d.deptCode)).toList())
            dept.addItems(d);
        dept.setSelectedIndex(0);

        position.addItems("(変更なし)");
        for (var p : session.employees.listPositions()) position.addItems(p);
        position.setSelectedIndex(0);

        basic.setValue(employee.basicSalary);
    }

    private void save() {
        try {
            var h = new EmployeeHistory();
            h.employeeId = employee.employeeId;
            h.eventDate = date.getValue();
            h.eventType = (String) type.getSelectedItem();
            h.deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : null;
            h.positionCode = position.getSelectedItem() instanceof Position p ? p.positionCode : null;
            h.basicSalary = hasBasic.isSelected() ? basic.getValue() : null;
            h.description = description.getText().strip();

            Ui.busy(this, () -> session.employees.addHistory(session.currentUser(), h));

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- テスト用 ---*/

    void fill(String eventType, String text) {
        type.setSelectedItem(eventType);
        description.setText(text);
    }

    void clickSave() { save(); }
}
