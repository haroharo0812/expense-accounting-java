package kikan.app.printing;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.forms.ReportLayoutForm;
import kikan.app.win.DataGridView;
import kikan.app.win.FileDialogs;
import kikan.core.Fmt;
import kikan.core.models.ReportCatalog;
import kikan.core.models.ReportDef;
import kikan.core.models.ReportLayout;
import kikan.core.models.ReportLayoutColumn;
import kikan.core.models.ReportTable;
import kikan.core.services.XlsxWriter;

import javax.swing.JComponent;
import java.awt.Component;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.function.Supplier;

/**
 * 一覧を Excel に出す・紙に刷る・レイアウトを直す、の入口。
 *
 * 画面ごとに書くと同じ処理が 10 か所に散るので、ここにまとめる。
 * 画面がすることは {@link #buttons} でボタンを足すことだけ。
 *
 * 値は画面の表から取る。集計をやり直さないので、
 * <b>画面に出ている数字と、出力した数字が必ず一致する</b>。
 * 列の名前 (DataGridView の列名) を ReportCatalog の列キーと同じにしてあるので、
 * 設定で並べ替えても、正しい列から値を拾える。
 */
public final class ReportOutput {
    private ReportOutput() { }

    /**
     * 画面の表の合計行に付ける印 (GridRow.tag)。帳票の設定で合計行を出すときは、この行を明細から外す。
     * (C# 版は画面の合計行も明細として出力し、帳票の合計行で二重に足していた)
     */
    public static final Object SUMMARY_ROW = new Object() {
        @Override
        public String toString() {
            return "SUMMARY_ROW";
        }
    };

    /*================================================================
     * ボタン
     *==============================================================*/

    /**
     * 「Excel出力」「印刷」「レイアウト」の 3 つを作る。
     * 画面の下の並びにそのまま足せるよう、配列で返す。
     *
     * @param title    表題。絞り込みで変わるので、その都度呼ぶ形にする。
     * @param subtitle 絞り込みの内容など。null (または null を返す) なら出さない。
     */
    public static JComponent[] buttons(
            Component owner, Session session, DataGridView grid, String reportKey,
            Supplier<String> title, Supplier<String> subtitle) {
        return buttons(owner, session, () -> grid, () -> reportKey, title, subtitle);
    }

    public static JComponent[] buttons(
            Component owner, Session session, DataGridView grid, String reportKey, Supplier<String> title) {
        return buttons(owner, session, grid, reportKey, title, null);
    }

    /** 帳票の定義 (ReportCatalog.All の要素) で指定する形。 */
    public static JComponent[] buttons(
            Component owner, Session session, DataGridView grid, ReportDef report,
            Supplier<String> title, Supplier<String> subtitle) {
        return buttons(owner, session, grid, report.key, title, subtitle);
    }

    public static JComponent[] buttons(
            Component owner, Session session, DataGridView grid, ReportDef report, Supplier<String> title) {
        return buttons(owner, session, grid, report.key, title, null);
    }

    /**
     * 表や帳票の種類が画面の中で切り替わる場合 (タブで損益計算書と貸借対照表を
     * 行き来する画面など) は、こちらを使って押された時点のものを渡す。
     */
    public static JComponent[] buttons(
            Component owner, Session session, Supplier<DataGridView> grid, Supplier<String> reportKey,
            Supplier<String> title, Supplier<String> subtitle) {
        var excel = Ui.normalButton("Excel出力", 100);
        excel.addActionListener(e -> toExcel(owner, session, grid.get(), reportKey.get(), title.get(),
                subtitle == null ? null : subtitle.get()));

        var print = Ui.normalButton("印刷", 80);
        print.addActionListener(e -> preview(owner, session, grid.get(), reportKey.get(), title.get(),
                subtitle == null ? null : subtitle.get()));

        var layout = Ui.normalButton("レイアウト", 100);
        layout.addActionListener(e -> editLayout(owner, session, reportKey.get()));

        return new JComponent[] {excel, print, layout};
    }

    public static JComponent[] buttons(
            Component owner, Session session, Supplier<DataGridView> grid, Supplier<String> reportKey,
            Supplier<String> title) {
        return buttons(owner, session, grid, reportKey, title, null);
    }

    /*================================================================
     * 出力
     *==============================================================*/

    public static void toExcel(Component owner, Session session, DataGridView grid, String reportKey, String title) {
        toExcel(owner, session, grid, reportKey, title, null);
    }

    public static void toExcel(
            Component owner, Session session, DataGridView grid, String reportKey,
            String title, String subtitle) {
        if (!hasRows(owner, grid)) return;

        var layout = resolve(session, reportKey);
        var table = buildTable(grid, layout, title, subtitle);

        if (table.columns.isEmpty()) {
            Ui.warn(owner, "出力する列がありません。[レイアウト] で出す列を選んでください。");
            return;
        }

        var path = FileDialogs.save(owner, "Excel出力", "Excel ブック (*.xlsx)|*.xlsx",
                safeFileName(title) + "_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".xlsx",
                session.settings.exportFolder);
        if (path == null) return;

        writeExcel(owner, path.toString(), table, layout);
    }

    /** 書き出しと結果の表示 (保存先を選んだ後の部分。テストからも呼ぶ)。 */
    public static boolean writeExcel(Component owner, String fileName, ReportTable table, ReportLayout layout) {
        try {
            Ui.busy(owner, () -> XlsxWriter.write(fileName, table, layout));
            Ui.info(owner, "出力しました。\n" + fileName);
            return true;
        } catch (UncheckedIOException ex) {
            /* 同じ名前のブックを Excel で開いたままだと、ここに来る */
            Ui.warn(owner,
                    "ファイルに書き込めませんでした。\n"
                            + "同じファイルを Excel で開いていないか確認してください。\n\n" + ioMessage(ex));
        } catch (Exception ex) {
            Ui.showException(owner, ex);
        }
        return false;
    }

    private static String ioMessage(UncheckedIOException ex) {
        IOException io = ex.getCause();
        return io != null && io.getMessage() != null ? io.getMessage() : String.valueOf(ex.getMessage());
    }

    public static void preview(Component owner, Session session, DataGridView grid, String reportKey, String title) {
        preview(owner, session, grid, reportKey, title, null);
    }

    /** 印刷プレビューを出す。ここから実際の印刷へ進める。 */
    public static void preview(
            Component owner, Session session, DataGridView grid, String reportKey,
            String title, String subtitle) {
        if (!hasRows(owner, grid)) return;

        var layout = resolve(session, reportKey);
        var table = buildTable(grid, layout, title, subtitle);

        if (table.columns.isEmpty()) {
            Ui.warn(owner, "印刷する列がありません。[レイアウト] で出す列を選んでください。");
            return;
        }

        try {
            var printer = new ReportPrinter(table, layout, session.companyName());
            printer.showPreview(owner);
        } catch (Exception ex) {
            Ui.showException(owner, ex);
        }
    }

    /*================================================================
     * レイアウト
     *==============================================================*/

    /** レイアウトの設定画面を開く。 */
    public static void editLayout(Component owner, Session session, String reportKey) {
        var form = new ReportLayoutForm(session, reportKey);
        form.showDialog(owner);
    }

    /** 使うレイアウト (利用者の設定 → 共通の設定 → 既定)。 */
    public static ReportLayout resolve(Session session, String reportKey) {
        try {
            return session.layouts.resolveReportLayout(reportKey, session.currentUser().userId);
        } catch (Exception ex) {
            /* 設定の表がまだ無いデータベースでも、帳票は出せるようにする。
               07_layout_schema.sql を流していない場合がこれにあたる。 */
            return ReportCatalog.defaultLayout(reportKey);
        }
    }

    /*================================================================
     * 画面の表 → 出力する表
     *==============================================================*/

    private record Picked(ReportLayoutColumn column, int index) { }

    /**
     * 画面の表から、レイアウトの通りに並べ替えた表を作る。
     *
     * レイアウトにあって画面に無い列は飛ばす
     * (画面によっては、同じ帳票でも列を出していないことがあるため)。
     */
    public static ReportTable buildTable(DataGridView grid, ReportLayout layout, String title, String subtitle) {
        var table = new ReportTable();
        table.title = layout.title == null || layout.title.isBlank() ? title : layout.title;
        table.subtitle = subtitle;

        /* レイアウトの列 → 画面の列番号 */
        var picked = new ArrayList<Picked>();
        for (var col : layout.visibleColumns()) {
            var index = grid.columns.indexOf(col.columnKey);
            if (index < 0) continue;
            picked.add(new Picked(col, index));
        }

        table.columns = new ArrayList<>(picked.stream().map(Picked::column).toList());

        for (var row : grid.rows) {
            if (row.isNewRow()) continue;
            if (layout.showTotalRow && row.tag == SUMMARY_ROW) continue;

            var values = new Object[picked.size()];
            for (var i = 0; i < picked.size(); i++) values[i] = row.cells(picked.get(i).index()).getValue();
            table.rows.add(values);
        }

        return table;
    }

    /*================================================================
     * 補助
     *==============================================================*/

    private static boolean hasRows(Component owner, DataGridView grid) {
        if (grid.rows.count() > 0) return true;

        Ui.warn(owner, "出力する明細がありません。");
        return false;
    }

    /** ファイル名に使えない文字を落とす。 */
    static String safeFileName(String name) {
        var invalid = "\\/:*?\"<>|";
        var sb = new StringBuilder();
        for (var c : (name == null ? "" : name).toCharArray()) {
            if (c < 32 || invalid.indexOf(c) >= 0) continue;
            sb.append(c);
        }
        var text = sb.toString().strip();
        return text.isEmpty() ? "帳票" : text;
    }
}
