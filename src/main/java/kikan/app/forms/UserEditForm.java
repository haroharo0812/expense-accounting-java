package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.User;

import javax.swing.JCheckBox;
import javax.swing.JPasswordField;
import java.util.List;
import java.util.Objects;

/** 利用者の新規登録・編集。 */
public final class UserEditForm extends MasterEditFormBase {
    private final Session session;
    private final User original;

    private final TextBox loginId = Ui.text(200);
    private final TextBox userName = Ui.text(240);
    private final ComboBox role = Ui.combo(200);
    private final ComboBox dept = Ui.combo(240);
    private final TextBox email = Ui.text(280);
    private final TextBox entraObjectId = Ui.text(280);
    private final TextBox bankCode = Ui.text(80);
    private final TextBox branchCode = Ui.text(80);
    private final ComboBox accType = Ui.combo(110);
    private final TextBox accNo = Ui.text(120);
    private final TextBox accKana = Ui.text(240);
    private final JPasswordField password = new JPasswordField();
    private final JCheckBox active = checkBox("有効", true);

    private final List<Department> departments;

    private record Role(String code, String name) { }

    private static final Role[] Roles = {
        new Role(Codes.RoleEmployee, "一般"),
        new Role(Codes.RoleManager, "部門長"),
        new Role(Codes.RoleAccounting, "経理"),
        new Role(Codes.RoleExecutive, "役員"),
        new Role(Codes.RoleAdmin, "システム管理者"),
    };

    public UserEditForm(Session session, User original) {
        super(original == null ? "利用者の新規登録" : "利用者の編集", 520, 640);
        this.session = session;
        this.original = original;
        departments = session.master.listDepartments(false);

        password.setFont(Ui.FontBase);
        Win.size(password, 200, 25);

        for (var r : Roles) role.addItems(r.name());
        dept.displayMember(x -> ((Department) x).deptName);
        for (var d : departments) dept.addItems(d);
        accType.addItems("(なし)", "普通", "当座");

        row("ログインID", loginId);
        row("氏名", userName);
        row("ロール", role);
        row("所属部門", dept);
        row("メールアドレス", email);

        if (original == null) {
            row("初期パスワード", password);
        }

        if (original != null && session.entra.isConfigured()) {
            note("Microsoft Entra ID (オブジェクト ID を登録するとサインインで照合されます)");
            entraObjectId.setPlaceholderText("未設定 (初回サインイン時にメールアドレスで自動紐づけ)");
            row("オブジェクト ID", entraObjectId);
        }

        note("振込先口座 (立替精算の支払・全銀データ出力に使用します)");
        row("銀行コード", bankCode);
        row("支店コード", branchCode);
        row("預金種目", accType);
        row("口座番号", accNo);
        row("口座名義 (半角カナ)", accKana);
        row(active);

        addButtons(this::save);
        loadValues();
    }

    private static int roleIndex(String code) {
        for (int i = 0; i < Roles.length; i++) if (Roles[i].code().equals(code)) return i;
        return -1;
    }

    private void loadValues() {
        if (original == null) {
            role.setSelectedIndex(0);
            if (dept.itemCount() > 0) dept.setSelectedIndex(0);
            accType.setSelectedIndex(0);
            return;
        }

        loginId.setText(original.loginId);
        loginId.setReadOnly(true);
        loginId.setBackground(Ui.Surface);
        userName.setText(original.userName);
        role.setSelectedIndex(Math.max(0, roleIndex(original.roleCode)));
        var di = -1;
        for (int i = 0; i < departments.size(); i++) {
            if (departments.get(i).deptCode.equals(original.deptCode)) {
                di = i;
                break;
            }
        }
        if (dept.itemCount() > 0) dept.setSelectedIndex(Math.max(0, di));
        email.setText(original.email != null ? original.email : "");
        entraObjectId.setText(original.entraObjectId != null ? original.entraObjectId : "");
        bankCode.setText(original.bankCode != null ? original.bankCode : "");
        branchCode.setText(original.branchCode != null ? original.branchCode : "");
        accType.setSelectedIndex("1".equals(original.bankAccountType) ? 1 : "2".equals(original.bankAccountType) ? 2 : 0);
        accNo.setText(original.bankAccountNo != null ? original.bankAccountNo : "");
        accKana.setText(original.bankAccountKana != null ? original.bankAccountKana : "");
        active.setSelected(original.isActive);
    }

    /** 保存ボタンの処理 (テストから使う)。 */
    public void save() {
        if (loginId.getText() == null || loginId.getText().isBlank()) {
            Ui.warn(this, "ログインIDを入力してください。");
            return;
        }
        if (userName.getText() == null || userName.getText().isBlank()) {
            Ui.warn(this, "氏名を入力してください。");
            return;
        }
        if (!(dept.getSelectedItem() instanceof Department d)) {
            Ui.warn(this, "部門を選択してください。");
            return;
        }

        var user = new User();
        user.userId = original != null ? original.userId : 0;
        user.loginId = loginId.getText().strip();
        user.userName = userName.getText().strip();
        user.roleCode = Roles[Math.max(0, role.getSelectedIndex())].code();
        user.deptCode = d.deptCode;
        user.email = empty(email.getText());
        user.bankCode = empty(bankCode.getText());
        user.branchCode = empty(branchCode.getText());
        user.bankAccountType = switch (accType.getSelectedIndex()) {
            case 1 -> "1";
            case 2 -> "2";
            default -> null;
        };
        user.bankAccountNo = empty(accNo.getText());
        user.bankAccountKana = empty(accKana.getText());
        user.isActive = active.isSelected();

        var error = original == null
                ? session.master.createUser(session.currentUser(), user, new String(password.getPassword()))
                : session.master.updateUser(session.currentUser(), user);

        if (error != null) {
            Ui.warn(this, error);
            return;
        }

        if (original != null && session.entra.isConfigured()
                && !Objects.equals(empty(entraObjectId.getText()), original.entraObjectId)) {
            try {
                session.auth.setEntraObjectId(session.currentUser(), original.userId, empty(entraObjectId.getText()));
            } catch (Exception ex) {
                Ui.showException(this, ex);
                return;
            }
        }

        done();
    }

    /*--- 入力欄 (テストから使う) ---*/
    public TextBox loginIdBox() { return loginId; }
    public TextBox userNameBox() { return userName; }
    public TextBox emailBox() { return email; }
    public TextBox bankCodeBox() { return bankCode; }
    public ComboBox roleBox() { return role; }
    public JPasswordField passwordBox() { return password; }
}
