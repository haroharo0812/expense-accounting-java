package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.printing.ReportOutput;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.BillingFilter;
import kikan.core.models.Codes;
import kikan.core.models.Invoice;
import kikan.core.models.InvoiceLine;
import kikan.core.models.Partner;
import kikan.core.models.ReportCatalog;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 請求業務。請求書を作成し、発行することで売上と売掛金を計上する。
 * 発行した請求書は入金業務で消し込む。
 */
public final class InvoiceListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox status = Ui.combo(130);
    private final ComboBox partner = Ui.combo(200);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final TextBox keyword = Ui.text(170);
    private final JCheckBox overdue = new JCheckBox("期日超過のみ");
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Invoice> rows = new ArrayList<>();

    public InvoiceListView(Session session) {
        super(session);
        var header = Ui.pageHeader("請求業務",
                "得意先への請求書を作成し、発行すると売上と売掛金を計上します。発行済みの請求書は入金業務で消し込みます。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        overdue.setFont(Ui.FontBase);
        overdue.setOpaque(false);

        var x = 14;
        Win.add(filter, Ui.caption("状態"), x, 14); x += 40;
        status.addItems("すべて", "未発行", "発行済", "一部入金", "入金済", "取消");
        status.setSelectedIndex(0);
        Win.add(filter, status, x, 10); x += 142;

        Win.add(filter, Ui.caption("得意先"), x, 14); x += 52;
        Win.add(filter, partner, x, 10); x += 212;

        Win.add(filter, Ui.caption("請求日"), x, 14); x += 52;
        from.setValue(LocalDate.of(LocalDate.now().getYear(), 1, 1));
        Win.add(filter, from, x, 10); x += 138;
        Win.add(filter, Ui.value("〜"), x, 14); x += 22;
        to.setValue(LocalDate.now().plusMonths(3));
        Win.add(filter, to, x, 10); x += 142;

        Win.add(filter, Ui.caption("キーワード"), x, 14); x += 70;
        keyword.setPlaceholderText("件名・請求番号");
        Win.add(filter, keyword, x, 10); x += 180;

        Win.add(filter, overdue, x, 14); x += 110;

        var search = Ui.primaryButton("検索", 80);
        Win.add(filter, search, x, 9);
        search.addActionListener(e -> reloadData());

        var card = Ui.card();
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("InvoiceNo", "請求番号", 134),
                Ui.col("Partner", "得意先", 158),
                Ui.col("Title", "件名", 196),
                Ui.col("InvoiceDate", "請求日", 88),
                Ui.col("DueDate", "入金期日", 88),
                Ui.moneyCol("Amount", "請求額 (税込)", 118),
                Ui.moneyCol("Received", "入金済", 108),
                Ui.moneyCol("Outstanding", "残額", 108),
                Ui.col("Dept", "計上部門", 92),
                Ui.col("Journal", "仕訳", 128),
                Ui.col("Status", "状態", 76));
        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) edit();
        });
        card.add(grid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("請求書を作成", 120);
        newBtn.addActionListener(e -> newInvoice());

        var editBtn = Ui.normalButton("編集", 80);
        editBtn.addActionListener(e -> edit());

        var copyBtn = Ui.normalButton("複製", 80);
        copyBtn.addActionListener(e -> copy());

        var issueBtn = Ui.normalButton("発行", 80);
        issueBtn.addActionListener(e -> issue());

        var cancelIssueBtn = Ui.normalButton("発行取消", 100);
        cancelIssueBtn.addActionListener(e -> cancelIssue());

        var cancelBtn = Ui.normalButton("請求取消", 100);
        cancelBtn.addActionListener(e -> cancel());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> delete());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, editBtn, copyBtn, issueBtn, cancelIssueBtn, cancelBtn, deleteBtn, csvBtn);
        flow.addAll(ReportOutput.buttons(
                this, session, grid, ReportCatalog.InvoiceList,
                () -> "請求一覧",
                () -> Fmt.d(from.getValue(), "yyyy/MM/dd") + " 〜 " + Fmt.d(to.getValue(), "yyyy/MM/dd") + "　" + status.getText() + "　" + partner.getText()));

        var right = new WPanel().dock(Dock.RIGHT).width(380).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);

        add(card);
        add(bottom);
        add(filter);
        add(header);
    }

    private String selectedStatus() {
        return switch (status.getSelectedIndex()) {
            case 1 -> Codes.InvDraft;
            case 2 -> Codes.InvIssued;
            case 3 -> Codes.InvPartial;
            case 4 -> Codes.InvPaid;
            case 5 -> Codes.InvCanceled;
            default -> null;
        };
    }

    @Override
    public void reloadData() {
        if (partner.getItemCount() == 0) {
            partner.addItems("すべて");
            for (var p : session.master.listPartners()) partner.addItems(p);
            partner.setSelectedIndex(0);
        }

        var f = new BillingFilter();
        f.from = from.getValue();
        f.to = to.getValue();
        f.status = selectedStatus();
        f.partnerCode = partner.getSelectedItem() instanceof Partner p ? p.partnerCode : null;
        f.keyword = keyword.getText().strip();
        f.overdueOnly = overdue.isSelected();
        rows = session.invoice.search(f);

        grid.rows.clear();
        for (var inv : rows) {
            var i = grid.rows.add(
                    inv.invoiceNo, inv.partnerName == null ? "" : inv.partnerName, inv.title,
                    Fmt.d(inv.invoiceDate, "yyyy/MM/dd"), Fmt.d(inv.dueDate, "yyyy/MM/dd"),
                    inv.amount, inv.receivedAmount, inv.outstandingAmount(),
                    inv.deptName == null ? "" : inv.deptName, inv.journalNo == null ? "" : inv.journalNo, inv.statusName());
            grid.rows.get(i).tag = inv.invoiceId;

            grid.rows.get(i).cells("Status").style().foreColor = switch (inv.status) {
                case Codes.InvIssued -> Ui.Warning;
                case Codes.InvPartial -> Ui.Warning;
                case Codes.InvPaid -> Ui.Accent;
                case Codes.InvCanceled -> Ui.TextSub;
                default -> Ui.TextMain;
            };
            if (inv.isOverdue()) grid.rows.get(i).cells("DueDate").style().foreColor = Ui.Danger;
        }

        var open = rows.stream().filter(Invoice::isOpen).toList();
        var over = open.stream().filter(Invoice::isOverdue).toList();
        summary.setText(rows.size() + " 件   未入金 " + open.size() + " 件 / " + Fmt.n0(Dec.sum(open, Invoice::outstandingAmount)) + " 円"
                + (!over.isEmpty() ? "   (うち期日超過 " + over.size() + " 件 / " + Fmt.n0(Dec.sum(over, Invoice::outstandingAmount)) + " 円)" : ""));
    }

    private Invoice selected() {
        if (!(grid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の請求書を選択してください。");
            return null;
        }
        return rows.stream().filter(r -> r.invoiceId == id).findFirst().orElse(null);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void newInvoice() {
        run(() -> {
            var user = session.currentUser();
            var inv = new Invoice();
            inv.deptCode = user.deptCode;
            inv.deptName = user.deptName;
            inv.invoiceDate = LocalDate.now();
            inv.dueDate = LocalDate.now().plusMonths(1);
            inv.status = Codes.InvDraft;

            var f = new InvoiceEditForm(session, inv);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void edit() {
        var inv = selected();
        if (inv == null) return;

        if (!inv.isEditable()) {
            Ui.warn(this, "ステータスが「" + inv.statusName() + "」の請求書は編集できません。"
                    + (Codes.InvIssued.equals(inv.status) ? "\n内容を直すには、先に「発行取消」を実行してください。" : ""));
            return;
        }

        run(() -> {
            var full = session.invoice.get(inv.invoiceId);
            if (full == null) return;

            var f = new InvoiceEditForm(session, full);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    /** 選択中の請求書を複製した新規の請求書 (未保存)。複製の中身 (テストからも使う)。 */
    public Invoice buildCopy(int invoiceId) {
        var src = session.invoice.get(invoiceId);
        if (src == null) return null;

        var copy = new Invoice();
        copy.partnerCode = src.partnerCode;
        copy.partnerName = src.partnerName;
        copy.deptCode = src.deptCode;
        copy.deptName = src.deptName;
        copy.title = src.title;
        copy.invoiceDate = LocalDate.now();
        copy.dueDate = session.invoice.calculateDueDate(src.partnerCode, LocalDate.now());
        copy.remarks = src.remarks;
        copy.status = Codes.InvDraft;

        for (var l : src.lines) {
            var nl = new InvoiceLine();
            /* 商品と仕入単価も写す (毎月の定額請求を複製しても原価・粗利が出るように) */
            nl.productCode = l.productCode;
            nl.costUnitPrice = l.costUnitPrice;
            nl.itemName = l.itemName;
            nl.spec = l.spec;
            nl.quantity = l.quantity;
            nl.unitName = l.unitName;
            nl.unitPrice = l.unitPrice;
            nl.accountCode = l.accountCode;
            nl.deptCode = l.deptCode;
            nl.taxCode = l.taxCode;
            nl.remarks = l.remarks;
            copy.lines.add(nl);
        }
        return copy;
    }

    /** 同じ内容の請求書を新規で起こす (月次の定額請求などを想定)。 */
    private void copy() {
        var inv = selected();
        if (inv == null) return;

        run(() -> {
            var copy = buildCopy(inv.invoiceId);
            if (copy == null) return;

            var f = new InvoiceEditForm(session, copy);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void issue() {
        var inv = selected();
        if (inv == null) return;

        if (!Codes.InvDraft.equals(inv.status)) {
            Ui.warn(this, "ステータスが「" + inv.statusName() + "」の請求書は発行できません。");
            return;
        }

        run(() -> {
            var full = session.invoice.get(inv.invoiceId);
            if (full == null) return;

            var f = new IssueInvoiceForm(session, full);
            if (f.showDialog(this) == DialogResult.OK) {
                Ui.info(this, "発行しました。売上と売掛金を計上しました。\n入金は「入金業務」から登録します。");
                reloadData();
            }
        });
    }

    private void cancelIssue() {
        var inv = selected();
        if (inv == null) return;

        var dlg = new CommentForm("発行の取消",
                inv.invoiceNo + " " + (inv.partnerName == null ? "" : inv.partnerName) + "\n\n発行を取り消して「未発行」に戻します。\n"
                        + "仕訳が転記済みの場合は赤伝を作成します。理由を入力してください。", true);
        if (dlg.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.invoice.cancelIssue(session.currentUser(), inv.invoiceId, dlg.comment()))) {
            Ui.info(this, "発行を取り消しました。");
            reloadData();
        }
    }

    private void cancel() {
        var inv = selected();
        if (inv == null) return;

        var dlg = new CommentForm("請求の取消",
                inv.invoiceNo + " " + (inv.partnerName == null ? "" : inv.partnerName) + "\n\nこの請求書を取り消します。理由を入力してください。", true);
        if (dlg.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.invoice.cancel(session.currentUser(), inv.invoiceId, dlg.comment())))
            reloadData();
    }

    /** 「削除」(テストからも呼ぶ)。 */
    public void delete() {
        var inv = selected();
        if (inv == null) return;
        if (!Ui.confirm(this, inv.invoiceNo + " " + (inv.partnerName == null ? "" : inv.partnerName) + "\n\nこの請求書を削除しますか? 元に戻せません。")) return;

        if (tryRun(() -> session.invoice.delete(session.currentUser(), inv.invoiceId)))
            reloadData();
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "請求一覧_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。\n" + path);
    }

    /*--- テスト用 ---*/

    public DataGridView grid() {
        return grid;
    }

    public JLabel summaryLabel() {
        return summary;
    }

    public DatePicker fromPicker() {
        return from;
    }
}
