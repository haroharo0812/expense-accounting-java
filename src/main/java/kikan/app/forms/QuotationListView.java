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
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Partner;
import kikan.core.models.ProcurementFilter;
import kikan.core.models.Quotation;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 見積の一覧。申請ごとに相見積を並べて比較し、1件を採用する。
 * 採用した見積からは、そのまま発注を作成できる。
 */
public final class QuotationListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox status = Ui.combo(130);
    private final ComboBox partner = Ui.combo(200);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final TextBox keyword = Ui.text(180);
    private final JCheckBox mine = new JCheckBox("自分が登録したもののみ");
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Quotation> rows = new ArrayList<>();

    public QuotationListView(Session session) {
        super(session);
        var header = Ui.pageHeader("見積管理",
                "購買・稟議などの申請に紐づけて相見積を登録し、比較したうえで採用します。採用した見積から発注を作成できます。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        mine.setFont(Ui.FontBase);
        mine.setOpaque(false);

        var x = 14;
        Win.add(filter, Ui.caption("状態"), x, 14); x += 40;
        status.addItems("すべて", "下書き", "入手済", "採用", "不採用");
        status.setSelectedIndex(0);
        Win.add(filter, status, x, 10); x += 142;

        Win.add(filter, Ui.caption("取引先"), x, 14); x += 52;
        Win.add(filter, partner, x, 10); x += 212;

        Win.add(filter, Ui.caption("見積日"), x, 14); x += 52;
        from.setValue(LocalDate.of(LocalDate.now().getYear(), 1, 1));
        Win.add(filter, from, x, 10); x += 138;
        Win.add(filter, Ui.value("〜"), x, 14); x += 22;
        to.setValue(LocalDate.now().plusMonths(3));
        Win.add(filter, to, x, 10); x += 142;

        Win.add(filter, Ui.caption("キーワード"), x, 14); x += 70;
        keyword.setPlaceholderText("件名・見積番号");
        Win.add(filter, keyword, x, 10); x += 190;

        Win.add(filter, mine, x, 14); x += 170;

        var search = Ui.primaryButton("検索", 80);
        Win.add(filter, search, x, 9);
        search.addActionListener(e -> reloadData());

        var card = Ui.card();
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("QuotationNo", "見積番号", 130),
                Ui.col("Partner", "取引先", 170),
                Ui.col("Title", "件名", 240),
                Ui.col("Date", "見積日", 90),
                Ui.col("Valid", "有効期限", 130),
                Ui.moneyCol("Amount", "税込金額", 120),
                Ui.moneyCol("Net", "税抜", 110),
                Ui.col("Delivery", "納期", 70),
                Ui.col("Request", "紐づく申請", 130),
                Ui.col("Status", "状態", 80));
        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) edit();
        });
        card.add(grid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("見積を登録", 110);
        newBtn.addActionListener(e -> newQuotation());

        var editBtn = Ui.normalButton("編集", 80);
        editBtn.addActionListener(e -> edit());

        var compareBtn = Ui.normalButton("申請内で比較", 120);
        compareBtn.addActionListener(e -> compare());

        var adoptBtn = Ui.normalButton("採用", 80);
        adoptBtn.addActionListener(e -> adopt());

        var rejectBtn = Ui.normalButton("不採用", 90);
        rejectBtn.addActionListener(e -> reject());

        var resetBtn = Ui.normalButton("判断を取消", 110);
        resetBtn.addActionListener(e -> resetDecision());

        var orderBtn = Ui.normalButton("発注を作成", 110);
        orderBtn.addActionListener(e -> createOrder());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> delete());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, editBtn, compareBtn, adoptBtn, rejectBtn, resetBtn, orderBtn, deleteBtn, csvBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(300).back(Ui.Surface);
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
            case 1 -> Codes.QuoDraft;
            case 2 -> Codes.QuoReceived;
            case 3 -> Codes.QuoAdopted;
            case 4 -> Codes.QuoRejected;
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
        f.createdByUserId = mine.isSelected() ? session.currentUser().userId : null;
        rows = session.quotation.search(f);

        render(rows);
        summary.setText(rows.size() + " 件   採用 " + rows.stream().filter(Quotation::isAdopted).count() + " 件");
    }

    private void render(List<Quotation> list) {
        grid.rows.clear();
        for (var q : list) {
            var i = grid.rows.add(
                    q.quotationNo, q.partnerName == null ? "" : q.partnerName, q.title, Fmt.d(q.quotationDate, "yyyy/MM/dd"),
                    q.validUntilText(), q.amount, q.netAmount, q.deliveryText(),
                    q.requestNo == null ? "" : q.requestNo, q.statusName());
            var row = grid.rows.get(i);
            row.tag = q.quotationId;

            row.cells("Status").style().foreColor = switch (q.status) {
                case Codes.QuoAdopted -> Ui.Accent;
                case Codes.QuoRejected -> Ui.TextSub;
                default -> Ui.TextMain;
            };
            if (q.isAdopted()) row.defaultCellStyle.font = Ui.FontBold;
            if (q.isExpired() && !q.isAdopted()) row.cells("Valid").style().foreColor = Ui.Danger;
        }
    }

    private Quotation selected() {
        if (!(grid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の見積を選択してください。");
            return null;
        }
        return rows.stream().filter(q -> q.quotationId == id).findFirst().orElse(null);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void newQuotation() {
        run(() -> {
            var q = new Quotation();
            q.quotationDate = LocalDate.now();
            q.status = Codes.QuoReceived;
            var f = new QuotationEditForm(session, q);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void edit() {
        var q = selected();
        if (q == null) return;

        if (!q.isEditable()) {
            Ui.warn(this, "ステータスが「" + q.statusName() + "」の見積は編集できません。先に判断を取り消してください。");
            return;
        }

        run(() -> {
            var full = session.quotation.get(q.quotationId);
            if (full == null) return;

            var f = new QuotationEditForm(session, full);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    /** 同じ申請に紐づく見積だけを抜き出して並べる (テストからも呼ぶ)。 */
    public void compare() {
        var q = selected();
        if (q == null) return;

        if (q.requestId == null) {
            Ui.warn(this, "この見積は申請に紐づいていません。比較するには申請に紐づけてください。");
            return;
        }
        var reqId = q.requestId;

        run(() -> {
            var list = session.quotation.listByRequest(reqId);
            rows = list;
            render(list);

            var cheapest = list.stream().filter(x -> !Codes.QuoRejected.equals(x.status))
                    .sorted(Comparator.comparing(x -> x.amount)).findFirst().orElse(null);
            summary.setText("申請 " + q.requestNo + " の見積 " + list.size() + " 件"
                    + (cheapest == null ? "" : "   最安 " + (cheapest.partnerName == null ? "" : cheapest.partnerName)
                    + " " + Fmt.n0(cheapest.amount) + " 円"));
        });
    }

    private void adopt() {
        var q = selected();
        if (q == null) return;

        var message = q.quotationNo + " " + (q.partnerName == null ? "" : q.partnerName) + " " + Fmt.n0(q.amount) + " 円\n\n";
        if (q.requestId != null)
            message += "この見積を採用します。同じ申請の他の見積は不採用になります。\n\n";
        if (q.isExpired())
            message += "※ 有効期限を過ぎています。採用する理由を入力してください。\n\n";
        message += "採用の理由 (任意)";

        var dlg = new CommentForm("見積の採用", message, q.isExpired());
        if (dlg.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.quotation.adopt(session.currentUser(), q.quotationId, dlg.comment()))) {
            Ui.info(this, "採用しました。「発注を作成」から発注に進めます。");
            reloadData();
        }
    }

    private void reject() {
        var q = selected();
        if (q == null) return;

        var dlg = new CommentForm("見積の不採用",
                q.quotationNo + " " + (q.partnerName == null ? "" : q.partnerName) + " " + Fmt.n0(q.amount) + " 円\n\n不採用の理由を入力してください。", true);
        if (dlg.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.quotation.reject(session.currentUser(), q.quotationId, dlg.comment())))
            reloadData();
    }

    /** 「判断を取消」(テストからも呼ぶ)。 */
    public void resetDecision() {
        var q = selected();
        if (q == null) return;
        if (!Ui.confirm(this, q.quotationNo + "\n\n採用・不採用の判断を取り消して「入手済」に戻しますか?")) return;

        if (tryRun(() -> session.quotation.resetDecision(session.currentUser(), q.quotationId)))
            reloadData();
    }

    private void createOrder() {
        var q = selected();
        if (q == null) return;

        if (!q.isAdopted()) {
            Ui.warn(this, "採用した見積からのみ発注を作成できます。先に「採用」を実行してください。");
            return;
        }

        run(() -> {
            var order = session.order.createFromQuotation(session.currentUser(), q.quotationId, defaultExpenseAccount());

            var f = new PurchaseOrderEditForm(session, order);
            if (f.showDialog(this) == DialogResult.OK) {
                Ui.info(this, "発注を作成しました。発注管理の画面で確定・検収を行います。");
                requestNavigate(Codes.Features.ProcOrder);
            }
        });
    }

    /** 発注明細の計上科目の初期値 (消耗品費があればそれ、なければ最初の費用科目)。 */
    public String defaultExpenseAccount() {
        var accounts = session.master.listAccounts();
        var candidate = accounts.stream().filter(a -> "6250".equals(a.accountCode)).findFirst()
                .orElseGet(() -> accounts.stream().filter(a -> a.accountType == Codes.TypeExpense && !a.isControl).findFirst().orElse(null));
        return candidate != null ? candidate.accountCode : "";
    }

    /** 「削除」(テストからも呼ぶ)。 */
    public void delete() {
        var q = selected();
        if (q == null) return;
        if (!Ui.confirm(this, q.quotationNo + " " + (q.partnerName == null ? "" : q.partnerName) + "\n\nこの見積を削除しますか? 元に戻せません。")) return;

        if (tryRun(() -> session.quotation.delete(session.currentUser(), q.quotationId)))
            reloadData();
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "見積一覧_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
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
