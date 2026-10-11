package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.services.ReportService;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;

/** 経費の費目別・部門別集計。 */
public final class ExpenseSummaryView extends ViewBase {
    private final DataGridView byCategory = Ui.grid();
    private final DataGridView byDept = Ui.grid();
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final JLabel summary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    public ExpenseSummaryView(Session session) {
        super(session);
        var header = Ui.pageHeader("経費集計",
                "申請日を基準に、費目別・部門別の経費を集計します。下書き・却下・取下げの申請は含みません。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        add(filter, Ui.caption("申請日"), x, 14); x += 52;
        var today = LocalDate.now();
        from.setValue(LocalDate.of(today.getYear(), 4, 1).isAfter(today)
                ? LocalDate.of(today.getYear() - 1, 4, 1)
                : LocalDate.of(today.getYear(), 4, 1));
        add(filter, from, x, 10); x += 138;
        add(filter, Ui.value("〜"), x, 14); x += 22;
        to.setValue(today);
        add(filter, to, x, 10); x += 146;

        var buildBtn = Ui.primaryButton("集計", 80);
        Win.add(filter, buildBtn, x, 9);
        buildBtn.addActionListener(e -> build());
        x += 96;

        var thisMonth = Ui.normalButton("今月", 70);
        Win.add(filter, thisMonth, x, 9);
        thisMonth.addActionListener(e -> {
            var t = LocalDate.now();
            from.setValue(LocalDate.of(t.getYear(), t.getMonthValue(), 1));
            to.setValue(t);
            build();
        });
        x += 82;

        Win.add(filter, summary, x, 16);

        var split = new PercentSplitPanel(58, 42);
        Win.dock(split, Dock.FILL);
        split.setBackground(Ui.Surface);
        split.padding(0, 10, 0, 0);

        var catCard = Ui.card("費目別");
        catCard.dock(Dock.FILL);
        Win.margin(catCard, 0, 0, 10, 0);
        byCategory.columns.addRange(
                Ui.col("Code", "コード", 70),
                Ui.col("Name", "費目", 180),
                Ui.col("Count", "件数", 70, true),
                Ui.moneyCol("Amount", "金額 (税込)", 140),
                Ui.col("Ratio", "構成比", 80, true),
                Ui.col("Bar", "", 200));
        catCard.add(byCategory);

        var deptCard = Ui.card("部門別");
        deptCard.dock(Dock.FILL);
        byDept.columns.addRange(
                Ui.col("Code", "コード", 70),
                Ui.col("Name", "部門", 140),
                Ui.col("Count", "件数", 70, true),
                Ui.moneyCol("Amount", "金額 (税込)", 140),
                Ui.col("Ratio", "構成比", 80, true));
        deptCard.add(byDept);

        split.add(catCard);
        split.add(deptCard);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);
        var csv = Ui.normalButton("CSV出力 (費目別)", 140);
        csv.addActionListener(e -> exportCsv());
        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.add(csv);
        bottom.add(flow);

        add(split);
        add(bottom);
        add(filter);
        add(header);
    }

    private static void add(WPanel parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    @Override
    public void reloadData() {
        build();
    }

    private void build() {
        var fromDate = from.getValue();
        var toDate = to.getValue();

        var byCat = session.report.getExpenseByCategory(fromDate, toDate);
        var byDep = session.report.getExpenseByDept(fromDate, toDate);

        var total = Dec.sum(byCat, ReportService.ExpenseTotal::amount);

        byCategory.rows.clear();
        for (var c : byCat.stream().sorted(Comparator.comparing(ReportService.ExpenseTotal::amount).reversed()).toList()) {
            var ratio = total.signum() == 0 ? BigDecimal.ZERO : Dec.div(c.amount(), total);
            byCategory.rows.add(c.code(), c.name(), c.count(), c.amount(), Fmt.p(ratio, 1), bar(ratio));
        }

        if (!byCat.isEmpty()) {
            var i = byCategory.rows.add("", "合計", byCat.stream().mapToInt(ReportService.ExpenseTotal::count).sum(), total, "100.0%", "");
            byCategory.rows.get(i).defaultCellStyle.font = Ui.FontBold;
            byCategory.rows.get(i).defaultCellStyle.backColor = Ui.PrimaryLight;
            byCategory.rows.get(i).defaultCellStyle.selectionBackColor = Ui.PrimaryLight;
        }

        byDept.rows.clear();
        var deptTotal = Dec.sum(byDep, ReportService.ExpenseTotal::amount);
        for (var d : byDep.stream().sorted(Comparator.comparing(ReportService.ExpenseTotal::amount).reversed()).toList()) {
            var ratio = deptTotal.signum() == 0 ? BigDecimal.ZERO : Dec.div(d.amount(), deptTotal);
            byDept.rows.add(d.code(), d.name(), d.count(), d.amount(), Fmt.p(ratio, 1));
        }

        if (!byDep.isEmpty()) {
            var i = byDept.rows.add("", "合計", byDep.stream().mapToInt(ReportService.ExpenseTotal::count).sum(), deptTotal, "100.0%");
            byDept.rows.get(i).defaultCellStyle.font = Ui.FontBold;
            byDept.rows.get(i).defaultCellStyle.backColor = Ui.PrimaryLight;
            byDept.rows.get(i).defaultCellStyle.selectionBackColor = Ui.PrimaryLight;
        }

        summary.setText(Fmt.d(fromDate, "yyyy/MM/dd") + " 〜 " + Fmt.d(toDate, "yyyy/MM/dd") + "   合計 " + Fmt.n0(total) + " 円");
        byCategory.refresh();
        byDept.refresh();
    }

    /** 構成比を全角ブロックで簡易的に可視化する。 */
    private static String bar(BigDecimal ratio) {
        var n = Dec.roundHalfUp(ratio.multiply(BigDecimal.valueOf(20))).intValue();
        return "█".repeat(Math.max(0, Math.min(20, n)));
    }

    private void exportCsv() {
        if (byCategory.rows.count() == 0) {
            Ui.warn(this, "出力する内容がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "経費集計_費目別_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv",
                session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(byCategory, path)))
            Ui.info(this, "出力しました。\n" + path);
    }

    /*--- テスト用 ---*/

    DataGridView categoryGrid() {
        return byCategory;
    }

    DataGridView deptGrid() {
        return byDept;
    }
}
