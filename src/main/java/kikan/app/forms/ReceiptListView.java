package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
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
import kikan.core.models.Partner;
import kikan.core.models.Receipt;

import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 入金業務。得意先からの入金を登録し、発行済みの請求書に充当して売掛金を消し込む。
 * 確定した時点で入金の仕訳を起票する。
 */
public final class ReceiptListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox status = Ui.combo(130);
    private final ComboBox partner = Ui.combo(200);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final TextBox keyword = Ui.text(180);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel outstanding = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Receipt> rows = new ArrayList<>();

    public ReceiptListView(Session session) {
        super(session);
        var header = Ui.pageHeader("入金業務",
                "得意先からの入金を登録し、発行済みの請求書に充当して売掛金を消し込みます。確定すると入金の仕訳を起票します。");

        // 検索条件 : C# は座標で並べるが、狭い窓で右側が隠れないよう折り返して並べる
        var filter = new G3WrapPanel(Dock.TOP, Color.WHITE);
        filter.padding(12, 8, 12, 8).border(Ui.Border);

        status.addItems("すべて", "未確定", "確定", "取消");
        status.setSelectedIndex(0);
        from.setValue(LocalDate.of(LocalDate.now().getYear(), 1, 1));
        to.setValue(LocalDate.now().plusMonths(3));
        keyword.setPlaceholderText("入金番号・備考");

        var search = Ui.primaryButton("検索", 80);
        search.addActionListener(e -> reloadData());

        filter.addAll(
                G3WrapPanel.group(Ui.caption("状態"), status),
                G3WrapPanel.group(Ui.caption("得意先"), partner),
                G3WrapPanel.group(Ui.caption("入金日"), from, Ui.value("〜"), to),
                G3WrapPanel.group(Ui.caption("キーワード"), keyword),
                G3WrapPanel.group(search));

        var card = Ui.card();
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("ReceiptNo", "入金番号", 132),
                Ui.col("Partner", "得意先", 170),
                Ui.col("ReceiptDate", "入金日", 90),
                Ui.moneyCol("Amount", "入金額", 120),
                Ui.moneyCol("Fee", "振込手数料", 110),
                Ui.moneyCol("Applied", "消込額", 120),
                Ui.col("Account", "入金口座", 130),
                Ui.col("Invoices", "消込した請求", 220),
                Ui.col("Journal", "仕訳", 128),
                Ui.col("Status", "状態", 76));
        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) edit();
        });
        card.add(grid);


        var newBtn = Ui.primaryButton("入金を登録", 120);
        newBtn.addActionListener(e -> newReceipt());

        var editBtn = Ui.normalButton("編集", 80);
        editBtn.addActionListener(e -> edit());

        var confirmBtn = Ui.normalButton("確定", 80);
        confirmBtn.addActionListener(e -> confirm());

        var cancelBtn = Ui.normalButton("確定取消", 100);
        cancelBtn.addActionListener(e -> cancelConfirm());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> delete());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        // ボタン列と集計 : C# は左右にドッキングして狭い窓で重なるため、折り返して並べる
        var bottom = new G3WrapPanel(Dock.BOTTOM, Ui.Surface);
        bottom.padding(0, 7, 0, 0);
        bottom.addAll(newBtn, editBtn, confirmBtn, cancelBtn, deleteBtn, csvBtn);
        var sums = new kikan.app.win.FlowPanel().direction(kikan.app.win.FlowPanel.Direction.TOP_DOWN).wrap(false);
        sums.setOpaque(false);
        Win.margin(summary, 0, 0, 0, 1);
        Win.margin(outstanding, 0, 0, 0, 0);
        sums.addAll(summary, outstanding);
        Win.margin(sums, 16, 4, 0, 0);
        bottom.add(sums);

        add(card);
        add(bottom);
        add(filter);
        add(header);
    }

    private String selectedStatus() {
        return switch (status.getSelectedIndex()) {
            case 1 -> Codes.RcpDraft;
            case 2 -> Codes.RcpConfirmed;
            case 3 -> Codes.RcpCanceled;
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
        rows = session.receipt.search(f);

        grid.rows.clear();
        for (var r : rows) {
            var details = session.receipt.listDetails(r.receiptId);
            r.details = details;

            var invoices = details.isEmpty()
                    ? ""
                    : String.join(" / ", details.stream().map(d -> d.invoiceNo == null ? "" : d.invoiceNo).toList());

            var i = grid.rows.add(
                    r.receiptNo, r.partnerName == null ? "" : r.partnerName, Fmt.d(r.receiptDate, "yyyy/MM/dd"),
                    r.amount, r.feeAmount, r.appliedTotal(), r.depositAccountName == null ? "" : r.depositAccountName,
                    invoices, r.journalNo == null ? "" : r.journalNo, r.statusName());
            grid.rows.get(i).tag = r.receiptId;

            grid.rows.get(i).cells("Status").style().foreColor = switch (r.status) {
                case Codes.RcpConfirmed -> Ui.Accent;
                case Codes.RcpCanceled -> Ui.TextSub;
                default -> Ui.Warning;
            };
        }

        var confirmed = rows.stream().filter(r -> Codes.RcpConfirmed.equals(r.status)).toList();
        summary.setText(rows.size() + " 件   確定 " + confirmed.size() + " 件 / " + Fmt.n0(Dec.sum(confirmed, r -> r.amount)) + " 円");

        try {
            var bf = new BillingFilter();
            bf.from = LocalDate.of(LocalDate.now().getYear() - 1, 1, 1);
            bf.to = LocalDate.now().plusYears(1);
            bf.openOnly = true;
            var open = session.invoice.search(bf);
            var overdue = open.stream().filter(Invoice::isOverdue).toList();
            outstanding.setText("未回収の売掛金 " + open.size() + " 件 / " + Fmt.n0(Dec.sum(open, Invoice::outstandingAmount)) + " 円"
                    + (!overdue.isEmpty() ? "   (期日超過 " + overdue.size() + " 件 / " + Fmt.n0(Dec.sum(overdue, Invoice::outstandingAmount)) + " 円)" : ""));
            outstanding.setForeground(!overdue.isEmpty() ? Ui.Danger : Ui.TextSub);
        } catch (Exception ex) {
            outstanding.setText("");
        }
    }

    private Receipt selected() {
        if (!(grid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の入金を選択してください。");
            return null;
        }
        return rows.stream().filter(r -> r.receiptId == id).findFirst().orElse(null);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void newReceipt() {
        run(() -> {
            var receipt = new Receipt();
            receipt.receiptDate = LocalDate.now();
            receipt.depositAccountCode = session.master.getConfig(Codes.CfgAccBank, "1120");
            receipt.status = Codes.RcpDraft;

            var f = new ReceiptEditForm(session, receipt);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void edit() {
        var r = selected();
        if (r == null) return;

        if (!r.isEditable()) {
            Ui.warn(this, "ステータスが「" + r.statusName() + "」の入金は編集できません。"
                    + (Codes.RcpConfirmed.equals(r.status) ? "\n内容を直すには、先に「確定取消」を実行してください。" : ""));
            return;
        }

        run(() -> {
            var full = session.receipt.get(r.receiptId);
            if (full == null) return;

            var f = new ReceiptEditForm(session, full);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    /** 「確定」(テストからも呼ぶ)。 */
    public void confirm() {
        var r = selected();
        if (r == null) return;

        if (!Codes.RcpDraft.equals(r.status)) {
            Ui.warn(this, "ステータスが「" + r.statusName() + "」の入金は確定できません。");
            return;
        }

        if (!Ui.confirm(this,
                r.receiptNo + " " + (r.partnerName == null ? "" : r.partnerName) + " " + Fmt.n0(r.amount) + " 円\n\n"
                        + "消込額 " + Fmt.n0(r.appliedTotal()) + " 円で確定します。仕訳を起票し、売掛金を消し込みます。よろしいですか?")) {
            return;
        }

        if (tryRun(() -> session.receipt.confirm(session.currentUser(), r.receiptId, true))) {
            Ui.info(this, "確定しました。仕訳を起票し、請求書の入金状況を更新しました。");
            reloadData();
        }
    }

    private void cancelConfirm() {
        var r = selected();
        if (r == null) return;

        var dlg = new CommentForm("確定の取消",
                r.receiptNo + " " + (r.partnerName == null ? "" : r.partnerName) + "\n\n確定を取り消して消込を戻します。\n"
                        + "仕訳が転記済みの場合は赤伝を作成します。理由を入力してください。", true);
        if (dlg.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.receipt.cancelConfirm(session.currentUser(), r.receiptId, dlg.comment()))) {
            Ui.info(this, "確定を取り消しました。");
            reloadData();
        }
    }

    /** 「削除」(テストからも呼ぶ)。 */
    public void delete() {
        var r = selected();
        if (r == null) return;
        if (!Ui.confirm(this, r.receiptNo + " " + (r.partnerName == null ? "" : r.partnerName) + "\n\nこの入金を削除しますか? 元に戻せません。")) return;

        if (tryRun(() -> session.receipt.delete(session.currentUser(), r.receiptId)))
            reloadData();
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "入金一覧_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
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

    public JLabel outstandingLabel() {
        return outstanding;
    }

    public DatePicker fromPicker() {
        return from;
    }
}
