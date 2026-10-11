package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.ChartKind;
import kikan.app.controls.ChartPanel;
import kikan.app.controls.ChartSeries;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.VarianceFilter;
import kikan.core.models.VarianceRow;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 予実対比。予算と実績を並べ、差異と達成率を出す。
 *
 * 差異の符号は科目の性質で意味が変わる (収益は多いほど良く、費用は少ないほど良い) ため、
 * 望ましくない方向に 10% 以上ずれた行だけ色を変えて目立たせる。
 */
public final class VarianceView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ChartPanel chart = new ChartPanel();
    private final ComboBox year = Ui.combo(100);
    private final ComboBox dept = Ui.combo(160);
    private final ComboBox from = Ui.combo(110);
    private final ComboBox to = Ui.combo(110);
    private final JCheckBox byDept = check("部門でまとめる");
    private final JCheckBox attentionOnly = check("要注意だけ");
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<VarianceRow> rows = new ArrayList<>();

    private WPanel filterPanel;
    private List<List<RowWrap.Item>> filterGroups;
    private WPanel bottomRow;
    private FlowPanel buttonFlow;
    private WPanel rightInfo;
    private WPanel chartCard;

    /**
     * 狭い画面への対応 (C# は 1440 幅前提の固定配置で、狭いと右端が切れて重なっていた)。
     * 条件の行はまとまりごとに折り返し、合計の説明はボタンの下の段へ回し、
     * グラフは表と高さを分け合う (最大は C# と同じ 300)。
     */
    @Override
    public void doLayout() {
        var in = getInsets();
        var width = getWidth() - in.left - in.right;
        var lines = RowWrap.place(0, 0, width, 36, 0, filterGroups);
        RowWrap.height(filterPanel, 10 + lines * 36);
        var narrow = RowWrap.stack(bottomRow, rightInfo, 900, Win.widthOf(summary), buttonFlow, 48, 32, width);
        RowWrap.move(summary, 0, narrow ? 6 : 16);
        var rest = getHeight() - in.top - in.bottom - 62 - Win.heightOf(filterPanel) - Win.heightOf(bottomRow);
        RowWrap.height(chartCard, RowWrap.share(rest, 160, 300));
        super.doLayout();
    }

    public VarianceView(Session session) {
        super(session);
        chart.dock(Dock.FILL);

        var header = Ui.pageHeader("予実対比",
                "予算と実績を並べます。望ましくない方向に 10% 以上ずれた行には色が付きます。");

        var card = Ui.card("予算と実績");
        card.dock(Dock.FILL);

        grid.columns.addRange(
                Ui.col("Dept", "部門", 110),
                Ui.col("Account", "勘定科目", 180),
                Ui.col("Behavior", "費用の性質", 90),
                Ui.moneyCol("Budget", "予算", 130),
                Ui.moneyCol("Actual", "実績", 130),
                Ui.moneyCol("Diff", "差異", 130),
                Ui.col("Rate", "達成率", 80, true),
                Ui.col("Judge", "評価", 90));
        card.add(grid);

        chartCard = Ui.card("月次の推移 (予算 vs 実績)");
        chartCard.dock(Dock.BOTTOM);
        chartCard.height(300);
        chartCard.add(chart);

        add(card);
        add(buildBottom());
        add(chartCard);
        add(buildFilter());
        add(header);
    }

    private static JCheckBox check(String text) {
        var c = new JCheckBox(text);
        c.setFont(Ui.FontBase);
        c.setOpaque(false);
        return c;
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);
        filterPanel = panel;

        /* C# の Add(c, width) と同じ並び。狭い画面では、まとまりごとに次の段へ折り返す (doLayout) */
        java.util.function.Function<Object[], List<RowWrap.Item>> group = pairs -> {
            var g = new ArrayList<RowWrap.Item>();
            for (int i = 0; i < pairs.length; i += 2) {
                var c = (JComponent) pairs[i];
                var w = (Integer) pairs[i + 1];
                panel.add(c);
                g.add(RowWrap.Item.of(c, w, c instanceof JCheckBox ? 14 : 10));
            }
            return g;
        };

        year.onSelectedIndexChanged(this::reloadData);
        from.onSelectedIndexChanged(this::reloadData);
        to.onSelectedIndexChanged(this::reloadData);
        dept.onSelectedIndexChanged(this::reloadData);
        byDept.addItemListener(e -> reloadData());
        attentionOnly.addItemListener(e -> reloadData());

        filterGroups = List.of(
                group.apply(new Object[] {Ui.caption("年度"), 40, year, 114}),
                group.apply(new Object[] {Ui.caption("期間"), 40, from, 120, Ui.value("〜"), 24, to, 124}),
                group.apply(new Object[] {Ui.caption("部門"), 40, dept, 174}),
                group.apply(new Object[] {byDept, 130}),
                group.apply(new Object[] {attentionOnly, 110}));
        RowWrap.place(0, 0, Integer.MAX_VALUE, 36, 0, filterGroups);

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var refresh = Ui.primaryButton("再集計", 100);
        refresh.addActionListener(e -> reloadData());

        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> export());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(refresh, csv);

        var right = new WPanel().dock(Dock.RIGHT).width(900).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);
        bottomRow = bottom;
        buttonFlow = flow;
        rightInfo = right;
        return bottom;
    }

    @Override
    public void reloadData() {
        if (year.getItemCount() == 0) {
            for (var y : session.master.listFiscalYears().stream().map(f -> f.year).sorted(Comparator.reverseOrder()).toList())
                year.addItems(y);
            if (year.getItemCount() == 0) year.addItems(LocalDate.now().getYear());
            year.setSelectedIndex(0);

            for (int i = 1; i <= 12; i++) {
                from.addItems("第" + i + "期間");
                to.addItems("第" + i + "期間");
            }
            from.setSelectedIndex(0);
            to.setSelectedIndex(11);

            dept.addItems("すべて");
            for (var d : session.master.listDepartments()) dept.addItems(d);
            dept.setSelectedIndex(0);
        }

        var filter = new VarianceFilter();
        filter.fiscalYear = year.getSelectedItem() instanceof Integer y ? y : LocalDate.now().getYear();
        filter.fromPeriod = from.getSelectedIndex() + 1;
        filter.toPeriod = to.getSelectedIndex() + 1;
        filter.deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : null;
        filter.groupByDept = byDept.isSelected();

        rows = Ui.busyResult(this, () -> session.management.getVariance(filter));
        if (attentionOnly.isSelected()) rows = new ArrayList<>(rows.stream().filter(VarianceRow::needsAttention).toList());

        grid.rows.clear();
        for (var r : rows) {
            var i = grid.rows.add(
                    r.deptName, r.isRevenue() || !byDept.isSelected() ? r.accountCode + " " + r.accountName : r.accountName,
                    Codes.costBehaviorName(r.costBehavior),
                    r.budgetAmount, r.actualAmount, r.difference(),
                    r.budgetAmount.signum() == 0 ? "-" : Fmt.n(r.achievementRate(), "0.0") + "%",
                    r.budgetAmount.signum() == 0 ? "予算なし" : r.isFavorable() ? "良" : "要注意");

            if (r.needsAttention()) {
                grid.rows.get(i).defaultCellStyle.backColor = new Color(255, 244, 232);
                grid.rows.get(i).defaultCellStyle.foreColor = Ui.Warning;
            } else if (r.budgetAmount.signum() == 0) {
                grid.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
            }
        }

        updateSummary();
        loadChart(filter);
    }

    private void updateSummary() {
        var budgetRevenue = Dec.sum(rows.stream().filter(VarianceRow::isRevenue).toList(), r -> r.budgetAmount);
        var actualRevenue = Dec.sum(rows.stream().filter(VarianceRow::isRevenue).toList(), r -> r.actualAmount);
        var budgetExpense = Dec.sum(rows.stream().filter(VarianceRow::isExpense).toList(), r -> r.budgetAmount);
        var actualExpense = Dec.sum(rows.stream().filter(VarianceRow::isExpense).toList(), r -> r.actualAmount);
        var attention = rows.stream().filter(VarianceRow::needsAttention).count();

        // 「予算 → 実績」の形にすると、金額が並んでも読み違えにくい
        summary.setText(
                "収益 " + Fmt.n0(budgetRevenue) + " → " + Fmt.n0(actualRevenue) + "　"
                + "費用 " + Fmt.n0(budgetExpense) + " → " + Fmt.n0(actualExpense) + "　"
                + "利益 " + Fmt.n0(budgetRevenue.subtract(budgetExpense)) + " → " + Fmt.n0(actualRevenue.subtract(actualExpense)) + " (円)"
                + (attention > 0 ? "　要注意 " + attention + " 件" : ""));
        summary.revalidate();
    }

    private void loadChart(VarianceFilter filter) {
        var trend = session.management.getMonthlyTrend(filter.fiscalYear, filter.deptCode);

        chart.kind = ChartKind.Bar;
        chart.title = "";
        chart.setData(
                trend.stream().map(t -> t.periodName).toList(),
                new ChartSeries("収益 (実績)", ChartPanel.paletteAt(0), trend.stream().map(t -> t.revenue).toList()),
                new ChartSeries("費用 (実績)", ChartPanel.paletteAt(2), trend.stream().map(t -> t.expense).toList()),
                new ChartSeries("収益 (予算)", ChartPanel.paletteAt(1), trend.stream().map(t -> t.budgetRevenue).toList()).asLine(true));
    }

    private void export() {
        if (rows.isEmpty()) {
            Ui.warn(this, "出力するデータがありません。");
            return;
        }

        var path = FileDialogs.save(this, "名前を付けて保存", "CSV ファイル (*.csv)|*.csv",
                "予実対比_" + (year.getSelectedItem() == null ? "" : year.getSelectedItem()) + ".csv", (String) null);

        if (path == null) return;

        Ui.exportGridToCsv(grid, path);
        Ui.info(this, "CSV に出力しました。");
    }

    /*--- テスト用 ---*/

    public DataGridView varianceGrid() {
        return grid;
    }

    public ChartPanel chart() {
        return chart;
    }

    public JCheckBox byDeptBox() {
        return byDept;
    }
}
