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
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.ManagementProfit;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 管理会計。費用を変動費と固定費に分け、限界利益と損益分岐点を出す。
 *
 *   売上高 − 変動費 = 限界利益
 *   限界利益 − 固定費 = 営業利益
 *   固定費 ÷ 限界利益率 = 損益分岐点売上高
 *
 * 変動費・固定費に区分していない費用があると数字が合わないため、
 * その場合は画面に注意を出す (区分は勘定科目マスタの CostBehavior)。
 */
public final class ManagementView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ChartPanel chart = new ChartPanel();
    private final ComboBox year = Ui.combo(100);
    private final ComboBox from = Ui.combo(110);
    private final ComboBox to = Ui.combo(110);
    private final JLabel total = Ui.label("", Ui.FontBigNum, Ui.Primary);
    private final JLabel detail = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel warning = Ui.label("", Ui.FontBase, Ui.Warning);

    private List<ManagementProfit> rows = new ArrayList<>();
    private ManagementProfit company;

    public ManagementView(Session session) {
        super(session);
        chart.dock(Dock.FILL);

        var header = Ui.pageHeader("管理会計",
                "費用を変動費と固定費に分け、限界利益・営業利益・損益分岐点売上高を部門ごとに出します。");

        var card = Ui.card("部門別の採算");
        card.dock(Dock.FILL);

        grid.columns.addRange(
                Ui.col("Dept", "部門", 130),
                Ui.moneyCol("Revenue", "売上高", 130),
                Ui.moneyCol("Variable", "変動費", 125),
                Ui.moneyCol("Marginal", "限界利益", 130),
                Ui.col("MarginalRate", "限界利益率", 95, true),
                Ui.moneyCol("Fixed", "固定費", 125),
                Ui.moneyCol("Operating", "営業利益", 130),
                Ui.col("OperatingRate", "営業利益率", 95, true),
                Ui.col("BreakEven", "損益分岐点売上高", 150, true),
                Ui.col("Safety", "安全余裕率", 95, true));
        card.add(grid);

        var chartCard = Ui.card("部門別の営業利益");
        chartCard.dock(Dock.BOTTOM);
        chartCard.height(290);
        chartCard.add(chart);

        add(card);
        add(buildBottom());
        add(chartCard);
        add(buildFilter());
        add(header);
    }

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

        add.accept(Ui.caption("期間"), 40);
        from.onSelectedIndexChanged(this::reloadData);
        add.accept(from, 120);
        add.accept(Ui.value("〜"), 24);
        to.onSelectedIndexChanged(this::reloadData);
        add.accept(to, 124);

        Win.add(panel, warning, x[0] + 20, 14);

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(84).back(Ui.Surface).padding(0, 8, 0, 0);

        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> export());

        var accounts = Ui.normalButton("費用の区分を確認", 150);
        accounts.addActionListener(e -> showBehavior());

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(accounts, csv);

        var left = new WPanel().dock(Dock.FILL).back(Ui.Surface);
        Win.add(left, detail, 6, 44);
        Win.add(left, total, 4, 4);

        bottom.add(left);
        bottom.add(flow);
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
        }

        var y = year.getSelectedItem() instanceof Integer i ? i : LocalDate.now().getYear();
        var f = from.getSelectedIndex() + 1;
        var t = to.getSelectedIndex() + 1;

        rows = Ui.busyResult(this, () -> session.management.getProfitByDept(y, f, t));
        company = session.management.getProfitTotal(y, f, t);

        grid.rows.clear();
        for (var p : rows) {
            var i = grid.rows.add(
                    p.deptName, p.revenue, p.variableCost, p.marginalProfit(),
                    p.revenue.signum() == 0 ? "-" : Fmt.n(p.marginalRate(), "0.0") + "%",
                    p.fixedCost.add(p.unclassifiedCost), p.operatingProfit(),
                    p.revenue.signum() == 0 ? "-" : Fmt.n(p.operatingRate(), "0.0") + "%",
                    p.breakEvenSales() != null ? Fmt.n0(p.breakEvenSales()) : "-",
                    p.safetyMarginRate() != null ? Fmt.n(p.safetyMarginRate(), "0.0") + "%" : "-");

            if (!p.isProfitable()) grid.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
        }

        updateSummary();
        loadChart();
    }

    private void updateSummary() {
        if (company == null) return;
        var c = company;

        total.setText("営業利益 " + Fmt.n0(c.operatingProfit()) + " 円");
        total.setForeground(c.isProfitable() ? Ui.Primary : Ui.Danger);

        var bep = c.breakEvenSales() != null ? Fmt.n0(c.breakEvenSales()) + " 円" : "求められません (限界利益が出ていません)";
        var safety = c.safetyMarginRate() != null ? Fmt.n(c.safetyMarginRate(), "0.0") + "%" : "-";

        detail.setText(
                "売上高 " + Fmt.n0(c.revenue) + " − 変動費 " + Fmt.n0(c.variableCost) + " = 限界利益 " + Fmt.n0(c.marginalProfit())
                + " 円 (" + Fmt.n(c.marginalRate(), "0.0") + "%)　"
                + "固定費 " + Fmt.n0(c.fixedCost) + " 円　損益分岐点売上高 " + bep + "　安全余裕率 " + safety);

        var target = session.management.targetMarginRate();
        var unclassified = session.management.listUnclassifiedAccounts();

        var notes = new ArrayList<String>();
        if (c.revenue.signum() > 0 && c.marginalRate().compareTo(target) < 0)
            notes.add("限界利益率が目標 " + Fmt.n(target, "0.0") + "% を下回っています。");

        if (c.unclassifiedCost.signum() != 0)
            notes.add("区分していない費用が " + Fmt.n0(c.unclassifiedCost) + " 円あります (" + unclassified.size() + " 科目)。");

        warning.setText(String.join("  ", notes));
        total.revalidate();
        detail.revalidate();
        warning.revalidate();
    }

    private void loadChart() {
        if (rows.isEmpty()) {
            chart.clear();
            return;
        }

        chart.kind = ChartKind.HorizontalBar;
        chart.title = "";
        chart.setData(
                rows.stream().map(p -> p.deptName).toList(),
                new ChartSeries("営業利益", ChartPanel.paletteAt(0), rows.stream().map(ManagementProfit::operatingProfit).toList()));
    }

    /** 費用の性質の一覧を出す。どの科目が未区分かをその場で確かめられるようにする。 */
    private void showBehavior() {
        buildBehaviorForm().showDialog(this);
    }

    /** 「費用の性質」の画面を作る (テストから開けるように分けてある)。 */
    public FormBase buildBehaviorForm() {
        var accounts = session.master.listAccounts().stream()
                .filter(a -> a.accountType == Codes.TypeExpense)
                .sorted(Comparator.comparingInt(a -> a.displayOrder))
                .toList();

        var form = new FormBase();
        form.setText("費用の性質");
        form.size(560, 620);
        form.backColor(Ui.Surface);
        form.font(Ui.FontBase);

        var g = Ui.grid();
        g.columns.addRange(
                Ui.col("Code", "コード", 80),
                Ui.col("Name", "勘定科目", 180),
                Ui.col("Behavior", "性質", 100));

        for (var a : accounts) {
            var i = g.rows.add(a.accountCode, a.accountName,
                    Codes.CostNone.equals(a.costBehavior) ? "(未区分)" : a.costBehaviorName());

            if (Codes.CostNone.equals(a.costBehavior)) g.rows.get(i).defaultCellStyle.foreColor = Ui.Warning;
        }

        var card = Ui.card("費用の性質 (勘定科目マスタで変更できます)");
        card.dock(Dock.FILL);
        card.add(g);

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> form.close());

        var bottom = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(12, 10, 12, 0);
        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.add(close);
        bottom.add(flow);

        form.add(card);
        form.add(bottom);
        return form;
    }

    private void export() {
        if (rows.isEmpty()) {
            Ui.warn(this, "出力するデータがありません。");
            return;
        }

        var path = FileDialogs.save(this, "名前を付けて保存", "CSV ファイル (*.csv)|*.csv",
                "管理会計_" + (year.getSelectedItem() == null ? "" : year.getSelectedItem()) + ".csv", (String) null);

        if (path == null) return;

        Ui.exportGridToCsv(grid, path);
        Ui.info(this, "CSV に出力しました。");
    }

    /*--- テスト用 ---*/

    public DataGridView profitGrid() {
        return grid;
    }

    public ManagementProfit company() {
        return company;
    }
}
