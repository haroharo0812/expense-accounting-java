package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.core.models.Department;
import kikan.core.models.User;

import javax.swing.JCheckBox;
import java.util.List;

/** 部門の新規登録・編集。 */
public final class DeptEditForm extends MasterEditFormBase {
    private final Session session;
    private final Department original;

    private final TextBox code = Ui.text(140);
    private final TextBox name = Ui.text(240);
    private final ComboBox parent = Ui.combo(240);
    private final ComboBox manager = Ui.combo(240);
    private final NumericUpDown order = number(100, 9999);
    private final JCheckBox active = checkBox("有効", true);

    private final List<Department> departments;
    private final List<User> users;

    public DeptEditForm(Session session, Department original) {
        super(original == null ? "部門の新規登録" : "部門の編集", 500, 360);
        this.session = session;
        this.original = original;
        departments = session.master.listDepartments(false, true);
        users = session.master.listUsers(false);

        parent.addItems("(なし)");
        for (var d : departments) {
            if (original != null && d.deptCode.equals(original.deptCode)) continue;
            parent.addItems(d);
        }

        manager.addItems("(未設定)");
        for (var u : users) manager.addItems(u);

        row("部門コード", code);
        row("部門名", name);
        row("上位部門", parent);
        row("部門長", manager);
        row("表示順", order);
        row(active);

        addButtons(this::save);
        loadValues();
    }

    private void loadValues() {
        parent.setSelectedIndex(0);
        manager.setSelectedIndex(0);

        if (original == null) return;

        code.setText(original.deptCode);
        code.setReadOnly(true);
        code.setBackground(Ui.Surface);
        name.setText(original.deptName);
        order.setValue(original.displayOrder);
        active.setSelected(original.isActive);

        if (original.parentDeptCode != null) {
            var pc = original.parentDeptCode;
            var list = departments.stream().filter(d -> !d.deptCode.equals(original.deptCode)).toList();
            var idx = -1;
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).deptCode.equals(pc)) {
                    idx = i;
                    break;
                }
            }
            if (idx >= 0) parent.setSelectedIndex(idx + 1);
        }

        if (original.managerUserId != null) {
            int mid = original.managerUserId;
            var idx = -1;
            for (int i = 0; i < users.size(); i++) {
                if (users.get(i).userId == mid) {
                    idx = i;
                    break;
                }
            }
            if (idx >= 0) manager.setSelectedIndex(idx + 1);
        }
    }

    /** 保存ボタンの処理 (テストから使う)。 */
    public void save() {
        if (code.getText().isBlank()) {
            Ui.warn(this, "部門コードを入力してください。");
            return;
        }
        if (name.getText().isBlank()) {
            Ui.warn(this, "部門名を入力してください。");
            return;
        }

        var dept = new Department();
        dept.deptCode = code.getText().strip();
        dept.deptName = name.getText().strip();
        dept.parentDeptCode = parent.getSelectedItem() instanceof Department d ? d.deptCode : null;
        dept.managerUserId = manager.getSelectedItem() instanceof User u ? u.userId : null;
        dept.displayOrder = order.getValue().intValue();
        dept.isActive = active.isSelected();

        session.master.saveDepartment(session.currentUser(), dept, original == null);
        done();
    }

    /*--- 入力欄 (テストから使う) ---*/
    public TextBox codeBox() { return code; }
    public TextBox nameBox() { return name; }
    public NumericUpDown orderBox() { return order; }
    public ComboBox parentBox() { return parent; }
    public ComboBox managerBox() { return manager; }
}
