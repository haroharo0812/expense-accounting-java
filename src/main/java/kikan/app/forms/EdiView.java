package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.EdiCodes;
import kikan.core.models.EdiInterface;
import kikan.core.models.EdiJobLog;
import kikan.core.models.EdiLogFilter;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import java.awt.Color;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * EDI 連携。取引先とのファイル連携の設定と、実行ログを 1 画面で扱う。
 * スケジュール実行はアプリ起動中の定期実行と、コンソール版 (タスクスケジューラ) の両方から行える。
 */
public final class EdiView extends ViewBase {
    private final JTabbedPane tabs = new JTabbedPane();

    /*--- 連携設定 ---*/
    private final DataGridView interfaces = Ui.grid();
    private final JLabel interfaceSummary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private List<EdiInterface> defs = new ArrayList<>();

    /*--- 実行ログ ---*/
    private final DataGridView jobs = Ui.grid();
    private final ComboBox logInterface = Ui.combo(220);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final JCheckBox failureOnly = new JCheckBox("失敗・一部エラーのみ");
    private final JLabel logSummary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private List<EdiJobLog> jobRows = new ArrayList<>();

    public EdiView(Session session) {
        super(session);

        var header = Ui.pageHeader("EDI 連携",
                "取引先とのファイル連携を設定します。ファイル形式・取得方法・レイアウト・スケジュールを定義し、取得 → 読込 → 転記まで自動で行います。失敗した場合は指定のメールアドレスへ通知します。");

        tabs.setFont(Ui.FontBase);
        Win.dock(tabs, Dock.FILL);
        failureOnly.setFont(Ui.FontBase);
        failureOnly.setOpaque(false);

        tabs.addTab("連携設定", buildInterfaceTab());
        tabs.addTab("実行ログ", buildLogTab());
        tabs.addChangeListener(e -> {
            if (tabs.getSelectedIndex() == 1) reloadJobs();
        });

        add(tabs);
        add(header);
    }

    /*================================================================
     * 連携設定
     *==============================================================*/

    private WPanel buildInterfaceTab() {
        var page = new WPanel().back(Ui.Surface).padding(10);

        var card = Ui.card();
        Win.dock(card, Dock.FILL);
        interfaces.columns.addRange(
                Ui.col("Code", "連携コード", 120),
                Ui.col("Name", "連携名", 200),
                Ui.col("DataType", "データ種別", 150),
                Ui.col("Partner", "取引先", 150),
                Ui.col("Format", "形式", 100),
                Ui.col("Source", "取得方法", 170),
                Ui.col("Path", "取得元", 260),
                Ui.col("Schedule", "スケジュール", 120),
                Ui.col("Fields", "項目数", 66, true),
                Ui.col("LastRun", "前回実行", 130),
                Ui.col("LastStatus", "前回結果", 90),
                Ui.col("Active", "状態", 70));
        interfaces.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) editInterface();
        });
        card.add(interfaces);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("連携を追加", 120);
        newBtn.addActionListener(e -> newInterface());

        var editBtn = Ui.normalButton("編集", 80);
        editBtn.addActionListener(e -> editInterface());

        var runBtn = Ui.normalButton("今すぐ実行", 110);
        runBtn.addActionListener(e -> runNow());

        var runDueBtn = Ui.normalButton("予定分をまとめて実行", 170);
        runDueBtn.addActionListener(e -> runDue());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> deleteInterface());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, editBtn, runBtn, runDueBtn, deleteBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(420).back(Ui.Surface);
        Win.add(right, interfaceSummary, 0, 16);

        bottom.add(flow);
        bottom.add(right);

        page.add(card);
        page.add(bottom);
        return page;
    }

    /*================================================================
     * 実行ログ
     *==============================================================*/

    private WPanel buildLogTab() {
        var page = new WPanel().back(Ui.Surface).padding(10);

        var filter = new WPanel().dock(Dock.TOP).height(54).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        Win.add(filter, Ui.caption("連携"), x, 14); x += 40;
        Win.add(filter, logInterface, x, 10); x += 232;

        Win.add(filter, Ui.caption("実行日"), x, 14); x += 52;
        from.setValue(LocalDate.now().plusMonths(-1));
        Win.add(filter, from, x, 10); x += 138;
        Win.add(filter, Ui.value("〜"), x, 14); x += 22;
        to.setValue(LocalDate.now());
        Win.add(filter, to, x, 10); x += 142;

        Win.add(filter, failureOnly, x, 14); x += 160;

        var search = Ui.primaryButton("検索", 80);
        Win.add(filter, search, x, 9);
        search.addActionListener(e -> reloadJobs());

        var card = Ui.card();
        Win.dock(card, Dock.FILL);
        jobs.columns.addRange(
                Ui.col("StartedAt", "実行日時", 140),
                Ui.col("Interface", "連携", 200),
                Ui.col("Trigger", "契機", 90),
                Ui.col("Status", "結果", 90),
                Ui.col("Files", "ファイル", 76, true),
                Ui.col("Records", "行数", 70, true),
                Ui.col("Success", "取込", 70, true),
                Ui.col("Errors", "エラー", 70, true),
                Ui.col("Duration", "所要", 76),
                Ui.col("Message", "メッセージ", 330));
        jobs.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) openJob();
        });
        card.add(jobs);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var detailBtn = Ui.primaryButton("詳細表示", 110);
        detailBtn.addActionListener(e -> openJob());

        var refreshBtn = Ui.normalButton("再読み込み", 110);
        refreshBtn.addActionListener(e -> reloadJobs());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(detailBtn, refreshBtn, csvBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(380).back(Ui.Surface);
        Win.add(right, logSummary, 0, 16);

        bottom.add(flow);
        bottom.add(right);

        page.add(card);
        page.add(bottom);
        page.add(filter);
        return page;
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        reloadInterfaces();
        if (tabs.getSelectedIndex() == 1) reloadJobs();
    }

    private void reloadInterfaces() {
        defs = session.edi.listInterfaces(false, true);

        interfaces.rows.clear();
        for (var d : defs) {
            var i = interfaces.rows.add(
                    d.interfaceCode, d.interfaceName, d.dataTypeName(), d.partnerName != null ? d.partnerName : "(すべて)",
                    d.fileFormat + " / " + d.fileEncoding, d.sourceTypeName(),
                    d.sourcePath + "\\" + d.filePattern, d.scheduleText(), d.fields.size(),
                    d.lastRunAt != null ? Fmt.d(d.lastRunAt, "yyyy/MM/dd HH:mm") : "", d.lastStatusName(),
                    d.isActive ? "有効" : "無効");
            interfaces.rows.get(i).tag = d.interfaceCode;

            interfaces.rows.get(i).cells("LastStatus").style().foreColor = statusColor(d.lastStatus);
            if (!d.isActive) interfaces.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;

            // 拡張枠 (未実装の取得方法・送信) は色を落として区別する
            if (d.unsupported() != null)
                interfaces.rows.get(i).cells("Source").style().foreColor = Ui.Warning;
        }
        interfaces.refresh();

        var active = defs.stream().filter(d -> d.isActive).count();
        var scheduled = defs.stream().filter(d -> d.isActive && !EdiCodes.ScheduleManual.equals(d.scheduleType)).count();
        interfaceSummary.setText(defs.size() + " 件 (有効 " + active + " / スケジュール実行 " + scheduled + ")"
                + (session.mail.isConfigured() ? "   メール通知 : 設定済" : "   メール通知 : 未設定 (通知はログに残ります)"));
        interfaceSummary.setForeground(session.mail.isConfigured() ? Ui.TextSub : Ui.Warning);

        if (logInterface.getItemCount() == 0) {
            logInterface.addItems("すべて");
            for (var d : defs) logInterface.addItems(d);
            logInterface.setSelectedIndex(0);
        }
    }

    private static Color statusColor(String status) {
        if (status == null) return Ui.TextMain;
        return switch (status) {
            case EdiCodes.StatusSuccess -> Ui.Accent;
            case EdiCodes.StatusPartial -> Ui.Warning;
            case EdiCodes.StatusFailed -> Ui.Danger;
            default -> Ui.TextMain;
        };
    }

    private void reloadJobs() {
        var f = new EdiLogFilter();
        f.from = from.getValue();
        f.to = to.getValue();
        f.interfaceCode = logInterface.getSelectedItem() instanceof EdiInterface d ? d.interfaceCode : null;
        f.failureOnly = failureOnly.isSelected();
        jobRows = session.edi.searchJobs(f);

        jobs.rows.clear();
        for (var j : jobRows) {
            var i = jobs.rows.add(
                    Fmt.d(j.startedAt, "yyyy/MM/dd HH:mm"), j.interfaceName != null ? j.interfaceName : j.interfaceCode,
                    j.triggeredByName(), j.statusName(), j.fileCount, j.recordCount, j.successCount, j.errorCount,
                    j.durationText(), j.message != null ? j.message : "");
            jobs.rows.get(i).tag = j.jobLogId;

            jobs.rows.get(i).cells("Status").style().foreColor = statusColor(j.status);
        }
        jobs.refresh();

        var failed = jobRows.stream().filter(EdiJobLog::isFailure).count();
        logSummary.setText(jobRows.size() + " 件   失敗・一部エラー " + failed + " 件"
                + "   取込 " + jobRows.stream().mapToInt(j -> j.successCount).sum() + " 件 / エラー "
                + jobRows.stream().mapToInt(j -> j.errorCount).sum() + " 件");
        logSummary.setForeground(failed > 0 ? Ui.Danger : Ui.TextSub);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private EdiInterface selectedInterface() {
        if (!(interfaces.currentTag() instanceof String code)) {
            Ui.warn(this, "対象の連携を選択してください。");
            return null;
        }
        return defs.stream().filter(d -> d.interfaceCode.equals(code)).findFirst().orElse(null);
    }

    private void newInterface() {
        run(() -> {
            var def = new EdiInterface();
            def.direction = EdiCodes.Inbound;
            def.dataType = EdiCodes.DataPurchaseOrder;
            def.runAsUserId = session.currentUser().userId;
            def.displayOrder = (defs.size() + 1) * 10;

            var f = new EdiInterfaceEditForm(session, def, true);
            if (f.showDialog(this) == DialogResult.OK) reloadInterfaces();
        });
    }

    private void editInterface() {
        var d = selectedInterface();
        if (d == null) return;

        run(() -> {
            var full = session.edi.getInterface(d.interfaceCode);
            if (full == null) return;

            var f = new EdiInterfaceEditForm(session, full, false);
            if (f.showDialog(this) == DialogResult.OK) reloadInterfaces();
        });
    }

    private void deleteInterface() {
        var d = selectedInterface();
        if (d == null) return;
        if (!Ui.confirm(this, d.interfaceCode + " " + d.interfaceName + "\n\nこの連携設定を削除しますか?")) return;

        if (tryRun(() -> session.edi.deleteInterface(session.currentUser(), d.interfaceCode)))
            reloadInterfaces();
    }

    private void runNow() {
        var d = selectedInterface();
        if (d == null) return;

        var reason = d.unsupported();
        if (reason != null) {
            Ui.warn(this, reason);
            return;
        }

        if (!Ui.confirm(this,
                d.interfaceCode + " " + d.interfaceName + "\n\n"
                + "取得元 : " + d.sourcePath + "\\" + d.filePattern + "\n"
                + "処理   : " + d.dataTypeName() + "\n\n今すぐ実行しますか?")) {
            return;
        }

        try {
            var job = Ui.busyResult(this, () -> session.edi.runNow(session.currentUser(), d.interfaceCode));
            showResult(List.of(job));
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }

        reloadInterfaces();
        if (tabs.getSelectedIndex() == 1) reloadJobs();
    }

    /** スケジュールが来ているものをまとめて実行する (アプリ起動中の手動トリガー)。 */
    private void runDue() {
        try {
            var list = Ui.busyResult(this, () -> session.edi.runDue());

            if (list.isEmpty()) {
                Ui.info(this, "実行予定の連携はありませんでした。");
                return;
            }

            showResult(list);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }

        reloadInterfaces();
        if (tabs.getSelectedIndex() == 1) reloadJobs();
    }

    private void showResult(List<EdiJobLog> list) {
        var text = list.stream()
                .map(j -> java.util.Objects.toString(j.interfaceName, "") + " : " + j.statusName() + " / " + java.util.Objects.toString(j.message, ""))
                .collect(Collectors.joining("\n"));

        if (list.stream().anyMatch(EdiJobLog::isFailure)) {
            Ui.warn(this, text + "\n\n詳細は「実行ログ」タブで確認できます。", "実行結果");
            tabs.setSelectedIndex(1);
        } else {
            Ui.info(this, text, "実行結果");
        }
    }

    private void openJob() {
        if (!(jobs.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の実行ログを選択してください。");
            return;
        }

        run(() -> {
            var f = new EdiJobDetailForm(session, id);
            f.showDialog(this);
        });
    }

    private void exportCsv() {
        if (jobs.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "EDI実行ログ_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(jobs, path)))
            Ui.info(this, "出力しました。\n" + path);
    }

    /*--- テスト用 (ボタンの処理を外から呼ぶ) ---*/

    /** 一覧の行を選ぶ (テスト用)。 */
    void selectInterfaceRow(String code) {
        for (var r : interfaces.rows) {
            if (code.equals(r.tag)) {
                interfaces.selectRow(r.index());
                return;
            }
        }
    }

    /** [今すぐ実行] (テスト用)。 */
    void clickRunNow() {
        runNow();
    }

    /** [実行ログ] タブへ切り替える (テスト用)。 */
    void showLogTab() {
        tabs.setSelectedIndex(1);
    }

    JTabbedPane tabs() {
        return tabs;
    }

    DataGridView interfacesGrid() {
        return interfaces;
    }

    DataGridView jobsGrid() {
        return jobs;
    }
}
