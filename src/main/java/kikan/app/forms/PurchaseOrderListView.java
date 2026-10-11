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
import kikan.core.models.Codes;
import kikan.core.models.Partner;
import kikan.core.models.ProcurementFilter;
import kikan.core.models.PurchaseOrder;

import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 発注の一覧。発注確定 → 検収 と進め、検収の時点で費用計上の仕訳と債務を作る。
 * 作成した債務はそのまま「債務・支払管理」に現れる。
 */
public final class PurchaseOrderListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox status = Ui.combo(130);
    private final ComboBox partner = Ui.combo(200);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final TextBox keyword = Ui.text(180);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<PurchaseOrder> rows = new ArrayList<>();

    public PurchaseOrderListView(Session session) {
        super(session);
        var header = Ui.pageHeader("発注管理",
                "承認済みの申請と採用した見積をもとに発注し、検収した時点で費用を計上します。検収で作られた債務は支払管理に引き継がれます。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        Win.add(filter, Ui.caption("状態"), x, 14); x += 40;
        status.addItems("すべて", "未発注", "発注済", "検収済", "取消");
        status.setSelectedIndex(0);
        Win.add(filter, status, x, 10); x += 142;

        Win.add(filter, Ui.caption("発注先"), x, 14); x += 52;
        Win.add(filter, partner, x, 10); x += 212;

        Win.add(filter, Ui.caption("発注日"), x, 14); x += 52;
        from.setValue(LocalDate.of(LocalDate.now().getYear(), 1, 1));
        Win.add(filter, from, x, 10); x += 138;
        Win.add(filter, Ui.value("〜"), x, 14); x += 22;
        to.setValue(LocalDate.now().plusMonths(3));
        Win.add(filter, to, x, 10); x += 142;

        Win.add(filter, Ui.caption("キーワード"), x, 14); x += 70;
        keyword.setPlaceholderText("件名・発注番号");
        Win.add(filter, keyword, x, 10); x += 190;

        var search = Ui.primaryButton("検索", 80);
        Win.add(filter, search, x, 9);
        search.addActionListener(e -> reloadData());

        var card = Ui.card();
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("OrderNo", "発注番号", 118),
                Ui.col("Partner", "発注先", 145),
                Ui.col("Title", "件名", 190),
                Ui.col("OrderDate", "発注日", 88),
                Ui.col("Delivery", "納期", 88),
                Ui.moneyCol("Amount", "税込金額", 110),
                Ui.col("Dept", "負担部門", 92),
                Ui.col("Request", "根拠の申請", 118),
                Ui.col("Quotation", "見積", 118),
                Ui.col("Received", "検収日", 88),
                Ui.col("Journal", "仕訳", 128),
                Ui.col("Status", "状態", 70));
        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) edit();
        });
        card.add(grid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("発注を作成", 110);
        newBtn.addActionListener(e -> newOrder());

        var editBtn = Ui.normalButton("編集", 80);
        editBtn.addActionListener(e -> edit());

        var placeBtn = Ui.normalButton("発注確定", 100);
        placeBtn.addActionListener(e -> place());

        var withdrawBtn = Ui.normalButton("発注を戻す", 110);
        withdrawBtn.addActionListener(e -> withdraw());

        var receiveBtn = Ui.normalButton("検収", 80);
        receiveBtn.addActionListener(e -> receive());

        var cancelReceiptBtn = Ui.normalButton("検収取消", 100);
        cancelReceiptBtn.addActionListener(e -> cancelReceipt());

        var cancelBtn = Ui.normalButton("発注取消", 100);
        cancelBtn.addActionListener(e -> cancelOrder());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> delete());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, editBtn, placeBtn, withdrawBtn, receiveBtn, cancelReceiptBtn, cancelBtn, deleteBtn, csvBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(330).back(Ui.Surface);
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
            case 1 -> Codes.PoDraft;
            case 2 -> Codes.PoOrdered;
            case 3 -> Codes.PoReceived;
            case 4 -> Codes.PoCanceled;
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

        var f = new ProcurementFilter();
        f.from = from.getValue();
        f.to = to.getValue();
        f.status = selectedStatus();
        f.partnerCode = partner.getSelectedItem() instanceof Partner p ? p.partnerCode : null;
        f.keyword = keyword.getText().strip();
        rows = session.order.search(f);

        grid.rows.clear();
        for (var o : rows) {
            var i = grid.rows.add(
                    o.orderNo, o.partnerName == null ? "" : o.partnerName, o.title, Fmt.d(o.orderDate, "yyyy/MM/dd"),
                    o.deliveryDate == null ? "" : Fmt.d(o.deliveryDate, "yyyy/MM/dd"), o.amount, o.deptName == null ? "" : o.deptName,
                    o.requestNo == null ? "" : o.requestNo, o.quotationNo == null ? "" : o.quotationNo,
                    o.receivedDate == null ? "" : Fmt.d(o.receivedDate, "yyyy/MM/dd"), o.journalNo == null ? "" : o.journalNo, o.statusName());
            grid.rows.get(i).tag = o.purchaseOrderId;

            grid.rows.get(i).cells("Status").style().foreColor = switch (o.status) {
                case Codes.PoOrdered -> Ui.Warning;
                case Codes.PoReceived -> Ui.Accent;
                case Codes.PoCanceled -> Ui.TextSub;
                default -> Ui.TextMain;
            };
        }

        var open = rows.stream().filter(o -> Codes.PoOrdered.equals(o.status)).toList();
        summary.setText(rows.size() + " 件   未検収 " + open.size() + " 件 / " + Fmt.n0(Dec.sum(open, o -> o.amount)) + " 円");
    }

    private PurchaseOrder selected() {
        if (!(grid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の発注を選択してください。");
            return null;
        }
        return rows.stream().filter(o -> o.purchaseOrderId == id).findFirst().orElse(null);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void newOrder() {
        run(() -> {
            var user = session.currentUser();
            var order = new PurchaseOrder();
            order.deptCode = user.deptCode;
            order.deptName = user.deptName;
            order.orderDate = LocalDate.now();
            order.status = Codes.PoDraft;

            var f = new PurchaseOrderEditForm(session, order);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void edit() {
        var o = selected();
        if (o == null) return;

        if (!o.isEditable()) {
            Ui.warn(this, "ステータスが「" + o.statusName() + "」の発注は編集できません。"
                    + (Codes.PoOrdered.equals(o.status) ? "\n内容を直すには、先に「発注を戻す」を実行してください。" : ""));
            return;
        }

        run(() -> {
            var full = session.order.get(o.purchaseOrderId);
            if (full == null) return;

            var f = new PurchaseOrderEditForm(session, full);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    /** 「発注確定」(テストからも呼ぶ)。 */
    public void place() {
        var o = selected();
        if (o == null) return;

        var message = o.orderNo + " " + (o.partnerName == null ? "" : o.partnerName) + " " + Fmt.n0(o.amount) + " 円\n\nこの内容で発注を確定しますか?";
        if (o.requestNo == null)
            message += "\n\n※ 根拠の申請に紐づいていません (" + Fmt.n0(session.order.requestRequiredAmount()) + " 円以上は紐づけが必要です)。";

        if (!Ui.confirm(this, message)) return;

        if (tryRun(() -> session.order.placeOrder(session.currentUser(), o.purchaseOrderId))) {
            Ui.info(this, "発注を確定しました。納品後に「検収」を実行すると費用が計上されます。");
            reloadData();
        }
    }

    private void withdraw() {
        var o = selected();
        if (o == null) return;

        var dlg = new CommentForm("発注確定の取消",
                o.orderNo + " " + (o.partnerName == null ? "" : o.partnerName) + "\n\n発注確定を取り消して「未発注」に戻します。理由を入力してください。", true);
        if (dlg.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.order.withdrawOrder(session.currentUser(), o.purchaseOrderId, dlg.comment())))
            reloadData();
    }

    private void receive() {
        var o = selected();
        if (o == null) return;

        if (!o.canReceive()) {
            Ui.warn(this, "ステータスが「" + o.statusName() + "」の発注は検収できません。発注確定してから検収してください。");
            return;
        }

        run(() -> {
            var full = session.order.get(o.purchaseOrderId);
            if (full == null) return;

            var f = new ReceiveOrderForm(session, full);
            if (f.showDialog(this) == DialogResult.OK) {
                Ui.info(this, "検収しました。費用の仕訳と債務を作成しました。\n支払は「債務・支払管理」から行います。");
                reloadData();
            }
        });
    }

    private void cancelReceipt() {
        var o = selected();
        if (o == null) return;

        var dlg = new CommentForm("検収の取消",
                o.orderNo + " " + (o.partnerName == null ? "" : o.partnerName)
                        + "\n\n検収を取り消します。仕訳が転記済みの場合は赤伝を作成し、未払の債務は取り消します。\n"
                        + "理由を入力してください。", true);
        if (dlg.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.order.cancelReceipt(session.currentUser(), o.purchaseOrderId, dlg.comment()))) {
            Ui.info(this, "検収を取り消しました。");
            reloadData();
        }
    }

    private void cancelOrder() {
        var o = selected();
        if (o == null) return;

        var dlg = new CommentForm("発注の取消",
                o.orderNo + " " + (o.partnerName == null ? "" : o.partnerName) + "\n\nこの発注を取り消します。理由を入力してください。", true);
        if (dlg.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.order.cancel(session.currentUser(), o.purchaseOrderId, dlg.comment())))
            reloadData();
    }

    /** 「削除」(テストからも呼ぶ)。 */
    public void delete() {
        var o = selected();
        if (o == null) return;
        if (!Ui.confirm(this, o.orderNo + " " + (o.partnerName == null ? "" : o.partnerName) + "\n\nこの発注を削除しますか? 元に戻せません。")) return;

        if (tryRun(() -> session.order.delete(session.currentUser(), o.purchaseOrderId)))
            reloadData();
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "発注一覧_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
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
