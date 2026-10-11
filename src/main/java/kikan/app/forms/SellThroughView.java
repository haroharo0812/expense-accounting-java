package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.ChartKind;
import kikan.app.controls.ChartPanel;
import kikan.app.controls.ChartSeries;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.SellThroughResult;
import kikan.core.models.SellThroughRow;
import kikan.core.models.Store;

import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 店舗売上・消化率。
 *
 * 店頭で売れたぶんを登録し、店舗別・商品別の売上と粗利、
 * そして<b>消化率</b> (店に入れた数のうち、いくつ売れたか) を見る。
 *
 * 消化率が低い商品は、作りすぎているか、置く店を間違えている。
 * どちらも次の販売計画・生産計画で直せる。
 * 売上と粗利だけ見ていると、在庫として残っているぶんが見えない。
 *
 * 製造ロットの原価を商品原価へ引き継ぐ操作もここに置いてある。
 * 原価が古いままだと、この画面の粗利そのものが間違った数字になるため。
 */
public final class SellThroughView extends ViewBase {

    private final DataGridView byStore = Ui.grid();
    private final DataGridView byProduct = Ui.grid();
    private final ChartPanel chart = new ChartPanel();

    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final ComboBox store = Ui.combo(200);

    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel slow = Ui.label("", Ui.FontSub, Ui.Warning);

    private WPanel topPanel;
    private WPanel headerPanel;
    private static final String Description = "店頭売上を登録し、店舗別・商品別の売上と粗利、消化率 (店に入れた数のうち売れた割合) を見ます。"
            + "売上・粗利は期間のぶん、投入数・販売数・消化率は期末までの累計です。";

    private List<Store> stores = new ArrayList<>();
    private SellThroughResult result = new SellThroughResult();

    public SellThroughView(Session session) {
        super(session);
        Win.dock(chart, Dock.FILL);
        chart.kind = ChartKind.HorizontalBar;

        Win.dock(slow, Dock.TOP);
        Win.height(slow, 34);
        Win.padding(slow, 2, 6, 2, 0);
        slow.setVerticalAlignment(JLabel.TOP);

        var header = Ui.pageHeader("店舗売上・消化率", Description);
        headerPanel = header;

        /*--- 操作 ---*/
        from.onValueChanged(this::reloadData);
        to.onValueChanged(this::reloadData);
        store.onSelectedIndexChanged(this::reloadData);

        var sell = Ui.primaryButton("店頭売上を登録", 150);
        sell.addActionListener(e -> registerSale());

        var cost = Ui.normalButton("製造原価を反映", 150);
        cost.addActionListener(e -> applyCost());

        var csv = Ui.normalButton("CSV 出力", 100);
        csv.addActionListener(e -> run(() -> Ui.exportGridToCsv(byProduct, Path.of("店舗売上_商品別.csv"))));

        var reload = Ui.normalButton("最新にする", 110);
        reload.addActionListener(e -> reloadData());

        // Java 版: 集計もボタン列の続きに並べ、幅が足りなければ次の行へ折り返す (C# は右端に重ねていた)
        var bar = G5bLayout.wrapBar().dock(Dock.TOP).back(Color.WHITE).padding(0, 8, 0, 4);
        Win.margin(summary, 12, 12, 4, 0);
        bar.addAll(cap("期間"), from, cap("〜"), to, cap("店舗"), store, sell, cost, csv, reload, summary);

        /*--- 店舗別 ---*/
        byStore.columns.addRange(
                Ui.col("Store", "店舗", 180),
                Ui.col("Area", "エリア", 110),
                Ui.col("Recv", "投入数 (累計)", 110, true, "#,##0.###"),
                Ui.col("Sold", "販売数 (累計)", 110, true, "#,##0.###"),
                Ui.col("Remain", "残り", 90, true, "#,##0.###"),
                Ui.col("Rate", "消化率", 80, true),
                Ui.moneyCol("Sales", "売上", 130),
                Ui.moneyCol("Cost", "原価", 130),
                Ui.moneyCol("Profit", "粗利", 130),
                Ui.col("Margin", "粗利率", 80, true),
                Ui.moneyCol("Stock", "在庫金額", 130));

        var storeCard = Ui.card("店舗別");
        storeCard.dock(Dock.FILL);
        storeCard.add(byStore);

        chart.title = "消化率 (商品)";
        chart.valueSuffix = "%";
        chart.showLegend = false;
        chart.showValues = true;

        var chartCard = Ui.card("消化率の低い商品");
        chartCard.dock(Dock.RIGHT);
        chartCard.width(420);
        chartCard.add(chart);

        var top = new WPanel().dock(Dock.TOP).height(250).back(Ui.Surface);
        topPanel = top;
        top.add(storeCard);
        top.add(chartCard);

        /*--- 商品別 ---*/
        byProduct.columns.addRange(
                Ui.col("Product", "商品", 250),
                Ui.col("Category", "分類", 140),
                Ui.col("Recv", "投入数 (累計)", 110, true, "#,##0.###"),
                Ui.col("Sold", "販売数 (累計)", 110, true, "#,##0.###"),
                Ui.col("Remain", "残り", 90, true, "#,##0.###"),
                Ui.col("Rate", "消化率", 80, true),
                Ui.moneyCol("Sales", "売上", 130),
                Ui.moneyCol("Cost", "原価", 130),
                Ui.moneyCol("Profit", "粗利", 130),
                Ui.col("Margin", "粗利率", 80, true),
                Ui.moneyCol("Stock", "在庫金額", 130),
                Ui.col("Judge", "見かた", 220));

        var productCard = Ui.card("商品別");
        productCard.dock(Dock.FILL);
        productCard.add(byProduct);

        add(productCard);
        add(top);
        add(slow);
        add(bar);
        add(header);

        // 既定は今月
        var first = LocalDate.now().withDayOfMonth(1);
        from.setValue(first);
        to.setValue(first.plusMonths(1).plusDays(-1));
    }


    /** Java 版: 窓が低いときは、上下のカードを縮めて真ん中の表が見えるようにする (高いときは C# と同じ高さ)。 */
    @Override
    public void doLayout() {
        G5bLayout.fitHeader(this, headerPanel, Description);
        G5bLayout.fitHeights(this, 150, new javax.swing.JComponent[] {topPanel}, new int[] {250});
        super.doLayout();
    }

    private static JLabel cap(String text) {
        var l = Ui.label(text, Ui.FontBase, Ui.TextSub);
        Win.margin(l, 8, 9, 4, 0);
        return l;
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        if (store.itemCount() == 0) {
            run(() -> stores = session.spa.listStores());
            store.addItems("すべて");
            for (var s : stores) store.addItems(s.storeCode + " " + s.storeName);
            store.setSelectedIndex(0);
            return;   // 選択の変更で、もう一度ここへ来る (C# の SelectedIndexChanged と同じ)
        }

        var storeCode = store.getSelectedIndex() > 0 && store.getSelectedIndex() - 1 < stores.size()
                ? stores.get(store.getSelectedIndex() - 1).storeCode : null;

        var f = from.getValue();
        var t = to.getValue();
        run(() -> result = session.spa.sellThrough(f, t, storeCode));

        fillStores();
        fillProducts();

        summary.setText("売上 " + Ui.yen(result.totalSales()) + " ／ 粗利 " + Ui.yen(result.totalProfit())
                + " (" + Fmt.n(result.totalMarginRate(), "0.0") + "%) ／ 消化率 " + Fmt.n(result.totalSellThrough(), "0.0") + "%");

        var slowRows = result.slowProducts();
        slow.setText(slowRows.isEmpty()
                ? ""
                : "消化率が " + Fmt.n(result.warnPercent, "0") + "% を下回る商品が " + slowRows.size() + " 件あります : "
                + String.join(" / ", slowRows.stream().limit(5)
                .map(r -> r.label + " " + Fmt.n(r.sellThroughRate(), "0.0") + "%").toList()));
        slow.setVisible(!slowRows.isEmpty());
    }

    private void fillStores() {
        byStore.rows.clear();

        for (var r : result.byStore.stream().sorted(Comparator.comparing((SellThroughRow x) -> x.salesAmount).reversed()).toList()) {
            var index = Ui.addRow(byStore,
                    r.label, r.subLabel != null ? r.subLabel : "", r.receivedQty, r.soldQty, r.remainQty(),
                    r.receivedQty.signum() == 0 ? "-" : Fmt.n(r.sellThroughRate(), "0.0") + "%",
                    r.salesAmount, r.costAmount, r.grossProfit(),
                    r.salesAmount.signum() == 0 ? "-" : Fmt.n(r.grossMarginRate(), "0.0") + "%", r.stockAmount);

            if (r.isWarning(result.warnPercent))
                byStore.rows.get(index).cells("Rate").style().foreColor = Ui.Warning;
        }
    }

    private void fillProducts() {
        byProduct.rows.clear();

        for (var r : result.byProduct.stream().sorted(Comparator.comparing((SellThroughRow x) -> x.salesAmount).reversed()).toList()) {
            var index = Ui.addRow(byProduct,
                    r.label, r.subLabel != null ? r.subLabel : "", r.receivedQty, r.soldQty, r.remainQty(),
                    r.receivedQty.signum() == 0 ? "-" : Fmt.n(r.sellThroughRate(), "0.0") + "%",
                    r.salesAmount, r.costAmount, r.grossProfit(),
                    r.salesAmount.signum() == 0 ? "-" : Fmt.n(r.grossMarginRate(), "0.0") + "%", r.stockAmount,
                    judge(r));

            if (r.isWarning(result.warnPercent))
                byProduct.rows.get(index).cells("Rate").style().foreColor = Ui.Warning;
        }

        /*--- グラフは消化率の低い順に 10 件 ---*/
        var low = result.byProduct.stream()
                .filter(r -> r.receivedQty.signum() > 0)
                .sorted(Comparator.comparing(SellThroughRow::sellThroughRate))
                .limit(10)
                .toList();

        chart.setData(
                low.stream().map(r -> r.label).toList(),
                new ChartSeries("消化率", ChartPanel.paletteAt(1), low.stream().map(SellThroughRow::sellThroughRate).toList()));
    }

    /** 数字の読みかたを一言で添える。並んだ数字だけでは何をすべきか伝わらない。 */
    private String judge(SellThroughRow r) {
        if (r.receivedQty.signum() == 0) return "まだ店に入れていません";
        if (r.sellThroughRate().compareTo(BigDecimal.valueOf(90)) >= 0) return "ほぼ売り切り。次は増やせます";
        if (r.isWarning(result.warnPercent))
            return "売れ残り " + Fmt.n0(r.remainQty()) + " 点。次の計画で減らす候補";
        if (r.grossMarginRate().compareTo(BigDecimal.valueOf(10)) < 0 && r.salesAmount.signum() > 0)
            return "粗利が薄いので売価か原価を見直し";
        return "";
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void registerSale() {
        if (stores.isEmpty()) {
            Ui.warn(this, "先に「店舗・店舗在庫」で店舗を登録してください。");
            return;
        }

        var form = new StoreSaleForm(session);
        if (form.showDialog(this) == DialogResult.OK) reloadData();
    }

    private void applyCost() {
        var form = new ProductCostForm(session);
        if (form.showDialog(this) == DialogResult.OK) reloadData();
    }
}
