package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;

/** 対象年月と支給日を決めて給与計算を作る。 */
public final class PayrollCreateForm extends FormBase {
    private final Session session;
    private final ComboBox year = Ui.combo(100);
    private final ComboBox month = Ui.combo(80);
    private final DatePicker payDate = Ui.datePicker();
    private final TextBox title = Ui.text(300);

    private int createdPayrollId;

    public int createdPayrollId() {
        return createdPayrollId;
    }

    public PayrollCreateForm(Session session) {
        this.session = session;

        setText("対象年月の作成");
        // C# 版は 560×280 で「名称」の行が窓の外に出ていた。収まる高さにする
        size(560, 330);
        sizable(false);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        var card = Ui.card("対象");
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

        var today = LocalDate.now();
        for (var i = today.getYear() - 2; i <= today.getYear() + 1; i++) year.addItems(i);
        year.setSelectedItem(today.getYear());

        for (var m = 1; m <= 12; m++) month.addItems(m);
        month.setSelectedItem(today.getMonthValue());

        payDate.setValue(nextPayDate());
        year.onSelectedIndexChanged(() -> payDate.setValue(nextPayDate()));
        month.onSelectedIndexChanged(() -> payDate.setValue(nextPayDate()));

        row.accept(new JComponent[] {Ui.caption("対象年月"), year, Ui.value("年"), month, Ui.value("月")});
        row.accept(new JComponent[] {Ui.caption("支給日"), payDate});
        row.accept(new JComponent[] {Ui.caption("名称"), title});

        card.add(panel);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(12, 10, 12, 0);
        var ok = Ui.primaryButton("作成", 110);
        ok.addActionListener(e -> create());
        var cancel = Ui.normalButton("閉じる", 90);
        cancel.addActionListener(e -> close());

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(ok, cancel);
        bottom.add(flow);

        add(card);
        add(bottom);
        add(Ui.pageHeader("給与計算の作成", "対象年月ごとに 1 件だけ作れます。"));
    }

    /** 翌月 25 日を既定の支給日にする。 */
    private LocalDate nextPayDate() {
        var y = year.getSelectedItem() instanceof Integer i ? i : LocalDate.now().getYear();
        var m = month.getSelectedItem() instanceof Integer i ? i : LocalDate.now().getMonthValue();
        return LocalDate.of(y, m, 1).plusMonths(1).plusDays(24);
    }

    private void create() {
        try {
            var y = (Integer) year.getSelectedItem();
            var m = (Integer) month.getSelectedItem();
            var ym = String.format("%04d%02d", y, m);

            createdPayrollId = Ui.busyResult(this, () -> session.payroll.create(
                    session.currentUser(), ym, payDate.getValue(),
                    title.getText() == null || title.getText().isBlank() ? null : title.getText().strip()));

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- テスト用 ---*/

    void select(int y, int m) {
        year.setSelectedItem(y);
        month.setSelectedItem(m);
    }

    LocalDate payDateValue() { return payDate.getValue(); }
    void clickCreate() { create(); }
}
