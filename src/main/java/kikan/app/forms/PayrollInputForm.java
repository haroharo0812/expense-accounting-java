package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.models.Payroll;
import kikan.core.models.PayrollDetail;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;

/** 勤務日数・時間外時間・その他控除を入れる。金額は再計算で反映する。 */
public final class PayrollInputForm extends FormBase {
    private final Session session;
    private final Payroll payroll;
    private final PayrollDetail detail;

    private final NumericUpDown days = new NumericUpDown();
    private final NumericUpDown hours = new NumericUpDown();
    private final NumericUpDown other = Ui.money();
    private final TextBox remarks = Ui.text(320);

    public PayrollInputForm(Session session, Payroll payroll, PayrollDetail detail) {
        this.session = session;
        this.payroll = payroll;
        this.detail = detail;

        Win.width(days, 90);
        days.setFont(Ui.FontBase);
        days.setDecimalPlaces(1);
        days.setMaximum(31);
        days.setTextAlignRight(true);

        Win.width(hours, 90);
        hours.setFont(Ui.FontBase);
        hours.setDecimalPlaces(1);
        hours.setMaximum(300);
        hours.setTextAlignRight(true);

        setText("勤怠の入力 - " + detail.employeeName);
        // C# 版は 560×290 で「備考」の行が窓の外に出ていた。収まる高さにする
        size(560, 330);
        sizable(false);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        var card = Ui.card(payroll.periodText() + " / " + detail.employeeNo + " " + detail.employeeName);
        card.dock(Dock.FILL);

        var panel = new WPanel().dock(Dock.FILL).back(Color.WHITE);
        var y = new int[] {16};

        java.util.function.Consumer<JComponent[]> row = items -> {
            var x = 12;
            for (var c : items) {
                Win.add(panel, c, x, c instanceof JLabel ? y[0] + 4 : y[0]);
                x += Win.widthOf(c) + 10;
            }
            y[0] += 36;
        };

        days.setValue(detail.workDays);
        hours.setValue(detail.overtimeHours);
        other.setValue(detail.deductions().stream().filter(l -> "OTHERDED".equals(l.payItemCode))
                .map(l -> l.amount).findFirst().orElse(BigDecimal.ZERO));
        remarks.setText(detail.remarks != null ? detail.remarks : "");

        row.accept(new JComponent[] {Ui.caption("勤務日数"), days, Ui.value("日"), Ui.caption("時間外"), hours, Ui.value("時間")});
        row.accept(new JComponent[] {Ui.caption("その他控除"), other, Ui.value("円")});
        row.accept(new JComponent[] {Ui.caption("備考"), remarks});

        card.add(panel);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(12, 10, 12, 0);
        var ok = Ui.primaryButton("保存して再計算", 140);
        ok.addActionListener(e -> save());
        var cancel = Ui.normalButton("閉じる", 90);
        cancel.addActionListener(e -> close());

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(ok, cancel);
        bottom.add(flow);

        add(card);
        add(bottom);
        add(Ui.pageHeader("勤怠の入力", "保存すると、この年月の給与を計算し直します。"));
    }

    private void save() {
        try {
            Ui.busy(this, () -> session.payroll.saveInput(
                    session.currentUser(), payroll.payrollId, detail.employeeId,
                    days.getValue(), hours.getValue(), other.getValue(), remarks.getText().strip()));

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- テスト用 ---*/

    void fill(BigDecimal workDays, BigDecimal overtime, BigDecimal otherDeduction) {
        days.setValue(workDays);
        hours.setValue(overtime);
        other.setValue(otherDeduction);
    }

    void clickSave() { save(); }
}
