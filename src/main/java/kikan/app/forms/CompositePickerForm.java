package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.CompositePrice;

import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/** 複合単価 (歩掛) から 1 件選ぶ。内訳も見せる。 */
public final class CompositePickerForm extends FormBase {
    private final DataGridView grid = Ui.grid();
    private final DataGridView lines = Ui.grid();
    private List<CompositePrice> rows = new ArrayList<>();

    private CompositePrice selected;

    /** 選ばれた複合単価 (C# の Selected)。 */
    public CompositePrice selected() {
        return selected;
    }

    public CompositePickerForm(Session session) {
        setText("複合単価 (歩掛)");
        font(Ui.FontBase);
        clientSize(940, 560);
        backColor(Color.WHITE);

        grid.columns.addRange(
                Ui.col("Code", "コード", 130),
                Ui.col("Name", "名称", 240),
                Ui.col("Spec", "規格", 160),
                Ui.col("Unit", "単位", 60),
                Ui.moneyCol("Material", "材料", 100),
                Ui.moneyCol("Labor", "労務", 100),
                Ui.moneyCol("Machine", "機械", 100),
                Ui.moneyCol("Total", "合計単価", 120));
        Win.dock(grid, Dock.FILL);
        grid.onSelectionChanged(this::showLines);
        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) choose(); });

        var top = Ui.card("複合単価");
        top.dock(Dock.FILL);
        top.add(grid);

        lines.columns.addRange(
                Ui.col("Name", "内訳", 240),
                Ui.col("Type", "区分", 90),
                Ui.col("Unit", "単位", 60),
                Ui.col("Qty", "歩掛", 90, true),
                Ui.moneyCol("Price", "単価", 110),
                Ui.moneyCol("Amount", "金額", 110));
        Win.dock(lines, Dock.FILL);

        var bottomCard = Ui.card("内訳 (1 単位あたり)");
        bottomCard.dock(Dock.BOTTOM);
        bottomCard.height(220);
        bottomCard.add(lines);

        add(top);
        add(bottomCard);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface);
        var ok = Ui.primaryButton("選択", 110);
        ok.addActionListener(e -> choose());
        Win.add(bottom, ok, 940 - 246, 10);

        var cancel = Ui.normalButton("キャンセル", 110);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));
        Win.add(bottom, cancel, 940 - 130, 10);
        add(bottom);

        cancelButton(cancel);

        // C# は Load で読み込む (表示前に済ませておけば同じ結果)
        rows = session.estimates.listComposites(true);
        for (var c : rows) {
            var i = Ui.addRow(grid, c.compositeCode, c.compositeName, c.spec == null ? "" : c.spec, c.unitName,
                    c.materialCost, c.laborCost, c.machineCost, c.totalCost);
            grid.rows.get(i).tag = c.compositeId;
        }
        showLines();
    }

    private void showLines() {
        lines.rows.clear();
        if (!(grid.currentTag() instanceof Integer id)) return;

        var c = rows.stream().filter(x -> x.compositeId == id).findFirst().orElse(null);
        if (c == null) return;

        for (var l : c.lines)
            Ui.addRow(lines, l.itemName, l.costTypeName(), l.unitName == null ? "" : l.unitName,
                    Fmt.n(l.quantity, "0.####"), l.unitPrice, l.amount);
    }

    /** 「選択」ボタンの処理 (テストからも呼ぶ)。 */
    public void choose() {
        if (!(grid.currentTag() instanceof Integer id)) return;
        selected = rows.stream().filter(c -> c.compositeId == id).findFirst().orElse(null);
        setDialogResult(DialogResult.OK);
    }

    public DataGridView grid() { return grid; }
    public DataGridView linesGrid() { return lines; }
}
