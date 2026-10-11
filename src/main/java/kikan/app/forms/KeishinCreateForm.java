package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.Win;

import javax.swing.JComponent;
import java.awt.Color;
import java.time.LocalDate;

/** 経審の新規作成。 */
public final class KeishinCreateForm extends FormBase {
    private final NumericUpDown year = new NumericUpDown();
    private final DatePicker base = Ui.datePicker(150);
    private final TextBox title = Ui.text(360);

    public int fiscalYear() { return year.getValue().intValue(); }
    public LocalDate baseDate() { return base.getValue(); }
    public String title2() { return title.getText().strip(); }

    public KeishinCreateForm(int fiscalYear) {
        Win.width(year, 100);
        year.setMaximum(2999);
        year.setMinimum(2000);
        year.setFont(Ui.FontBase);

        setText("経営事項審査の新規作成");
        font(Ui.FontBase);
        sizable(false);
        clientSize(560, 220);
        backColor(Color.WHITE);

        year.setValue(fiscalYear);
        base.setValue(LocalDate.of(fiscalYear + 1, 3, 31));
        title.setText(fiscalYear + "年度 経営事項審査");

        var y = new int[] {24};
        java.util.function.BiConsumer<String, JComponent> row = (caption, c) -> {
            var l = Ui.caption(caption);
            Win.add(content(), l, 24, y[0] + 4);
            Win.add(content(), c, 150, y[0]);
            y[0] += Win.heightOf(c) + 14;
        };

        row.accept("対象年度", year);
        row.accept("審査基準日", base);
        row.accept("件名", title);

        var hint = Ui.label("審査基準日は、通常は直前の決算日です。", Ui.FontSub, Ui.TextSub);
        Win.add(content(), hint, 150, y[0]);

        var ok = Ui.primaryButton("作成", 110);
        Win.add(content(), ok, 560 - 240, 220 - 48);
        ok.addActionListener(e -> ok());

        var cancel = Ui.normalButton("キャンセル", 110);
        Win.add(content(), cancel, 560 - 124, 220 - 48);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        acceptButton(ok);
        cancelButton(cancel);
    }

    /** 「作成」ボタンの処理 (テストからも呼ぶ)。 */
    public void ok() {
        if (title.getText() == null || title.getText().isBlank()) {
            Ui.warn(this, "件名を入力してください。");
            return;
        }
        setDialogResult(DialogResult.OK);
    }
}
