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
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.DbGrowthResult;
import kikan.core.models.DbSnapshot;
import kikan.core.models.SizeText;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * データベース使用状況。
 *
 * いまの値を見るだけなら「テーブル負荷状況」で足りる。
 * この画面は<b>記録を残して、いつからどれだけ増えたか</b>を見るためのもの。
 *
 * 記録が要る理由は 2 つ。
 *   ・読み書きの回数はデータベースが閉じると 0 に戻る
 *     (AUTO_CLOSE が有効だと、最後の接続が切れた時点で消える)
 *   ・行数と大きさは「いまいくつか」しか分からず、増え方が分からない
 *
 * 2 つの記録を選ぶと差が出る。読み書きの回数が途中で 0 に戻っていたら
 * それと分かるように印を付ける。
 */
public final class DbUsageView extends ViewBase {
    private final DataGridView snapshots = Ui.grid();
    private final DataGridView growth = Ui.grid();
    private final DataGridView files = Ui.grid();
    private final ChartPanel chart = new ChartPanel();

    private final ComboBox from = Ui.combo(230);
    private final ComboBox to = Ui.combo(230);
    private final TextBox note = Ui.text(240);

    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel forecast = Ui.label("", Ui.FontBase, Ui.TextSub);

    private WPanel top;

    private List<DbSnapshot> rows = new ArrayList<>();

    public DbUsageView(Session session) {
        super(session);
        var header = Ui.pageHeader("データベース使用状況",
                "使用状況を記録して残します。2 つの記録を選ぶと、その間にどれだけ増えたかが分かります。");

        Win.dock(chart, Dock.FILL);
        chart.kind = ChartKind.Line;

        /*--- 操作 ---*/
        var take = Ui.primaryButton("いま記録する", 130);
        take.addActionListener(e -> take());

        var compare = Ui.normalButton("比べる", 100);
        compare.addActionListener(e -> compare());

        var delete = Ui.normalButton("記録を消す", 110);
        delete.addActionListener(e -> deleteSelected());

        var csv = Ui.normalButton("CSV 出力", 100);
        csv.addActionListener(e -> exportCsv());

        var bar = new WPanel().dock(Dock.TOP).height(48).back(Color.WHITE).padding(0, 8, 0, 0);
        var flow = new FlowPanel().back(Color.WHITE);
        flow.addAll(label("メモ"), note, take, label("　比べる"), from, label("→"), to, compare, delete, csv);
        bar.add(flow);

        var right = new WPanel().dock(Dock.RIGHT).width(380).back(Color.WHITE);
        Win.add(right, summary, 0, 4);
        Win.add(right, forecast, 0, 24);
        bar.add(right);
        /* C# 版の不具合を修正: 幅が足りないと右の集計が最後のボタンに重なっていた。狭いときは下の段へ移す */
        relayouts.add(G9bLayout.responsiveBar(bar, flow, right, 48, 380, 46, 8));

        /*--- 記録の一覧 ---*/
        snapshots.columns.addRange(
                Ui.col("No", "記録番号", 130),
                Ui.col("At", "日時", 140),
                Ui.col("By", "取り方", 70),
                Ui.col("Tables", "表", 50, true),
                Ui.col("Rows", "行数", 110, true, "#,##0"),
                Ui.col("Total", "テーブル合計", 110, true),
                Ui.col("Data", "データファイル", 130, true),
                Ui.col("DataUsed", "うち使用", 150, true),
                Ui.col("Free", "空き", 100, true),
                Ui.col("Log", "ログファイル", 140, true),
                Ui.col("Reads", "読み取り", 100, true, "#,##0"),
                Ui.col("Writes", "更新", 100, true, "#,##0"),
                Ui.col("User", "実行者", 100),
                Ui.col("Note", "メモ", 220));

        var listCard = Ui.card("記録の一覧 (新しい順)");
        Win.dock(listCard, Dock.FILL);
        listCard.add(snapshots);

        chart.title = "テーブル合計の推移";
        chart.valueSuffix = "MB";
        chart.showLegend = true;

        var chartCard = Ui.card("推移");
        Win.dock(chartCard, Dock.RIGHT);
        Win.width(chartCard, 460);
        chartCard.add(chart);

        top = new WPanel().dock(Dock.TOP).height(260).back(Ui.Surface);
        top.add(listCard);
        top.add(chartCard);

        /*--- 差 ---*/
        growth.columns.addRange(
                Ui.col("Category", "区分", 90),
                Ui.col("Feature", "機能", 180),
                Ui.col("Role", "内容", 220),
                Ui.col("FromRows", "前の行数", 110, true, "#,##0"),
                Ui.col("ToRows", "後の行数", 110, true, "#,##0"),
                Ui.col("RowDelta", "増えた行数", 110, true, "#,##0;△#,##0"),
                Ui.col("RowPercent", "増加率", 80, true),
                Ui.col("KbDelta", "増えた大きさ", 120, true),
                Ui.col("Reads", "期間中の読み取り", 130, true, "#,##0"),
                Ui.col("Writes", "期間中の更新", 120, true, "#,##0"),
                Ui.col("Reset", "注記", 220));

        /*--- ファイル ---*/
        files.columns.addRange(
                Ui.col("Name", "ファイル", 200),
                Ui.col("Type", "種類", 80),
                Ui.col("Size", "確保済み", 110, true),
                Ui.col("Used", "使用", 110, true),
                Ui.col("Free", "空き", 110, true),
                Ui.col("Max", "上限", 110, true),
                Ui.col("Path", "場所", 520));

        var tabs = new JTabbedPane();
        Win.dock(tabs, Dock.FILL);
        tabs.setFont(Ui.FontBase);
        tabs.addTab("2 つの記録の差", tab(growth));
        tabs.addTab("いまのファイル", tab(files));

        var bottom = Ui.card();
        Win.dock(bottom, Dock.FILL);
        bottom.add(tabs);

        add(bottom);
        add(top);
        add(bar);
        add(header);
    }

    private static WPanel tab(JComponent content) {
        var page = new WPanel().back(Color.WHITE).padding(8, 8, 8, 8);
        Win.dock(content, Dock.FILL);
        page.add(content);
        return page;
    }

    /** 幅に合わせて組み替える処理 (doLayout の前に呼ぶ)。 */
    private final java.util.List<java.util.function.IntConsumer> relayouts = new java.util.ArrayList<>();

    @Override
    public void doLayout() {
        var in = getInsets();
        if (relayouts != null) for (var r : relayouts) r.accept(getWidth() - in.left - in.right);
        /* 高さが足りないとき (メイン画面が最小のとき) は、上の段を縮めて下の一覧が見えるようにする */
        if (relayouts != null) {
            int h = getHeight() - in.top - in.bottom;
            G9bLayout.setHeight(top, G9bLayout.scale(h, 578, 220, 828, 260));
        }
        super.doLayout();
    }

    private static JLabel label(String text) {
        var l = Ui.label(text, Ui.FontBase, Ui.TextSub);
        Win.margin(l, 8, 9, 4, 0);
        return l;
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        run(() -> rows = session.dbStat.listSnapshots());

        fillSnapshots();
        fillFiles();
        fillChoices();
        fillChart();

        var latest = rows.isEmpty() ? null : rows.get(0);
        summary.setText(latest == null
                ? "まだ記録がありません。[いま記録する] を押してください。"
                : "最新 " + Fmt.d(latest.takenAt, "yyyy/MM/dd HH:mm") + " ／ "
                  + Fmt.n0(latest.totalRows) + " 行 ／ " + Ui.size(latest.totalKb)
                  + " ／ 記録 " + rows.size() + " 件");

        forecast.setText(forecast());

        /* 開いた時点で、いちばん古い記録と最新の記録の差を出しておく。
           いちばん見たいのがそこなので、押させる手間を省く。
           比べた結果は _forecast に上書きするので、最後に呼ぶ */
        if (rows.size() >= 2) compare();
    }

    /** いちばん古い記録と最新の記録から、増え方をひとこと。 */
    private String forecast() {
        if (rows.size() < 2) return "記録が 2 件以上あると、増え方を出します。";

        var toS = rows.get(0);
        var fromS = rows.get(rows.size() - 1);
        var days = (int) Math.max(0, ChronoUnit.DAYS.between(fromS.takenAt.toLocalDate(), toS.takenAt.toLocalDate()));
        if (days <= 0) return "同じ日の記録しかないため、増え方はまだ出せません。";

        var perDay = Dec.div(BigDecimal.valueOf(toS.totalKb - fromS.totalKb), days);
        if (perDay.signum() <= 0) return "この " + days + " 日で、テーブルの合計は増えていません。";

        var until = Dec.div(BigDecimal.valueOf(toS.dataFreeKb()), perDay);
        return "この " + days + " 日で 1 日あたり " + Ui.size(perDay.longValue()) + " 増えています"
                + " (いまの空きだと約 " + Fmt.n0(until.intValue()) + " 日ぶん)";
    }

    private void fillSnapshots() {
        snapshots.rows.clear();

        for (var s : rows) {
            Ui.addRow(snapshots,
                    s.snapshotNo,
                    Fmt.d(s.takenAt, "yyyy/MM/dd HH:mm"),
                    s.takenByName(),
                    s.tableCount,
                    s.totalRows,
                    Ui.size(s.totalKb),
                    Ui.size(s.dataSizeKb),
                    Ui.size(s.dataUsedKb) + " (" + Fmt.n(s.dataUsedPercent(), "0.0") + "%)",
                    Ui.size(s.dataFreeKb()),
                    Ui.size(s.logSizeKb) + " (" + Fmt.n(s.logUsedPercent(), "0.0") + "%)",
                    s.statsAvailable ? s.totalReads : 0L,
                    s.statsAvailable ? s.totalWrites : 0L,
                    s.takenByUserName != null ? s.takenByUserName : "",
                    s.note != null ? s.note : "");
        }
        snapshots.refresh();
    }

    private void fillFiles() {
        files.rows.clear();

        for (var f : session.dbStat.files()) {
            Ui.addRow(files,
                    f.name,
                    f.typeDesc.equals("LOG") ? "ログ" : "データ",
                    Ui.size(f.sizeKb),
                    Ui.size(f.usedKb),
                    Ui.size(f.freeKb()),
                    f.unlimited() ? "無制限" : Ui.size(f.maxSizeKb),
                    f.physicalName);
        }
        files.refresh();
    }

    private void fillChoices() {
        var oldFrom = from.getSelectedIndex();
        var oldTo = to.getSelectedIndex();

        from.clearItems();
        to.clearItems();

        for (var s : rows) {
            var label = Fmt.d(s.takenAt, "yyyy/MM/dd HH:mm") + "  " + s.snapshotNo;
            from.addItems(label);
            to.addItems(label);
        }

        if (rows.size() >= 2) {
            /* 既定は「いちばん古い → 最新」。いちばん知りたいのがそこなので */
            from.setSelectedIndex(oldFrom >= 0 && oldFrom < rows.size() ? oldFrom : rows.size() - 1);
            to.setSelectedIndex(oldTo >= 0 && oldTo < rows.size() ? oldTo : 0);
        }
    }

    private void fillChart() {
        /* 記録は新しい順に並んでいるので、グラフは古い順に直す */
        var reversed = new ArrayList<>(rows);
        java.util.Collections.reverse(reversed);
        var ordered = reversed.subList(Math.max(0, reversed.size() - 24), reversed.size());

        if (ordered.isEmpty()) {
            chart.clear();
            return;
        }

        var total = new ChartSeries("テーブル合計", ChartPanel.paletteAt(0),
                ordered.stream().map(s -> Dec.round(Dec.div(BigDecimal.valueOf(s.totalKb), 1024), 1)).toList());
        total.asLine = true;
        var data = new ChartSeries("データファイル", ChartPanel.paletteAt(1),
                ordered.stream().map(s -> Dec.round(Dec.div(BigDecimal.valueOf(s.dataSizeKb), 1024), 1)).toList());
        data.asLine = true;

        chart.setData(ordered.stream().map(s -> Fmt.d(s.takenAt, "MM/dd")).toList(), total, data);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void take() {
        if (!tryRun(() -> session.dbStat.take(session.currentUser(), note.getText()))) return;

        note.setText("");
        reloadData();
    }

    private void compare() {
        if (from.getSelectedIndex() < 0 || to.getSelectedIndex() < 0) {
            Ui.info(this, "比べる 2 つの記録を選んでください。");
            return;
        }

        if (from.getSelectedIndex() == to.getSelectedIndex()) {
            Ui.info(this, "同じ記録どうしは比べられません。");
            return;
        }

        DbGrowthResult[] result = {null};
        if (!tryRun(() -> result[0] = session.dbStat.compare(
                rows.get(from.getSelectedIndex()).snapshotId, rows.get(to.getSelectedIndex()).snapshotId))) return;

        fillGrowth(result[0]);
    }

    /** C# の書式 "+#,##0;△#,##0;±0"。 */
    private static String signed(long v) {
        return v > 0 ? "+" + Fmt.n0(v) : v < 0 ? "△" + Fmt.n0(Math.abs(v)) : "±0";
    }

    private void fillGrowth(DbGrowthResult g) {
        growth.rows.clear();

        for (var r : g.rows) {
            var index = Ui.addRow(growth,
                    r.categoryName, r.featureName, r.role,
                    r.fromRows, r.toRows, r.rowDelta(),
                    Fmt.n(r.rowPercent(), "0.0") + "%",
                    SizeText.delta(r.kbDelta()),
                    r.reads, r.writes,
                    r.counterReset ? "読み書きの回数が途中で 0 に戻っています" : "");

            if (r.rowDelta() > 0) growth.rows.get(index).defaultCellStyle.foreColor = Ui.TextMain;
            else if (r.rowDelta() < 0) growth.rows.get(index).defaultCellStyle.foreColor = Ui.Danger;
        }
        growth.refresh();

        var days = g.days();
        var perDay = g.kbPerDay();
        var until = g.daysUntilFull();

        forecast.setText(
                Fmt.d(g.from.takenAt, "yyyy/MM/dd") + " → " + Fmt.d(g.to.takenAt, "yyyy/MM/dd") + " (" + days + " 日) ／ "
                        + "行 " + signed(g.rowDelta()) + " ／ " + SizeText.delta(g.kbDelta())
                        + (perDay == null ? "" : " ／ 1 日 " + Ui.size(perDay.longValue()))
                        + (until == null ? "" : " ／ 空きまで約 " + Fmt.n0(until) + " 日"));
    }

    private void deleteSelected() {
        var row = snapshots.getCurrentRow();
        if (row == null || row.index() < 0 || row.index() >= rows.size()) return;

        var target = rows.get(row.index());
        if (!Ui.confirm(this, target.snapshotNo + " (" + Fmt.d(target.takenAt, "yyyy/MM/dd HH:mm") + ") の記録を消します。"
                + "\nよろしいですか?")) return;

        if (!tryRun(() -> session.dbStat.deleteSnapshot(session.currentUser(), target.snapshotId))) return;

        reloadData();
    }

    private void exportCsv() {
        var path = FileDialogs.save(this, "名前を付けて保存", "CSV ファイル (*.csv)|*.csv",
                "データベース使用状況_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd_HHmm") + ".csv", (String) null);
        if (path == null) return;

        run(() -> Ui.exportGridToCsv(snapshots, path));
        Ui.info(this, path + " に出力しました。");
    }

    /*--- テストから使う ---*/

    public DataGridView snapshotGrid() { return snapshots; }

    public DataGridView growthGrid() { return growth; }

    public DataGridView fileGrid() { return files; }

    public TextBox noteBox() { return note; }

    public ComboBox fromBox() { return from; }

    public ComboBox toBox() { return to; }

    public String summaryText() { return summary.getText(); }

    public String forecastText() { return forecast.getText(); }

    /** いま記録する (テストから使う)。 */
    public void takeForTest() { take(); }

    /** 比べる (テストから使う)。 */
    public void compareForTest() { compare(); }

    /** 記録を消す (テストから使う)。 */
    public void deleteSelectedForTest() { deleteSelected(); }
}
