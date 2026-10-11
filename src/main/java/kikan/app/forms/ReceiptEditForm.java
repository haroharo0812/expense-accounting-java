package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.CellStyle;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.GridColumn;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.Invoice;
import kikan.core.models.Partner;
import kikan.core.models.Receipt;
import kikan.core.models.ReceiptDetail;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 入金の登録と消込。得意先の未入金の請求書を並べ、入金額を充当する。
 * 起票される仕訳をその場で確認できる。
 */
public final class ReceiptEditForm extends FormBase {
    private final Session session;
    private final Receipt receipt;

    private final ComboBox partner = Ui.combo(240);
    private final DatePicker date = Ui.datePicker();
    private final ComboBox account = Ui.combo(200);
    private final NumericUpDown amount = Ui.money(140);
    private final NumericUpDown fee = Ui.money(110);
    private final TextBox remarks = Ui.text(520);

    private final DataGridView details = new DataGridView();
    private final DataGridView preview = Ui.grid();
    private final JLabel totals = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel balance = Ui.label("", Ui.FontSub, Ui.TextSub);
    private final JCheckBox post = new JCheckBox("確定と同時に仕訳を転記する", true);

    private List<Invoice> openInvoices = new ArrayList<>();
    private boolean loading;

    private static final BigDecimal MaxAmount = new BigDecimal("999999999");

    public ReceiptEditForm(Session session, Receipt receipt) {
        this.session = session;
        this.receipt = receipt;

        setText(receipt.receiptId == 0 ? "入金の登録" : "入金の編集 - " + receipt.receiptNo);
        font(Ui.FontBase);
        backColor(Ui.Surface);
        clientSize(1120, 760);
        minimumSize(1000, 680);

        post.setFont(Ui.FontBase);
        post.setOpaque(false);

        // Dock=Fill の領域を最初に登録する
        buildDetails();
        buildBottom();
        buildHeader();

        loadData();
    }

    /*================================================================
     * 画面の組み立て
     *==============================================================*/

    private void buildHeader() {
        var card = Ui.card("入金の内容");
        card.dock(Dock.TOP).height(168);

        var y1 = 44;
        Win.add(card, Ui.caption("得意先 *"), 16, y1 + 4);
        Win.add(card, partner, 100, y1);
        Win.add(card, Ui.caption("入金日 *"), 360, y1 + 4);
        Win.add(card, date, 426, y1);
        Win.add(card, Ui.caption("入金口座 *"), 576, y1 + 4);
        Win.add(card, account, 654, y1);

        var y2 = y1 + 38;
        Win.add(card, Ui.caption("入金額 *"), 16, y2 + 4);
        Win.add(card, amount, 100, y2);
        Win.add(card, Ui.caption("振込手数料"), 256, y2 + 4);
        Win.add(card, fee, 332, y2);
        Win.add(card, Ui.caption("(先方が差し引いた当社負担分)"), 450, y2 + 4);

        var y3 = y2 + 38;
        Win.add(card, Ui.caption("備考"), 16, y3 + 4);
        Win.add(card, remarks, 100, y3);

        partner.onSelectedIndexChanged(this::reloadCandidates);
        amount.onValueChanged(() -> autoAllocate(false));
        fee.onValueChanged(() -> autoAllocate(false));
        date.onValueChanged(this::refreshPreview);

        add(card);
    }

    private void buildDetails() {
        var card = Ui.card("消込 (この得意先の未入金の請求書)");
        card.dock(Dock.FILL);

        Win.dock(details, Dock.FILL);
        details.setFont(Ui.FontBase);
        details.setBackgroundColor(Color.WHITE);
        details.setCellBorderStyle(DataGridView.CellBorder.SINGLE_HORIZONTAL);
        details.setAllowUserToAddRows(false);
        details.setAllowUserToDeleteRows(false);
        details.setReadOnly(false);
        details.setSelectionMode(DataGridView.SelectionMode.CELL_SELECT);
        details.setMultiSelect(false);
        details.setAutoSizeColumnsMode(DataGridView.AutoSizeColumns.NONE);
        details.setColumnHeadersHeight(32);
        details.columnHeadersDefaultCellStyle.backColor = Ui.PrimaryLight;
        details.columnHeadersDefaultCellStyle.foreColor = Ui.PrimaryDark;
        details.columnHeadersDefaultCellStyle.font = Ui.FontBold;
        details.setGridColor(Ui.Border);
        details.setRowHeight(26);

        var no = readOnlyCol("No", "請求番号", 118);
        var title = readOnlyCol("Title", "件名", 210);
        var dateCol = readOnlyCol("Date", "請求日", 88);
        var due = readOnlyCol("Due", "入金期日", 88);
        var amountCol = readOnlyMoney("Amount", "請求額", 108);
        var received = readOnlyMoney("Received", "入金済", 100);
        var outstanding = readOnlyMoney("Outstanding", "残額", 108);

        var applied = GridColumn.text("Applied", "充当額", 118);
        applied.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        applied.defaultCellStyle.font = Ui.FontNumber;
        applied.defaultCellStyle.format = "#,##0";

        var after = readOnlyMoney("After", "充当後残額", 110);

        details.columns.addRange(no, title, dateCol, due, amountCol, received, outstanding, applied, after);
        details.onCellEndEdit(e -> {
            normalizeApplied();
            updateTotals();
        });
        details.onDataError(() -> { });

        card.add(details);

        var bar = new FlowPanel().dock(Dock.BOTTOM).height(42).wrap(false).back(Color.WHITE).padding(0, 6, 0, 0);
        var auto = Ui.normalButton("期日の古い順に自動充当", 180);
        auto.addActionListener(e -> autoAllocate(true));
        var clear = Ui.normalButton("充当をクリア", 120);
        clear.addActionListener(e -> clearApplied());
        bar.addAll(auto, clear);

        Win.margin(totals, 24, 10, 0, 0);
        bar.add(totals);
        card.add(bar);

        add(card);
    }

    private static GridColumn readOnlyCol(String name, String header, int width) {
        var c = GridColumn.text(name, header, width).readOnly(true);
        c.defaultCellStyle.backColor = Ui.GridAlt;
        return c;
    }

    private static GridColumn readOnlyMoney(String name, String header, int width) {
        var c = readOnlyCol(name, header, width);
        c.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        c.defaultCellStyle.font = Ui.FontNumber;
        c.defaultCellStyle.format = "#,##0";
        return c;
    }

    private void buildBottom() {
        var previewCard = Ui.card("起票される仕訳");
        previewCard.dock(Dock.BOTTOM).height(196);

        preview.columns.addRange(
                Ui.col("DrCr", "貸借", 60),
                Ui.col("Account", "勘定科目", 180),
                Ui.col("Dept", "部門", 90),
                Ui.col("Partner", "取引先", 110),
                Ui.moneyCol("Amount", "金額", 120),
                Ui.col("Description", "摘要", 300));
        previewCard.add(preview);

        var balanceBar = new WPanel().dock(Dock.BOTTOM).height(26).back(Color.WHITE);
        Win.add(balanceBar, balance, 2, 5);
        previewCard.add(balanceBar);

        add(previewCard);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(0, 10, 0, 0);

        var save = Ui.normalButton("下書き保存", 120);
        save.addActionListener(e -> save(false));

        var confirm = Ui.primaryButton("保存して確定", 140);
        confirm.addActionListener(e -> save(true));

        var close = Ui.normalButton("閉じる", 100);
        close.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flowRight = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flowRight.addAll(save, confirm, close);

        var flowLeft = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface).padding(0, 6, 0, 0);
        flowLeft.add(post);

        bottom.add(flowRight);
        bottom.add(flowLeft);
        add(bottom);
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadData() {
        loading = true;
        try {
            for (var p : session.master.listPartners()) partner.addItems(p);

            // 入金口座の候補 : 現金・預金 (流動資産の資金科目)
            for (var a : session.master.listAccounts()) {
                if (a.accountType == Codes.TypeAsset && a.accountCode.startsWith("11") && !a.isControl) account.addItems(a);
            }

            var r = receipt;
            if (r.partnerCode != null && !r.partnerCode.isEmpty()) {
                partner.setSelectedItem(partner.items().stream()
                        .filter(x -> x instanceof Partner p && p.partnerCode.equals(r.partnerCode)).findFirst().orElse(null));
            }

            var accCode = r.depositAccountCode == null || r.depositAccountCode.isEmpty()
                    ? session.master.getConfig(Codes.CfgAccBank, "1120")
                    : r.depositAccountCode;
            account.setSelectedItem(account.items().stream()
                    .filter(x -> x instanceof Account a && a.accountCode.equals(accCode)).findFirst().orElse(null));
            if (account.getSelectedItem() == null && account.getItemCount() > 0) account.setSelectedIndex(0);

            date.setValue(r.receiptDate == null ? LocalDate.now() : r.receiptDate);
            amount.setValue(clamp(r.amount));
            fee.setValue(clamp(r.feeAmount));
            remarks.setText(r.remarks == null ? "" : r.remarks);
        } finally {
            loading = false;
        }

        reloadCandidates();
    }

    private static BigDecimal clamp(BigDecimal v) {
        return v.signum() < 0 ? BigDecimal.ZERO : (v.compareTo(MaxAmount) > 0 ? MaxAmount : v);
    }

    /** 得意先の未入金の請求書を読み込み、既存の充当額を復元する。 */
    private void reloadCandidates() {
        if (loading) return;
        if (!(partner.getSelectedItem() instanceof Partner p)) {
            details.rows.clear();
            updateTotals();
            return;
        }

        Map<Integer, BigDecimal> existing = new LinkedHashMap<>();
        for (var d : receipt.details) {
            if (existing.containsKey(d.invoiceId)) throw new IllegalArgumentException("同じ請求書の消込明細が重複しています。");
            existing.put(d.invoiceId, d.appliedAmount);
        }

        try {
            openInvoices = session.invoice.listOpenByPartner(p.partnerCode);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        details.rows.clear();
        for (var inv : openInvoices) {
            // 未確定の入金はまだ消し込まれていないため、請求書の残額はそのまま使える
            var m = existing.get(inv.invoiceId);
            var mine = m != null ? Dec.min(m, inv.outstandingAmount()) : BigDecimal.ZERO;
            var alreadyReceived = inv.receivedAmount;
            var outstanding = inv.outstandingAmount();

            var i = details.rows.add(
                    inv.invoiceNo, inv.title, Fmt.d(inv.invoiceDate, "yyyy/MM/dd"),
                    Fmt.d(inv.dueDate, "yyyy/MM/dd"),
                    inv.amount, alreadyReceived, outstanding, mine, outstanding.subtract(mine));
            details.rows.get(i).tag = inv.invoiceId;

            if (inv.isOverdue()) details.rows.get(i).cells("Due").style().foreColor = Ui.Danger;
        }

        if (receipt.receiptId == 0) autoAllocate(true);
        else updateTotals();
    }

    /*================================================================
     * 充当
     *==============================================================*/

    /** 入金額を、期日の古い請求書から順に自動で充当する (テストからも呼ぶ)。 */
    public void autoAllocate(boolean force) {
        if (loading) return;
        if (!force && details.rows.stream().anyMatch(r -> parseDecimal(r.cells("Applied").getValue()).signum() > 0)) {
            // 手で調整済みの場合は上書きせず、合計だけ更新する
            updateTotals();
            return;
        }

        var remaining = amount.getValue().add(fee.getValue());

        for (var row : details.rows) {
            var outstanding = parseDecimal(row.cells("Outstanding").getValue());
            var applied = Dec.min(remaining, outstanding);
            if (applied.signum() < 0) applied = BigDecimal.ZERO;
            remaining = remaining.subtract(applied);

            row.cells("Applied").setValue(applied);
            row.cells("After").setValue(outstanding.subtract(applied));
        }

        updateTotals();
    }

    /** 「充当をクリア」(テストからも呼ぶ)。 */
    public void clearApplied() {
        for (var row : details.rows) {
            row.cells("Applied").setValue(BigDecimal.ZERO);
            row.cells("After").setValue(parseDecimal(row.cells("Outstanding").getValue()));
        }
        updateTotals();
    }

    /** 手入力された充当額を、0 以上・残額以下に丸める。 */
    private void normalizeApplied() {
        for (var row : details.rows) {
            var outstanding = parseDecimal(row.cells("Outstanding").getValue());
            var applied = parseDecimal(row.cells("Applied").getValue());

            if (applied.signum() < 0) applied = BigDecimal.ZERO;
            if (applied.compareTo(outstanding) > 0) applied = outstanding;

            row.cells("Applied").setValue(applied);
            row.cells("After").setValue(outstanding.subtract(applied));
        }
    }

    private void updateTotals() {
        var r = collect();

        var text = "入金額 " + Fmt.n0(r.amount) + " 円";
        if (r.feeAmount.signum() > 0) text += " + 手数料 " + Fmt.n0(r.feeAmount) + " 円";
        text += " = 消込可能 " + Fmt.n0(r.availableAmount()) + " 円   充当合計 " + Fmt.n0(r.appliedTotal()) + " 円";

        if (r.appliedTotal().compareTo(r.availableAmount()) > 0) {
            text += "   ※ 超過 " + Fmt.n0(r.appliedTotal().subtract(r.availableAmount())) + " 円";
            totals.setForeground(Ui.Danger);
        } else if (r.suspenseAmount().signum() > 0) {
            text += "   ※ 過入金 " + Fmt.n0(r.suspenseAmount()) + " 円は仮受金へ";
            totals.setForeground(Ui.Warning);
        } else {
            totals.setForeground(Ui.PrimaryDark);
        }

        totals.setText(text);
        refreshPreview();
    }

    private void refreshPreview() {
        if (loading) return;

        preview.rows.clear();
        var r = collect();

        if (r.amount.signum() <= 0 || r.depositAccountCode == null || r.depositAccountCode.isEmpty()) {
            balance.setText("");
            return;
        }

        try {
            var journal = session.receipt.previewReceiptJournal(r);
            Map<String, Account> accounts = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (var a : session.master.listAccounts(false, true)) accounts.putIfAbsent(a.accountCode, a);

            for (var l : journal.lines) {
                var a = accounts.get(l.accountCode);
                var name = a != null ? a.accountName : l.accountCode;
                preview.rows.add(
                        l.drCr == Codes.Debit ? "借方" : "貸方",
                        l.accountCode + " " + name,
                        l.deptCode, l.partnerCode == null ? "" : l.partnerCode, l.amount, l.description == null ? "" : l.description);
            }

            var dr = Dec.sum(journal.lines.stream().filter(l -> l.drCr == Codes.Debit).toList(), l -> l.amount);
            var cr = Dec.sum(journal.lines.stream().filter(l -> l.drCr == Codes.Credit).toList(), l -> l.amount);
            balance.setText("借方合計 " + Fmt.n0(dr) + " 円   貸方合計 " + Fmt.n0(cr) + " 円" + (Dec.eq(dr, cr) ? "   貸借一致" : "   ※ 貸借不一致"));
            balance.setForeground(Dec.eq(dr, cr) ? Ui.TextSub : Ui.Danger);
        } catch (Exception ex) {
            balance.setText(ex.getMessage());
            balance.setForeground(Ui.Danger);
        }
    }

    private Receipt collect() {
        var sp = partner.getSelectedItem() instanceof Partner x ? x : null;
        var r = new Receipt();
        r.receiptId = receipt.receiptId;
        r.receiptNo = receipt.receiptNo;
        r.status = receipt.status;
        r.createdByUserId = receipt.createdByUserId;
        r.rowVer = receipt.rowVer;
        r.partnerCode = sp != null ? sp.partnerCode : "";
        r.partnerName = sp != null ? sp.partnerName : null;
        r.receiptDate = date.getValue();
        r.depositAccountCode = account.getSelectedItem() instanceof Account a ? a.accountCode : "";
        r.amount = amount.getValue();
        r.feeAmount = fee.getValue();
        r.remarks = remarks.getText() == null || remarks.getText().isBlank() ? null : remarks.getText().strip();

        for (var row : details.rows) {
            if (!(row.tag instanceof Integer invoiceId)) continue;

            var applied = parseDecimal(row.cells("Applied").getValue());
            if (applied.signum() <= 0) continue;

            var d = new ReceiptDetail();
            d.invoiceId = invoiceId;
            d.invoiceNo = row.cells("No").getValue() == null ? null : row.cells("No").getValue().toString();
            d.invoiceAmount = parseDecimal(row.cells("Amount").getValue());
            d.alreadyReceived = parseDecimal(row.cells("Received").getValue());
            d.appliedAmount = applied;
            r.details.add(d);
        }

        return r;
    }

    /*================================================================
     * 保存
     *==============================================================*/

    /** 「下書き保存」(false) / 「保存して確定」(true)。テストからも呼ぶ。 */
    public void save(boolean confirm) {
        normalizeApplied();
        var r = collect();

        var issues = session.receipt.validate(r);
        var errors = issues.stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty()) {
            Ui.warn(this, String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()), "入力を確認してください");
            return;
        }

        var warnings = issues.stream().filter(i -> !i.isError).toList();
        if (!warnings.isEmpty()
                && !Ui.confirm(this, String.join("\n", warnings.stream().map(w -> "[" + w.target + "] " + w.message).toList())
                + (confirm ? "\n\nこの内容で確定しますか?" : "\n\nこの内容で保存しますか?"))) {
            return;
        }

        try {
            Ui.busy(this, () -> {
                var id = session.receipt.save(session.currentUser(), r);
                receipt.receiptId = id;
                receipt.receiptNo = r.receiptNo;

                if (confirm) session.receipt.confirm(session.currentUser(), id, post.isSelected());
            });
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        setDialogResult(DialogResult.OK);
    }

    private static BigDecimal parseDecimal(Object value) {
        if (value instanceof BigDecimal d) return d;
        var s = value == null ? null : value.toString().replace(",", "").strip();
        if (s == null || s.isEmpty()) return BigDecimal.ZERO;
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    /*--- テスト用 ---*/

    public DataGridView detailsGrid() {
        return details;
    }

    public DataGridView previewGrid() {
        return preview;
    }

    public ComboBox partnerCombo() {
        return partner;
    }

    public NumericUpDown amountBox() {
        return amount;
    }

    public NumericUpDown feeBox() {
        return fee;
    }

    public JLabel totalsLabel() {
        return totals;
    }

    public JLabel balanceLabel() {
        return balance;
    }

    public Receipt receipt() {
        return receipt;
    }
}
