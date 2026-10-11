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
import kikan.core.models.SalesFilter;
import kikan.core.models.SalesQuotation;

import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 販売見積。得意先向けの見積を作り、粗利を確認したうえで受注・失注を記録する。
 * 受注した見積からは、仕入先ごとの発注と請求書を作れる。
 */
public final class SalesQuotationListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox status = Ui.combo(120);
    private final ComboBox partner = Ui.combo(200);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final TextBox keyword = Ui.text(170);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<SalesQuotation> rows = new ArrayList<>();

    public SalesQuotationListView(Session session) {
        super(session);
        var header = Ui.pageHeader("販売見積",
                "得意先に出す見積です。明細ごとに売価と仕入原価を持たせ、粗利を見ながら金額を決められます。受注すると発注・請求へ展開できます。");

        var filter = new G5aLayout.WrapFilter();

        var x = 14;
        Win.add(filter, Ui.caption("状態"), x, 14); x += 40;
        status.addItems("すべて", "作成中", "提出済", "受注", "失注", "期限切れ", "取消");
        status.setSelectedIndex(0);
        Win.add(filter, status, x, 10); x += 132;

        Win.add(filter, Ui.caption("得意先"), x, 14); x += 52;
        Win.add(filter, partner, x, 10); x += 212;

        Win.add(filter, Ui.caption("見積日"), x, 14); x += 52;
        from.setValue(LocalDate.of(LocalDate.now().getYear(), 1, 1));
        Win.add(filter, from, x, 10); x += 138;
        Win.add(filter, Ui.value("〜"), x, 14); x += 22;
        to.setValue(LocalDate.now().plusMonths(3));
        Win.add(filter, to, x, 10); x += 142;

        Win.add(filter, Ui.caption("キーワード"), x, 14); x += 70;
        keyword.setPlaceholderText("件名・見積番号");
        keyword.onEnter(this::reloadData);
        Win.add(filter, keyword, x, 10); x += 180;

        var search = Ui.primaryButton("検索", 80);
        search.addActionListener(e -> reloadData());
        Win.add(filter, search, x, 9);

        var card = Ui.card();
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("QuoteNo", "見積番号", 128),
                Ui.col("Partner", "得意先", 170),
                Ui.col("Title", "件名", 210),
                Ui.col("QuoteDate", "見積日", 88),
                Ui.col("Expiry", "有効期限", 88),
                Ui.moneyCol("Amount", "売価 (税込)", 118),
                Ui.moneyCol("Cost", "原価 (税込)", 118),
                Ui.moneyCol("Profit", "粗利 (税抜)", 112),
                Ui.col("Rate", "粗利率", 66, true),
                Ui.col("Dept", "部門", 92),
                Ui.col("Status", "状態", 72));
        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) edit();
        });
        card.add(grid);

        var bottom = new G5aLayout.StackBar(48, 26, 16);
        bottom.back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("見積を作成", 110);
        newBtn.addActionListener(e -> newQuote());

        var editBtn = Ui.normalButton("開く", 80);
        editBtn.addActionListener(e -> edit());

        var copyBtn = Ui.normalButton("複製", 80);
        copyBtn.addActionListener(e -> copy());

        var cancelBtn = Ui.normalButton("取消", 80);
        cancelBtn.addActionListener(e -> cancel());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> delete());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, editBtn, copyBtn, cancelBtn, deleteBtn, csvBtn);

        var right = new WPanel().dock(Dock.RIGHT).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.set(flow, right, 480);

        add(card);
        add(bottom);
        add(filter);
        add(header);
    }

    private String selectedStatus() {
        return switch (status.getSelectedIndex()) {
            case 1 -> Codes.SqDraft;
            case 2 -> Codes.SqSubmitted;
            case 3 -> Codes.SqAccepted;
            case 4 -> Codes.SqLost;
            case 5 -> Codes.SqExpired;
            case 6 -> Codes.SqCanceled;
            default -> null;
        };
    }

    @Override
    public void reloadData() {
        if (partner.itemCount() == 0) {
            partner.addItems("すべて");
            for (var p : session.master.listPartners()) partner.addItems(p);
            partner.setSelectedIndex(0);
        }

        var f = new SalesFilter();
        f.from = from.getValue();
        f.to = to.getValue();
        // C# 版の不具合を修正: 「期限切れ」(EXPIRED) の状態はどこでも書き込まれないため、C# 版はこの条件で
        // 常に 0 件だった。期限切れは「有効期限を過ぎた作成中・提出済」(SalesQuotation.isExpired) として絞り込む。
        var expiredOnly = Codes.SqExpired.equals(selectedStatus());
        f.status = expiredOnly ? null : selectedStatus();
        f.partnerCode = partner.getSelectedItem() instanceof Partner p ? p.partnerCode : null;
        f.keyword = keyword.getText().strip();
        rows = session.salesQuote.search(f);
        if (expiredOnly)
            rows = new ArrayList<>(rows.stream().filter(q -> q.isExpired() || Codes.SqExpired.equals(q.status)).toList());

        grid.rows.clear();
        for (var q : rows) {
            var i = grid.rows.add(
                    q.quoteNo, q.partnerName == null ? "" : q.partnerName, q.title, Fmt.d(q.quoteDate, "yyyy/MM/dd"),
                    q.expiryDate == null ? "" : Fmt.d(q.expiryDate, "yyyy/MM/dd"),
                    q.amount, q.costAmount, q.grossProfit, Fmt.n(q.marginRate(), "0.#") + "%",
                    q.deptName == null ? "" : q.deptName, q.statusName());
            grid.rows.get(i).tag = q.salesQuotationId;

            grid.rows.get(i).cells("Status").style().foreColor = switch (q.status) {
                case Codes.SqAccepted -> Ui.Accent;
                case Codes.SqSubmitted -> Ui.Warning;
                case Codes.SqLost, Codes.SqCanceled, Codes.SqExpired -> Ui.TextSub;
                default -> Ui.TextMain;
            };
            if (q.grossProfit.signum() < 0) grid.rows.get(i).cells("Profit").style().foreColor = Ui.Danger;
            if (q.isExpired()) grid.rows.get(i).cells("Expiry").style().foreColor = Ui.Danger;
        }

        var accepted = rows.stream().filter(r -> Codes.SqAccepted.equals(r.status)).toList();
        summary.setText(rows.size() + " 件   受注 " + accepted.size() + " 件 / 売価 " + Fmt.n0(Dec.sum(accepted, r -> r.amount)) + " 円"
                + " / 粗利 " + Fmt.n0(Dec.sum(accepted, r -> r.grossProfit)) + " 円");
    }

    private SalesQuotation selected() {
        if (!(grid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の見積を選択してください。");
            return null;
        }
        return rows.stream().filter(r -> r.salesQuotationId == id).findFirst().orElse(null);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void newQuote() {
        run(() -> {
            var q = session.salesQuote.createNew(session.currentUser());
            var f = new SalesQuotationEditForm(session, q, false);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void edit() {
        var row = selected();
        if (row == null) return;

        run(() -> {
            var q = session.salesQuote.get(row.salesQuotationId);
            if (q == null) {
                Ui.warn(this, "見積が見つかりません。");
                return;
            }

            var f = new SalesQuotationEditForm(session, q, !q.isEditable());
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void copy() {
        var row = selected();
        if (row == null) return;

        run(() -> {
            var src = session.salesQuote.get(row.salesQuotationId);
            if (src == null) {
                Ui.warn(this, "見積が見つかりません。");
                return;
            }

            src.salesQuotationId = 0;
            src.quoteNo = "";
            src.status = Codes.SqDraft;
            src.quoteDate = LocalDate.now();
            src.expiryDate = LocalDate.now().plusDays(30);
            src.decidedAt = null;
            src.decidedByUserId = null;
            src.resultReason = null;
            src.rowVer = null;
            for (var l : src.lines) {
                l.salesQuotationLineId = 0;
                l.salesQuotationId = 0;
            }

            var f = new SalesQuotationEditForm(session, src, false);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void cancel() {
        var row = selected();
        if (row == null) return;

        var reason = Ui.confirm(this, row.quoteNo + " を取り消します。よろしいですか?") ? "画面から取消" : null;
        if (reason == null) return;

        run(() -> {
            session.salesQuote.cancel(session.currentUser(), row.salesQuotationId, reason);
            reloadData();
        });
    }

    private void delete() {
        var row = selected();
        if (row == null) return;
        if (!Ui.confirm(this, row.quoteNo + " を削除します。よろしいですか?")) return;

        run(() -> {
            session.salesQuote.delete(session.currentUser(), row.salesQuotationId);
            reloadData();
        });
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "販売見積_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。\n" + path);
    }

    /*--- テスト用 ---*/

    public DataGridView grid() {
        return grid;
    }

    public ComboBox statusCombo() {
        return status;
    }

    public TextBox keywordBox() {
        return keyword;
    }
}
