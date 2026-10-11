package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.models.UnitPrice;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/** 単価マスタから 1 件選ぶ。 */
public final class UnitPricePickerForm extends FormBase {
    private final Session session;
    private final DataGridView grid = Ui.grid();
    private final TextBox keyword = Ui.text(240);
    private List<UnitPrice> rows = new ArrayList<>();

    private UnitPrice selected;

    /** 選ばれた単価 (C# の Selected)。 */
    public UnitPrice selected() {
        return selected;
    }

    public UnitPricePickerForm(Session session) {
        this.session = session;

        setText("単価マスタ");
        font(Ui.FontBase);
        clientSize(900, 520);
        backColor(Color.WHITE);

        grid.columns.addRange(
                Ui.col("Code", "コード", 120),
                Ui.col("Name", "名称", 260),
                Ui.col("Spec", "規格", 200),
                Ui.col("Type", "原価区分", 90),
                Ui.col("Unit", "単位", 60),
                Ui.moneyCol("Price", "単価", 110),
                Ui.col("Source", "出典", 150));
        Win.dock(grid, Dock.FILL);
        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) choose(); });
        add(grid);

        var top = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface).padding(10, 8, 10, 8);
        keyword.setPlaceholderText("名称・コード・規格");
        Win.add(top, keyword, 10, 9);

        var search = Ui.primaryButton("検索", 80);
        search.addActionListener(e -> load2());
        Win.add(top, search, 262, 8);
        add(top);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(10);
        var ok = Ui.primaryButton("選択", 110);
        ok.addActionListener(e -> choose());
        Win.add(bottom, ok, 900 - 246, 10);

        var cancel = Ui.normalButton("キャンセル", 110);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));
        Win.add(bottom, cancel, 900 - 130, 10);
        add(bottom);

        acceptButton(search);
        cancelButton(cancel);

        // C# は Load で読み込む (表示前に済ませておけば同じ結果)
        load2();
    }

    private void load2() {
        rows = session.estimates.listUnitPrices(keyword.getText().strip());
        grid.rows.clear();
        for (var p : rows) {
            var i = Ui.addRow(grid, p.priceCode, p.priceName, p.spec == null ? "" : p.spec, p.costTypeName(),
                    p.unitName, p.price, p.sourceName == null ? "" : p.sourceName);
            grid.rows.get(i).tag = p.unitPriceId;
        }
    }

    /** 「選択」ボタンの処理 (テストからも呼ぶ)。 */
    public void choose() {
        if (!(grid.currentTag() instanceof Integer id)) return;
        selected = rows.stream().filter(p -> p.unitPriceId == id).findFirst().orElse(null);
        setDialogResult(DialogResult.OK);
    }

    public DataGridView grid() { return grid; }
}
