package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.Invoice;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.awt.Color;
import java.util.Map;
import java.util.TreeMap;

/**
 * 請求書の発行確認。起票される売上・売掛金の仕訳を確認してから発行する。
 */
public final class IssueInvoiceForm extends FormBase {
    private final Session session;
    private final Invoice invoice;

    private final JCheckBox post = new JCheckBox("発行と同時に仕訳を転記する", true);
    private final DataGridView preview = Ui.grid();
    private final JLabel balance = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    public IssueInvoiceForm(Session session, Invoice invoice) {
        this.session = session;
        this.invoice = invoice;

        setText("請求書の発行 - " + invoice.invoiceNo);
        font(Ui.FontBase);
        backColor(Ui.Surface);
        sizable(false);
        clientSize(880, 560);

        post.setFont(Ui.FontBase);
        post.setOpaque(false);

        buildPreview();
        buildBottom();
        buildTop();

        refreshPreview();
    }

    private void buildTop() {
        var card = Ui.card("発行する請求書");
        card.dock(Dock.TOP).height(148);

        Win.add(card, Ui.value(invoice.invoiceNo + "   " + invoice.title), 16, 44);
        Win.add(card, Ui.caption("得意先 " + (invoice.partnerName == null ? "" : invoice.partnerName) + "   請求日 "
                + Fmt.d(invoice.invoiceDate, "yyyy/MM/dd") + "   入金期日 " + Fmt.d(invoice.dueDate, "yyyy/MM/dd")), 16, 68);
        Win.add(card, Ui.caption("請求金額 (税込) " + Fmt.n0(invoice.amount) + " 円   税抜 " + Fmt.n0(invoice.netAmount)
                + " 円   消費税 " + Fmt.n0(invoice.taxAmount) + " 円"), 16, 92);

        var note = Ui.label("発行すると売上と売掛金が計上され、入金業務の消込対象になります。", Ui.FontSub, Ui.TextSub);
        Win.add(card, note, 16, 116);

        add(card);
    }

    private void buildPreview() {
        var card = Ui.card("起票される仕訳");
        card.dock(Dock.FILL);

        preview.columns.addRange(
                Ui.col("DrCr", "貸借", 60),
                Ui.col("Account", "勘定科目", 180),
                Ui.col("Dept", "部門", 110),
                Ui.col("Partner", "取引先", 130),
                Ui.moneyCol("Amount", "金額", 120),
                Ui.col("Description", "摘要", 250));
        card.add(preview);

        var bar = new WPanel().dock(Dock.BOTTOM).height(32).back(Color.WHITE);
        Win.add(bar, balance, 2, 8);
        card.add(bar);

        add(card);
    }

    private void buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(0, 10, 0, 0);

        var ok = Ui.primaryButton("発行する", 130);
        ok.addActionListener(e -> execute());

        var cancel = Ui.normalButton("キャンセル", 110);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flowRight = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flowRight.addAll(ok, cancel);

        var flowLeft = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface).padding(0, 6, 0, 0);
        flowLeft.add(post);

        bottom.add(flowRight);
        bottom.add(flowLeft);
        add(bottom);
    }

    private void refreshPreview() {
        preview.rows.clear();

        try {
            var journal = session.invoice.previewSalesJournal(invoice.invoiceId);
            Map<String, Account> accounts = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (var a : session.master.listAccounts(false, true)) accounts.putIfAbsent(a.accountCode, a);

            for (var l : journal.lines) {
                var a = accounts.get(l.accountCode);
                var name = a != null ? a.accountName : l.accountCode;
                preview.rows.add(
                        l.drCr == Codes.Debit ? "借方" : "貸方",
                        l.accountCode + " " + name,
                        l.deptCode,
                        l.partnerCode == null ? "" : l.partnerCode,
                        l.amount,
                        l.description == null ? "" : l.description);
            }

            var dr = Dec.sum(journal.lines.stream().filter(l -> l.drCr == Codes.Debit).toList(), l -> l.amount);
            var cr = Dec.sum(journal.lines.stream().filter(l -> l.drCr == Codes.Credit).toList(), l -> l.amount);
            balance.setText("借方合計 " + Fmt.n0(dr) + " 円   貸方合計 " + Fmt.n0(cr) + " 円" + (Dec.eq(dr, cr) ? "   貸借一致" : "   ※ 貸借不一致"));
            balance.setForeground(Dec.eq(dr, cr) ? Ui.PrimaryDark : Ui.Danger);
        } catch (Exception ex) {
            balance.setText(ex.getMessage());
            balance.setForeground(Ui.Danger);
        }
    }

    /** 「発行する」(テストからも呼ぶ)。 */
    public void execute() {
        if (!Ui.confirm(this,
                invoice.invoiceNo + " を発行します。\n\n売上と売掛金が計上されます。よろしいですか?")) {
            return;
        }

        try {
            Ui.busy(this, () -> session.invoice.issue(session.currentUser(), invoice.invoiceId, post.isSelected()));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        setDialogResult(DialogResult.OK);
    }

    /*--- テスト用 ---*/

    public DataGridView previewGrid() {
        return preview;
    }

    public JLabel balanceLabel() {
        return balance;
    }

    public JCheckBox postCheck() {
        return post;
    }
}
