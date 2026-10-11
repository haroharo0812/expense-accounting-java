package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.BiSnapshot;
import kikan.core.models.Codes;
import kikan.core.services.BiExportService;

import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 分析用データのコピー。
 * 集計を業務用のデータベースで回すと入力と取り合いになるため、
 * 分析に要るテーブルとビューを別のインスタンス (または別のデータベース) へ写す。
 */
public final class BiExportView extends ViewBase {
    private final DataGridView snapshots = Ui.grid();
    private final DataGridView tables = Ui.grid();
    private final ComboBox year = Ui.combo(130);
    private final JLabel target = Ui.label("", Ui.FontBase, Ui.TextMain);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel progress = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<BiSnapshot> rows = new ArrayList<>();

    private WPanel filterPanel;
    private JLabel yearCaption;
    private WPanel bottomRow;
    private FlowPanel buttonFlow;
    private WPanel rightInfo;
    private String targetText = "";

    /**
     * 狭い画面への対応 (C# はコピー先の説明を 1 行で出していて、対象が多いと右端で切れていた)。
     * コピー先の説明は幅に合わせて折り返し、直近の実行の説明はボタンの下の段へ回す。
     */
    @Override
    public void doLayout() {
        var in = getInsets();
        var width = getWidth() - in.left - in.right;
        var room = width - 80 - 14;
        var plain = (int) Math.ceil(Ui.measure(targetText, Ui.FontBase).getWidth());
        var text = plain <= room ? targetText : Ui.toHtml(targetText, Math.max(200, room));
        if (!text.equals(target.getText())) target.setText(text);
        var extra = Math.max(0, target.getPreferredSize().height - Ui.label("あ", Ui.FontBase, Ui.TextMain).getPreferredSize().height);
        RowWrap.move(yearCaption, 12, 40 + extra);
        RowWrap.move(year, 80, 36 + extra);
        RowWrap.move(progress, 230, 42 + extra);
        RowWrap.height(filterPanel, 70 + extra);

        var narrow = RowWrap.stack(bottomRow, rightInfo, 620, Win.widthOf(summary), buttonFlow, 48, 32, width);
        RowWrap.move(summary, 0, narrow ? 6 : 16);
        super.doLayout();
    }

    public BiExportView(Session session) {
        super(session);
        var header = Ui.pageHeader("分析用データのコピー",
                "分析に使うテーブルとビューを、別のインスタンスへ写します。コピー先は毎回作り直します。");

        var card = Ui.card("実行履歴");
        card.dock(Dock.FILL);

        snapshots.columns.addRange(
                Ui.col("Started", "開始", 140),
                Ui.col("Target", "コピー先", 300),
                Ui.col("Year", "対象年度", 80),
                Ui.col("Tables", "対象数", 70, true),
                Ui.col("Rows", "行数", 100, true),
                Ui.col("Elapsed", "所要", 80, true),
                Ui.col("Status", "結果", 70),
                Ui.col("User", "実行者", 110),
                Ui.col("Error", "エラー", 320));
        snapshots.onSelectionChanged(this::loadTables);
        card.add(snapshots);

        var tableCard = Ui.card("対象ごとの結果");
        tableCard.dock(Dock.BOTTOM);
        tableCard.height(240);

        tables.columns.addRange(
                Ui.col("Name", "対象", 240),
                Ui.col("Rows", "行数", 110, true),
                Ui.col("Ms", "所要 (ms)", 100, true),
                Ui.col("Error", "エラー", 500));
        tableCard.add(tables);

        add(card);
        add(buildBottom());
        add(tableCard);
        add(buildFilter());
        add(header);
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(70).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        Win.add(panel, Ui.caption("コピー先"), 12, 12);
        Win.add(panel, target, 80, 12);
        yearCaption = Ui.caption("対象年度");
        Win.add(panel, yearCaption, 12, 40);
        Win.add(panel, year, 80, 36);
        Win.add(panel, progress, 230, 42);
        filterPanel = panel;

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var run = Ui.primaryButton("コピーを実行", 130);
        run.addActionListener(e -> run());

        var test = Ui.normalButton("接続を確認", 110);
        test.addActionListener(e -> testConnection());

        var refresh = Ui.normalButton("再表示", 90);
        refresh.addActionListener(e -> reloadData());

        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> export());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(run, test, refresh, csv);

        var right = new WPanel().dock(Dock.RIGHT).width(620).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);
        bottomRow = bottom;
        buttonFlow = flow;
        rightInfo = right;
        return bottom;
    }

    @Override
    public void reloadData() {
        var t = session.biExport.loadTarget();
        targetText = t.description() + "   対象 " + t.tables.size() + " 件 : " + String.join(", ", t.tables);
        target.setText(targetText);
        target.revalidate();

        if (year.getItemCount() == 0) {
            year.addItems("すべての年度");
            for (var y : session.master.listFiscalYears().stream().map(f -> f.year).sorted(Comparator.reverseOrder()).toList())
                year.addItems(y);
            year.setSelectedIndex(0);
        }

        rows = Ui.busyResult(this, () -> session.biExport.listSnapshots());

        snapshots.rows.clear();
        for (var s : rows) {
            var i = snapshots.rows.add(
                    Fmt.d(s.startedAt, "yyyy/MM/dd HH:mm"), s.targetText(),
                    s.fiscalYear != null ? s.fiscalYear.toString() : "すべて", s.tableCount, Fmt.n0(s.rowCountTotal),
                    s.elapsedText(), s.statusName(), s.createdByName != null ? s.createdByName : "",
                    s.errorMessage != null ? s.errorMessage : "");

            snapshots.rows.get(i).tag = s.snapshotId;

            if (!s.isSuccess() && !Codes.SnapRunning.equals(s.status))
                snapshots.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
        }

        summary.setText(rows.isEmpty()
                ? "まだコピーを実行していません。「コピーを実行」を押します。"
                : "直近の実行 : " + Fmt.d(rows.get(0).startedAt, "yyyy/MM/dd HH:mm") + " " + rows.get(0).statusName() + " "
                  + "(" + rows.get(0).tableCount + " 件 / " + Fmt.n0(rows.get(0).rowCountTotal) + " 行 / " + rows.get(0).elapsedText() + ")");
        summary.revalidate();
        revalidate();

        loadTables();
    }

    private void loadTables() {
        tables.rows.clear();
        if (!(snapshots.currentTag() instanceof Integer id)) return;

        var snapshot = session.biExport.getSnapshot(id);
        if (snapshot == null) return;

        for (var t : snapshot.tables) {
            var i = tables.rows.add(t.tableName, Fmt.n0(t.rowCountCopied), t.elapsedMs, t.errorMessage != null ? t.errorMessage : "");
            if (!t.isSuccess()) tables.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
        }
    }

    private void testConnection() {
        var t = session.biExport.loadTarget();
        var result = Ui.busyResult(this, () -> session.biExport.testConnection(t));

        if (result.ok()) Ui.info(this, result.message());
        else Ui.error(this, result.message());
    }

    /** コピーを実行する (テストから呼べるように公開する。確認の答えは Ui.testConfirmAnswer)。 */
    public void run() {
        if (!BiExportService.canRun(session.currentUser())) {
            Ui.warn(this, "分析用データのコピーは経理・システム管理者だけが実行できます。");
            return;
        }

        var t = session.biExport.loadTarget();
        var y = year.getSelectedItem() instanceof Integer i ? i : null;

        if (!Ui.confirm(this,
                "次の場所へデータをコピーします。\n\n" + t.description() + "\n"
                + "対象 : " + String.join(", ", t.tables) + "\n"
                + "年度 : " + (y == null ? "すべて" : y + "年度") + "\n\n"
                + "コピー先の同名テーブルは作り直されます。よろしいですか?")) {
            return;
        }

        try {
            setProgress("コピーを開始しています ...");

            var snapshot = Ui.busyResult(this, () -> session.biExport.export(
                    session.currentUser(), t, y, this::setProgress));

            progress.setText("");
            reloadData();

            if (snapshot.isSuccess()) {
                Ui.info(this,
                        "コピーが完了しました。\n\n"
                        + "コピー先 : " + snapshot.targetText() + "\n"
                        + "対象 " + snapshot.tableCount + " 件 / " + Fmt.n0(snapshot.rowCountTotal) + " 行 / " + snapshot.elapsedText());
            } else {
                Ui.warn(this, "一部の対象でエラーが発生しました。\n\n" + snapshot.errorMessage);
            }
        } catch (Exception ex) {
            progress.setText("");
            reloadData();
            Ui.showException(this, ex);
        }
    }

    /** 進み具合を出す (C# の Application.DoEvents で即座に描かせていたもの)。 */
    private void setProgress(String text) {
        progress.setText(text);
        progress.setSize(progress.getPreferredSize());
        progress.paintImmediately(0, 0, progress.getWidth(), progress.getHeight());
    }

    private void export() {
        if (rows.isEmpty()) {
            Ui.warn(this, "出力する履歴がありません。");
            return;
        }

        var path = FileDialogs.save(this, "名前を付けて保存", "CSV ファイル (*.csv)|*.csv",
                "分析用データのコピー履歴_" + Fmt.d(LocalDate.now(), "yyyyMMdd") + ".csv", (String) null);

        if (path == null) return;

        Ui.exportGridToCsv(snapshots, path);
        Ui.info(this, "CSV に出力しました。");
    }

    /*--- テスト用 ---*/

    public DataGridView snapshotsGrid() {
        return snapshots;
    }

    public DataGridView tablesGrid() {
        return tables;
    }
}
