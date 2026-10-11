package kikan.app.win;

import java.util.ArrayList;
import java.util.List;

/**
 * 表の 1 行 (C# の DataGridViewRow)。
 *
 * <pre>
 * C#: var i = _grid.Rows.Add(a, b, c); _grid.Rows[i].Tag = id;
 *     _grid.Rows[i].Cells["Status"].Style.ForeColor = Ui.Danger;
 *     row.Cells["Amount"].Value
 * Java: var i = grid.rows.add(a, b, c); grid.rows.get(i).tag = id;
 *     grid.rows.get(i).cells("Status").style().foreColor = Ui.Danger;
 *     row.cells("Amount").getValue()
 * </pre>
 */
public final class GridRow {
    final DataGridView owner;
    final List<GridCell> cells = new ArrayList<>();
    /** 行に結び付けた値 (C# の Tag)。 */
    public Object tag;
    /** 行の既定の見た目 (C# の DefaultCellStyle)。 */
    public final CellStyle defaultCellStyle = new CellStyle();
    public boolean readOnly;
    boolean newRow;
    boolean visible = true;

    GridRow(DataGridView owner) {
        this.owner = owner;
    }

    /** 行番号 (表示の順。C# の Index)。 */
    public int index() {
        return owner.rows.indexOf(this);
    }

    /** 入力用の空行か (C# の IsNewRow。AllowUserToAddRows のとき最後の行)。 */
    public boolean isNewRow() {
        return newRow;
    }

    /** 列名でセルを取る (C# の Cells["名前"])。 */
    public GridCell cells(String columnName) {
        int i = owner.columns.indexOf(columnName);
        if (i < 0) throw new IllegalArgumentException("列がありません: " + columnName);
        return cell(i);
    }

    /** 列番号でセルを取る (C# の Cells[i])。 */
    public GridCell cells(int columnIndex) {
        return cell(columnIndex);
    }

    GridCell cell(int columnIndex) {
        while (cells.size() <= columnIndex) cells.add(new GridCell(this));
        return cells.get(columnIndex);
    }

    public int cellCount() {
        return owner.columns.count();
    }

    public boolean isVisible() {
        return visible;
    }

    public void setVisible(boolean value) {
        visible = value;
        owner.rowsChanged();
    }

    /** 選択されているか (C# の Selected)。 */
    public boolean isSelected() {
        return owner.isRowSelected(this);
    }

    public void setSelected(boolean value) {
        owner.setRowSelected(this, value);
    }
}
