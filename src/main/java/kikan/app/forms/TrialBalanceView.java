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
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.DetailFilter;
import kikan.core.models.FiscalPeriod;
import kikan.core.models.FiscalYear;
import kikan.core.models.ReportCatalog;
import kikan.core.models.TrialBalanceRow;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public final class TrialBalanceView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox year = Ui.combo(120);
    private final ComboBox fromPeriod = Ui.combo(160);
    private final ComboBox toPeriod = Ui.combo(160);
    private final ComboBox dept = Ui.combo(160);
    private final JCheckBox hideZero = new JCheckBox("残高0の科目を隠す", true);
    private final JCheckBox includeTransfer = new JCheckBox("決算振替を含む");
    private final JLabel summary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    @SuppressWarnings("unused")
    private List<Department> departments = new ArrayList<>();
    /* ドリルダウンで集計値と突き合わせるため、表示した行を持っておく */
    private List<TrialBalanceRow> rows = new ArrayList<>();

    public TrialBalanceView(Session session) {
        super(session);
        for (var cb : new JCheckBox[] {hideZero, includeTransfer}) {
            cb.setFont(Ui.FontBase);
            cb.setOpaque(false);
        }
        year.displayMember(x -> String.valueOf(((FiscalYear) x).year));

        var header = Ui.pageHeader("合計残高試算表",
                "期首残高と期間中の仕訳から、勘定科目ごとの合計と残高を集計します。転記済みの仕訳のみが対象です。");

        /* 幅が足りないときは条件を次の行へ送る (C# 版は右へはみ出していた) */
        var filter = new G2Layouts.FilterPanel(58);

        var x = 14;
        filter.wrapPoint().put(Ui.caption("会計年度"), x, 14); x += 62;
        filter.put(year, x, 10); x += 130;
        filter.wrapPoint().put(Ui.caption("期間"), x, 14); x += 40;
        filter.put(fromPeriod, x, 10); x += 168;
        filter.put(Ui.value("〜"), x, 14); x += 22;
        filter.put(toPeriod, x, 10); x += 172;
        filter.wrapPoint().put(Ui.caption("部門"), x, 14); x += 40;
        filter.put(dept, x, 10); x += 172;
        filter.wrapPoint().put(hideZero, x, 15); x += 140;
        filter.wrapPoint().put(includeTransfer, x, 15); x += 130;

        var search = Ui.primaryButton("表示", 80);
        filter.wrapPoint().put(search, x, 9);
        search.addActionListener(e -> build());

        var card = Ui.card();
        card.dock(Dock.FILL);

        grid.columns.addRange(
                Ui.col("AccountCode", "コード", 70),
                Ui.col("AccountName", "勘定科目", 190),
                Ui.col("Type", "区分", 70),
                Ui.moneyCol("OpeningDebit", "前期繰越 借方", 120),
                Ui.moneyCol("OpeningCredit", "前期繰越 貸方", 120),
                Ui.moneyCol("PeriodDebit", "当期間 借方", 120),
                Ui.moneyCol("PeriodCredit", "当期間 貸方", 120),
                Ui.moneyCol("TotalDebit", "累計 借方", 120),
                Ui.moneyCol("TotalCredit", "累計 貸方", 120),
                Ui.moneyCol("BalanceDebit", "残高 借方", 120),
                Ui.moneyCol("BalanceCredit", "残高 貸方", 120));
        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) openLedger();
        });
        card.add(grid);

        
        var ledgerBtn = Ui.normalButton("元帳を表示", 110);
        ledgerBtn.addActionListener(e -> openLedger());
        var drillBtn = Ui.normalButton("明細を見る", 110);
        drillBtn.addActionListener(e -> openDrillDown());
        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().wrap(false).back(Ui.Surface);
        flow.addAll(ledgerBtn, drillBtn, csvBtn);
        flow.addAll(ReportOutput.buttons(
                this, session, grid, ReportCatalog.TrialBalance,
                () -> "合計残高試算表", this::filterNote));

        var right = new WPanel().back(Ui.Surface);
        Win.add(right, summary, 0, 14);

        /* 幅が足りないときは集計の文字をボタンの下の行へ回す (C# 版はボタンと重なっていた) */
        var bottom = new G2Layouts.BottomBar(48, 10, flow, right, 520, 30);

        add(card);
        add(bottom);
        add(filter);
        add(header);

        year.onSelectedIndexChanged(this::loadPeriods);
    }

    private static void add(WPanel parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    @Override
    public void reloadData() {
        if (year.itemCount() == 0) {
            var years = session.master.listFiscalYears();
            year.addItems(years);

            var idx = indexOfYear(years, session.currentFiscalYear());
            year.setSelectedIndex(idx >= 0 ? idx : Math.max(0, year.itemCount() - 1));

            departments = session.master.listDepartments();
            dept.addItems("(全社)");
            dept.addItems(departments);
            dept.setSelectedIndex(0);
        }

        build();
    }

    static int indexOfYear(List<FiscalYear> years, int y) {
        for (var i = 0; i < years.size(); i++) if (years.get(i).year == y) return i;
        return -1;
    }

    private void loadPeriods() {
        if (!(year.getSelectedItem() instanceof FiscalYear fy)) return;

        var periods = session.master.listPeriods(fy.year);

        fromPeriod.clearItems();
        toPeriod.clearItems();
        fromPeriod.addItems(periods);
        toPeriod.addItems(periods);

        if (fromPeriod.itemCount() > 0) {
            fromPeriod.setSelectedIndex(0);

            var today = LocalDate.now();
            var current = -1;
            for (var i = 0; i < periods.size(); i++) {
                var p = periods.get(i);
                if (p.periodNo <= 12 && !today.isBefore(p.startDate) && !today.isAfter(p.endDate)) {
                    current = i;
                    break;
                }
            }
            toPeriod.setSelectedIndex(current >= 0 ? current : Math.min(11, toPeriod.itemCount() - 1));
        }
    }

    private void build() {
        if (!(year.getSelectedItem() instanceof FiscalYear fy)) return;
        if (!(fromPeriod.getSelectedItem() instanceof FiscalPeriod from) || !(toPeriod.getSelectedItem() instanceof FiscalPeriod to)) return;

        var deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : null;

        var list = session.report.getTrialBalance(fy.year, from.periodNo, to.periodNo, deptCode, includeTransfer.isSelected());
        rows = list;

        grid.rows.clear();
        BigDecimal tDrOpen = BigDecimal.ZERO, tCrOpen = BigDecimal.ZERO, tDrPer = BigDecimal.ZERO,
                tCrPer = BigDecimal.ZERO, tDrBal = BigDecimal.ZERO, tCrBal = BigDecimal.ZERO;

        for (var r : list) {
            if (hideZero.isSelected() && !r.hasActivity()) continue;

            var i = grid.rows.add(
                    r.accountCode, r.accountName,
                    switch (r.accountType) {
                        case Codes.TypeAsset -> "資産";
                        case Codes.TypeLiability -> "負債";
                        case Codes.TypeEquity -> "純資産";
                        case Codes.TypeRevenue -> "収益";
                        default -> "費用";
                    },
                    r.openingDebit, r.openingCredit, r.periodDebit, r.periodCredit,
                    r.totalDebit(), r.totalCredit(), r.balanceDebit(), r.balanceCredit());
            grid.rows.get(i).tag = r.accountCode;

            tDrOpen = tDrOpen.add(r.openingDebit);
            tCrOpen = tCrOpen.add(r.openingCredit);
            tDrPer = tDrPer.add(r.periodDebit);
            tCrPer = tCrPer.add(r.periodCredit);
            tDrBal = tDrBal.add(r.balanceDebit());
            tCrBal = tCrBal.add(r.balanceCredit());
        }

        // 合計行
        var total = grid.rows.add("", "合計", "", tDrOpen, tCrOpen, tDrPer, tCrPer,
                tDrOpen.add(tDrPer), tCrOpen.add(tCrPer), tDrBal, tCrBal);
        /* C# 版の不具合を修正: 合計行も帳票の明細として出力され、印刷・Excel の合計行で二重に足されていた。
           合計行の印を付け、帳票では (合計行を出す設定なら) 明細から外す */
        grid.rows.get(total).tag = ReportOutput.SUMMARY_ROW;
        grid.rows.get(total).defaultCellStyle.font = Ui.FontBold;
        grid.rows.get(total).defaultCellStyle.backColor = Ui.PrimaryLight;
        grid.rows.get(total).defaultCellStyle.selectionBackColor = Ui.PrimaryLight;

        var balanced = tDrBal.compareTo(tCrBal) == 0;
        summary.setText(balanced
                ? "貸借一致  残高借方 " + Fmt.n0(tDrBal) + " 円 = 残高貸方 " + Fmt.n0(tCrBal) + " 円"
                : "※ 貸借不一致  借方 " + Fmt.n0(tDrBal) + " 円 / 貸方 " + Fmt.n0(tCrBal) + " 円 (差額 " + Fmt.n0(tDrBal.subtract(tCrBal)) + " 円)");
        summary.setForeground(balanced ? Ui.Accent : Ui.Danger);
        grid.refresh();
    }

    /**
     * 選んでいる科目の明細を出す。
     *
     * 集計の数字を作っている仕訳明細をそのまま見せ、
     * 合計が集計と一致するかも画面で確かめられるようにしている。
     */
    private void openDrillDown() {
        var f = createDrillDown();
        if (f != null) f.showDialog(this);
    }

    /** 明細の画面を作る (開かない。テストからも呼ぶ)。選んでいなければ null。 */
    DetailDrillForm createDrillDown() {
        var cur = grid.getCurrentRow();
        if (cur == null || !(cur.tag instanceof String code)) return null;
        if (!(year.getSelectedItem() instanceof FiscalYear fy)) return null;
        if (!(fromPeriod.getSelectedItem() instanceof FiscalPeriod from)
                || !(toPeriod.getSelectedItem() instanceof FiscalPeriod to)) return null;

        var row = rows.stream().filter(r -> r.accountCode.equals(code)).findFirst().orElse(null);
        if (row == null) return null;

        var filter = new DetailFilter();
        filter.fiscalYear = fy.year;
        filter.fromPeriod = from.periodNo;
        filter.toPeriod = to.periodNo;
        filter.accountCode = code;
        /* C# 版の不具合を修正: 試算表は転記済みの仕訳だけを集計するのに、明細は未転記の仕訳も出していたため
           「集計との差」が出ていた。明細も転記済みに絞る */
        filter.status = kikan.core.models.Codes.JnlPosted;
        filter.deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : null;

        return new DetailDrillForm(session, filter,
                row.accountCode + " " + row.accountName,
                /* 仕訳明細は借方を正・貸方を負で返すため、集計側も同じ向きにそろえる */
                row.periodDebit.subtract(row.periodCredit),
                /* 「決算振替を含む」を外しているときは、明細からも損益振替の仕訳を除く (集計と同じ条件) */
                includeTransfer.isSelected());
    }

    private void openLedger() {
        var cur = grid.getCurrentRow();
        if (cur == null || !(cur.tag instanceof String code)) return;

        // 遷移先の ReloadData で参照されるため、先に指定しておく
        LedgerView.pendingAccountCode = code;
        requestNavigate("rep.ledger");
    }

    /** 出力した紙に、どの条件で集計したかを残す。 */
    private String filterNote() {
        var deptName = dept.getSelectedItem() instanceof Department d ? d.deptName : "全部門";
        /* C# 版の不具合を修正: 年度の表示 (ToString は「2026年度 (期間)」) に「年度」を重ねて付けていたので、年だけにする */
        return (year.getSelectedItem() instanceof FiscalYear fyNote ? fyNote.year : "") + " 年度　" + fromPeriod.getText() + " 〜 " + toPeriod.getText() + "　" + deptName
                + (includeTransfer.isSelected() ? "　決算振替を含む" : "");
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "合計残高試算表_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv",
                session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。\n" + path);
    }

    /*--- テスト用 ---*/

    DataGridView grid() {
        return grid;
    }

    String summaryText() {
        return summary.getText();
    }
}
