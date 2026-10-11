package kikan.app.win;

/**
 * 表のセル (C# の DataGridViewCell)。
 * 値を変えるときは {@link #setValue(Object)} (表示の更新と CellValueChanged が起きる。C# と同じ)。
 */
public final class GridCell {
    final GridRow row;
    Object value;
    private CellStyle style;
    public boolean readOnly;
    public Object tag;
    public String toolTipText;

    GridCell(GridRow row) {
        this.row = row;
    }

    public Object getValue() {
        return value;
    }

    /** 値を変える (C# の Value = ...)。CellValueChanged が起きる。 */
    public void setValue(Object v) {
        // WinForms と同じく、値が変わらなければ CellValueChanged は起こさない
        if (java.util.Objects.equals(value, v)) return;
        value = v;
        row.owner.cellChanged(this);
    }

    /** 見た目 (C# の Style)。初めて触ったときに作る。 */
    public CellStyle style() {
        if (style == null) style = new CellStyle();
        return style;
    }

    CellStyle styleOrNull() {
        return style;
    }

    public GridRow owningRow() {
        return row;
    }

    /** 列番号 (C# の ColumnIndex)。 */
    public int columnIndex() {
        return row.cells.indexOf(this);
    }

    /** 列 (C# の OwningColumn)。 */
    public GridColumn owningColumn() {
        return row.owner.columns.get(columnIndex());
    }

    /** 表示している文字列 (C# の FormattedValue)。 */
    public String formattedValue() {
        return row.owner.format(row, columnIndex(), value);
    }

    @Override
    public String toString() {
        return value == null ? "" : value.toString();
    }
}
