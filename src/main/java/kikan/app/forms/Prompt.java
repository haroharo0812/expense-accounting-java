package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.Win;

import java.awt.Component;

/** 1 行の文字列を受け取る小さな入力ダイアログ (C# の BudgetView.cs にある internal static class Prompt)。 */
final class Prompt {
    private Prompt() { }

    /** テスト用 : 画面を出さずに返す答え (null なら画面を出す)。 */
    static volatile String testAnswer;

    public static String show(Component owner, String title, String message) {
        if (Ui.testMode && testAnswer != null) return testAnswer;

        var form = new FormBase();
        form.setText(title);
        form.sizable(false);
        form.size(480, 190);
        form.backColor(Ui.Surface);
        form.font(Ui.FontBase);

        var label = Ui.label(message, Ui.FontBase, Ui.TextMain);
        var text = Ui.text(430);

        var ok = Ui.primaryButton("OK", 100);
        ok.addActionListener(e -> form.setDialogResult(DialogResult.OK));

        var cancel = Ui.normalButton("キャンセル", 100);
        cancel.addActionListener(e -> form.setDialogResult(DialogResult.CANCEL));

        Win.add(form.content(), label, 16, 18);
        Win.add(form.content(), text, 16, 46);
        Win.add(form.content(), ok, 240, 96);
        Win.add(form.content(), cancel, 350, 96);
        form.acceptButton(ok);
        form.cancelButton(cancel);

        return form.showDialog(owner) == DialogResult.OK ? text.getText().strip() : null;
    }
}
