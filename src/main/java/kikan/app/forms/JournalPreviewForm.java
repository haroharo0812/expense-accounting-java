package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;

import javax.swing.JLabel;
import javax.swing.SwingConstants;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;

/** 経費精算から起票される仕訳のプレビュー。計上日を指定して確定する。 */
public final class JournalPreviewForm extends FormBase {
    private final Session session;
    private final int requestId;
    private final DatePicker date = Ui.datePicker(140);
    private final DataGridView grid = Ui.grid();
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.PrimaryDark);
    private final JLabel periodInfo = Ui.label("", Ui.FontSub, Ui.TextSub);

    /** 計上日 (C# の JournalDate)。 */
    public LocalDate journalDate() {
        return date.getValue();
    }

    public JournalPreviewForm(Session session, int requestId) {
        this.session = session;
        this.requestId = requestId;

        setText("仕訳プレビュー");
        font(Ui.FontBase);
        backColor(Ui.Surface);
        clientSize(880, 520);
        minimumSize(880, 520);
        padding(16, 12, 16, 12);

        Win.size(summary, 700, 24);
        summary.setVerticalAlignment(SwingConstants.TOP);
        Win.size(periodInfo, 700, 20);
        periodInfo.setVerticalAlignment(SwingConstants.TOP);

        var header = Ui.pageHeader("仕訳プレビュー", "計上日を確認して「起票する」を押すと、未転記の仕訳が作成されます。");

        var top = new WPanel().dock(Dock.TOP).height(44).back(Ui.Surface);
        var cap = Ui.caption("計上日");
        Win.add(top, cap, 2, 12);
        date.onValueChanged(this::refresh_);
        Win.add(top, date, 56, 8);

        Win.add(top, periodInfo, 212, 12);

        var card = Ui.card();
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("DrCr", "貸借", 50),
                Ui.col("Account", "勘定科目", 180),
                Ui.col("Dept", "部門", 110),
                Ui.col("Partner", "取引先", 140),
                Ui.moneyCol("Debit", "借方金額"),
                Ui.moneyCol("Credit", "貸方金額"),
                Ui.col("Description", "摘要", 240));
        card.add(grid);
        card.add(new WPanel().dock(Dock.BOTTOM).height(8).back(Color.WHITE));

        Win.dock(summary, Dock.BOTTOM);
        card.add(summary);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(50).back(Ui.Surface).padding(0, 12, 0, 0);
        var ok = Ui.primaryButton("起票する", 110);
        ok.addActionListener(e -> setDialogResult(DialogResult.OK));
        var cancel = Ui.normalButton("キャンセル", 100);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));
        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(ok, cancel);
        bottom.add(flow);

        add(card);
        add(bottom);
        add(top);
        add(header);

        acceptButton(ok);
        cancelButton(cancel);

        initDate();
        refresh_();
    }

    private void initDate() {
        try {
            var req = session.expense.get(requestId);
            date.setValue(req != null && req.completedAt != null ? req.completedAt.toLocalDate()
                    : req != null && req.requestDate != null ? req.requestDate : LocalDate.now());
        } catch (Exception ex) {
            date.setValue(LocalDate.now());
        }
    }

    private void refresh_() {
        grid.rows.clear();

        try {
            var j = session.expenseJournal.previewJournal(requestId, date.getValue());
            for (var l : j.lines) {
                grid.rows.add(
                        l.drCrName(), l.accountCode + " " + (l.accountName == null ? "" : l.accountName), l.deptCode,
                        l.partnerName == null ? "" : l.partnerName,
                        l.isDebit() ? l.amount : BigDecimal.ZERO, l.isDebit() ? BigDecimal.ZERO : l.amount,
                        l.description == null ? "" : l.description);
            }

            summary.setText("　借方合計 " + Fmt.n0(j.totalDebit) + " 円      貸方合計 " + Fmt.n0(j.totalCredit) + " 円"
                    + (j.isBalanced() ? "      貸借一致" : "      ※ 貸借不一致"));
            summary.setForeground(j.isBalanced() ? Ui.PrimaryDark : Ui.Danger);
        } catch (Exception ex) {
            summary.setText("　" + ex.getMessage());
            summary.setForeground(Ui.Danger);
        }

        var period = session.master.findPeriodByDate(date.getValue());
        if (period == null) {
            periodInfo.setText("この日付を含む会計期間が登録されていません。");
            periodInfo.setForeground(Ui.Danger);
        } else {
            periodInfo.setText(period.displayName() + " : " + (period.isClosed() ? "締め済み — この日付では起票できません" : "オープン"));
            periodInfo.setForeground(period.isClosed() ? Ui.Danger : Ui.TextSub);
        }
    }
}
