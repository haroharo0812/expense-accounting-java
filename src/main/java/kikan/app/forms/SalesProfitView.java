package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Partner;
import kikan.core.models.SalesFilter;
import kikan.core.models.SalesProfitRow;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 粗利管理。
 * 販売見積の「予定粗利」と、そこから展開した請求 (売上) ・検収済みの発注 (原価) の
 * 「実績粗利」を並べて、見積どおりに儲かったかを確認する。
 */
public final class SalesProfitView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox status = Ui.combo(120);
    private final ComboBox partner = Ui.combo(200);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final JCheckBox actualOnly = new JCheckBox("実績のあるものだけ");
    private final JLabel summary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel note = Ui.label("", Ui.FontSub, Ui.TextSub);

    private List<SalesProfitRow> rows = new ArrayList<>();

    public SalesProfitView(Session session) {
        super(session);
        var header = Ui.pageHeader("粗利管理",
                "販売見積の予定粗利と、請求 (売上) ・検収済みの発注 (原価) から計算した実績粗利を対比します。金額はすべて税抜です。");

        var filter = new G5aLayout.WrapFilter();

        var x = 14;
        Win.add(filter, Ui.caption("状態"), x, 14); x += 40;
        status.addItems("すべて", "受注のみ", "作成中", "提出済", "失注");
        status.setSelectedIndex(1);
        status.onSelectedIndexChanged(this::reloadData);
        Win.add(filter, status, x, 10); x += 132;

        Win.add(filter, Ui.caption("得意先"), x, 14); x += 52;
        Win.add(filter, partner, x, 10); x += 212;

        Win.add(filter, Ui.caption("見積日"), x, 14); x += 52;
        from.setValue(LocalDate.of(LocalDate.now().getYear(), 1, 1));
        Win.add(filter, from, x, 10); x += 138;
        Win.add(filter, Ui.value("〜"), x, 14); x += 22;
        to.setValue(LocalDate.now().plusMonths(3));
        Win.add(filter, to, x, 10); x += 142;

        actualOnly.setFont(Ui.FontBase);
        actualOnly.setOpaque(false);
        actualOnly.addItemListener(e -> reloadData());
        Win.add(filter, actualOnly, x, 14); x += 160;

        var search = Ui.primaryButton("集計", 80);
        search.addActionListener(e -> reloadData());
        Win.add(filter, search, x, 9);

        var card = Ui.card();
        card.dock(Dock.FILL);
        // 予定と実績を横に並べるため、1 列あたりの幅は詰めている
        grid.columns.addRange(
                Ui.col("QuoteNo", "見積番号", 116),
                Ui.col("Partner", "得意先", 130),
                Ui.col("Title", "件名", 150),
                Ui.col("QuoteDate", "見積日", 82),
                Ui.col("Status", "状態", 60),
                Ui.moneyCol("PlanSales", "予定売上", 104),
                Ui.moneyCol("PlanCost", "予定原価", 104),
                Ui.moneyCol("PlanProfit", "予定粗利", 104),
                Ui.col("PlanRate", "予定率", 68, true),
                Ui.moneyCol("ActualSales", "実績売上", 104),
                Ui.moneyCol("ActualCost", "実績原価", 104),
                Ui.moneyCol("ActualProfit", "実績粗利", 104),
                Ui.col("ActualRate", "実績率", 68, true),
                Ui.moneyCol("Diff", "差異", 100),
                Ui.col("Docs", "伝票", 88));
        card.add(grid);

        // C# は高さ 64 で、長い注記が右端で切れていた。注記を折り返して 2 行まで出せるよう高さを 84 にする
        var bottom = new G5aLayout.StackBar(84, 62, 6);
        bottom.back(Ui.Surface).padding(0, 10, 0, 0);

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(csvBtn);

        var right = new WPanel().dock(Dock.RIGHT).back(Ui.Surface);
        Win.add(right, summary, 0, 6);
        Win.add(right, note, 0, 32);

        bottom.set(flow, right, 720);

        add(card);
        add(bottom);
        add(filter);
        add(header);
    }

    private String selectedStatus() {
        return switch (status.getSelectedIndex()) {
            case 1 -> Codes.SqAccepted;
            case 2 -> Codes.SqDraft;
            case 3 -> Codes.SqSubmitted;
            case 4 -> Codes.SqLost;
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
        f.status = selectedStatus();
        f.partnerCode = partner.getSelectedItem() instanceof Partner p ? p.partnerCode : null;
        var all = session.salesQuote.listProfit(f);

        rows = actualOnly.isSelected() ? new ArrayList<>(all.stream().filter(SalesProfitRow::hasActual).toList()) : all;

        grid.rows.clear();
        for (var r : rows) {
            var docs = r.hasActual() ? "請求" + r.invoiceCount + " / 発注" + r.orderCount : "(未展開)";

            var i = grid.rows.add(
                    r.quoteNo, r.partnerName, r.title, Fmt.d(r.quoteDate, "yyyy/MM/dd"), r.statusName(),
                    r.planSalesNet, r.planCostNet, r.planGrossProfit, Fmt.n(r.planMarginRate(), "0.#") + "%",
                    r.actualSalesNet, r.actualCostNet, r.actualGrossProfit, Fmt.n(r.actualMarginRate(), "0.#") + "%",
                    r.hasActual() ? r.profitDifference() : BigDecimal.ZERO, docs);
            grid.rows.get(i).tag = r.salesQuotationId;

            if (!r.hasActual()) {
                for (var c : new String[] {"ActualSales", "ActualCost", "ActualProfit", "ActualRate", "Diff"})
                    grid.rows.get(i).cells(c).style().foreColor = Ui.TextSub;
            } else {
                var d = r.profitDifference().signum();
                grid.rows.get(i).cells("Diff").style().foreColor = d < 0 ? Ui.Danger : d > 0 ? Ui.Accent : Ui.TextMain;
            }

            if (r.planGrossProfit.signum() < 0) grid.rows.get(i).cells("PlanProfit").style().foreColor = Ui.Danger;
        }

        var withActual = rows.stream().filter(SalesProfitRow::hasActual).toList();
        var planProfit = Dec.sum(rows, r -> r.planGrossProfit);
        var actualProfit = Dec.sum(withActual, r -> r.actualGrossProfit);

        summary.setText(rows.size() + " 件   予定粗利 " + Fmt.n0(planProfit) + " 円"
                + (withActual.isEmpty() ? "" : "   実績粗利 " + Fmt.n0(actualProfit) + " 円 (" + withActual.size() + " 件)"));

        var withActualPlan = Dec.sum(withActual, r -> r.planGrossProfit);
        var noteText = (withActual.isEmpty()
                ? "実績は、見積から作成した請求書と検収済みの発注から集計します。"
                : "実績のある " + withActual.size() + " 件の予定粗利は " + Fmt.n0(withActualPlan) + " 円 "
                        + "→ 差異 " + Fmt.n0(actualProfit.subtract(withActualPlan)) + " 円 "
                        + "(実績原価は検収済みの発注だけを数えます。未検収の発注や、セット品・加工品の"
                        + "加工費のように仕入を伴わない原価は含まれません)");
        note.setText(Ui.toHtml(noteText, 700));
        note.setToolTipText(noteText);
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "粗利管理_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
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
}
