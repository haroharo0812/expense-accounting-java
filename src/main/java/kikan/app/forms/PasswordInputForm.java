package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.Win;
import kikan.core.services.PasswordHasher;

import javax.swing.JPasswordField;
import java.awt.Color;

/** パスワード入力ダイアログ。 */
public final class PasswordInputForm extends FormBase {
    private final JPasswordField pw1 = passwordBox();
    private final JPasswordField pw2 = passwordBox();

    private static JPasswordField passwordBox() {
        var p = new JPasswordField();
        p.setFont(Ui.FontBase);
        Win.size(p, 240, 25);
        return p;
    }

    public String password() {
        return new String(pw1.getPassword());
    }

    /** 入力欄に値を入れる (テストから使う)。 */
    public void setValues(String first, String second) {
        pw1.setText(first);
        pw2.setText(second);
    }

    public PasswordInputForm(String message) {
        setText("パスワードの設定");
        font(Ui.FontBase);
        backColor(Color.WHITE);
        sizable(false);
        clientSize(440, 260);

        var y = 18;
        var head = Ui.heading("パスワードの設定");
        Win.add(content(), head, 20, y);
        y += 40;

        var msg = Ui.multiline(message + "\n8文字以上・英大小文字/数字/記号のうち3種類以上。", Ui.FontSub, Ui.TextSub, 0);
        Win.add(content(), msg, 20, y, 400, 40);
        y += 50;

        var l1 = Ui.caption("新しいパスワード");
        Win.add(content(), l1, 20, y + 4);
        Win.add(content(), pw1, 170, y);
        y += 34;

        var l2 = Ui.caption("確認のため再入力");
        Win.add(content(), l2, 20, y + 4);
        Win.add(content(), pw2, 170, y);
        y += 48;

        var ok = Ui.primaryButton("設定する", 110);
        Win.add(content(), ok, 200, y);
        ok.addActionListener(e -> {
            var a = new String(pw1.getPassword());
            var b = new String(pw2.getPassword());
            if (!a.equals(b)) {
                Ui.warn(this, "パスワードが一致しません。");
                return;
            }
            var err = PasswordHasher.validateStrength(a);
            if (err != null) {
                Ui.warn(this, err);
                return;
            }
            setDialogResult(DialogResult.OK);
        });

        var cancel = Ui.normalButton("キャンセル", 100);
        Win.add(content(), cancel, 320, y);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        acceptButton(ok);
        cancelButton(cancel);
    }
}
