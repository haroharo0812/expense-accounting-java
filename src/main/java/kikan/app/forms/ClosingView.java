package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.FiscalPeriod;
import kikan.core.models.FiscalYear;
import kikan.core.models.OpeningBalance;
import kikan.core.services.ClosingCheck;
import kikan.core.services.ClosingService;

import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import java.awt.Color;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/** 月次締め・決算確定・期首残高。 */
public final class ClosingView extends ViewBase {
    private final JTabbedPane tabs = new JTabbedPane();

    /*--- 月次 ---*/
    private final ComboBox year = Ui.combo(120);
    private final DataGridView periods = Ui.grid();
    private final DataGridView checks = Ui.grid();

    /*--- 決算 ---*/
    private final ComboBox closeYear = Ui.combo(120);
    private final DataGridView yearChecks = Ui.grid();
    private final JLabel yearInfo = Ui.multiline("", Ui.FontBase, Ui.TextMain, 0);

    /*--- 期首残高 ---*/
    private final ComboBox obYear = Ui.combo(120);
    private final DataGridView opening = Ui.grid();
    private final JLabel obSummary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    public ClosingView(Session session) {
        super(session);
        Win.dock(tabs, Dock.FILL);
        tabs.setFont(Ui.FontBase);
        for (var c : new ComboBox[] {year, closeYear, obYear}) c.displayMember(x -> String.valueOf(((FiscalYear) x).year));

        var header = Ui.pageHeader("月次締め・決算",
                "月次締めを行うと、その月の仕訳は登録・変更できなくなります。決算確定では損益振替と次年度への繰越を行います。");

        tabs.addTab("月次締め", buildMonthlyTab());
        tabs.addTab("決算確定", buildYearTab());
        tabs.addTab("期首残高", buildOpeningTab());

        add(tabs);
        add(header);
    }

    private static WPanel filterPanel(int height) {
        return new WPanel().dock(Dock.TOP).height(height).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);
    }

    /*================================================================
     * 月次締めタブ
     *==============================================================*/

    private WPanel buildMonthlyTab() {
        var page = new WPanel().back(Ui.Surface).padding(10);

        var top = filterPanel(50);
        Win.add(top, Ui.caption("会計年度"), 14, 14);
        Win.add(top, year, 80, 10);
        year.onSelectedIndexChanged(this::loadPeriods);

        var split = new PercentSplitPanel(48, 52);
        Win.dock(split, Dock.FILL);
        split.setBackground(Ui.Surface);
        split.padding(0, 8, 0, 0);

        var periodCard = Ui.card("会計期間");
        periodCard.dock(Dock.FILL);
        Win.margin(periodCard, 0, 0, 10, 0);
        periods.columns.addRange(
                Ui.col("PeriodNo", "期間", 60, true),
                Ui.col("Range", "対象期間", 200),
                Ui.col("Status", "状態", 90),
                Ui.col("ClosedAt", "締め日時", 140));
        periods.onSelectionChanged(this::runChecks);
        periodCard.add(periods);

        var checkCard = Ui.card("締め前チェック");
        checkCard.dock(Dock.FILL);
        checks.columns.addRange(
                Ui.col("Level", "区分", 70),
                Ui.col("Title", "項目", 160),
                Ui.col("Detail", "内容", 460));
        checkCard.add(checks);

        split.add(periodCard);
        split.add(checkCard);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var closeBtn = Ui.primaryButton("この期間を締める", 150);
        closeBtn.addActionListener(e -> closeMonthly());

        var reopenBtn = Ui.normalButton("締めを解除", 110);
        reopenBtn.addActionListener(e -> reopenMonthly());

        var recheckBtn = Ui.normalButton("再チェック", 110);
        recheckBtn.addActionListener(e -> runChecks());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(closeBtn, reopenBtn, recheckBtn);
        bottom.add(flow);

        page.add(split);
        page.add(bottom);
        page.add(top);
        return page;
    }

    /*================================================================
     * 決算タブ
     *==============================================================*/

    private WPanel buildYearTab() {
        var page = new WPanel().back(Ui.Surface).padding(10);

        var top = filterPanel(120);

        Win.add(top, Ui.caption("対象年度"), 14, 14);
        Win.add(top, closeYear, 80, 10);
        closeYear.onSelectedIndexChanged(this::runYearChecks);

        yearInfo.setText(Ui.toHtml(
                "決算確定では次の処理を行います。\n" +
                "  1. 損益振替仕訳 (収益・費用 → 損益 → 繰越利益剰余金) を作成し転記します。\n" +
                "  2. 次年度を作成し、貸借対照表科目の残高を次年度の期首残高として繰り越します。\n" +
                "  3. 会計年度を「決算済」にします。以後、その年度の仕訳は登録・変更できません。", 0)
                .replace("  ", "&nbsp;&nbsp;"));
        /* C# は 900x60。Java は行の間隔が広く 4 行目が欠けるので、パネルに収まる 70 にする */
        Win.add(top, yearInfo, 14, 46, 900, 70);

        var card = Ui.card("決算前チェック");
        card.dock(Dock.FILL);
        Win.margin(card, 0, 8, 0, 0);
        yearChecks.columns.addRange(
                Ui.col("Level", "区分", 70),
                Ui.col("Title", "項目", 180),
                Ui.col("Detail", "内容", 700));
        card.add(yearChecks);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var closeBtn = Ui.dangerButton("決算を確定する", 150);
        closeBtn.addActionListener(e -> closeFiscalYear());

        var recheckBtn = Ui.normalButton("再チェック", 110);
        recheckBtn.addActionListener(e -> runYearChecks());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(closeBtn, recheckBtn);
        bottom.add(flow);

        page.add(card);
        page.add(bottom);
        page.add(top);
        return page;
    }

    /*================================================================
     * 期首残高タブ
     *==============================================================*/

    private WPanel buildOpeningTab() {
        var page = new WPanel().back(Ui.Surface).padding(10);

        var top = filterPanel(50);
        Win.add(top, Ui.caption("会計年度"), 14, 14);
        Win.add(top, obYear, 80, 10);
        obYear.onSelectedIndexChanged(this::loadOpening);

        Win.add(top, obSummary, 240, 16);

        var card = Ui.card("期首残高 (前期繰越)");
        card.dock(Dock.FILL);
        Win.margin(card, 0, 8, 0, 0);
        opening.columns.addRange(
                Ui.col("AccountCode", "コード", 80),
                Ui.col("AccountName", "勘定科目", 220),
                Ui.col("DeptCode", "部門", 100),
                Ui.moneyCol("Debit", "借方", 150),
                Ui.moneyCol("Credit", "貸方", 150));
        card.add(opening);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);
        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> {
            if (opening.rows.count() == 0) {
                Ui.warn(this, "出力する内容がありません。");
                return;
            }
            var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                    "期首残高_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv",
                    session.settings.exportFolder);
            if (path == null) return;
            if (tryRun(() -> Ui.exportGridToCsv(opening, path)))
                Ui.info(this, "出力しました。\n" + path);
        });
        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.add(csv);
        bottom.add(flow);

        page.add(card);
        page.add(bottom);
        page.add(top);
        return page;
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        var years = session.master.listFiscalYears();

        fillYearCombo(year, years);
        fillYearCombo(closeYear, years);
        fillYearCombo(obYear, years);

        loadPeriods();
        runYearChecks();
        loadOpening();
    }

    private void fillYearCombo(ComboBox combo, List<FiscalYear> years) {
        var selected = combo.getSelectedItem() instanceof FiscalYear fy ? fy.year : session.currentFiscalYear();

        combo.clearItems();
        combo.addItems(years);

        var idx = TrialBalanceView.indexOfYear(years, selected);
        if (combo.itemCount() > 0)
            combo.setSelectedIndex(idx >= 0 ? idx : combo.itemCount() - 1);
    }

    private void loadPeriods() {
        if (!(year.getSelectedItem() instanceof FiscalYear fy)) return;

        var list = session.master.listPeriods(fy.year);

        periods.rows.clear();
        for (var p : list) {
            var i = periods.rows.add(
                    p.periodNo == 13 ? "決算" : String.valueOf(p.periodNo),
                    Fmt.d(p.startDate, "yyyy/MM/dd") + " 〜 " + Fmt.d(p.endDate, "yyyy/MM/dd"),
                    p.isClosed() ? "締め済み" : "オープン",
                    p.closedAt == null ? "" : Fmt.d(p.closedAt, "yyyy/MM/dd HH:mm"));
            periods.rows.get(i).tag = p;
            periods.rows.get(i).cells("Status").style().foreColor = p.isClosed() ? Ui.TextSub : Ui.Accent;
        }

        // 最初のオープン期間を選択する
        for (var row : periods.rows) {
            if (row.tag instanceof FiscalPeriod p && !p.isClosed() && p.periodNo <= 12) {
                periods.setCurrentCell(row.cells(0));
                break;
            }
        }
        periods.refresh();

        runChecks();
    }

    private void runChecks() {
        checks.rows.clear();
        if (!(year.getSelectedItem() instanceof FiscalYear fy)) return;
        var cur = periods.getCurrentRow();
        if (cur == null || !(cur.tag instanceof FiscalPeriod period)) return;

        List<ClosingCheck> list;
        try {
            list = session.closing.checkMonthlyClosing(fy.year, period.periodNo);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        for (var c : list) {
            var i = checks.rows.add(c.level(), c.title, c.detail);
            checks.rows.get(i).defaultCellStyle.foreColor = c.isBlocking ? Ui.Danger : Ui.TextMain;
        }

        if (list.isEmpty())
            checks.rows.add("確認", "問題なし", "締め処理を実行できます。");
        checks.refresh();
    }

    private void closeMonthly() {
        if (!(year.getSelectedItem() instanceof FiscalYear fy)) return;
        var cur = periods.getCurrentRow();
        if (cur == null || !(cur.tag instanceof FiscalPeriod period)) {
            Ui.warn(this, "締める会計期間を選択してください。");
            return;
        }

        if (!Ui.confirm(this,
                period.displayName() + " を締めます。\n\n" +
                "締めた後は、この期間の日付で仕訳を登録・変更できなくなります。\n" +
                "よろしいですか?", "月次締め")) return;

        if (!tryRun(() -> session.closing.closeMonthly(session.currentUser(), fy.year, period.periodNo))) return;

        Ui.info(this, period.displayName() + " を締めました。");
        loadPeriods();
    }

    private void reopenMonthly() {
        if (!(year.getSelectedItem() instanceof FiscalYear fy)) return;
        var cur = periods.getCurrentRow();
        if (cur == null || !(cur.tag instanceof FiscalPeriod period)) {
            Ui.warn(this, "対象の会計期間を選択してください。");
            return;
        }

        if (!period.isClosed()) {
            Ui.warn(this, "この期間は締められていません。");
            return;
        }

        var dlg = new CommentForm("締め解除",
                period.displayName() + " の締めを解除します。\n\n解除の理由を入力してください。(監査ログに記録されます)",
                true, "解除する");
        if (dlg.showDialog(this) != DialogResult.OK) return;

        reopenMonthly(fy, period, dlg.comment());
    }

    /** 締め解除の本体 (理由を入れた後の部分。テストからも呼ぶ)。 */
    void reopenMonthly(FiscalYear fy, FiscalPeriod period, String reason) {
        if (!tryRun(() -> session.closing.reopenMonthly(session.currentUser(), fy.year, period.periodNo, reason))) return;

        Ui.info(this, period.displayName() + " の締めを解除しました。");
        loadPeriods();
    }

    /*================================================================
     * 決算
     *==============================================================*/

    private void runYearChecks() {
        yearChecks.rows.clear();
        if (!(closeYear.getSelectedItem() instanceof FiscalYear fy)) return;

        List<ClosingCheck> list;
        try {
            list = session.closing.checkYearClosing(fy.year);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        for (var c : list) {
            var i = yearChecks.rows.add(c.level(), c.title, c.detail);
            yearChecks.rows.get(i).defaultCellStyle.foreColor = c.isBlocking ? Ui.Danger : Ui.TextMain;
        }
        yearChecks.refresh();
    }

    private void closeFiscalYear() {
        if (!(closeYear.getSelectedItem() instanceof FiscalYear fy)) return;

        var blocking = session.closing.checkYearClosing(fy.year).stream().filter(c -> c.isBlocking).toList();
        if (!blocking.isEmpty()) {
            Ui.warn(this, "決算を確定できません。\n\n" +
                    blocking.stream().map(c -> "・" + c.title + " : " + c.detail).collect(Collectors.joining("\n")));
            return;
        }

        var netIncome = session.report.getNetIncome(fy.year, 13);

        if (!Ui.confirm(this,
                fy.year + "年度 (" + Fmt.d(fy.startDate, "yyyy/MM/dd") + " 〜 " + Fmt.d(fy.endDate, "yyyy/MM/dd") + ") の決算を確定します。\n\n" +
                "当期純利益 : " + Ui.yen(netIncome) + " 円\n\n" +
                "・損益振替仕訳を作成して転記します\n" +
                "・" + (fy.year + 1) + "年度の期首残高を作成します\n" +
                "・この年度の仕訳は以後変更できなくなります\n\n" +
                "実行してよろしいですか?", "決算確定")) return;

        var result = new ClosingService.CloseResult[] {new ClosingService.CloseResult(0, 0)};
        if (!tryRun(() -> result[0] = session.closing.closeFiscalYear(session.currentUser(), fy.year))) return;

        session.reloadConfig();

        Ui.info(this,
                fy.year + "年度の決算を確定しました。\n\n" +
                "損益振替仕訳ID : " + result[0].transferJournalId() + "\n" +
                "次年度 : " + result[0].nextFiscalYear() + "年度 (期首残高を作成しました)");

        reloadData();
    }

    private void loadOpening() {
        opening.rows.clear();
        if (!(obYear.getSelectedItem() instanceof FiscalYear fy)) return;

        List<OpeningBalance> rows;
        try {
            rows = session.closing.getOpeningBalances(fy.year);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        for (var b : rows)
            opening.rows.add(b.accountCode, b.accountName != null ? b.accountName : "", b.deptCode, b.debitAmount, b.creditAmount);

        var dr = Dec.sum(rows, b -> b.debitAmount);
        var cr = Dec.sum(rows, b -> b.creditAmount);

        if (!rows.isEmpty()) {
            var i = opening.rows.add("", "合計", "", dr, cr);
            opening.rows.get(i).defaultCellStyle.font = Ui.FontBold;
            opening.rows.get(i).defaultCellStyle.backColor = Ui.PrimaryLight;
            opening.rows.get(i).defaultCellStyle.selectionBackColor = Ui.PrimaryLight;
        }

        var same = dr.compareTo(cr) == 0;
        obSummary.setText(same
                ? "貸借一致  " + Fmt.n0(dr) + " 円   (" + rows.size() + " 件)"
                : "※ 貸借不一致  借方 " + Fmt.n0(dr) + " 円 / 貸方 " + Fmt.n0(cr) + " 円");
        obSummary.setForeground(same ? Ui.Accent : Ui.Danger);
        opening.refresh();
    }

    /*--- テスト用 ---*/

    JTabbedPane tabs() {
        return tabs;
    }

    DataGridView periodsGrid() {
        return periods;
    }

    DataGridView checksGrid() {
        return checks;
    }

    DataGridView yearChecksGrid() {
        return yearChecks;
    }

    DataGridView openingGrid() {
        return opening;
    }

    /** 月次締めのボタン (確認は Ui.testConfirmAnswer で答える)。 */
    void clickCloseMonthly() {
        closeMonthly();
    }

    void clickCloseFiscalYear() {
        closeFiscalYear();
    }

    /** 対象年度を選ぶ (決算・期首残高・月次のすべて)。 */
    void selectYear(int fiscalYear) {
        for (var c : new ComboBox[] {year, closeYear, obYear}) {
            for (var i = 0; i < c.itemCount(); i++) {
                if (c.getItemAt(i) instanceof FiscalYear fy && fy.year == fiscalYear) {
                    c.setSelectedIndex(i);
                    break;
                }
            }
        }
    }
}
