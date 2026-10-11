package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.Win;

import javax.swing.JComponent;
import java.awt.Color;
import java.time.LocalDate;

/** 連結パッケージの新規作成。 */
public final class ConsolidationCreateForm extends FormBase {
    private final NumericUpDown year = new NumericUpDown();
    private final ComboBox period = Ui.combo(160);
    private final TextBox title = Ui.text(360);
    private final DatePicker base = Ui.datePicker(150);

    public int fiscalYear() {
        return year.getValue().intValue();
    }

    public int periodNo() {
        return period.getSelectedIndex() == 0 ? 13 : period.getSelectedIndex();
    }

    public String entryTitle() {
        return title.getText().strip();
    }

    public LocalDate baseDate() {
        return base.getValue();
    }

    private int y = 24;

    public ConsolidationCreateForm(Session session) {
        Win.width(year, 100);
        year.setMaximum(2999);
        year.setMinimum(2000);
        year.setFont(Ui.FontBase);

        setText("連結パッケージの新規作成");
        font(Ui.FontBase);
        sizable(false);
        clientSize(560, 250);
        backColor(Color.WHITE);

        period.addItems("通期 (年度末)", "第1期", "第2期", "第3期", "第4期",
                "第5期", "第6期", "第7期", "第8期", "第9期", "第10期", "第11期", "第12期");
        period.setSelectedIndex(0);

        year.setValue(session.currentFiscalYear());
        base.setValue(LocalDate.of(session.currentFiscalYear() + 1, 3, 31));
        title.setText(session.currentFiscalYear() + "年度 連結決算");

        row("会計年度", year);
        row("対象", period);
        row("件名", title);
        row("連結決算日", base);

        var ok = Ui.primaryButton("作成", 110);
        Win.add(content(), ok, 560 - 240, 250 - 48);
        ok.addActionListener(e -> {
            if (title.getText().isBlank()) {
                Ui.warn(this, "件名を入力してください。");
                return;
            }
            setDialogResult(DialogResult.OK);
        });

        var cancel = Ui.normalButton("キャンセル", 110);
        Win.add(content(), cancel, 560 - 124, 250 - 48);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        acceptButton(ok);
        cancelButton(cancel);
    }

    private void row(String caption, JComponent c) {
        var l = Ui.caption(caption);
        Win.add(content(), l, 24, y + 4);
        Win.add(content(), c, 140, y);
        y += Win.heightOf(c) + 14;
    }

    /*--- テスト用 ---*/

    public TextBox titleBox() {
        return title;
    }

    public ComboBox periodBox() {
        return period;
    }
}
