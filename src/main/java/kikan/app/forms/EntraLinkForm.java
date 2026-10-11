package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.models.User;
import kikan.core.services.EntraSignIn;

import javax.swing.JLabel;
import javax.swing.JPasswordField;
import java.awt.Color;

/**
 * Microsoft アカウントを既存の利用者に紐づける画面。
 *
 * Entra ID のサインインには成功したが、対応する利用者がまだ登録されていないときに出す。
 * ログインID とパスワードで本人であることを確かめてから紐づけるため、
 * 管理者を待たずに利用者自身で復旧できる。
 */
public final class EntraLinkForm extends FormBase {

    private final Session session;
    private final EntraSignIn signIn;

    private final TextBox loginId = Ui.text(240);
    private final JPasswordField password = new JPasswordField();
    private final JLabel error = new JLabel();

    /** 紐づけに成功したときの利用者。 */
    private User linkedUser;

    public User linkedUser() {
        return linkedUser;
    }

    public EntraLinkForm(Session session, EntraSignIn signIn) {
        this.session = session;
        this.signIn = signIn;

        setText("Microsoft アカウントの紐づけ");
        sizable(false);
        clientSize(600, 300);
        backColor(Color.WHITE);
        font(Ui.FontBase);

        error.setFont(Ui.FontSub);
        error.setForeground(Ui.Danger);
        error.setVerticalAlignment(JLabel.TOP);

        var heading = Ui.heading("Microsoft アカウントの紐づけ");
        Win.add(content(), heading, 28, 24);

        var description = Ui.multiline("サインインした " + signIn.userPrincipalName + " は、まだこのシステムの利用者と\n"
                + "結び付いていません。ログインID とパスワードを入力すると、その利用者に紐づけます。", Ui.FontBase, Ui.TextSub, 0);
        Win.add(content(), description, 28, 58, 544, 44);

        Win.add(content(), Ui.caption("ログインID"), 28, 116);
        Win.add(content(), loginId, 150, 112);

        Win.add(content(), Ui.caption("パスワード"), 28, 152);
        password.setFont(Ui.FontBase);
        Win.add(content(), password, 150, 148, 240, 25);

        Win.add(content(), error, 150, 176, 400, 40);

        var link = Ui.primaryButton("紐づけてログイン", 170);
        Win.add(content(), link, 150, 232);
        link.addActionListener(e -> tryLink());

        var cancel = Ui.normalButton("キャンセル", 110);
        Win.add(content(), cancel, 334, 232);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        acceptButton(link);
        cancelButton(cancel);
        onShown(loginId::requestFocusInWindow);
    }

    private void tryLink() {
        error.setText("");

        try {
            var result = Ui.busyResult(this,
                    () -> session.auth.linkAndLogin(loginId.getText(), new String(password.getPassword()), signIn));

            if (!result.success || result.user == null) {
                error.setText(Ui.toHtml(result.errorMessage != null ? result.errorMessage : "紐づけできませんでした。", 390));
                password.setText("");
                password.requestFocusInWindow();
                return;
            }

            linkedUser = result.user;
            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }
}
