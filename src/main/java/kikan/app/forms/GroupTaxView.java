package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.NumericUpDown;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.GroupTaxResult;

import javax.swing.JLabel;
import java.math.BigDecimal;
import java.time.LocalDate;

/*====================================================================
 * 連結税務 (グループ通算の試算)
 *==================================================================*/

/**
 * グループ通算の試算。黒字会社の所得と赤字会社の欠損を通算して、
 * 通算しない場合との税額の差を出す。
 */
public final class GroupTaxView extends ViewBase {
    private final ComboBox year = Ui.combo(110);
    private final NumericUpDown rate = new NumericUpDown();
    private final DataGridView grid = Ui.grid();
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextMain);
    private static final String NoteText = "この画面はグループ通算の効果を掴むための試算です。通算前の欠損金の切捨てや投資簿価修正などは反映していません。"
            + "申告に使う前に、税理士または顧問先の確認を受けてください。";
    private final JLabel note = Ui.label(Ui.toHtml(NoteText, 1190), Ui.FontSub, Ui.Warning);
    private int noteWidth = 1190;

    /** 注記は画面の幅で折り返す (C# は幅 1200 固定で、狭いと右端が切れていた)。 */
    @Override
    public void doLayout() {
        var in = getInsets();
        var width = Math.min(1190, getWidth() - in.left - in.right - 10);
        if (width > 100 && width != noteWidth) {
            noteWidth = width;
            note.setText(Ui.toHtml(NoteText, width));
            Win.size(note, width + 10, 32);
        }
        super.doLayout();
    }

    private GroupTaxResult result;

    public GroupTaxView(Session session) {
        super(session);
        Win.width(rate, 90);
        rate.setDecimalPlaces(1);
        rate.setMaximum(60);
        rate.setMinimum(0);
        rate.setValue(new BigDecimal("23.2"));
        rate.setFont(Ui.FontBase);
        Win.size(summary, 1200, 56);
        summary.setVerticalAlignment(JLabel.TOP);
        Win.size(note, 1200, 32);
        note.setVerticalAlignment(JLabel.TOP);

        var header = Ui.pageHeader("連結税務",
                "グループ通算を前提に、各社の所得と欠損を通算した場合の税額を試算します。");

        grid.columns.addRange(
                Ui.col("Code", "会社", 80),
                Ui.col("Name", "会社名", 220),
                Ui.moneyCol("Pretax", "税引前利益", 150),
                Ui.moneyCol("Income", "所得金額", 150),
                Ui.moneyCol("Alloc", "通算した損金", 150),
                Ui.moneyCol("Adjusted", "通算後の所得", 150),
                Ui.moneyCol("Tax", "法人税 (試算)", 150),
                Ui.moneyCol("Carried", "繰越欠損金", 140),
                Ui.col("Note", "メモ", 200));

        var card = Ui.card("会社別の所得と税額");
        card.dock(Dock.FILL);
        card.add(grid);

        var sumCard = Ui.card("通算の効果");
        sumCard.dock(Dock.BOTTOM);
        sumCard.height(110);
        Win.location(summary, 14, 40);
        sumCard.add(summary);

        var noteCard = new WPanel().dock(Dock.BOTTOM).height(36).back(Ui.Surface);
        Win.location(note, 0, 0);
        noteCard.add(note);

        add(card);
        add(buildBottom());
        add(noteCard);
        add(sumCard);
        add(buildFilter());
        add(header);
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);

        Win.add(panel, Ui.caption("年度"), 0, 14);
        Win.add(panel, year, 40, 10);
        year.onSelectedIndexChanged(this::reloadData);

        Win.add(panel, Ui.caption("法人税率 (%)"), 180, 14);
        Win.add(panel, rate, 270, 10);
        rate.onValueChanged(this::reloadData);

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);
        var refresh = Ui.primaryButton("再計算", 100);
        Win.add(bottom, refresh, 0, 6);
        refresh.addActionListener(e -> reloadData());

        var csv = Ui.normalButton("CSV出力", 100);
        Win.add(bottom, csv, 108, 6);
        csv.addActionListener(e -> export());

        return bottom;
    }

    @Override
    public void reloadData() {
        if (year.getItemCount() == 0) {
            var current = session.currentFiscalYear();
            for (var y = current + 1; y >= current - 4; y--) year.addItems(y + "年度");
            year.setSelectedIndex(1);
        }

        var text = year.getSelectedItem() == null ? "" : year.getSelectedItem().toString();
        int y;
        try {
            y = Integer.parseInt(text.replace("年度", "").strip());
        } catch (NumberFormatException ex) {
            y = session.currentFiscalYear();
        }

        result = session.groupBi.calculateGroupTax(y, rate.getValue());
        grid.rows.clear();

        for (var r : result.rows) {
            var i = Ui.addRow(grid, r.companyCode, r.companyName, r.pretaxProfit, r.taxableIncome,
                    r.allocatedLoss, r.adjustedIncome, r.corporateTax, r.carriedLoss, r.error != null ? r.error : "");

            if (r.error != null) grid.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
            else if (r.isLoss()) grid.rows.get(i).cells("Income").style().foreColor = Ui.Danger;
        }

        var total = Ui.addRow(grid, "", "合計",
                Dec.sum(result.rows, r -> r.pretaxProfit), Dec.sum(result.rows, r -> r.taxableIncome),
                Dec.sum(result.rows, r -> r.allocatedLoss), result.totalAdjustedIncome(),
                result.totalTax(), Dec.sum(result.rows, r -> r.carriedLoss), "");
        grid.rows.get(total).defaultCellStyle.font = Ui.FontBold;
        grid.rows.get(total).defaultCellStyle.backColor = Ui.PrimaryLight;

        summary.setText(Ui.toHtml(
                "黒字会社の所得合計 " + Fmt.n0(result.totalProfitIncome()) + " 円　／　赤字会社の欠損合計 " + Fmt.n0(result.totalLossIncome()) + " 円"
                + "\r\n"
                + "通算しない場合の税額 " + Fmt.n0(result.taxWithoutGrouping()) + " 円　→　通算した場合 " + Fmt.n0(result.totalTax()) + " 円"
                + "\r\n"
                + "差額 (通算による軽減額) " + Fmt.n0(result.taxSaving()) + " 円", 0));
        summary.setForeground(result.taxSaving().signum() > 0 ? Ui.Accent : Ui.TextMain);
    }

    private void export() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力するデータがありません。");
            return;
        }

        var path = FileDialogs.save(this, "名前を付けて保存", "CSV ファイル (*.csv)|*.csv",
                "連結税務試算_" + Fmt.d(LocalDate.now(), "yyyyMMdd") + ".csv", (String) null);
        if (path == null) return;

        run(() -> Ui.exportGridToCsv(grid, path));
        Ui.info(this, "CSV を出力しました。" + "\r\n" + path);
    }

    /*--- テスト用 ---*/

    public DataGridView taxGrid() {
        return grid;
    }

    public GroupTaxResult result() {
        return result;
    }
}
