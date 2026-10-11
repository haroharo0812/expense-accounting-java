package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.Win;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import java.awt.Color;

/** マスタ編集ダイアログの共通土台。 */
public abstract class MasterEditFormBase extends FormBase {
    private int y = 18;
    private final int clientWidth;
    private final int clientHeight;

    protected MasterEditFormBase(String title, int width, int height) {
        clientWidth = width;
        clientHeight = height;

        setText(title);
        font(Ui.FontBase);
        backColor(Color.WHITE);
        sizable(false);
        clientSize(width, height);

        var head = Ui.heading(title);
        Win.add(content(), head, 20, y);
        y += 44;
    }

    protected int labelX = 20;
    protected int inputX = 160;
    protected int rowHeight = 32;

    protected void row(String caption, JComponent input) {
        var l = Ui.caption(caption);
        Win.add(content(), l, labelX, y + 4);
        Win.add(content(), input, inputX, y);
        y += rowHeight;
    }

    protected void row(JComponent input) {
        Win.add(content(), input, inputX, y);
        y += rowHeight - 6;
    }

    protected void note(String text) {
        var l = Ui.multiline(text, Ui.FontSub, Ui.TextSub, 0);
        Win.add(content(), l, labelX, y, clientWidth - 40, 32);
        y += 36;
    }

    protected void addButtons(Runnable onSave) {
        var by = clientHeight - 48;

        var ok = Ui.primaryButton("保存", 100);
        ok.addActionListener(e -> {
            try {
                onSave.run();
            } catch (Exception ex) {
                Ui.showException(this, ex);
            }
        });
        Win.add(content(), ok, clientWidth - 230, by);

        var cancel = Ui.normalButton("キャンセル", 100);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));
        Win.add(content(), cancel, clientWidth - 120, by);

        acceptButton(ok);
        cancelButton(cancel);
    }

    protected void done() {
        setDialogResult(DialogResult.OK);
    }

    /** C# の new CheckBox { Text = ..., Font = Ui.FontBase, AutoSize = true }。 */
    protected static JCheckBox checkBox(String text, boolean checked) {
        var c = new JCheckBox(text, checked);
        c.setFont(Ui.FontBase);
        c.setOpaque(false);
        return c;
    }

    /** C# の new NumericUpDown { Width = w, Font = Ui.FontBase, Maximum = max, TextAlign = Right }。 */
    protected static kikan.app.win.NumericUpDown number(int width, long maximum) {
        var n = new kikan.app.win.NumericUpDown();
        Win.width(n, width);
        n.setFont(Ui.FontBase);
        n.setMaximum(maximum);
        n.setTextAlignRight(true);
        return n;
    }

    /** 空白なら null、それ以外は前後の空白を除いた値。 */
    protected static String empty(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
