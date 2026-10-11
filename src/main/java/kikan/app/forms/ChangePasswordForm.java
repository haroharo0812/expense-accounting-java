package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.Win;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPasswordField;
import java.awt.Color;

/** パスワード変更。 */
public final class ChangePasswordForm extends FormBase {

    private final Session session;
    private final JPasswordField current = password();
    private final JPasswordField newPassword = password();
    private final JPasswordField confirmPassword = password();
    private final JLabel message = new JLabel();

    private static JPasswordField password() {
        var p = new JPasswordField();
        p.setFont(Ui.FontBase);
        Win.size(p, 240, 25);
        return p;
    }

    public ChangePasswordForm(Session session) {
        this.session = session;

        setText("パスワード変更");
        font(Ui.FontBase);
        backColor(Color.WHITE);
        sizable(false);
        clientSize(420, 330);

        message.setFont(Ui.FontSub);
        message.setForeground(Ui.Danger);
        message.setVerticalAlignment(JLabel.TOP);

        int y = 20;
        var title = Ui.heading("パスワード変更");
        Win.add(content(), title, 20, y);
        y += 40;

        var hint = Ui.multiline("8文字以上で、英大文字・英小文字・数字・記号のうち\n3種類以上を含めてください。", Ui.FontSub, Ui.TextSub, 0);
        Win.add(content(), hint, 20, y, 380, 36);
        y += 44;

        y = addRow("現在のパスワード", current, y);
        y = addRow("新しいパスワード", newPassword, y);
        y = addRow("確認のため再入力", confirmPassword, y);

        Win.add(content(), message, 20, y, 300, 40);
        y += 46;

        var ok = Ui.primaryButton("変更する", 110);
        Win.add(content(), ok, 180, y);
        ok.addActionListener(e -> apply());

        var cancel = Ui.normalButton("キャンセル", 100);
        Win.add(content(), cancel, 300, y);
        cancel.addActionListener(e -> close());

        acceptButton(ok);
        cancelButton(cancel);
    }

    private int addRow(String caption, JComponent input, int y) {
        var l = Ui.caption(caption);
        Win.add(content(), l, 20, y + 4);
        Win.add(content(), input, 160, y);
        return y + 34;
    }

    /** 入力欄 (テストから使う)。 */
    public void setValues(String currentPassword, String newValue, String confirmValue) {
        current.setText(currentPassword);
        newPassword.setText(newValue);
        confirmPassword.setText(confirmValue);
    }

    public String messageText() {
        return message.getText();
    }

    public void apply() {
        message.setForeground(Ui.Danger);

        var nw = new String(newPassword.getPassword());
        if (!nw.equals(new String(confirmPassword.getPassword()))) {
            message.setText("新しいパスワードが一致しません。");
            return;
        }

        try {
            var error = session.auth.changePassword(session.currentUser(), new String(current.getPassword()), nw);
            if (error != null) {
                message.setText(Ui.toHtml(error, 290));
                return;
            }

            Ui.info(this, "パスワードを変更しました。");
            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }
}
