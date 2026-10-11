package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.ChartKind;
import kikan.app.controls.ChartPanel;
import kikan.app.controls.ChartSeries;
import kikan.app.win.ComboBox;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.GridColumn;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.BiLayout;
import kikan.core.models.BiLayoutCard;
import kikan.core.models.BiMetricCatalog;
import kikan.core.models.ChartKinds;
import kikan.core.models.Department;
import kikan.core.models.ManagementProfit;
import kikan.core.models.MonthlyTrend;
import kikan.core.models.SortModes;
import kikan.core.services.ManagementAccountingService.NameAmount;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Scrollable;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.LayoutManager;
import java.awt.Rectangle;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * 経営ダッシュボード。数字は他の画面にもあるので、
 * ここは「ひと目で傾向が分かる」ことに寄せる。
 *
 * 何を・どの形で・何枚並べるかは、[表示設定] から変えられる
 * (m_bi_layout / m_bi_layout_card)。
 * 設定が 1 つも無ければ BiMetricCatalog.DefaultCards() の 4 枚を出すので、
 * 何もしなくても今までと同じ画面になる。
 */
public final class BiDashboardView extends ViewBase {
    private final ComboBox year = Ui.combo(100);
    private final ComboBox dept = Ui.combo(160);

    private final WPanel kpi;
    private final JLabel kpiRevenue = Ui.label("", Ui.FontBigNum, Ui.Primary);
    private final JLabel kpiProfit = Ui.label("", Ui.FontBigNum, Ui.Accent);
    private final JLabel kpiNote = Ui.label("", Ui.FontBase, Ui.TextSub);

    private final WPanel board = new WPanel().dock(Dock.FILL).back(Ui.Surface);

    private BiLayout layout = new BiLayout();

    /**
     * 狭い画面への対応 (C# は KPI の注記を x=700 に固定していて、狭いと切れていた)。
     * 入りきらないときは、注記を売上高の下の段へ回す。
     */
    @Override
    public void doLayout() {
        var in = getInsets();
        var width = getWidth() - in.left - in.right;
        var narrow = 700 + Win.widthOf(kpiNote) + 16 > width;
        RowWrap.move(kpiNote, narrow ? 16 : 700, narrow ? 72 : 32);
        RowWrap.height(kpi, narrow ? 98 : 78);
        super.doLayout();
    }

    public BiDashboardView(Session session) {
        super(session);
        var header = Ui.pageHeader("経営ダッシュボード",
                "売上・利益・予実・部門別の採算をグラフで見ます。"
                + "出す指標とグラフの形は [表示設定] で変えられます。");

        kpi = buildKpi();

        add(board);
        add(kpi);
        add(buildFilter());
        add(header);
    }

    /*================================================================
     * 上の部分
     *==============================================================*/

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);

        var x = new int[] {0};
        java.util.function.BiConsumer<JComponent, Integer> add = (c, width) -> {
            Win.add(panel, c, x[0], 10);
            x[0] += width;
        };

        add.accept(Ui.caption("年度"), 40);
        year.onSelectedIndexChanged(this::reloadData);
        add.accept(year, 114);

        add.accept(Ui.caption("部門"), 40);
        dept.onSelectedIndexChanged(this::reloadData);
        add.accept(dept, 174);

        var refresh = Ui.normalButton("再集計", 100);
        refresh.addActionListener(e -> reloadData());
        add.accept(refresh, 110);

        var settings = Ui.normalButton("表示設定", 100);
        settings.addActionListener(e -> openSettings());
        add.accept(settings, 110);

        return panel;
    }

    private WPanel buildKpi() {
        var panel = new WPanel().dock(Dock.TOP).height(78).back(Color.WHITE).padding(14, 8, 14, 8).border(Ui.Border);

        var revenueLabel = Ui.caption("年度累計の売上高");
        Win.location(revenueLabel, 16, 10);
        Win.location(kpiRevenue, 16, 28);

        var profitLabel = Ui.caption("営業利益");
        Win.location(profitLabel, 360, 10);
        Win.location(kpiProfit, 360, 28);

        Win.location(kpiNote, 700, 32);

        for (var c : new JComponent[] {revenueLabel, kpiRevenue, profitLabel, kpiProfit, kpiNote}) panel.add(c);
        return panel;
    }

    private void openSettings() {
        var form = new BiLayoutForm(session);
        if (form.showDialog(this) != DialogResult.OK) return;

        reloadData();
    }

    /*================================================================
     * 集計と描画
     *==============================================================*/

    @Override
    public void reloadData() {
        if (year.getItemCount() == 0) {
            for (var y : session.master.listFiscalYears().stream().map(f -> f.year).sorted(Comparator.reverseOrder()).toList())
                year.addItems(y);
            if (year.getItemCount() == 0) year.addItems(LocalDate.now().getYear());
            year.setSelectedIndex(0);

            dept.addItems("すべて");
            for (var item : session.master.listDepartments()) dept.addItems(item);
            dept.setSelectedIndex(0);
        }

        layout = resolveLayout();

        var y = year.getSelectedItem() instanceof Integer i ? i : LocalDate.now().getYear();
        var d = dept.getSelectedItem() instanceof Department dd ? dd.deptCode : null;

        var trend = Ui.busyResult(this, () -> session.management.getMonthlyTrend(y, d));
        var byDept = session.management.getProfitByDept(y, null, null);
        var breakdown = session.management.getExpenseBreakdown(y, null, null, d);
        var total = session.management.getProfitTotal(y, null, null);

        drawKpi(trend, total);
        drawBoard(trend, byDept, breakdown);
    }

    private BiLayout resolveLayout() {
        try {
            return session.layouts.resolveBiLayout(session.currentUser().userId);
        } catch (Exception ex) {
            /* 設定の表がまだ無いデータベース (07_layout_schema.sql が未適用) でも、
               画面そのものは今までどおり出す */
            var l = new BiLayout();
            l.layoutName = "既定";
            l.cards = BiMetricCatalog.defaultCards();
            return l;
        }
    }

    private void drawKpi(List<MonthlyTrend> trend, ManagementProfit total) {
        kpi.setVisible(layout.showKpi);
        revalidate();
        if (!layout.showKpi) return;

        kpiRevenue.setText(Fmt.n0(total.revenue) + " 円");
        kpiProfit.setText(Fmt.n0(total.operatingProfit()) + " 円");
        kpiProfit.setForeground(total.isProfitable() ? Ui.Accent : Ui.Danger);

        var budgetRevenue = Dec.sum(trend, t -> t.budgetRevenue);
        var rate = budgetRevenue.signum() == 0 ? BigDecimal.ZERO : Dec.round(Dec.div(total.revenue, budgetRevenue).multiply(Dec.HUNDRED), 1);

        kpiNote.setText(budgetRevenue.signum() == 0
                ? "この年度の収益予算が登録されていません。"
                : "売上予算 " + Fmt.n0(budgetRevenue) + " 円 に対する達成率 " + Fmt.n(rate, "0.0") + "%　"
                  + "限界利益率 " + Fmt.n(total.marginalRate(), "0.0") + "%");
        kpiRevenue.revalidate();
        kpiProfit.revalidate();
        kpiNote.revalidate();
    }

    private void drawBoard(List<MonthlyTrend> trend, List<ManagementProfit> byDept, List<NameAmount> breakdown) {
        board.removeAll();

        var cards = layout.visibleCards();

        var grid = new CardGrid(Math.max(1, layout.columnCount), layout.cardHeight);

        for (var card : cards) {
            var span = Math.min(Math.max(1, card.columnSpan), grid.columnCount);
            var content = buildCardContent(card, trend, byDept, breakdown);

            var panel = Ui.card(card.effectiveTitle());
            panel.add(content);
            panel.putClientProperty(CardGrid.SPAN, span);

            grid.add(panel);
        }

        /* C# の TableLayoutPanel (AutoScroll)。高さが足りなければスクロールする */
        var scroll = new JScrollPane(grid);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(Ui.Surface);
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        Win.dock(scroll, Dock.FILL);

        board.add(scroll);
        board.revalidate();
        board.repaint();
    }

    /**
     * カードを並べる表 (C# の TableLayoutPanel : 列は等分の %、行は CardHeight の固定)。
     * 次に空いているセルへ順に置き、列をまたぐカードが行に収まらなければ次の行へ送る。
     * セルの右と下に 10px の余白 (カードの Margin) を空ける。
     */
    private static final class CardGrid extends JPanel implements Scrollable {
        static final String SPAN = "bi.span";
        final int columnCount;
        final int rowHeight;

        CardGrid(int columnCount, int rowHeight) {
            this.columnCount = columnCount;
            this.rowHeight = rowHeight;
            setBackground(Ui.Surface);
            setLayout(new Layout());
        }

        private int spanOf(Component c) {
            return c instanceof JComponent j && j.getClientProperty(SPAN) instanceof Integer s ? s : 1;
        }

        /** 各カードの (列, 行) を決める。戻り値は使った行数。 */
        private int place(List<int[]> cells) {
            int row = 0, col = 0;
            for (var c : getComponents()) {
                var span = Math.min(spanOf(c), columnCount);
                if (col + span > columnCount) {
                    row++;
                    col = 0;
                }
                cells.add(new int[] {col, row, span});
                col += span;
                if (col >= columnCount) {
                    row++;
                    col = 0;
                }
            }
            return col == 0 ? row : row + 1;
        }

        private final class Layout implements LayoutManager {
            @Override public void addLayoutComponent(String name, Component comp) { }
            @Override public void removeLayoutComponent(Component comp) { }

            @Override
            public Dimension preferredLayoutSize(Container parent) {
                var rows = Math.max(1, place(new ArrayList<>()));
                return new Dimension(100, rows * rowHeight);
            }

            @Override
            public Dimension minimumLayoutSize(Container parent) {
                return preferredLayoutSize(parent);
            }

            @Override
            public void layoutContainer(Container parent) {
                var cells = new ArrayList<int[]>();
                place(cells);
                var width = parent.getWidth();
                var comps = parent.getComponents();
                for (int i = 0; i < comps.length; i++) {
                    var cell = cells.get(i);
                    int x0 = width * cell[0] / columnCount;
                    int x1 = width * (cell[0] + cell[2]) / columnCount;
                    int y0 = cell[1] * rowHeight;
                    comps[i].setBounds(x0, y0, Math.max(0, x1 - x0 - 10), Math.max(0, rowHeight - 10));
                }
            }
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 24;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return rowHeight;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return getParent() != null && getParent().getHeight() > getPreferredSize().height;
        }
    }

    /*================================================================
     * カード 1 枚
     *==============================================================*/

    private JComponent buildCardContent(BiLayoutCard card, List<MonthlyTrend> trend,
                                        List<ManagementProfit> byDept, List<NameAmount> breakdown) {
        var data = buildMetric(card, trend, byDept, breakdown);

        if (ChartKinds.Table.equals(card.chartKind)) return buildTable(data);

        var chart = new ChartPanel();
        chart.dock(Dock.FILL);
        chart.kind = toChartKind(card.chartKind);
        chart.showLegend = card.showLegend;
        chart.showValues = card.showValue;
        chart.emptyText = "この条件では表示するデータがありません。";

        if (data.isRate) chart.valueSuffix = "%";

        chart.setData(data.labels, data.series.stream()
                .map(s -> new ChartSeries(s.name, ChartPanel.paletteAt(s.colorIndex), s.values).asLine(s.asLine))
                .toArray(ChartSeries[]::new));

        return chart;
    }

    private static ChartKind toChartKind(String kind) {
        return switch (kind) {
            case ChartKinds.Line -> ChartKind.Line;
            case ChartKinds.HorizontalBar -> ChartKind.HorizontalBar;
            case ChartKinds.Pie -> ChartKind.Pie;
            case null, default -> ChartKind.Bar;
        };
    }

    /** 「表」で出すときの中身。グラフと同じ数字を、そのまま並べる。 */
    private static JComponent buildTable(MetricData data) {
        var grid = Ui.grid();
        grid.columns.add(Ui.col("Label", "項目", 150));

        for (var s : data.series) {
            GridColumn col = data.isRate
                    ? Ui.col("S" + grid.columns.count(), s.name, 110, true, "#,##0.0")
                    : Ui.moneyCol("S" + grid.columns.count(), s.name, 120);
            grid.columns.add(col);
        }

        for (int i = 0; i < data.labels.size(); i++) {
            var values = new Object[data.series.size() + 1];
            values[0] = data.labels.get(i);
            for (int s = 0; s < data.series.size(); s++)
                values[s + 1] = i < data.series.get(s).values.size() ? data.series.get(s).values.get(i) : null;

            Ui.addRow(grid, values);
        }

        return grid;
    }

    /*================================================================
     * 指標ごとの数字
     *==============================================================*/

    /** グラフ 1 枚ぶんの数字。表で出すときも同じものを使う。 */
    private static final class MetricData {
        final List<String> labels = new ArrayList<>();
        final List<MetricSeries> series = new ArrayList<>();

        /** 金額ではなく率か (縦軸の単位を変える)。 */
        boolean isRate;
    }

    private static final class MetricSeries {
        String name = "";
        int colorIndex;
        boolean asLine;
        List<BigDecimal> values = new ArrayList<>();

        static MetricSeries of(String name, int colorIndex, boolean asLine, List<BigDecimal> values) {
            var s = new MetricSeries();
            s.name = name;
            s.colorIndex = colorIndex;
            s.asLine = asLine;
            s.values = values;
            return s;
        }
    }

    private record NameValue(String name, BigDecimal value) { }

    private static MetricData buildMetric(BiLayoutCard card, List<MonthlyTrend> trend,
                                          List<ManagementProfit> byDept, List<NameAmount> breakdown) {
        var data = new MetricData();
        Function<Function<MonthlyTrend, BigDecimal>, List<BigDecimal>> col = f -> trend.stream().map(f).toList();
        var line = ChartKinds.Line.equals(card.chartKind);

        switch (card.metricKey) {
            case BiMetricCatalog.MonthlyRevenueExpense -> {
                data.labels.addAll(trend.stream().map(t -> t.periodName).toList());
                data.series.add(MetricSeries.of("収益", 0, false, col.apply(t -> t.revenue)));
                data.series.add(MetricSeries.of("費用", 2, false, col.apply(t -> t.expense)));
                data.series.add(MetricSeries.of("収益 (予算)", 1, true, col.apply(t -> t.budgetRevenue)));
            }
            case BiMetricCatalog.MonthlyProfit -> {
                data.labels.addAll(trend.stream().map(t -> t.periodName).toList());
                data.series.add(MetricSeries.of("利益 (実績)", 1, line, col.apply(MonthlyTrend::profit)));
                data.series.add(MetricSeries.of("利益 (予算)", 4, line, col.apply(MonthlyTrend::budgetProfit)));
            }
            case BiMetricCatalog.MonthlyRevenueCumulative -> {
                data.labels.addAll(trend.stream().map(t -> t.periodName).toList());
                data.series.add(MetricSeries.of("売上高 (累計)", 0, line, cumulative(col.apply(t -> t.revenue))));
                data.series.add(MetricSeries.of("予算 (累計)", 1, line, cumulative(col.apply(t -> t.budgetRevenue))));
            }
            case BiMetricCatalog.BudgetAchievement -> {
                data.isRate = true;
                data.labels.addAll(trend.stream().map(t -> t.periodName).toList());
                data.series.add(MetricSeries.of("達成率", 1, line, col.apply(MonthlyTrend::revenueRate)));
            }
            case BiMetricCatalog.DeptRevenue ->
                    fill(data, card, byDept.stream().map(p -> new NameValue(p.deptName, p.revenue)).toList(), "売上高", 0);
            case BiMetricCatalog.DeptProfit ->
                    fill(data, card, byDept.stream().map(p -> new NameValue(p.deptName, p.operatingProfit())).toList(), "営業利益", 1);
            case BiMetricCatalog.DeptMarginRate -> {
                data.isRate = true;
                fill(data, card, byDept.stream().filter(p -> p.revenue.signum() != 0)
                        .map(p -> new NameValue(p.deptName, p.marginalRate())).toList(), "限界利益率", 3);
            }
            case BiMetricCatalog.ExpenseBreakdown ->
                    fill(data, card, breakdown.stream().map(b -> new NameValue(b.name(), b.amount())).toList(), "費用", 0);
            case null, default -> { }
        }

        return data;
    }

    /** 期首からの積み上げ。 */
    private static List<BigDecimal> cumulative(List<BigDecimal> values) {
        var list = new ArrayList<BigDecimal>();
        var sum = BigDecimal.ZERO;
        for (var v : values) {
            sum = sum.add(v);
            list.add(sum);
        }
        return list;
    }

    /**
     * 区分別の指標 (部門別・科目別) を、並べ替えと上位 N 件の設定どおりに詰める。
     * 金額が 0 のものは、並べても読み取れる情報が無いので落とす。
     */
    private static void fill(MetricData data, BiLayoutCard card, List<NameValue> source, String seriesName, int colorIndex) {
        var rows = new ArrayList<>(source.stream().filter(r -> r.value().signum() != 0).toList());

        if (SortModes.Desc.equals(card.sortMode)) rows.sort(Comparator.comparing(NameValue::value).reversed());
        else if (SortModes.Asc.equals(card.sortMode)) rows.sort(Comparator.comparing(NameValue::value));

        List<NameValue> picked = rows;
        if (card.topN > 0 && rows.size() > card.topN) picked = rows.subList(0, card.topN);

        data.labels.addAll(picked.stream().map(NameValue::name).toList());
        data.series.add(MetricSeries.of(seriesName, colorIndex, false, picked.stream().map(NameValue::value).toList()));
    }

    /*--- テスト用 ---*/

    /** いま使っているレイアウト。 */
    public BiLayout currentLayout() {
        return layout;
    }

    /** 並んでいるカードの数。 */
    public int cardCount() {
        if (board.getComponentCount() == 0 || !(board.getComponent(0) instanceof JScrollPane sp)) return 0;
        return sp.getViewport().getView() instanceof Container c ? c.getComponentCount() : 0;
    }
}
