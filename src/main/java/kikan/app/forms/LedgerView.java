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
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Account;
import kikan.core.models.Department;
import kikan.core.models.FiscalPeriod;
import kikan.core.models.FiscalYear;
import kikan.core.models.LedgerRow;
import kikan.core.models.ReportCatalog;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public final class LedgerView extends ViewBase {
    /** 他の画面から科目を指定して遷移するための受け渡し。 */
    public static String pendingAccountCode;

    private final DataGridView grid = Ui.grid();
    private final ComboBox year = Ui.combo(120);
    private final ComboBox account = Ui.combo(260);
    private final ComboBox fromPeriod = Ui.combo(160);
    private final ComboBox toPeriod = Ui.combo(160);
    private final ComboBox dept = Ui.combo(150);
    private final JLabel summary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    private List<Account> accounts = new ArrayList<>();
    @SuppressWarnings("unused")
    private List<Department> departments = new ArrayList<>();

    public LedgerView(Session session) {
        super(session);
        year.displayMember(x -> String.valueOf(((FiscalYear) x).year));

        var header = Ui.pageHeader("総勘定元帳", "勘定科目ごとの明細と累計残高を表示します。相手勘定も併せて確認できます。");

        /* 幅が足りないときは条件を次の行へ送る (C# 版は右へはみ出していた) */
        var filter = new G2Layouts.FilterPanel(58);

        var x = 14;
        filter.wrapPoint().put(Ui.caption("会計年度"), x, 14); x += 62;
        filter.put(year, x, 10); x += 130;
        filter.wrapPoint().put(Ui.caption("勘定科目"), x, 14); x += 62;
        filter.put(account, x, 10); x += 272;
        filter.wrapPoint().put(Ui.caption("期間"), x, 14); x += 40;
        filter.put(fromPeriod, x, 10); x += 168;
        filter.put(Ui.value("〜"), x, 14); x += 22;
        filter.put(toPeriod, x, 10); x += 172;
        filter.wrapPoint().put(Ui.caption("部門"), x, 14); x += 40;
        filter.put(dept, x, 10); x += 162;

        var search = Ui.primaryButton("表示", 80);
        filter.wrapPoint().put(search, x, 9);
        search.addActionListener(e -> build());

        var card = Ui.card();
        card.dock(Dock.FILL);

        grid.columns.addRange(
                Ui.col("Date", "計上日", 90),
                Ui.col("JournalNo", "仕訳番号", 140),
                Ui.col("CounterAccount", "相手勘定", 200),
                Ui.col("Dept", "部門", 110),
                Ui.col("Partner", "取引先", 140),
                Ui.col("Description", "摘要", 320),
                Ui.moneyCol("Debit", "借方", 120),
                Ui.moneyCol("Credit", "貸方", 120),
                Ui.moneyCol("Balance", "残高", 130));
        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) openJournal();
        });
        card.add(grid);

        
        var openBtn = Ui.normalButton("仕訳を開く", 110);
        openBtn.addActionListener(e -> openJournal());
        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().wrap(false).back(Ui.Surface);
        flow.addAll(openBtn, csvBtn);
        flow.addAll(ReportOutput.buttons(
                this, session, grid, ReportCatalog.Ledger,
                () -> "総勘定元帳", this::filterNote));

        var right = new WPanel().back(Ui.Surface);
        Win.add(right, summary, 0, 14);

        /* 幅が足りないときは集計の文字をボタンの下の行へ回す (C# 版はボタンと重なっていた) */
        var bottom = new G2Layouts.BottomBar(48, 10, flow, right, 560, 30);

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
            var idx = TrialBalanceView.indexOfYear(years, session.currentFiscalYear());
            year.setSelectedIndex(idx >= 0 ? idx : Math.max(0, year.itemCount() - 1));

            accounts = session.master.listAccounts(false, true);
            account.addItems(accounts);
            if (account.itemCount() > 0) account.setSelectedIndex(0);

            departments = session.master.listDepartments(false, true);
            dept.addItems("(全社)");
            dept.addItems(departments);
            dept.setSelectedIndex(0);
        }

        if (pendingAccountCode != null) {
            var code = pendingAccountCode;
            var idx = -1;
            for (var i = 0; i < accounts.size(); i++) {
                if (accounts.get(i).accountCode.equals(code)) {
                    idx = i;
                    break;
                }
            }
            if (idx >= 0) account.setSelectedIndex(idx);
            pendingAccountCode = null;
        }

        build();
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
            toPeriod.setSelectedIndex(toPeriod.itemCount() - 1);
        }
    }

    private void build() {
        if (!(year.getSelectedItem() instanceof FiscalYear fy)) return;
        if (!(account.getSelectedItem() instanceof Account acc)) return;
        if (!(fromPeriod.getSelectedItem() instanceof FiscalPeriod from) || !(toPeriod.getSelectedItem() instanceof FiscalPeriod to)) return;

        var deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : null;

        List<LedgerRow> rows;
        try {
            rows = session.report.getLedger(fy.year, acc.accountCode, from.periodNo, to.periodNo, deptCode);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        grid.rows.clear();
        for (var r : rows) {
            /* 前期繰越行は計上日が null (C# の DateTime.MinValue) */
            var isOpening = r.journalDate == null;
            var i = grid.rows.add(
                    isOpening ? "" : Fmt.d(r.journalDate, "yyyy/MM/dd"),
                    r.journalNo,
                    r.counterAccount,
                    r.deptName != null ? r.deptName : r.deptCode,
                    r.partnerName != null ? r.partnerName : "",
                    r.description,
                    r.debitAmount, r.creditAmount, r.displayBalance);
            grid.rows.get(i).tag = r.journalId;

            if (isOpening) {
                grid.rows.get(i).defaultCellStyle.backColor = Ui.PrimaryLight;
                grid.rows.get(i).defaultCellStyle.font = Ui.FontBold;
            }
        }

        var lastBalance = rows.isEmpty() ? BigDecimal.ZERO : rows.get(rows.size() - 1).displayBalance;
        var dr = Dec.sum(rows, r -> r.debitAmount);
        var cr = Dec.sum(rows, r -> r.creditAmount);

        summary.setText(acc.accountCode + " " + acc.accountName + "   借方計 " + Fmt.n0(dr) + " 円   貸方計 " + Fmt.n0(cr)
                + " 円   期末残高 " + Ui.yen(lastBalance) + " 円");
        grid.refresh();
    }

    private void openJournal() {
        var cur = grid.getCurrentRow();
        if (cur == null || !(cur.tag instanceof Integer journalId) || journalId == 0) return;

        run(() -> {
            var j = session.journal.get(journalId);
            if (j == null) return;

            var f = new JournalEditForm(session, j, true);
            f.showDialog(this);
        });
    }

    /** 出力した紙に、どの科目・どの期間かを残す。 */
    private String filterNote() {
        var deptName = dept.getSelectedItem() instanceof Department d ? d.deptName : "全部門";
        /* C# 版の不具合を修正: 年度の表示 (ToString は「2026年度 (期間)」) に「年度」を重ねて付けていたので、年だけにする */
        return account.getText() + "　" + (year.getSelectedItem() instanceof FiscalYear fyNote ? fyNote.year : "") + " 年度　" + fromPeriod.getText() + " 〜 " + toPeriod.getText() + "　" + deptName;
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var accName = account.getSelectedItem() instanceof Account a ? a.accountName : "元帳";

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "総勘定元帳_" + accName + "_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv",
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

    /** 選んでいる科目のコード。 */
    String selectedAccountCode() {
        return account.getSelectedItem() instanceof Account a ? a.accountCode : null;
    }
}
