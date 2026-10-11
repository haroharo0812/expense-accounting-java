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
import kikan.core.Fmt;
import kikan.core.models.ProductionPlan;
import kikan.core.models.WorkcenterLoadSummary;

import javax.swing.JLabel;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 作業区ごとの能力と負荷の山積み。能力を超えた日が分かれば、
 * 計画を前後にずらす判断ができる。委託の作業区も同じ表に出す。
 */
public final class WorkcenterLoadView extends ViewBase {

    private final ComboBox plan = Ui.combo(320);
    private final DataGridView summaryGrid = Ui.grid();
    private final DataGridView days = Ui.grid();
    private final ChartPanel chart = new ChartPanel();
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private WPanel chartCard;

    private List<ProductionPlan> plans = new ArrayList<>();
    private List<WorkcenterLoadSummary> rows = new ArrayList<>();

    public WorkcenterLoadView(Session session) {
        super(session);
        Win.dock(chart, Dock.FILL);

        var header = Ui.pageHeader("設備負荷",
                "生産計画を工順に展開して、作業区ごと・日ごとの必要時間を積みます。能力を超えた日は赤く出ます。");

        summaryGrid.columns.addRange(
                Ui.col("Code", "作業区", 120),
                Ui.col("Name", "名称", 200),
                Ui.col("Kind", "区分", 70),
                Ui.col("Capacity", "能力 (h)", 100, true),
                Ui.col("Load", "負荷 (h)", 100, true),
                Ui.col("Rate", "平均負荷率", 100, true),
                Ui.col("Over", "超過日数", 90, true));
        summaryGrid.onSelectionChanged(this::showDays);

        var left = Ui.card("作業区ごとの合計");
        left.dock(Dock.LEFT);
        left.width(800);
        left.add(summaryGrid);

        days.columns.addRange(
                Ui.col("Date", "日付", 110),
                Ui.col("Capacity", "能力 (h)", 100, true),
                Ui.col("Load", "負荷 (h)", 100, true),
                Ui.col("Rate", "負荷率", 90, true),
                Ui.col("Free", "空き (h)", 100, true),
                Ui.col("Short", "不足 (h)", 100, true));

        var right = Ui.card("日ごとの内訳");
        right.dock(Dock.FILL);
        right.add(days);

        chartCard = Ui.card("負荷の山積み");
        chartCard.dock(Dock.BOTTOM);
        chartCard.height(280);
        chartCard.add(chart);

        // Java 版: 窓が狭いときは左の合計を縮めて、右の内訳が潰れないようにする (広いときは C# と同じ 800)
        add(G5bLayout.row(right, left, 800, 330));
        add(buildBottom());
        add(chartCard);
        add(buildFilter());
        add(header);
    }


    /** Java 版: 窓が低いときは、上下のカードを縮めて真ん中の表が見えるようにする (高いときは C# と同じ高さ)。 */
    @Override
    public void doLayout() {
        G5bLayout.fitHeights(this, 170, new javax.swing.JComponent[] {chartCard}, new int[] {280});
        super.doLayout();
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);
        var l = Ui.caption("生産計画");
        Win.add(panel, l, 0, 14);
        Win.add(panel, plan, 64, 10);
        plan.onSelectedIndexChanged(this::reloadData);
        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var calc = Ui.primaryButton("山積みを計算", 130);
        Win.add(bottom, calc, 0, 6);
        calc.addActionListener(e -> calculate());

        Win.add(bottom, summary, 150, 14);
        return bottom;
    }

    @Override
    public void reloadData() {
        if (plan.itemCount() == 0) {
            plans = session.production.listPlans();
            for (var p : plans) plan.addItems(p.planNo + "  " + p.title);
            if (!plans.isEmpty()) {
                plan.setSelectedIndex(0);
                return;   // 選択の変更で、もう一度ここへ来る (C# の SelectedIndexChanged と同じ)
            }
        }

        if (plan.getSelectedIndex() < 0 || plan.getSelectedIndex() >= plans.size()) {
            summary.setText("生産計画がありません。");
            return;
        }

        var p = plans.get(plan.getSelectedIndex());
        rows = session.production.getLoadSummary(p.planId);
        summaryGrid.rows.clear();

        for (var s : rows) {
            var i = Ui.addRow(summaryGrid, s.workcenterCode, s.workcenterName, s.kindName(),
                    Fmt.n1(s.totalCapacity), Fmt.n1(s.totalLoad),
                    Fmt.n(s.averageRate(), "0.0") + "%", s.overloadDays);
            summaryGrid.rows.get(i).tag = s.workcenterCode;

            if (s.overloadDays > 0) {
                summaryGrid.rows.get(i).cells("Over").style().foreColor = Ui.Danger;
                summaryGrid.rows.get(i).cells("Over").style().font = Ui.FontBold;
            }
            if (s.averageRate().compareTo(BigDecimal.valueOf(100)) > 0)
                summaryGrid.rows.get(i).cells("Rate").style().foreColor = Ui.Danger;
            else if (s.averageRate().compareTo(BigDecimal.valueOf(40)) < 0)
                summaryGrid.rows.get(i).cells("Rate").style().foreColor = Ui.TextSub;
        }

        if (summaryGrid.rows.count() > 0) summaryGrid.rows.get(0).setSelected(true);
        showDays();

        var over = rows.stream().mapToInt(s -> s.overloadDays).sum();
        summary.setText(rows.isEmpty()
                ? "まだ山積みを計算していません。「山積みを計算」を押してください。"
                : "作業区 " + rows.size() + " か所 ／ 能力を超えた日 のべ " + over + " 日");
    }

    private void showDays() {
        days.rows.clear();
        if (!(summaryGrid.currentTag() instanceof String code)) return;

        var s = rows.stream().filter(x -> x.workcenterCode.equals(code)).findFirst().orElse(null);
        if (s == null) return;

        for (var d : s.days) {
            var i = Ui.addRow(days, Fmt.d(d.loadDate, "yyyy/MM/dd (ddd)"),
                    Fmt.n1(d.capacityHours), Fmt.n1(d.loadHours),
                    Fmt.n(d.loadRate, "0.0") + "%", Fmt.n1(d.freeHours()), Fmt.n1(d.shortHours()));

            if (d.isOverload) days.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
            else if (d.capacityHours.signum() == 0) days.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }

        chart.kind = ChartKind.Bar;
        chart.title = s.workcenterName;
        chart.valueSuffix = "h";   // 金額ではなく時間
        chart.setData(
                s.days.stream().map(d -> Fmt.d(d.loadDate, "M/d")).toList(),
                new ChartSeries("能力", ChartPanel.paletteAt(1), s.days.stream().map(d -> d.capacityHours).toList()),
                new ChartSeries("負荷", ChartPanel.paletteAt(2), s.days.stream().map(d -> d.loadHours).toList()));
    }

    private void calculate() {
        if (plan.getSelectedIndex() < 0 || plan.getSelectedIndex() >= plans.size()) {
            Ui.warn(this, "生産計画を選んでください。");
            return;
        }

        var p = plans.get(plan.getSelectedIndex());
        var n = new int[1];
        if (tryRun(() -> n[0] = session.production.calculateLoad(session.currentUser(), p.planId))) {
            Ui.info(this, "山積みを " + n[0] + " 行に展開しました。");
            reloadData();
        }
    }
}
