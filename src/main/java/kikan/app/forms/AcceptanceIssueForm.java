package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;

import javax.swing.JComponent;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;

/** 発注書の発行。 */
public final class AcceptanceIssueForm extends FormBase {
    private final ComboBox method = Ui.combo(200);
    private final DatePicker sent = Ui.datePicker(150);
    private final DatePicker due = Ui.datePicker(150);

    private static final String[] Methods =
            {Codes.SendPrint, Codes.SendMail, Codes.SendEmail, Codes.SendFax, Codes.SendEdi};

    public String sendMethod() { return Methods[Math.max(0, method.getSelectedIndex())]; }
    public LocalDate sentDate() { return sent.getValue(); }
    public LocalDate dueDate() { return due.getValue(); }

    public AcceptanceIssueForm(String orderNo, String partnerName, BigDecimal amount) {
        setText("発注書の発行");
        font(Ui.FontBase);
        sizable(false);
        clientSize(520, 250);
        backColor(Color.WHITE);

        var info = Ui.label(orderNo + "　" + partnerName + "　" + Fmt.n0(amount) + " 円", Ui.FontBold, Ui.TextMain);
        Win.add(content(), info, 24, 20);

        for (var m : Methods) method.addItems(Codes.sendMethodName(m));
        method.setSelectedIndex(0);
        sent.setValue(LocalDate.now());
        due.setValue(LocalDate.now().plusDays(14));

        var y = new int[] {60};
        java.util.function.BiConsumer<String, JComponent> row = (caption, c) -> {
            var l = Ui.caption(caption);
            Win.add(content(), l, 24, y[0] + 4);
            Win.add(content(), c, 150, y[0]);
            y[0] += Win.heightOf(c) + 16;
        };

        row.accept("送付方法", method);
        row.accept("送付日", sent);
        row.accept("返送期限", due);

        var ok = Ui.primaryButton("発行", 110);
        Win.add(content(), ok, 520 - 240, 250 - 48);
        ok.addActionListener(e -> setDialogResult(DialogResult.OK));

        var cancel = Ui.normalButton("キャンセル", 110);
        Win.add(content(), cancel, 520 - 124, 250 - 48);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        acceptButton(ok);
        cancelButton(cancel);
    }
}
