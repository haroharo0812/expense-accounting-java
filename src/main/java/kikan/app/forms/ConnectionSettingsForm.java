package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.data.AppSettings;
import kikan.core.data.ConnectionStrings;
import kikan.core.data.Database;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPasswordField;
import java.util.LinkedHashMap;

/** 接続文字列の設定。起動時に接続できなかった場合に表示する。 */
public final class ConnectionSettingsForm extends FormBase {

    private final TextBox server = Ui.text(300);
    private final TextBox database = Ui.text(300);
    private final JCheckBox integrated = new JCheckBox("Windows 認証を使用する", true);
    private final TextBox userId = Ui.text(300);
    private final JPasswordField password = new JPasswordField();
    private final JLabel status = new JLabel();

    private final AppSettings settings;

    public AppSettings settings() {
        return settings;
    }

    public ConnectionSettingsForm(AppSettings settings, String error) {
        this.settings = settings;

        setText("データベース接続設定");
        font(Ui.FontBase);
        backColor(Ui.Surface);
        sizable(false);
        centerParent(false);
        clientSize(520, 400);

        integrated.setFont(Ui.FontBase);
        integrated.setOpaque(false);
        password.setFont(Ui.FontBase);
        Win.size(password, 300, 25);
        status.setFont(Ui.FontBase);
        status.setForeground(Ui.Danger);
        status.setVerticalAlignment(JLabel.TOP);

        var b = ConnectionStrings.parse(settings.connectionString);
        server.setText(b.getOrDefault("Data Source", ""));
        var db = b.getOrDefault("Initial Catalog", "");
        database.setText(db.isBlank() ? "ExpenseAccountingDb" : db);
        var is = b.getOrDefault("Integrated Security", "false").toLowerCase();
        integrated.setSelected(is.equals("true") || is.equals("sspi") || is.equals("yes"));
        userId.setText(b.getOrDefault("User ID", ""));

        int y = 16;

        var title = Ui.heading("データベースに接続できません");
        Win.add(content(), title, 20, y);
        y += 34;

        var desc = Ui.multiline("SQL Server の場所を指定してください。\n"
                + "未インストールの場合は db\\install-sqlexpress.cmd を管理者として実行してください。", Ui.FontSub, Ui.TextSub, 0);
        Win.add(content(), desc, 20, y, 480, 36);
        y += 44;

        y = addRow("サーバー", server, y);
        y = addRow("データベース", database, y);

        Win.add(content(), integrated, 140, y);
        y += 30;

        y = addRow("ログインID", userId, y);
        y = addRow("パスワード", password, y);

        setStatus(error == null ? "" : "前回のエラー : " + error, Ui.Danger);
        Win.add(content(), status, 20, y, 470, 40);
        y += 48;

        var test = Ui.normalButton("接続テスト", 110);
        Win.add(content(), test, 150, y);
        test.addActionListener(e -> testConnection());

        var ok = Ui.primaryButton("保存して続行", 120);
        Win.add(content(), ok, 270, y);
        ok.addActionListener(e -> saveAndClose());

        var cancel = Ui.normalButton("終了", 80);
        Win.add(content(), cancel, 400, y);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        integrated.addItemListener(e -> updateAuthEnabled());
        updateAuthEnabled();

        acceptButton(ok);
        cancelButton(cancel);
    }

    private int addRow(String caption, JComponent input, int y) {
        var lbl = Ui.caption(caption);
        Win.add(content(), lbl, 20, y + 4);
        Win.add(content(), input, 140, y);
        return y + 32;
    }

    private void setStatus(String text, java.awt.Color color) {
        status.setForeground(color);
        status.setText(Ui.toHtml(text, 460));
    }

    private void updateAuthEnabled() {
        userId.setEnabled(!integrated.isSelected());
        password.setEnabled(!integrated.isSelected());
    }

    private String buildConnectionString() {
        var m = new LinkedHashMap<String, String>();
        m.put("Data Source", server.getText().trim());
        m.put("Initial Catalog", database.getText().trim());
        m.put("Integrated Security", integrated.isSelected() ? "True" : "False");
        if (!integrated.isSelected()) {
            m.put("User ID", userId.getText().trim());
            m.put("Password", new String(password.getPassword()));
        }
        m.put("Connect Timeout", "15");
        m.put("Encrypt", "False");
        m.put("Trust Server Certificate", "True");
        return ConnectionStrings.build(m);
    }

    private void testConnection() {
        Ui.busy(this, () -> {
            var err = new Database(buildConnectionString()).testConnection();
            if (err == null) setStatus("接続に成功しました。", Ui.Accent);
            else setStatus(err, Ui.Danger);
        });
    }

    private void saveAndClose() {
        var cs = buildConnectionString();
        var err = new Database(cs).testConnection();
        if (err != null) {
            setStatus(err, Ui.Danger);
            if (!Ui.confirm(this, "接続できませんでしたが、この内容で保存しますか?")) return;
        }

        settings.connectionString = cs;
        try {
            settings.save();
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        setDialogResult(DialogResult.OK);
    }
}
