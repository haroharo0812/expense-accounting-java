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
import kikan.core.models.DbLoadResult;
import kikan.core.models.TableLoad;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * テーブル負荷状況。
 *
 * 機能が増えてテーブルが 130 を超えたので、
 * <b>どの機能がどれだけ持っていて、どれだけ読み書きされているか</b>を見る。
 *
 * 並べるのはテーブル名ではなく<b>機能名</b>にしてある。
 * テーブル名を並べても、どの業務が重いのかが読み取れないため。
 * テーブル名が要るとき ([テーブル名も出す]) だけ列を足す。
 *
 * 読み書きの回数はデータベースが開いてからの累計で、閉じると 0 に戻る。
 * そのため画面の上に「いつからの数字か」を必ず出す。
 * 長い期間の傾向は「データベース使用状況」で見る。
 */
public final class DbLoadView extends ViewBase {
    private final DataGridView features = Ui.grid();
    private final DataGridView tables = Ui.grid();
    private final ChartPanel chart = new ChartPanel();

    private final ComboBox sort = Ui.combo(150);
    private final ComboBox category = Ui.combo(140);
    private final JCheckBox withFragment = checkBox("索引の断片化も調べる");
    private final JCheckBox showTable = checkBox("テーブル名も出す");

    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel since = Ui.label("", Ui.FontSub, Ui.TextSub);
    private final JLabel note = Ui.label("", Ui.FontSub, Ui.Warning);

    private WPanel top;

    private DbLoadResult result = new DbLoadResult();

    /**
     * 絞り込んでいる機能。空ならすべて。
     *
     * DataGridView は一覧を作り直すと先頭行を勝手に選ぶので、
     * 「選ばれているか」で判断すると常に先頭の機能だけになってしまう。
     * 人が押したときだけ入れる。
     */
    private String featureFilter = "";

    private static JCheckBox checkBox(String text) {
        var c = new JCheckBox(text);
        c.setFont(Ui.FontBase);
        c.setOpaque(false);
        return c;
    }

    public DbLoadView(Session session) {
        super(session);
        var header = Ui.pageHeader("テーブル負荷状況",
                "どの機能がどれだけデータを持ち、どれだけ読み書きされているかを見ます。"
                        + "読み書きの回数はデータベースが開いてからの累計です。");

        Win.dock(chart, Dock.FILL);
        chart.kind = ChartKind.HorizontalBar;

        Win.dock(note, Dock.TOP);
        Win.height(note, 34);
        Win.padding(note, 2, 6, 2, 0);
        note.setVerticalAlignment(JLabel.TOP);

        /*--- 操作 ---*/
        sort.addItems("大きさ順", "行数順", "読み書き順", "1行あたり順", "機能順");
        sort.setSelectedIndex(0);
        sort.onSelectedIndexChanged(this::fill);

        category.onSelectedIndexChanged(() -> {
            featureFilter = "";
            fill();
        });
        showTable.addItemListener(e -> applyColumns());

        var reload = Ui.primaryButton("最新にする", 120);
        reload.addActionListener(e -> reloadData());

        var take = Ui.normalButton("記録を取る", 120);
        take.addActionListener(e -> takeSnapshot());

        var csv = Ui.normalButton("CSV 出力", 100);
        csv.addActionListener(e -> exportCsv());

        var bar = new WPanel().dock(Dock.TOP).height(48).back(Color.WHITE).padding(0, 8, 0, 0);
        var flow = new FlowPanel().back(Color.WHITE);
        flow.addAll(label("並び"), sort, label("区分"), category,
                withFragment, showTable, reload, take, csv);
        bar.add(flow);

        var right = new WPanel().dock(Dock.RIGHT).width(420).back(Color.WHITE);
        Win.add(right, summary, 0, 4);
        Win.add(right, since, 0, 24);
        bar.add(right);
        /* C# 版の不具合を修正: 幅が足りないと右の集計が最後のボタンに重なっていた。狭いときは下の段へ移す */
        relayouts.add(G9bLayout.responsiveBar(bar, flow, right, 48, 420, 46, 8));

        /*--- 機能ごとのまとめ ---*/
        features.columns.addRange(
                Ui.col("Category", "区分", 100),
                Ui.col("Feature", "機能", 200),
                Ui.col("Tables", "表", 50, true),
                Ui.col("Rows", "行数", 110, true, "#,##0"),
                Ui.col("Size", "大きさ", 110, true),
                Ui.col("Share", "占める割合", 100, true),
                Ui.col("Reads", "読み取り", 110, true, "#,##0"),
                Ui.col("Writes", "更新", 110, true, "#,##0"));
        /* 押した行の機能だけにする。同じ行をもう一度押すと元に戻す */
        features.onCellClick(e -> featureClicked(e.rowIndex));

        var featureCard = Ui.card("機能ごと");
        Win.dock(featureCard, Dock.FILL);
        featureCard.add(features);

        chart.title = "大きさの上位";
        chart.valueSuffix = "MB";
        chart.showLegend = false;
        chart.showValues = true;

        var chartCard = Ui.card("大きさの上位 (機能)");
        Win.dock(chartCard, Dock.RIGHT);
        Win.width(chartCard, 460);
        chartCard.add(chart);

        top = new WPanel().dock(Dock.TOP).height(250).back(Ui.Surface);
        top.add(featureCard);
        top.add(chartCard);

        /*--- テーブルごと ---*/
        tables.columns.addRange(
                Ui.col("Category", "区分", 90),
                Ui.col("Feature", "機能", 170),
                Ui.col("Role", "内容", 210),
                Ui.col("Table", "テーブル", 180),
                Ui.col("Rows", "行数", 100, true, "#,##0"),
                Ui.col("Data", "データ", 90, true),
                Ui.col("Index", "索引", 90, true),
                Ui.col("Total", "合計", 90, true),
                Ui.col("PerRow", "1行あたり", 110, true),
                Ui.col("Reads", "読み取り", 100, true, "#,##0"),
                Ui.col("Writes", "更新", 100, true, "#,##0"),
                Ui.col("Last", "最終アクセス", 140),
                Ui.col("Frag", "断片化", 80, true),
                Ui.col("Warn", "注意", 260));

        var tableCard = Ui.card("テーブルごと (上の機能を押すと、その機能だけになります)");
        Win.dock(tableCard, Dock.FILL);
        tableCard.add(tables);

        add(tableCard);
        add(top);
        add(note);
        add(bar);
        add(header);

        applyColumns();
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
            G9bLayout.setHeight(top, G9bLayout.scale(h, 578, 220, 828, 250));
        }
        super.doLayout();
    }

    private static JLabel label(String text) {
        var l = Ui.label(text, Ui.FontBase, Ui.TextSub);
        Win.margin(l, 8, 9, 4, 0);
        return l;
    }

    private void applyColumns() {
        tables.columns.get("Table").setVisible(showTable.isSelected());
    }

    /** 機能の行を押したとき (C# の _features.CellClick)。 */
    void featureClicked(int rowIndex) {
        if (rowIndex < 0 || rowIndex >= result.features.size()) return;

        var key = result.features.get(rowIndex).featureKey;
        featureFilter = featureFilter.equals(key) ? "" : key;

        if (featureFilter.isEmpty()) features.clearSelection();
        fill();
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        run(() -> result = session.dbStat.load(withFragment.isSelected()));

        /*--- 区分の選択肢。読み込むたびに作り直す ---*/
        var current = category.getSelectedItem() instanceof String s ? s : null;
        category.clearItems();
        category.addItems("すべて");
        for (var c : result.features.stream().map(f -> f.categoryName).distinct().sorted().toList())
            category.addItems(c);
        category.setSelectedItem(current != null && category.items().contains(current) ? current : "すべて");

        featureFilter = "";
        fillFeatures();
        features.clearSelection();
        fill();

        summary.setText(result.tableCount() + " 表 ／ " + Fmt.n0(result.totalRows()) + " 行 ／ " + Ui.size(result.totalKb()));
        since.setText(result.statsAvailable
                ? "読み書きの回数は " + since() + " からの累計です"
                : "読み書きの回数は読めませんでした");

        note.setText(result.statsNote != null ? result.statsNote : "");
        note.setVisible(result.statsNote != null);
    }

    private String since() {
        return result.statsSinceAt == null ? "(いつからか不明)"
                : Fmt.d(result.statsSinceAt, "yyyy/MM/dd HH:mm");
    }

    private void fillFeatures() {
        features.rows.clear();

        var total = Math.max(1, result.totalKb());
        for (var f : result.features) {
            Ui.addRow(features,
                    f.categoryName, f.featureName, f.tableCount, f.rowCount,
                    Ui.size(f.totalKb),
                    Fmt.n(Dec.div(BigDecimal.valueOf(f.totalKb).multiply(Dec.HUNDRED), total), "0.0") + "%",
                    f.reads, f.writes);
        }
        features.refresh();

        /*--- グラフは上位 10 機能 ---*/
        var top = result.features.stream().limit(10).toList();
        chart.setData(
                top.stream().map(f -> f.featureName).toList(),
                new ChartSeries("大きさ", ChartPanel.paletteAt(0),
                        top.stream().map(f -> Dec.round(Dec.div(BigDecimal.valueOf(f.totalKb), 1024), 1)).toList()));
    }

    private void fill() {
        tables.rows.clear();

        Stream<TableLoad> rows = result.tables.stream();

        /*--- 区分で絞る ---*/
        if (category.getSelectedItem() instanceof String c && !c.equals("すべて"))
            rows = rows.filter(t -> t.categoryName.equals(c));

        /*--- 機能を押していれば、その機能だけにする ---*/
        final var filter = featureFilter;
        if (!filter.isEmpty()) rows = rows.filter(t -> t.featureKey.equals(filter));

        rows = switch (sort.getSelectedIndex()) {
            case 1 -> rows.sorted(Comparator.comparingLong((TableLoad t) -> t.rowCount).reversed());
            case 2 -> rows.sorted(Comparator.comparingLong(TableLoad::access).reversed());
            case 3 -> rows.sorted(Comparator.comparingLong(TableLoad::bytesPerRow).reversed());
            case 4 -> rows.sorted(Comparator.comparing((TableLoad t) -> t.categoryName)
                    .thenComparing(t -> t.featureName).thenComparing(t -> t.tableName));
            default -> rows.sorted(Comparator.comparingLong((TableLoad t) -> t.totalKb).reversed());
        };

        var warnRows = session.dbStat.warnRows();
        var warnKb = session.dbStat.warnKb();
        var warnFrag = session.dbStat.warnFragment();

        for (var t : rows.toList()) {
            var index = Ui.addRow(tables,
                    t.categoryName, t.featureName, t.role, t.tableName,
                    t.rowCount, Ui.size(t.dataKb), Ui.size(t.indexKb), Ui.size(t.totalKb),
                    t.rowCount > 0 ? Fmt.n0(t.bytesPerRow()) + " B" : "—",
                    t.reads, t.writes,
                    t.lastAccessAt != null ? Fmt.d(t.lastAccessAt, "yyyy/MM/dd HH:mm") : "—",
                    t.maxFragmentPercent == null ? "—" : Fmt.n(t.maxFragmentPercent, "0.0") + "%",
                    warning(t, warnRows, warnKb, warnFrag));

            if (t.featureName.equals("(未分類)"))
                tables.rows.get(index).defaultCellStyle.foreColor = Ui.Danger;
        }
        tables.refresh();
    }

    /** 気にしたほうがよい点を 1 つの文にする。無ければ空。 */
    private static String warning(TableLoad t, int warnRows, int warnKb, int warnFrag) {
        var notes = new ArrayList<String>();

        if (t.rowCount >= warnRows) notes.add("行数が多い (" + Fmt.n0(t.rowCount) + " 行)");
        if (t.totalKb >= warnKb) notes.add("大きい (" + Ui.size(t.totalKb) + ")");
        if (t.maxFragmentPercent != null && t.maxFragmentPercent.compareTo(BigDecimal.valueOf(warnFrag)) >= 0)
            notes.add("索引の断片化 " + Fmt.n(t.maxFragmentPercent, "0.0") + "%");

        /* 索引が 1 つ (主キーだけ) で、よく読まれていて、しかも大きい。
           読み方の割に索引が少ないので、遅くなりやすい */
        if (t.indexCount <= 1 && t.reads > 0 && t.totalKb >= warnKb / 4)
            notes.add("索引が主キーだけ");

        if (t.featureName.equals("(未分類)")) notes.add("対応表に載っていない");

        return String.join(" / ", notes);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void takeSnapshot() {
        if (!tryRun(() -> session.dbStat.take(session.currentUser(), "テーブル負荷状況から"))) return;

        Ui.info(this, "いまの使用状況を記録しました。\n"
                + "「データベース使用状況」で、前の記録との差を見られます。");
    }

    private void exportCsv() {
        var path = FileDialogs.save(this, "名前を付けて保存", "CSV ファイル (*.csv)|*.csv",
                "テーブル負荷状況_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd_HHmm") + ".csv", (String) null);
        if (path == null) return;

        run(() -> Ui.exportGridToCsv(tables, path));
        Ui.info(this, path + " に出力しました。");
    }

    /*--- テストから使う ---*/

    public DataGridView featureGrid() { return features; }

    public DataGridView tableGrid() { return tables; }

    public ComboBox sortBox() { return sort; }

    public ComboBox categoryBox() { return category; }

    public JCheckBox showTableBox() { return showTable; }

    public String summaryText() { return summary.getText(); }

    /** 記録を取る (テストから使う)。 */
    public void takeSnapshotForTest() { takeSnapshot(); }
}
