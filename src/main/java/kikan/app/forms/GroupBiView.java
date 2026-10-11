package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.ChartKind;
import kikan.app.controls.ChartPanel;
import kikan.app.controls.ChartSeries;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.GroupMonthlyRow;
import kikan.core.models.GroupPerformanceRow;

import javax.swing.JLabel;
import java.awt.Color;
import java.awt.GridLayout;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/*====================================================================
 * 統合 BI
 *==================================================================*/

/**
 * グループ全社の売上・利益・予実を 1 つの画面にまとめる。
 * 連結の消去は通していないので、各社の実力をそのまま比べられる。
 */
public final class GroupBiView extends ViewBase {
    private final ComboBox year = Ui.combo(110);
    private final DataGridView grid = Ui.grid();
    private final ChartPanel chartSales = new ChartPanel();
    private final ChartPanel chartTrend = new ChartPanel();
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<GroupPerformanceRow> rows = new ArrayList<>();

    private WPanel charts;

    /** 低い画面では、グラフと表で高さを分け合う (C# はグラフを 300px に固定していて、表が潰れていた)。 */
    @Override
    public void doLayout() {
        var in = getInsets();
        var rest = getHeight() - in.top - in.bottom - 62 - 46 - 48;
        RowWrap.height(charts, RowWrap.share(rest, 200, 300));
        super.doLayout();
    }

    public GroupBiView(Session session) {
        super(session);
        chartSales.dock(Dock.FILL);
        chartTrend.dock(Dock.FILL);

        var header = Ui.pageHeader("統合BI",
                "グループ各社の売上・利益・予算達成率をまとめて見ます。会社ごとに接続して読み出しています。");

        grid.columns.addRange(
                Ui.col("Code", "会社", 80),
                Ui.col("Name", "会社名", 200),
                Ui.moneyCol("Sales", "売上高", 140),
                Ui.moneyCol("Cogs", "売上原価", 140),
                Ui.moneyCol("Gross", "売上総利益", 140),
                Ui.col("GrossRate", "粗利率", 80, true),
                Ui.moneyCol("Sga", "販管費", 130),
                Ui.moneyCol("Operating", "営業利益", 140),
                Ui.moneyCol("Budget", "売上予算", 140),
                Ui.col("Achieve", "達成率", 80, true),
                Ui.col("Note", "メモ", 200));

        var card = Ui.card("会社別の実績");
        card.dock(Dock.FILL);
        card.add(grid);

        /* C# の TableLayoutPanel (2 列 × 50%)。セルの中は Margin 3 */
        charts = new WPanel(new GridLayout(1, 2, 6, 0)).dock(Dock.BOTTOM).height(300).back(Color.WHITE).padding(3);

        var c1 = Ui.card("会社別 売上と営業利益");
        c1.add(chartSales);

        var c2 = Ui.card("グループ売上の推移");
        c2.add(chartTrend);

        charts.add(c1);
        charts.add(c2);

        add(card);
        add(buildBottom());
        add(charts);
        add(buildFilter());
        add(header);
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);
        Win.add(panel, Ui.caption("年度"), 0, 14);
        Win.add(panel, year, 40, 10);
        year.onSelectedIndexChanged(this::reloadData);
        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);
        var refresh = Ui.primaryButton("再集計", 100);
        Win.add(bottom, refresh, 0, 6);
        refresh.addActionListener(e -> reloadData());

        Win.add(bottom, summary, 120, 14);
        return bottom;
    }

    @Override
    public void reloadData() {
        if (year.getItemCount() == 0) {
            var current = session.currentFiscalYear();
            for (var y = current + 1; y >= current - 4; y--) year.addItems(y + "年度");
            year.setSelectedIndex(1);
        }

        var y = parseYear();
        rows = session.groupBi.getPerformance(y);
        grid.rows.clear();

        for (var r : rows) {
            var i = Ui.addRow(grid, r.companyCode, r.companyName, r.sales, r.costOfSales,
                    r.grossProfit(), Fmt.n(r.grossMarginRate(), "0.0") + "%", r.sga, r.operatingProfit(),
                    r.budgetSales, r.budgetSales.signum() == 0 ? "" : Fmt.n(r.salesAchievementRate(), "0.0") + "%",
                    r.error != null ? r.error : "");

            if (r.error != null) grid.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
            else if (r.operatingProfit().signum() < 0) grid.rows.get(i).cells("Operating").style().foreColor = Ui.Danger;

            if (r.budgetSales.signum() > 0 && r.salesAchievementRate().compareTo(BigDecimal.valueOf(90)) < 0)
                grid.rows.get(i).cells("Achieve").style().foreColor = Ui.Warning;
        }

        var ok = rows.stream().filter(r -> r.error == null).toList();
        if (!ok.isEmpty()) {
            var i = Ui.addRow(grid, "", "グループ合計",
                    Dec.sum(ok, r -> r.sales), Dec.sum(ok, r -> r.costOfSales), Dec.sum(ok, GroupPerformanceRow::grossProfit),
                    "", Dec.sum(ok, r -> r.sga), Dec.sum(ok, GroupPerformanceRow::operatingProfit),
                    Dec.sum(ok, r -> r.budgetSales), "", "");
            grid.rows.get(i).defaultCellStyle.font = Ui.FontBold;
            grid.rows.get(i).defaultCellStyle.backColor = Ui.PrimaryLight;
        }

        renderCharts(y);

        var failed = rows.stream().filter(r -> r.error != null).count();
        summary.setText(y + "年度 ／ 対象 " + rows.size() + " 社"
                + (failed > 0 ? " (うち " + failed + " 社は読めませんでした)" : "")
                + " ／ グループ売上 " + Fmt.n0(Dec.sum(ok, r -> r.sales)) + " 円");
        summary.revalidate();
    }

    private int parseYear() {
        var text = year.getSelectedItem() == null ? "" : year.getSelectedItem().toString();
        try {
            return Integer.parseInt(text.replace("年度", "").strip());
        } catch (NumberFormatException ex) {
            return session.currentFiscalYear();
        }
    }

    private void renderCharts(int y) {
        var ok = rows.stream().filter(r -> r.error == null).toList();

        chartSales.kind = ChartKind.Bar;
        chartSales.setData(
                ok.stream().map(r -> r.companyName).toList(),
                new ChartSeries("売上高", ChartPanel.paletteAt(0), ok.stream().map(r -> r.sales).toList()),
                new ChartSeries("営業利益", ChartPanel.paletteAt(2), ok.stream().map(GroupPerformanceRow::operatingProfit).toList()));

        var trend = session.groupBi.getMonthlyTrend(y);
        chartTrend.kind = ChartKind.Line;
        chartTrend.setData(
                trend.stream().map(GroupMonthlyRow::label).toList(),
                // C# 版の不具合を修正: 種類を Line にしても系列が AsLine でないと棒で描かれていた。線として描く
                new ChartSeries("グループ売上", ChartPanel.paletteAt(0), trend.stream().map(t -> t.totalSales).toList()).asLine(true),
                new ChartSeries("グループ利益", ChartPanel.paletteAt(2), trend.stream().map(t -> t.totalProfit).toList()).asLine(true));
    }

    /*--- テスト用 ---*/

    public DataGridView performanceGrid() {
        return grid;
    }

    public ComboBox yearBox() {
        return year;
    }
}
