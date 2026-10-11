package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.DetailFilter;
import kikan.core.models.DetailResult;
import kikan.core.models.DetailRow;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 集計から明細へ降りるための画面。
 *
 * 集計画面はどれも「会計年度・期間・科目・部門」で数字を出しているので、
 * その座標を渡せば、その数字を作っている仕訳明細が出る。
 *
 * 合計が集計の数字と合うかを下に出し、その場で確かめられるようにしている。
 * 合わなければ、集計か明細のどちらかに漏れがあるということになる。
 */
public final class DetailDrillForm extends FormBase {
    private final Session session;
    private final DetailFilter filter;
    private final BigDecimal expected;
    /** 損益振替 (TRANSFER) の仕訳を含めるか。集計 (試算表の「決算振替を含む」) と揃える。 */
    private final boolean includeTransfer;

    private final DataGridView grid = Ui.grid();
    private final JLabel foot = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel range = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JCheckBox showAll = new JCheckBox("すべての伝票を見る (経費・請求・発注も含む)");

    private List<DetailRow> rows = new ArrayList<>();

    public DetailDrillForm(Session session, DetailFilter filter, String title) {
        this(session, filter, title, null);
    }

    /** @param expected 集計側の数字。渡すと突き合わせを表示する。 */
    public DetailDrillForm(Session session, DetailFilter filter, String title, BigDecimal expected) {
        this(session, filter, title, expected, true);
    }

    /**
     * @param expected        集計側の数字。渡すと突き合わせを表示する。
     * @param includeTransfer 損益振替 (TRANSFER) の仕訳を含めるか。集計側の条件と同じにする
     *                        (次期繰越 (CARRY) は集計と同じく常に除く)。
     */
    public DetailDrillForm(Session session, DetailFilter filter, String title, BigDecimal expected,
                           boolean includeTransfer) {
        this.session = session;
        this.filter = filter;
        this.expected = expected;
        this.includeTransfer = includeTransfer;

        setText("明細 : " + title);
        size(1120, 640);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        showAll.setFont(Ui.FontBase);
        showAll.setOpaque(false);

        build();
        /* C# の Load (表示の直前) で読み込む */
        loadRows();
    }

    private void build() {
        grid.columns.addRange(
                Ui.col("SlipDate", "日付", 95),
                Ui.col("SourceType", "種類", 85),
                Ui.col("SlipNo", "伝票番号", 150),
                Ui.col("Account", "科目", 140),
                Ui.col("Dept", "部門", 110),
                Ui.col("Partner", "取引先", 160),
                Ui.moneyCol("Amount", "金額", 120),
                Ui.col("Description", "摘要", 300));

        var card = Ui.card();
        card.dock(Dock.FILL);
        card.add(grid);
        Win.dock(grid, Dock.FILL);

        var top = new WPanel().dock(Dock.TOP).height(34).back(Ui.Surface).padding(12, 6, 12, 6);
        Win.add(top, range, 14, 8);
        Win.add(top, showAll, 440, 7);
        showAll.addItemListener(e -> loadRows());

        var bottom = new WPanel().dock(Dock.BOTTOM).height(46).back(Ui.Surface).padding(12, 8, 12, 8);
        Win.add(bottom, foot, 14, 14);

        var csv = Ui.normalButton("CSV出力", 100);
        Win.location(csv, 860, 8);
        Win.anchor(csv, Win.Anchor.TOP, Win.Anchor.RIGHT);
        csv.addActionListener(e -> exportCsv());

        var close = Ui.primaryButton("閉じる", 100);
        Win.location(close, 970, 8);
        Win.anchor(close, Win.Anchor.TOP, Win.Anchor.RIGHT);
        close.addActionListener(e -> close());

        bottom.add(csv);
        bottom.add(close);

        /* Dock=Fill を最初に足す */
        add(card);
        add(bottom);
        add(top);

        cancelButton(close);
    }

    /** 表に出している明細 (テスト用)。 */
    public List<DetailRow> rows() {
        return rows;
    }

    /** 「すべての伝票を見る」を切り替える (テスト用)。 */
    public void setShowAll(boolean value) {
        showAll.setSelected(value);
    }

    /** 下の行の文言 (テスト用)。 */
    public String footText() {
        return foot.getText();
    }

    private void loadRows() {
        try {
            /* 「すべての伝票」を選ぶと、経費や請求の明細まで広げる */
            filter.sources = showAll.isSelected()
                    ? new ArrayList<>()
                    : new ArrayList<>(List.of(Codes.SrcJournal));

            var holder = new DetailResult[] {new DetailResult()};
            Ui.busy(this, () -> holder[0] = session.detailSearch.drillDown(filter, includeTransfer));
            var result = holder[0];

            rows = result.rows;
            grid.rows.clear();

            for (var r : rows) {
                Ui.addRow(grid,
                        Fmt.d(r.slipDate, "yyyy-MM-dd"), r.sourceTypeName(), r.slipNo,
                        r.accountName, r.deptName, r.partnerName, r.amount, r.description);
            }

            range.setText(Fmt.d(result.rangeFrom, "yyyy-MM-dd") + " 〜 " + Fmt.d(result.rangeTo, "yyyy-MM-dd")
                    + (filter.accountCode == null ? "" : "　科目 " + filter.accountCode)
                    + (filter.deptCode == null ? "" : "　部門 " + filter.deptCode));

            var text = Fmt.n0(result.count()) + " 件 / 合計 " + Fmt.n0(result.totalAmount) + " 円";
            if (result.hasMore) text += "   (上限 " + Fmt.n0(result.limit) + " 件まで表示)";

            if (expected != null && !showAll.isSelected()) {
                var diff = result.totalAmount.subtract(expected);
                text += diff.signum() == 0 ? "　　集計と一致" : "　　集計との差 " + Fmt.n0(diff) + " 円";
                foot.setForeground(diff.signum() == 0 ? Ui.Accent : Ui.Danger);
            } else {
                foot.setForeground(Ui.TextSub);
            }

            foot.setText(text);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void exportCsv() {
        if (rows.isEmpty()) return;

        var path = FileDialogs.save(this, "名前を付けて保存", "CSV ファイル (*.csv)|*.csv",
                "明細_" + Fmt.d(LocalDate.now(), "yyyyMMdd") + ".csv", (String) null);
        if (path == null) return;

        try {
            writeCsv(path);
            Ui.info(this, Fmt.n0(rows.size()) + " 件を書き出しました。\n" + path);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** CSV (Shift_JIS) に書き出す (保存先を選んだ後の部分。テストからも呼ぶ)。 */
    public void writeCsv(Path path) {
        var lines = new ArrayList<String>();
        lines.add("日付,種類,伝票番号,科目コード,科目,部門,取引先,金額,消費税,摘要");

        for (var r : rows) {
            lines.add(String.join(",",
                    Fmt.d(r.slipDate, "yyyy-MM-dd"), csv(r.sourceTypeName()), csv(r.slipNo),
                    csv(r.accountCode), csv(r.accountName), csv(r.deptName), csv(r.partnerName),
                    Fmt.n(r.amount, "0"), Fmt.n(r.taxAmount, "0"), csv(r.description)));
        }

        try {
            /* C# の File.WriteAllLines と同じく、各行の後ろに改行 (\r\n) を付ける */
            var sb = new StringBuilder();
            for (var l : lines) sb.append(l).append("\r\n");
            Files.writeString(path, sb.toString(), Charset.forName("windows-31j"));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** CSV の 1 項目。区切りや引用符が入っていたら囲む。 */
    private static String csv(String v) {
        var s = v == null ? "" : v;
        return s.contains(",") || s.contains("\"") || s.contains("\n")
                ? "\"" + s.replace("\"", "\"\"") + "\""
                : s;
    }
}
