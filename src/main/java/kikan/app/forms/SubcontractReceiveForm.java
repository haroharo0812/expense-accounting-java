package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.SubcontractOrder;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;

/** 外注加工の受入。 */
public final class SubcontractReceiveForm extends FormBase {

    private final DatePicker date = Ui.datePicker(150);
    private final NumericUpDown good = new NumericUpDown();
    private final NumericUpDown defect = new NumericUpDown();
    private final TextBox noteBox = Ui.text(360);
    private final JLabel info = Ui.label("", Ui.FontSub, Ui.TextSub);

    private int rowY;

    public LocalDate receivedDate() {
        return date.getValue();
    }

    public BigDecimal goodQty() {
        return good.getValue();
    }

    public BigDecimal defectQty() {
        return defect.getValue();
    }

    public String note() {
        return noteBox.getText() == null || noteBox.getText().isBlank() ? null : noteBox.getText().strip();
    }

    public SubcontractReceiveForm(SubcontractOrder s) {
        for (var n : new NumericUpDown[] {good, defect}) {
            Win.width(n, 140);
            n.setDecimalPlaces(2);
            n.setMaximum(9999999);
            n.setFont(Ui.FontNumber);
        }
        Win.size(info, 480, 34);
        info.setVerticalAlignment(JLabel.TOP);

        setText("外注加工の受入");
        font(Ui.FontBase);
        sizable(false);
        clientSize(600, 300);
        backColor(Color.WHITE);

        var head = Ui.label(s.subcontractNo + "　" + nz(s.partnerName) + "　" + nz(s.productName) + "　委託 " + Fmt.n0(s.orderQty),
                Ui.FontBold, Ui.TextMain);
        Win.add(content(), head, 24, 20);

        date.setValue(LocalDate.now());
        good.setValue(Dec.min(Dec.max(s.remainingQty(), BigDecimal.ZERO), good.getMaximum()));

        rowY = 56;
        row("受入日", date);
        row("良品数", good);
        row("不良数", defect);
        row("メモ", noteBox);

        Win.add(content(), info, 150, rowY);
        info.setText(Ui.toHtml(Codes.SupplyPaid.equals(s.supplyType)
                ? "有償支給のため、受入時の原価は「支給額 + 加工賃」になります。"
                : "受入れた良品を、加工賃と支給した材料の原価で在庫に入れます。", 480));

        var ok = Ui.primaryButton("受入", 110);
        Win.add(content(), ok, 600 - 240, 300 - 48);
        ok.addActionListener(e -> {
            if (good.getValue().add(defect.getValue()).signum() <= 0) {
                Ui.warn(this, "良品数か不良数を入力してください。");
                return;
            }
            setDialogResult(DialogResult.OK);
        });

        var cancel = Ui.normalButton("キャンセル", 110);
        Win.add(content(), cancel, 600 - 124, 300 - 48);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        acceptButton(ok);
        cancelButton(cancel);
    }

    private void row(String caption, JComponent c) {
        var l = Ui.caption(caption);
        Win.add(content(), l, 24, rowY + 4);
        Win.add(content(), c, 150, rowY);
        rowY += Win.heightOf(c) + 16;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
