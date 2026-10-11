package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.TextArea;
import kikan.app.win.Win;

import javax.swing.SwingUtilities;
import java.awt.Color;

/** コメント入力の汎用ダイアログ。承認・差戻し・取消の理由入力に使う。 */
public final class CommentForm extends FormBase {

    private final TextArea text = new TextArea(460, 120);
    private final boolean required;

    public String comment() {
        return text.getText().strip();
    }

    public CommentForm(String title, String message, boolean required) {
        this(title, message, required, "OK");
    }

    public CommentForm(String title, String message, boolean required, String okText) {
        this.required = required;

        setText(title);
        font(Ui.FontBase);
        backColor(Color.WHITE);
        sizable(false);
        clientSize(500, 280);

        var head = Ui.heading(title);
        Win.add(content(), head, 20, 16);

        var msg = Ui.multiline(message, Ui.FontBase, Ui.TextMain, 450);
        Win.add(content(), msg, 20, 52, 460, 56);

        var cap = Ui.caption(required ? "コメント (必須)" : "コメント (任意)");
        Win.add(content(), cap, 20, 112);

        Win.add(content(), text, 20, 132);

        var ok = Ui.primaryButton(okText, 110);
        Win.add(content(), ok, 258, 268 - 40);
        ok.addActionListener(e -> apply());

        var cancel = Ui.normalButton("キャンセル", 100);
        Win.add(content(), cancel, 378, 268 - 40);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        cancelButton(cancel);
        onShown(() -> SwingUtilities.invokeLater(() -> text.area().requestFocusInWindow()));
    }

    /** テストから入力するため。 */
    public void setComment(String value) {
        text.setText(value);
    }

    /** OK ボタンの処理 (テストからも呼ぶ)。 */
    public void apply() {
        if (required && text.getText().isBlank()) {
            Ui.warn(this, "コメントを入力してください。");
            text.area().requestFocusInWindow();
            return;
        }
        setDialogResult(DialogResult.OK);
    }
}
