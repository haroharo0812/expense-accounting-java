package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.models.Budget;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.util.Comparator;
import java.util.Objects;

/** 既存の予算から、年度を変えて複製する。 */
public final class BudgetCopyForm extends FormBase {
    private final Session session;
    private final Budget source;
    private final ComboBox year = Ui.combo(100);
    private final NumericUpDown rate = new NumericUpDown();

    private int newFiscalYear;

    public int newFiscalYear() {
        return newFiscalYear;
    }

    public BudgetCopyForm(Session session, Budget source) {
        this.session = session;
        this.source = source;

        Win.width(rate, 90);
        rate.setFont(Ui.FontBase);
        rate.setDecimalPlaces(1);
        rate.setMinimum(-90);
        rate.setMaximum(200);
        rate.setTextAlignRight(true);

        setText("予算の複製");
        size(560, 270);
        sizable(false);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        var card = Ui.card("複製");
        card.dock(Dock.FILL);

        var panel = new WPanel().dock(Dock.FILL).back(Color.WHITE);
        var y = new int[] {14};

        java.util.function.Consumer<JComponent[]> row = items -> {
            var x = 12;
            for (var c : items) {
                Win.add(panel, c, x, c instanceof JLabel ? y[0] + 4 : y[0]);
                x += Win.widthOf(c) + 10;
            }
            y[0] += 34;
        };

        row.accept(new JComponent[] {Ui.caption("複製元"), Ui.value(source.title + " (" + source.lines.size() + " 科目)")});
        row.accept(new JComponent[] {Ui.caption("作成する年度"), year});
        row.accept(new JComponent[] {Ui.caption("増減率"), rate, Ui.value("%")});

        var hint = Ui.label("月ごとの形 (季節性) はそのままに、金額だけを増減させます。", Ui.FontSub, Ui.TextSub);
        Win.add(panel, hint, 12, y[0] + 4);

        card.add(panel);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(12, 10, 12, 0);
        var ok = Ui.primaryButton("作成", 110);
        ok.addActionListener(e -> copy());
        var cancel = Ui.normalButton("閉じる", 90);
        cancel.addActionListener(e -> close());

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(ok, cancel);
        bottom.add(flow);

        add(card);
        add(bottom);
        add(Ui.pageHeader("予算の複製", "前年度の予算をもとに、次年度の予算を作ります。"));

        for (var fy : session.master.listFiscalYears().stream().map(f -> f.year).sorted(Comparator.reverseOrder()).toList())
            year.addItems(fy);

        Object next = year.items().stream().filter(v -> Objects.equals(v, source.fiscalYear + 1)).findFirst()
                .orElse(year.getItemCount() > 0 ? year.getItemAt(0) : null);
        year.setSelectedItem(next);
    }

    /** 作成 (テストから呼べるように公開する)。 */
    public void copy() {
        try {
            if (!(year.getSelectedItem() instanceof Integer y)) {
                Ui.warn(this, "作成する年度を選んでください。");
                return;
            }

            newFiscalYear = y;

            Ui.busy(this, () -> session.budgets.copyFrom(
                    session.currentUser(), source.budgetId, y, rate.getValue()));

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- テスト用 ---*/

    public ComboBox yearBox() {
        return year;
    }

    public NumericUpDown rateBox() {
        return rate;
    }
}
