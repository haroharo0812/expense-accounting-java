package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.TextArea;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.PurchaseOrder;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;

/**
 * 検収の確認画面。検収日を計上日として起票される仕訳をその場で確認し、
 * 転記まで行うかを選んでから実行する。
 */
public final class ReceiveOrderForm extends FormBase {
    private final Session session;
    private final PurchaseOrder order;

    private final DatePicker date = Ui.datePicker(140);
    private final TextArea note = new TextArea(560, 56);
    private final JCheckBox post = new JCheckBox("検収と同時に仕訳を転記する", true);
    private final DataGridView preview = Ui.grid();
    private final JLabel dueDate = Ui.label("", Ui.FontBase, Ui.TextMain);
    private final JLabel balance = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    public ReceiveOrderForm(Session session, PurchaseOrder order) {
        this.session = session;
        this.order = order;

        setText("検収 - " + order.orderNo);
        font(Ui.FontBase);
        backColor(Ui.Surface);
        sizable(false);
        clientSize(880, 620);

        note.setFont(Ui.FontBase);
        note.setBorder(BorderFactory.createLineBorder(new Color(122, 122, 122)));
        post.setFont(Ui.FontBase);
        post.setOpaque(false);

        // Dock=Fill の領域を最初に登録する
        buildPreview();
        buildBottom();
        buildTop();

        date.setValue(LocalDate.now().isBefore(order.orderDate) ? order.orderDate : LocalDate.now());
        date.onValueChanged(this::refreshPreview);
        refreshPreview();
    }

    private void buildTop() {
        var card = Ui.card("検収の内容");
        card.dock(Dock.TOP).height(224);

        Win.add(card, Ui.value(order.orderNo + "   " + order.title), 16, 44);
        Win.add(card, Ui.caption("発注先 " + (order.partnerName == null ? "" : order.partnerName) + "   発注日 "
                + Fmt.d(order.orderDate, "yyyy/MM/dd") + "   税込 " + Fmt.n0(order.amount) + " 円"), 16, 68);

        Win.add(card, Ui.caption("検収日 *"), 16, 104);
        Win.add(card, date, 90, 100);
        Win.add(card, Ui.caption("(この日付で費用を計上します)"), 240, 104);

        Win.add(card, dueDate, 16, 134);

        Win.add(card, Ui.caption("検収メモ"), 16, 164);
        Win.add(card, note, 90, 160);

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

        var ok = Ui.primaryButton("検収する", 130);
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

        var partner = session.master.getPartner(order.partnerCode);
        var d = date.getValue();
        var due = partner != null ? partner.calculateDueDate(d) : null;
        if (due == null) due = LocalDate.of(d.getYear(), d.getMonthValue(), 1).plusMonths(2).plusDays(-1);
        dueDate.setText("支払期日 " + Fmt.d(due, "yyyy/MM/dd")
                + (partner != null && partner.hasPaymentTerms() ? "   (" + partner.paymentTermsText() + ")" : "   (支払条件が未設定のため翌月末)"));

        try {
            var journal = session.order.previewReceiptJournal(order.purchaseOrderId, d);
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

    /** 「検収する」(テストからも呼ぶ)。 */
    public void execute() {
        if (!Ui.confirm(this,
                order.orderNo + " を検収日 " + Fmt.d(date.getValue(), "yyyy/MM/dd") + " で検収します。\n\n"
                        + "費用の仕訳と取引先への債務が作成されます。よろしいですか?")) {
            return;
        }

        try {
            Ui.busy(this, () -> session.order.receive(
                    session.currentUser(), order.purchaseOrderId, date.getValue(),
                    note.getText() == null || note.getText().isBlank() ? null : note.getText().strip(), post.isSelected()));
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

    public DatePicker datePicker() {
        return date;
    }

    public JCheckBox postCheck() {
        return post;
    }
}
