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
import kikan.app.win.GridColumn;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.Employee;
import kikan.core.models.EmployeePay;
import kikan.core.models.PayItem;
import kikan.core.models.Position;
import kikan.core.models.User;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/**
 * 社員の登録・編集。個人情報・所属・給与の情報をひとつの画面でまとめて扱う。
 * マイナンバーは取り扱いに別の管理体制が要るため、この画面では持たない。
 */
public final class EmployeeEditForm extends FormBase {
    private final Session session;
    private final Employee employee;

    private final TextBox no = Ui.text(120);
    private final TextBox lastName = Ui.text(120);
    private final TextBox firstName = Ui.text(120);
    private final TextBox lastKana = Ui.text(120);
    private final TextBox firstKana = Ui.text(120);
    private final ComboBox gender = Ui.combo(100);
    private final DatePicker birth = Ui.datePicker();
    private final JCheckBox hasBirth = BulletinView.checkBox("生年月日あり");

    private final ComboBox dept = Ui.combo(160);
    private final ComboBox position = Ui.combo(160);
    private final ComboBox type = Ui.combo(160);
    private final ComboBox status = Ui.combo(120);
    private final ComboBox user = Ui.combo(200);
    private final DatePicker hire = Ui.datePicker();
    private final DatePicker retire = Ui.datePicker();
    private final JCheckBox hasRetire = BulletinView.checkBox("退職日あり");

    private final TextBox postal = Ui.text(90);
    private final TextBox address = Ui.text(400);
    private final TextBox phone = Ui.text(140);
    private final TextBox emName = Ui.text(140);
    private final TextBox emPhone = Ui.text(140);

    private final NumericUpDown basic = Ui.money();
    private final NumericUpDown commute = Ui.money();
    private final NumericUpDown resTax = Ui.money();
    private final NumericUpDown dependents = new NumericUpDown();
    private final JCheckBox spouse = BulletinView.checkBox("配偶者あり");
    private final JCheckBox health = BulletinView.checkBox("健康保険");
    private final JCheckBox pension = BulletinView.checkBox("厚生年金");
    private final JCheckBox empIns = BulletinView.checkBox("雇用保険");

    private final DataGridView pays = Ui.grid();
    private final TextBox remarks = Ui.text(560);
    private final JLabel estimate = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<PayItem> payItems = new ArrayList<>();

    public EmployeeEditForm(Session session, Employee employee) {
        this.session = session;
        this.employee = employee;

        Win.width(dependents, 70);
        dependents.setFont(Ui.FontBase);
        dependents.setMaximum(20);
        dependents.setTextAlignRight(true);

        setText(employee.employeeId == 0 ? "社員の登録" : "社員 - " + employee.displayName());
        size(1000, 800);
        minimumSize(900, 720);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildPays());
        add(buildBottom());
        add(buildBody());
        add(Ui.pageHeader("社員情報",
                "所属・役職・基本給を変更すると、人事異動の履歴が自動で残ります。"));

        loadMasters();
        loadEmployee();
    }

    private WPanel buildBody() {
        var card = Ui.card("基本情報");
        card.dock(Dock.FILL);

        var panel = new WPanel().back(Color.WHITE);
        var y = new int[] {10};

        record Item(JComponent control, int x) { }
        java.util.function.Consumer<Item[]> row = items -> {
            for (var it : items) {
                var c = it.control();
                Win.add(panel, c, it.x(), c instanceof JLabel || c instanceof JCheckBox ? y[0] + 4 : y[0]);
            }
            y[0] += 32;
        };

        row.accept(new Item[] {new Item(Ui.caption("社員番号"), 12), new Item(no, 90),
                new Item(Ui.caption("利用者"), 240), new Item(user, 300),
                new Item(Ui.caption("在籍"), 530), new Item(status, 580)});

        row.accept(new Item[] {new Item(Ui.caption("姓"), 12), new Item(lastName, 90),
                new Item(Ui.caption("名"), 230), new Item(firstName, 270),
                new Item(Ui.caption("性別"), 420), new Item(gender, 470)});

        row.accept(new Item[] {new Item(Ui.caption("セイ"), 12), new Item(lastKana, 90),
                new Item(Ui.caption("メイ"), 230), new Item(firstKana, 270),
                new Item(Ui.caption("生年月日"), 420), new Item(birth, 490), new Item(hasBirth, 630)});

        row.accept(new Item[] {new Item(Ui.caption("所属"), 12), new Item(dept, 90),
                new Item(Ui.caption("役職"), 270), new Item(position, 320),
                new Item(Ui.caption("雇用区分"), 500), new Item(type, 570)});

        row.accept(new Item[] {new Item(Ui.caption("入社日"), 12), new Item(hire, 90),
                new Item(Ui.caption("退職日"), 240), new Item(retire, 300), new Item(hasRetire, 440)});

        y[0] += 6;
        row.accept(new Item[] {new Item(Ui.caption("郵便番号"), 12), new Item(postal, 90),
                new Item(Ui.caption("住所"), 200), new Item(address, 250)});

        row.accept(new Item[] {new Item(Ui.caption("電話"), 12), new Item(phone, 90),
                new Item(Ui.caption("緊急連絡先"), 250), new Item(emName, 330), new Item(emPhone, 480)});

        y[0] += 6;
        row.accept(new Item[] {new Item(Ui.caption("基本給"), 12), new Item(basic, 90),
                new Item(Ui.caption("通勤手当"), 240), new Item(commute, 310),
                new Item(Ui.caption("住民税"), 460), new Item(resTax, 520)});

        row.accept(new Item[] {new Item(Ui.caption("扶養親族"), 12), new Item(dependents, 90), new Item(spouse, 175),
                new Item(Ui.caption("加入"), 290), new Item(health, 330), new Item(pension, 420), new Item(empIns, 510)});

        row.accept(new Item[] {new Item(Ui.caption("備考"), 12), new Item(remarks, 90)});

        Win.add(panel, estimate, 90, y[0] + 4);

        basic.onValueChanged(this::updateEstimate);
        commute.onValueChanged(this::updateEstimate);
        position.onSelectedIndexChanged(this::updateEstimate);

        // C# の Panel { AutoScroll = true }
        var scroll = new JScrollPane(panel);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(Color.WHITE);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        Win.dock(scroll, Dock.FILL);
        card.add(scroll);
        return card;
    }

    private WPanel buildPays() {
        var card = Ui.card("固定の手当");
        card.dock(Dock.BOTTOM);
        card.height(170);

        var itemCol = GridColumn.combo("Item", "項目", 200);

        pays.columns.addRange(
                itemCol,
                Ui.col("Amount", "金額", 110, true),
                Ui.col("Remarks", "備考", 400));
        // C# 版の不具合を修正: C# 版は Ui.Grid() の ReadOnly = true のままで、固定の手当を追加・編集できなかった。
        pays.setReadOnly(false);
        pays.setSelectionMode(DataGridView.SelectionMode.CELL_SELECT);
        pays.setAllowUserToAddRows(true);
        pays.setAllowUserToDeleteRows(true);
        pays.onDataError(() -> { });

        card.add(pays);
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

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadMasters() {
        for (var d : session.master.listDepartments().stream().filter(d -> !Codes.DeptCommon.equals(d.deptCode)).toList())
            dept.addItems(d);

        position.addItems("(役職なし)");
        for (var p : session.employees.listPositions()) position.addItems(p);

        user.addItems("(ログインしない社員)");
        for (var u : session.master.listUsers()) user.addItems(u);

        gender.addItems("(未設定)", Codes.GenderMale, Codes.GenderFemale, Codes.GenderOther);
        gender.displayMember(o -> o instanceof String s && s.startsWith("(") ? s : Codes.genderName((String) o));

        type.addItems(Codes.EmpRegular, Codes.EmpContract, Codes.EmpPart, Codes.EmpOfficer);
        type.displayMember(o -> Codes.employmentTypeName((String) o));

        status.addItems(Codes.EmpActive, Codes.EmpLeave, Codes.EmpRetired);
        status.displayMember(o -> Codes.employeeStatusName((String) o));

        payItems = new ArrayList<>(session.employees.listPayItems().stream()
                .filter(i -> i.isEarning() && Codes.PayFixed.equals(i.calcType)).toList());

        pays.columns.get("Item").items(payItems.stream().map(i -> i.payItemName).toList());
    }

    private void loadEmployee() {
        var e = employee;

        no.setText(e.employeeNo);
        lastName.setText(e.lastName);
        firstName.setText(e.firstName);
        lastKana.setText(e.lastNameKana != null ? e.lastNameKana : "");
        firstKana.setText(e.firstNameKana != null ? e.firstNameKana : "");

        gender.setSelectedItem(e.gender == null ? gender.getItemAt(0) : e.gender);
        if (gender.getSelectedIndex() < 0) gender.setSelectedIndex(0);

        hasBirth.setSelected(e.birthDate != null);
        birth.setValue(e.birthDate != null ? e.birthDate : LocalDate.of(1990, 1, 1));
        birth.setEnabled(hasBirth.isSelected());
        hasBirth.addItemListener(ev -> birth.setEnabled(hasBirth.isSelected()));

        dept.setSelectedItem(dept.items().stream()
                .filter(x -> x instanceof Department d && Objects.equals(d.deptCode, e.deptCode)).findFirst().orElse(null));
        if (dept.getSelectedIndex() < 0 && dept.itemCount() > 0) dept.setSelectedIndex(0);

        position.setSelectedItem(position.items().stream()
                .filter(x -> x instanceof Position p && Objects.equals(p.positionCode, e.positionCode)).findFirst()
                .orElse(position.getItemAt(0)));

        user.setSelectedItem(user.items().stream()
                .filter(x -> x instanceof User u && Objects.equals(u.userId, e.userId)).findFirst()
                .orElse(user.getItemAt(0)));

        type.setSelectedItem(e.employmentType);
        status.setSelectedItem(e.status);

        hire.setValue(e.hireDate);
        hasRetire.setSelected(e.retireDate != null);
        retire.setValue(e.retireDate != null ? e.retireDate : LocalDate.now());
        retire.setEnabled(hasRetire.isSelected());
        hasRetire.addItemListener(ev -> retire.setEnabled(hasRetire.isSelected()));

        postal.setText(e.postalCode != null ? e.postalCode : "");
        address.setText(e.address != null ? e.address : "");
        phone.setText(e.phone != null ? e.phone : "");
        emName.setText(e.emergencyName != null ? e.emergencyName : "");
        emPhone.setText(e.emergencyPhone != null ? e.emergencyPhone : "");

        basic.setValue(e.basicSalary);
        commute.setValue(e.commuteAllowance);
        resTax.setValue(e.residentTax);
        dependents.setValue(e.dependentCount);
        spouse.setSelected(e.hasSpouse);
        health.setSelected(e.healthInsured);
        pension.setSelected(e.pensionInsured);
        empIns.setSelected(e.employmentInsured);
        remarks.setText(e.remarks != null ? e.remarks : "");

        pays.rows.clear();
        for (var x : e.fixedPays) {
            var item = payItems.stream().filter(i -> Objects.equals(i.payItemCode, x.payItemCode)).findFirst().orElse(null);
            if (item == null) continue;
            pays.rows.add(item.payItemName, Fmt.n(x.amount, "0"), x.remarks != null ? x.remarks : "");
        }

        updateEstimate();
    }

    /** 入力中の月額の目安を出す。給与計算そのものではなく、入力の確認に使う。 */
    private void updateEstimate() {
        var allowance = position.getSelectedItem() instanceof Position p ? p.allowance : BigDecimal.ZERO;
        var total = basic.getValue().add(allowance).add(commute.getValue());
        estimate.setText("月額の目安 : 基本給 " + Fmt.n0(basic.getValue()) + " + 役職手当 " + Fmt.n0(allowance)
                + " + 通勤手当 " + Fmt.n0(commute.getValue()) + " = " + Fmt.n0(total) + " 円 (固定の手当は別)");
    }

    /*================================================================
     * 保存
     *==============================================================*/

    private void save() {
        try {
            var e = employee;

            e.employeeNo = no.getText().strip();
            e.lastName = lastName.getText().strip();
            e.firstName = firstName.getText().strip();
            e.lastNameKana = lastKana.getText().strip();
            e.firstNameKana = firstKana.getText().strip();
            e.gender = gender.getSelectedItem() instanceof String g && !g.startsWith("(") ? g : null;
            e.birthDate = hasBirth.isSelected() ? birth.getValue() : null;

            e.deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : "";
            e.positionCode = position.getSelectedItem() instanceof Position p ? p.positionCode : null;
            e.positionAllowance = position.getSelectedItem() instanceof Position p2 ? p2.allowance : BigDecimal.ZERO;
            e.userId = user.getSelectedItem() instanceof User u ? u.userId : null;
            e.employmentType = (String) type.getSelectedItem();
            e.status = (String) status.getSelectedItem();
            e.hireDate = hire.getValue();
            e.retireDate = hasRetire.isSelected() ? retire.getValue() : null;

            e.postalCode = postal.getText().strip();
            e.address = address.getText().strip();
            e.phone = phone.getText().strip();
            e.emergencyName = emName.getText().strip();
            e.emergencyPhone = emPhone.getText().strip();

            e.basicSalary = basic.getValue();
            e.commuteAllowance = commute.getValue();
            e.residentTax = resTax.getValue();
            e.dependentCount = dependents.getValue().intValue();
            e.hasSpouse = spouse.isSelected();
            e.healthInsured = health.isSelected();
            e.pensionInsured = pension.isSelected();
            e.employmentInsured = empIns.isSelected();
            e.remarks = remarks.getText().strip();

            e.fixedPays = readPays();

            var warnings = session.employees.validate(e).stream().filter(i -> !i.isError).toList();
            if (!warnings.isEmpty() && !Ui.confirm(this,
                    String.join("\n", warnings.stream().map(i -> "[" + i.target + "] " + i.message).toList())
                            + "\n\n" + "このまま保存しますか?")) {
                return;
            }

            Ui.busy(this, () -> session.employees.save(session.currentUser(), e));

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private List<EmployeePay> readPays() {
        var list = new ArrayList<EmployeePay>();

        for (var row : pays.rows) {
            if (row.isNewRow()) continue;

            var name = row.cells("Item").getValue() instanceof String s ? s : null;
            var item = payItems.stream().filter(i -> Objects.equals(i.payItemName, name)).findFirst().orElse(null);
            if (item == null) continue;

            var amountValue = row.cells("Amount").getValue();
            var amount = TaskProgressForm.tryDecimal(amountValue == null ? null : amountValue.toString());
            if (amount.signum() == 0) continue;

            var p = new EmployeePay();
            p.employeeId = employee.employeeId;
            p.payItemCode = item.payItemCode;
            p.amount = amount;
            var r = row.cells("Remarks").getValue();
            p.remarks = r == null ? null : r.toString();
            list.add(p);
        }

        // 同じ項目を 2 行入れられないようにする (データベース側も一意制約で守っている)
        var first = new LinkedHashMap<String, EmployeePay>();
        for (var p : list) first.putIfAbsent(p.payItemCode, p);
        return new ArrayList<>(first.values());
    }

    /*--- テスト用 ---*/

    void fill(String employeeNo, String last, String first, BigDecimal basicSalary) {
        no.setText(employeeNo);
        lastName.setText(last);
        firstName.setText(first);
        basic.setValue(basicSalary);
    }

    void setBirth(LocalDate date) {
        hasBirth.setSelected(date != null);
        if (date != null) birth.setValue(date);
    }

    void selectPosition(String positionCode) {
        for (var item : position.items())
            if (item instanceof Position p && p.positionCode.equals(positionCode)) position.setSelectedItem(item);
    }

    void selectDept(String deptCode) {
        for (var item : dept.items())
            if (item instanceof Department d && d.deptCode.equals(deptCode)) dept.setSelectedItem(item);
    }

    /** 固定の手当の入力用の空行に、利用者と同じように項目と金額を入れる (テスト用)。入れられなければ false。 */
    boolean typePayRow(String itemName, String amount) {
        var t = pays.table();
        int r = t.getRowCount() - 1;
        int itemCol = pays.columns.indexOf("Item");
        int amountCol = pays.columns.indexOf("Amount");
        if (!t.isCellEditable(r, itemCol) || !t.isCellEditable(r, amountCol)) return false;
        t.setValueAt(itemName, r, itemCol);
        t.setValueAt(amount, r, amountCol);
        return true;
    }

    /** 既存の行の金額を書き換える (テスト用)。 */
    boolean editPayAmount(int row, String amount) {
        var t = pays.table();
        int amountCol = pays.columns.indexOf("Amount");
        if (!t.isCellEditable(row, amountCol)) return false;
        t.setValueAt(amount, row, amountCol);
        return true;
    }

    String estimateText() { return estimate.getText(); }
    void clickSave() { save(); }
}
