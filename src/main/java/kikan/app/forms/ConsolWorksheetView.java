package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.ConsolCompany;
import kikan.core.models.ConsolWorksheetRow;
import kikan.core.models.Consolidation;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/*====================================================================
 * 連結精算表
 *==================================================================*/

/**
 * 連結精算表。個別合算 → 消去 → 連結 の並びで、どこで数字が動いたかが見える。
 * 会社ごとの列も出すので、どの会社の残高が効いているかも分かる。
 */
public final class ConsolWorksheetView extends ViewBase {
    private final ComboBox packageBox = Ui.combo(320);
    private final ComboBox statement = Ui.combo(120);
    private final DataGridView grid = Ui.grid();
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel profit = Ui.label("", Ui.FontBase, Ui.TextMain);

    private List<Consolidation> packages = new ArrayList<>();
    private List<ConsolWorksheetRow> rows = new ArrayList<>();

    private WPanel profitCard;
    private String profitText = "";

    /** 連結損益の要約は幅で折り返し、入る高さにする (C# は幅 1200 固定で、狭いと右端が切れていた)。 */
    @Override
    public void doLayout() {
        var in = getInsets();
        var width = getWidth() - in.left - in.right - 28;
        if (!profitText.isEmpty()) {
            var html = Ui.toHtml(profitText, Math.max(200, width));
            var plainWidth = profitText.lines().mapToDouble(l -> Ui.measure(l, Ui.FontBase).getWidth()).max().orElse(0);
            var text = plainWidth <= width ? Ui.toHtml(profitText, 0) : html;
            if (!text.equals(profit.getText())) profit.setText(text);
            var h = profit.getPreferredSize().height;
            RowWrap.width(profit, width);
            RowWrap.height(profit, h);
            RowWrap.height(profitCard, Math.max(92, 38 + h + 12));
        }
        super.doLayout();
    }

    public ConsolWorksheetView(Session session) {
        super(session);
        Win.size(profit, 1200, 40);
        profit.setVerticalAlignment(JLabel.TOP);

        var header = Ui.pageHeader("連結精算表",
                "個別の合算 → 消去仕訳 → 連結 の順に並べます。会社ごとの残高も一緒に出します。");

        var card = Ui.card("精算表");
        card.dock(Dock.FILL);
        card.add(grid);

        profitCard = Ui.card("連結損益");
        profitCard.dock(Dock.BOTTOM);
        profitCard.height(92);
        Win.location(profit, 14, 38);
        profitCard.add(profit);

        // Dock は「後から足したものが外側」になる。
        // 下端にボタン行、その上に連結損益の要約を置く。
        add(card);
        add(profitCard);
        add(buildBottom());
        add(buildFilter());
        add(header);
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);

        Win.add(panel, Ui.caption("連結"), 0, 14);
        Win.add(panel, packageBox, 40, 10);
        packageBox.onSelectedIndexChanged(this::reloadData);

        Win.add(panel, Ui.caption("対象"), 380, 14);
        statement.addItems("貸借対照表", "損益計算書", "すべて");
        statement.setSelectedIndex(2);
        statement.onSelectedIndexChanged(this::render);
        Win.add(panel, statement, 420, 10);

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var refresh = Ui.primaryButton("再集計", 100);
        refresh.addActionListener(e -> reloadData());

        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> export());

        var x = 0;
        for (JComponent b : new JComponent[] {refresh, csv}) {
            Win.add(bottom, b, x, 6);
            x += Win.widthOf(b) + 8;
        }

        Win.add(bottom, summary, x + 12, 14);
        return bottom;
    }

    @Override
    public void reloadData() {
        if (packageBox.getItemCount() == 0) {
            packages = session.consolidation.listConsolidations().stream()
                    .filter(c -> !Codes.CnsDraft.equals(c.status)).toList();
            for (var c : packages) packageBox.addItems(c.consolNo + "  " + c.periodText() + "  " + c.title);
            if (!packages.isEmpty()) packageBox.setSelectedIndex(0);
        }

        if (packageBox.getSelectedIndex() < 0 || packageBox.getSelectedIndex() >= packages.size()) {
            rows = new ArrayList<>();
            grid.columns.clear();
            grid.rows.clear();
            summary.setText("取込が済んだ連結パッケージがありません。");
            profit.setText("");
            summary.revalidate();
            return;
        }

        var pkg = packages.get(packageBox.getSelectedIndex());
        rows = session.consolidation.getWorksheet(pkg.consolidationId);
        buildColumns(pkg);
        render();
        renderProfit(pkg);
    }

    private List<ConsolCompany> companies = new ArrayList<>();

    private void buildColumns(Consolidation pkg) {
        companies = session.consolidation.listConsolCompanies(pkg.consolidationId);

        grid.columns.clear();
        grid.columns.add(Ui.col("Section", "区分", 140));
        grid.columns.add(Ui.col("Account", "連結科目", 200));

        // 列見出しは略称を使う。正式名称は幅に収まらず折り返して切れてしまう。
        var shortNames = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (var c : session.companies.listCompanies(false)) shortNames.put(c.companyCode, c.shortName);

        for (var c : companies) {
            var label = shortNames.getOrDefault(c.companyCode, c.companyName);
            grid.columns.add(Ui.moneyCol("C_" + c.companyCode, label, 130));
        }

        grid.columns.add(Ui.moneyCol("Simple", "個別合算", 140));
        grid.columns.add(Ui.moneyCol("ElimDr", "消去 借方", 120));
        grid.columns.add(Ui.moneyCol("ElimCr", "消去 貸方", 120));
        grid.columns.add(Ui.moneyCol("Consolidated", "連結", 140));
    }

    private void render() {
        grid.rows.clear();
        if (grid.columns.count() == 0) return;

        String filter = switch (statement.getSelectedIndex()) {
            case 0 -> "BS";
            case 1 -> "PL";
            default -> null;
        };

        var target = filter == null ? rows : rows.stream().filter(r -> filter.equals(r.statementType)).toList();

        for (var r : target) {
            var values = new ArrayList<Object>();
            values.add(r.sectionName);
            values.add(r.consolAccountName);
            for (var c : companies) values.add(r.byCompany.getOrDefault(c.companyCode, BigDecimal.ZERO));
            values.add(r.simple);
            values.add(r.elimDebit.signum() == 0 ? null : r.elimDebit);
            values.add(r.elimCredit.signum() == 0 ? null : r.elimCredit);
            values.add(r.consolidated());

            var i = Ui.addRow(grid, values.toArray());

            if (r.elimDebit.signum() != 0 || r.elimCredit.signum() != 0) {
                grid.rows.get(i).cells("ElimDr").style().foreColor = Ui.Danger;
                grid.rows.get(i).cells("ElimCr").style().foreColor = Ui.Danger;
            }
            grid.rows.get(i).cells("Consolidated").style().font = Ui.FontBold;
        }

        var bsCount = rows.stream().filter(r -> "BS".equals(r.statementType)).count();
        var plCount = rows.stream().filter(r -> "PL".equals(r.statementType)).count();
        var elimTotal = Dec.sum(rows, r -> r.elimDebit);
        summary.setText("科目 " + target.size() + " 行 (BS " + bsCount + " / PL " + plCount + ") ／ 消去の総額 " + Fmt.n0(elimTotal) + " 円");
        summary.revalidate();
    }

    private void renderProfit(Consolidation pkg) {
        var s = session.consolidation.getProfitSummary(pkg.consolidationId);

        var text =
                "売上高 " + Fmt.n0(s.sales) + "　　売上総利益 " + Fmt.n0(s.grossProfit()) + " (" + Fmt.n(s.grossMarginRate(), "0.0") + "%)　　"
                + "営業利益 " + Fmt.n0(s.operatingProfit()) + " (" + Fmt.n(s.operatingMarginRate(), "0.0") + "%)　　経常利益 " + Fmt.n0(s.ordinaryProfit())
                + "\r\n"
                + "税引前当期純利益 " + Fmt.n0(s.pretaxProfit()) + "　　当期純利益 " + Fmt.n0(s.netProfit()) + "　　"
                + "うち非支配株主に帰属 " + Fmt.n0(s.minorityProfit) + "　　親会社株主に帰属する当期純利益 " + Fmt.n0(s.parentNetProfit());

        profitText = text;
        profit.setText(Ui.toHtml(text, 0));
        revalidate();
        profit.setForeground(s.parentNetProfit().signum() >= 0 ? Ui.TextMain : Ui.Danger);
    }

    private void export() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力するデータがありません。");
            return;
        }

        var path = FileDialogs.save(this, "名前を付けて保存", "CSV ファイル (*.csv)|*.csv",
                "連結精算表_" + Fmt.d(LocalDate.now(), "yyyyMMdd") + ".csv", (String) null);
        if (path == null) return;

        run(() -> Ui.exportGridToCsv(grid, path));
        Ui.info(this, "CSV を出力しました。" + "\r\n" + path);
    }

    /*--- テスト用 ---*/

    public DataGridView worksheetGrid() {
        return grid;
    }

    public String profitText() {
        return profit.getText();
    }
}
