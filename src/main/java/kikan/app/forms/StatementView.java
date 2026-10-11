package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.printing.ReportOutput;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Department;
import kikan.core.models.FiscalPeriod;
import kikan.core.models.FiscalYear;
import kikan.core.models.ReportCatalog;
import kikan.core.models.StatementRow;
import kikan.core.models.StatementRowKind;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import java.awt.Color;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 損益計算書・貸借対照表。 */
public final class StatementView extends ViewBase {
    private final JTabbedPane tabs = new JTabbedPane();
    private final DataGridView pl = Ui.grid();
    private final DataGridView bs = Ui.grid();
    private final ComboBox year = Ui.combo(120);
    private final ComboBox toPeriod = Ui.combo(180);
    private final ComboBox dept = Ui.combo(160);
    private final JLabel caption = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    @SuppressWarnings("unused")
    private List<Department> departments = new ArrayList<>();

    public StatementView(Session session) {
        super(session);
        Win.dock(tabs, Dock.FILL);
        tabs.setFont(Ui.FontBase);
        year.displayMember(x -> String.valueOf(((FiscalYear) x).year));

        var header = Ui.pageHeader("損益計算書・貸借対照表",
                "期首から指定期間末までの累計で作成します。損益振替仕訳は除外し、当期純利益を純資産に加算して表示します。");

        /* 幅が足りないときは条件を次の行へ送る (C# 版は右へはみ出していた) */
        var filter = new G2Layouts.FilterPanel(58);

        var x = 14;
        filter.wrapPoint().put(Ui.caption("会計年度"), x, 14); x += 62;
        filter.put(year, x, 10); x += 130;
        filter.wrapPoint().put(Ui.caption("集計期間末"), x, 14); x += 78;
        filter.put(toPeriod, x, 10); x += 192;
        filter.wrapPoint().put(Ui.caption("部門"), x, 14); x += 40;
        filter.put(dept, x, 10); x += 172;

        var buildBtn = Ui.primaryButton("表示", 80);
        filter.wrapPoint().put(buildBtn, x, 9);
        buildBtn.addActionListener(e -> build());
        x += 92;

        filter.wrapPoint().put(caption, x, 16);

        /*--- 損益計算書 ---*/
        setupStatementGrid(pl);
        var plPage = new WPanel().back(Color.WHITE).padding(10);
        plPage.add(pl);

        /*--- 貸借対照表 ---*/
        setupStatementGrid(bs);
        var bsPage = new WPanel().back(Color.WHITE).padding(10);
        bsPage.add(bs);

        tabs.addTab("損益計算書 (P/L)", plPage);
        tabs.addTab("貸借対照表 (B/S)", bsPage);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);
        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> exportCsv());
        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.add(csv);
        flow.addAll(ReportOutput.buttons(
                this, session,
                () -> tabs.getSelectedIndex() == 0 ? pl : bs,
                () -> tabs.getSelectedIndex() == 0 ? ReportCatalog.ProfitAndLoss : ReportCatalog.BalanceSheet,
                () -> tabs.getSelectedIndex() == 0 ? "損益計算書" : "貸借対照表",
                this::filterNote));
        bottom.add(flow);

        add(tabs);
        add(bottom);
        add(filter);
        add(header);

        year.onSelectedIndexChanged(this::loadPeriods);
    }

    /** 出力した紙に、どの年度・どこまでの期間かを残す。 */
    private String filterNote() {
        var deptName = dept.getSelectedItem() instanceof Department d ? d.deptName : "全部門";
        /* C# 版の不具合を修正: 年度の表示 (ToString は「2026年度 (期間)」) に「年度」を重ねて付けていたので、年だけにする */
        return (year.getSelectedItem() instanceof FiscalYear fyNote ? fyNote.year : "") + " 年度　" + toPeriod.getText() + " まで　" + deptName;
    }

    private static void setupStatementGrid(DataGridView g) {
        g.columns.addRange(
                Ui.col("Label", "科目", 420),
                Ui.moneyCol("Amount", "金額", 170),
                Ui.col("Code", "コード", 80));
        g.setColumnHeadersVisible(true);
    }

    private static void add(WPanel parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    @Override
    public void reloadData() {
        if (year.itemCount() == 0) {
            var years = session.master.listFiscalYears();
            year.addItems(years);
            var idx = TrialBalanceView.indexOfYear(years, session.currentFiscalYear());
            year.setSelectedIndex(idx >= 0 ? idx : Math.max(0, year.itemCount() - 1));

            departments = session.master.listDepartments();
            dept.addItems("(全社)");
            dept.addItems(departments);
            dept.setSelectedIndex(0);
        }

        build();
    }

    private void loadPeriods() {
        if (!(year.getSelectedItem() instanceof FiscalYear fy)) return;

        var periods = session.master.listPeriods(fy.year);
        toPeriod.clearItems();
        toPeriod.addItems(periods);

        if (toPeriod.itemCount() == 0) return;

        var today = LocalDate.now();
        var current = -1;
        for (var i = 0; i < periods.size(); i++) {
            var p = periods.get(i);
            if (p.periodNo <= 12 && !today.isBefore(p.startDate) && !today.isAfter(p.endDate)) {
                current = i;
                break;
            }
        }
        toPeriod.setSelectedIndex(current >= 0 ? current : toPeriod.itemCount() - 1);
    }

    private void build() {
        if (!(year.getSelectedItem() instanceof FiscalYear fy)) return;
        if (!(toPeriod.getSelectedItem() instanceof FiscalPeriod to)) return;

        var deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : null;
        var deptLabel = deptCode == null ? "全社" : ((Department) dept.getSelectedItem()).deptName;

        List<StatementRow> plRows, bsRows;
        try {
            plRows = session.report.getProfitAndLoss(fy.year, to.periodNo, deptCode);
            bsRows = session.report.getBalanceSheet(fy.year, to.periodNo, deptCode);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        fill(pl, plRows);
        fill(bs, bsRows);

        caption.setText(session.companyName() + "   " + Fmt.d(fy.startDate, "yyyy/MM/dd") + " 〜 " + Fmt.d(to.endDate, "yyyy/MM/dd") + "   (" + deptLabel + ")");
    }

    private static void fill(DataGridView grid, List<StatementRow> rows) {
        grid.rows.clear();
        var table = grid.table();
        /* 行を足すたびに表の行の高さが戻るので、空行の高さは最後にまとめて設定する */
        var blanks = new java.util.ArrayList<Integer>();

        for (var r : rows) {
            if (r.kind == StatementRowKind.Blank) {
                var b = grid.rows.add("", "", "");
                blanks.add(b);
                grid.rows.get(b).defaultCellStyle.backColor = Color.WHITE;
                grid.rows.get(b).defaultCellStyle.selectionBackColor = Color.WHITE;
                continue;
            }

            var i = grid.rows.add(
                    r.indentedLabel(),
                    r.kind == StatementRowKind.Section ? "" : (Object) r.amount,
                    r.accountCode != null ? r.accountCode : "");

            var style = grid.rows.get(i).defaultCellStyle;

            switch (r.kind) {
                case Section -> {
                    style.font = Ui.FontBold;
                    style.foreColor = Ui.PrimaryDark;
                }
                case Subtotal -> {
                    style.font = Ui.FontBold;
                    style.backColor = new Color(245, 248, 252);
                    style.selectionBackColor = new Color(245, 248, 252);
                }
                case Total -> {
                    style.font = Ui.FontBold;
                    style.backColor = Ui.PrimaryLight;
                    style.foreColor = Ui.PrimaryDark;
                    style.selectionBackColor = Ui.PrimaryLight;
                }
                default -> { }
            }

            if (r.kind != StatementRowKind.Section && r.amount.signum() < 0)
                grid.rows.get(i).cells("Amount").style().foreColor = Ui.Danger;
        }
        for (var b : blanks) table.setRowHeight(b, 8);
        grid.refresh();
    }

    private void exportCsv() {
        var grid = tabs.getSelectedIndex() == 0 ? pl : bs;
        var name = tabs.getSelectedIndex() == 0 ? "損益計算書" : "貸借対照表";

        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する内容がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                name + "_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv",
                session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。\n" + path);
    }

    /*--- テスト用 ---*/

    DataGridView plGrid() {
        return pl;
    }

    DataGridView bsGrid() {
        return bs;
    }

    JTabbedPane tabs() {
        return tabs;
    }
}
