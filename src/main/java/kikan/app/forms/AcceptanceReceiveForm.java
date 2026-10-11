package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.OrderAcceptance;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;

/** 請書の受領。 */
public final class AcceptanceReceiveForm extends FormBase {
    private final ComboBox method = Ui.combo(200);
    private final DatePicker date = Ui.datePicker(150);
    private final NumericUpDown amount = new NumericUpDown();
    private final TextBox remarks = Ui.text(340);
    private final JLabel diff = Ui.label("", Ui.FontBase, Ui.TextMain);

    private final BigDecimal orderAmount;

    private static final String[] Methods =
            {Codes.RecvPaper, Codes.RecvEmail, Codes.RecvFax, Codes.RecvSeal};

    public String receiveMethod() { return Methods[Math.max(0, method.getSelectedIndex())]; }
    public LocalDate receivedDate() { return date.getValue(); }
    public BigDecimal acceptedAmount() { return amount.getValue(); }
    public String remarks() { return remarks.getText() == null || remarks.getText().isBlank() ? null : remarks.getText().strip(); }

    public AcceptanceReceiveForm(OrderAcceptance a) {
        orderAmount = a.orderAmount;

        Win.width(amount, 180);
        amount.setMaximum(new BigDecimal("999999999999"));
        amount.setThousandsSeparator(true);
        amount.setFont(Ui.FontNumber);

        setText("請書の受領");
        font(Ui.FontBase);
        sizable(false);
        clientSize(560, 300);
        backColor(Color.WHITE);

        var info = Ui.label(a.orderNo + "　" + a.partnerName + "　発注額 " + Fmt.n0(a.orderAmount) + " 円", Ui.FontBold, Ui.TextMain);
        Win.add(content(), info, 24, 20);

        for (var m : Methods) method.addItems(Codes.receiveMethodName(m));
        method.setSelectedIndex(0);
        date.setValue(LocalDate.now());
        amount.setValue(clamp(a.orderAmount, amount.getMaximum()));
        amount.onValueChanged(this::updateDiff);

        var y = new int[] {60};
        java.util.function.BiConsumer<String, JComponent> row = (caption, c) -> {
            var l = Ui.caption(caption);
            Win.add(content(), l, 24, y[0] + 4);
            Win.add(content(), c, 150, y[0]);
            y[0] += Win.heightOf(c) + 16;
        };

        row.accept("受領日", date);
        row.accept("受領方法", method);
        row.accept("請書の金額", amount);

        Win.add(content(), diff, 150, y[0]);
        y[0] += 26;

        row.accept("備考", remarks);
        updateDiff();

        var ok = Ui.primaryButton("受領", 110);
        Win.add(content(), ok, 560 - 240, 300 - 48);
        ok.addActionListener(e -> setDialogResult(DialogResult.OK));

        var cancel = Ui.normalButton("キャンセル", 110);
        Win.add(content(), cancel, 560 - 124, 300 - 48);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        acceptButton(ok);
        cancelButton(cancel);
    }

    private static BigDecimal clamp(BigDecimal v, BigDecimal max) {
        return v.signum() < 0 ? BigDecimal.ZERO : v.compareTo(max) > 0 ? max : v;
    }

    private void updateDiff() {
        var d = amount.getValue().subtract(orderAmount);
        diff.setText(d.signum() == 0 ? "発注額と一致しています。" : "発注額との差 : " + Fmt.n0(d) + " 円");
        diff.setForeground(d.signum() == 0 ? Ui.Accent : Ui.Danger);
    }

    /*--- テスト用 ---*/

    public void setAmount(BigDecimal value) {
        amount.setValue(value);
    }

    public String diffText() {
        return diff.getText();
    }
}
