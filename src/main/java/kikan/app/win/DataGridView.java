package kikan.app.win;

import kikan.app.Ui;
import kikan.core.Fmt;

import javax.swing.AbstractCellEditor;
import javax.swing.BorderFactory;
import javax.swing.DefaultCellEditor;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;
import javax.swing.event.ChangeEvent;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableCellEditor;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EventObject;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * C# の DataGridView と同じ使い方ができる表。中身は JTable。
 *
 * <pre>
 * C#                                         Java
 * _grid.Columns.AddRange(a, b, c)            grid.columns.addRange(a, b, c)
 * _grid.Columns["X"].Visible = false         grid.columns.get("X").setVisible(false)
 * _grid.Rows.Clear()                         grid.rows.clear()
 * var i = _grid.Rows.Add(v1, v2)             var i = grid.rows.add(v1, v2)
 * _grid.Rows[i].Tag = x                      grid.rows.get(i).tag = x
 * _grid.Rows[i].Cells["X"].Value             grid.rows.get(i).cells("X").getValue()
 * _grid.Rows[i].Cells["X"].Value = v         grid.rows.get(i).cells("X").setValue(v)
 * _grid.Rows[i].Cells["X"].Style.ForeColor   grid.rows.get(i).cells("X").style().foreColor
 * _grid.Rows[i].DefaultCellStyle.BackColor   grid.rows.get(i).defaultCellStyle.backColor
 * _grid.Rows.Count                           grid.rows.count()
 * foreach (DataGridViewRow r in _grid.Rows)  for (var r : grid.rows)
 * _grid.CurrentRow?.Tag                      grid.getCurrentRow() == null ? null : grid.getCurrentRow().tag   (grid.currentTag())
 * _grid.CurrentRow.Index                     grid.getCurrentRow().index()
 * _grid.CellDoubleClick += (_, e) => ...     grid.onCellDoubleClick(e -> ...)  (e.rowIndex / e.columnIndex)
 * _grid.SelectionChanged += ...              grid.onSelectionChanged(() -> ...)
 * _grid.CellValueChanged += (_, e) => ...    grid.onCellValueChanged(e -> ...)
 * _grid.ReadOnly = false                     grid.setReadOnly(false)
 * _grid.AllowUserToAddRows = true            grid.setAllowUserToAddRows(true)
 * _grid.CommitEdit(...) / EndEdit()          grid.commitEdit() / grid.endEdit()
 * </pre>
 *
 * 行の番号は表示の順 (見出しを押して並べ替えると、C# と同じく行そのものが並び替わる)。
 */
public class DataGridView extends JScrollPane {

    /** セルのイベントの引数 (C# の DataGridViewCellEventArgs)。 */
    public static final class CellEvent {
        public final int rowIndex;
        public final int columnIndex;

        public CellEvent(int rowIndex, int columnIndex) {
            this.rowIndex = rowIndex;
            this.columnIndex = columnIndex;
        }
    }

    public enum SelectionMode { FULL_ROW_SELECT, CELL_SELECT }

    public enum AutoSizeColumns { NONE, FILL }

    public enum CellBorder { SINGLE_HORIZONTAL, SINGLE, NONE }

    public final Columns columns = new Columns();
    public final Rows rows = new Rows();

    /** 表全体の既定の見た目 (C# の DefaultCellStyle)。 */
    public final CellStyle defaultCellStyle = new CellStyle();
    /** 交互の行の見た目 (C# の AlternatingRowsDefaultCellStyle)。 */
    public final CellStyle alternatingRowsDefaultCellStyle = new CellStyle();
    /** 見出しの見た目 (C# の ColumnHeadersDefaultCellStyle)。 */
    public final CellStyle columnHeadersDefaultCellStyle = new CellStyle();

    private final Table table;
    private final Model model = new Model();
    private boolean readOnly = true;
    private boolean allowUserToAddRows;
    private boolean allowUserToDeleteRows;
    private boolean multiSelect;
    private SelectionMode selectionMode = SelectionMode.FULL_ROW_SELECT;
    private AutoSizeColumns autoSizeColumnsMode = AutoSizeColumns.NONE;
    private int rowHeight = 26;
    private int columnHeadersHeight = 32;
    private boolean suppressEvents;
    private int sortColumn = -1;
    private boolean sortAscending = true;

    private final List<Consumer<CellEvent>> cellDoubleClick = new ArrayList<>();
    private final List<Consumer<CellEvent>> cellClick = new ArrayList<>();
    private final List<Consumer<CellEvent>> cellValueChanged = new ArrayList<>();
    private final List<Consumer<CellEvent>> cellEndEdit = new ArrayList<>();
    private final List<Consumer<CellEvent>> cellBeginEdit = new ArrayList<>();
    private final List<Runnable> selectionChanged = new ArrayList<>();
    private final List<Runnable> dirtyStateChanged = new ArrayList<>();
    private final List<Consumer<KeyEvent>> keyDown = new ArrayList<>();
    private final List<Consumer<GridRow>> userDeletedRow = new ArrayList<>();
    private final List<Consumer<GridRow>> userAddedRow = new ArrayList<>();

    public DataGridView() {
        table = new Table();
        setViewportView(table);
        setBorder(BorderFactory.createEmptyBorder());
        getViewport().setBackground(Color.WHITE);
        setBackground(Color.WHITE);
        table.setFillsViewportHeight(true);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.getTableHeader().setReorderingAllowed(false);
        table.setRowHeight(rowHeight);
        table.setShowVerticalLines(false);
        table.setShowHorizontalLines(true);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setGridColor(Ui.Border);
        table.setFont(Ui.FontBase);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowSelectionAllowed(true);
        table.setColumnSelectionAllowed(false);
        table.setSurrendersFocusOnKeystroke(true);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        table.setDefaultRenderer(Object.class, new Renderer());
        table.getTableHeader().setDefaultRenderer(new HeaderRenderer());
        table.getTableHeader().setPreferredSize(new Dimension(10, columnHeadersHeight));
        // Enter で次の行へ (WinForms と同じ)。Tab は次のセル
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "selectNextRowCell");

        defaultCellStyle.backColor = Color.WHITE;
        defaultCellStyle.foreColor = Ui.TextMain;
        defaultCellStyle.font = Ui.FontBase;
        defaultCellStyle.alignment = CellStyle.Align.LEFT;
        defaultCellStyle.selectionBackColor = new Color(207, 226, 243);
        defaultCellStyle.selectionForeColor = Ui.TextMain;
        defaultCellStyle.padding = new Insets(2, 6, 2, 6);
        columnHeadersDefaultCellStyle.backColor = Ui.PrimaryLight;
        columnHeadersDefaultCellStyle.foreColor = Ui.PrimaryDark;
        columnHeadersDefaultCellStyle.font = Ui.FontBold;
        columnHeadersDefaultCellStyle.padding = new Insets(0, 6, 0, 6);

        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) fireSelectionChanged();
        });
        table.getColumnModel().getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && selectionMode == SelectionMode.CELL_SELECT) fireSelectionChanged();
        });

        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int r = table.rowAtPoint(e.getPoint());
                int c = table.columnAtPoint(e.getPoint());
                if (r < 0 || c < 0) return;
                var ev = new CellEvent(r, table.convertColumnIndexToModel(c));
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    for (var h : List.copyOf(cellDoubleClick)) h.accept(ev);
                } else if (e.getClickCount() == 1) {
                    var col = columns.get(ev.columnIndex);
                    if (col.kind == GridColumn.Kind.BUTTON || col.kind == GridColumn.Kind.CHECK) {
                        // ボタン・チェックは CellContentClick 相当として CellClick を出す
                    }
                    for (var h : List.copyOf(cellClick)) h.accept(ev);
                }
            }
        });
        table.getTableHeader().addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                int c = table.columnAtPoint(e.getPoint());
                if (c < 0) return;
                int mc = table.convertColumnIndexToModel(c);
                var col = columns.get(mc);
                if (col.sortMode != GridColumn.SortMode.AUTOMATIC) return;
                if (table.isEditing()) table.getCellEditor().stopCellEditing();
                boolean asc = sortColumn != mc || !sortAscending;
                sort(mc, asc);
            }
        });
        table.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                for (var h : List.copyOf(keyDown)) {
                    h.accept(e);
                    if (e.isConsumed()) return;
                }
                if (e.getKeyCode() == KeyEvent.VK_DELETE && allowUserToDeleteRows && !readOnly && !table.isEditing()) {
                    var sel = selectedRows();
                    for (var row : sel) {
                        if (row.isNewRow()) continue;
                        rows.remove(row);
                        for (var h : List.copyOf(userDeletedRow)) h.accept(row);
                    }
                    e.consume();
                }
            }
        });
    }

    /** 中の JTable (細かい調整が要るとき)。 */
    public JTable table() {
        return table;
    }

    /*================================================================
     * 設定
     *==============================================================*/

    public boolean isReadOnly() {
        return readOnly;
    }

    public void setReadOnly(boolean value) {
        readOnly = value;
        if (value && table.isEditing()) table.getCellEditor().cancelCellEditing();
    }

    public boolean isAllowUserToAddRows() {
        return allowUserToAddRows;
    }

    /** 最後に入力用の空行を出す (C# の AllowUserToAddRows)。 */
    public void setAllowUserToAddRows(boolean value) {
        if (allowUserToAddRows == value) return;
        allowUserToAddRows = value;
        if (value) {
            var r = new GridRow(this);
            r.newRow = true;
            rows.list.add(r);
        } else {
            rows.list.removeIf(GridRow::isNewRow);
        }
        rowsChanged();
    }

    public void setAllowUserToDeleteRows(boolean value) {
        allowUserToDeleteRows = value;
    }

    public void setMultiSelect(boolean value) {
        multiSelect = value;
        table.setSelectionMode(value ? ListSelectionModel.MULTIPLE_INTERVAL_SELECTION : ListSelectionModel.SINGLE_SELECTION);
    }

    public boolean isMultiSelect() {
        return multiSelect;
    }

    /** 行全体を選ぶか、セルを選ぶか (C# の SelectionMode)。 */
    public void setSelectionMode(SelectionMode mode) {
        selectionMode = mode;
        if (mode == SelectionMode.CELL_SELECT) {
            table.setCellSelectionEnabled(true);
        } else {
            table.setCellSelectionEnabled(false);
            table.setRowSelectionAllowed(true);
            table.setColumnSelectionAllowed(false);
        }
    }

    /** 列の幅の決め方 (C# の AutoSizeColumnsMode = Fill で全列を幅いっぱいに)。 */
    public void setAutoSizeColumnsMode(AutoSizeColumns mode) {
        autoSizeColumnsMode = mode;
        table.revalidate();
        table.repaint();
    }

    /** 行の高さ (C# の RowTemplate.Height)。 */
    public void setRowHeight(int h) {
        rowHeight = h;
        table.setRowHeight(h);
    }

    /** 見出しの高さ (C# の ColumnHeadersHeight)。 */
    public void setColumnHeadersHeight(int h) {
        columnHeadersHeight = h;
        table.getTableHeader().setPreferredSize(new Dimension(10, h));
        table.getTableHeader().revalidate();
    }

    /** 見出しを出すか (C# の ColumnHeadersVisible)。 */
    public void setColumnHeadersVisible(boolean visible) {
        if (visible) setColumnHeaderView(table.getTableHeader());
        else setColumnHeaderView(null);
        table.getTableHeader().setVisible(visible);
    }

    /** 罫線 (C# の CellBorderStyle)。 */
    public void setCellBorderStyle(CellBorder style) {
        switch (style) {
            case SINGLE -> {
                table.setShowVerticalLines(true);
                table.setShowHorizontalLines(true);
                table.setIntercellSpacing(new Dimension(1, 1));
            }
            case NONE -> {
                table.setShowVerticalLines(false);
                table.setShowHorizontalLines(false);
                table.setIntercellSpacing(new Dimension(0, 0));
            }
            default -> {
                table.setShowVerticalLines(false);
                table.setShowHorizontalLines(true);
                table.setIntercellSpacing(new Dimension(0, 1));
            }
        }
    }

    public void setGridColor(Color c) {
        table.setGridColor(c);
    }

    public void setBackgroundColor(Color c) {
        getViewport().setBackground(c);
        table.setBackground(c);
    }

    @Override
    public void setFont(Font font) {
        super.setFont(font);
        if (table != null) {
            table.setFont(font);
            defaultCellStyle.font = font;
        }
    }

    /** 表示の更新 (セルの見た目を後から変えたとき)。 */
    public void refresh() {
        table.repaint();
        table.getTableHeader().repaint();
    }

    /*================================================================
     * イベント
     *==============================================================*/

    public void onCellDoubleClick(Consumer<CellEvent> h) { cellDoubleClick.add(h); }
    public void onCellClick(Consumer<CellEvent> h) { cellClick.add(h); }
    /** C# の CellContentClick (ボタン列・チェック列の押下) も CellClick で受ける。 */
    public void onCellContentClick(Consumer<CellEvent> h) { cellClick.add(h); }
    public void onCellValueChanged(Consumer<CellEvent> h) { cellValueChanged.add(h); }
    public void onCellEndEdit(Consumer<CellEvent> h) { cellEndEdit.add(h); }
    public void onCellBeginEdit(Consumer<CellEvent> h) { cellBeginEdit.add(h); }
    public void onSelectionChanged(Runnable h) { selectionChanged.add(h); }
    /** C# の CurrentCellDirtyStateChanged。Java では入力の確定と同時に CellValueChanged も起きる。 */
    public void onCurrentCellDirtyStateChanged(Runnable h) { dirtyStateChanged.add(h); }
    /** C# の DataError。Java の表では起きないので登録しても何もしない。 */
    public void onDataError(Runnable h) { }
    public void onKeyDown(Consumer<KeyEvent> h) { keyDown.add(h); }
    public void onUserDeletedRow(Consumer<GridRow> h) { userDeletedRow.add(h); }
    public void onUserAddedRow(Consumer<GridRow> h) { userAddedRow.add(h); }

    private void fireSelectionChanged() {
        if (suppressEvents) return;
        for (var h : List.copyOf(selectionChanged)) h.run();
    }

    void cellChanged(GridCell cell) {
        int r = rows.indexOf(cell.row);
        int c = cell.columnIndex();
        if (r >= 0 && c >= 0) {
            int vr = viewIndexOfRow(r);
            if (vr >= 0) model.fireTableCellUpdated(vr, c);
        }
        if (!suppressEvents && r >= 0) {
            var ev = new CellEvent(r, c);
            for (var h : List.copyOf(cellValueChanged)) h.accept(ev);
        }
    }

    /*================================================================
     * 現在行・選択
     *==============================================================*/

    /** 現在の行 (C# の CurrentRow)。無ければ null。 */
    public GridRow getCurrentRow() {
        int vr = table.getSelectionModel().getLeadSelectionIndex();
        if (vr < 0 || vr >= table.getRowCount() || !table.isRowSelected(vr)) {
            vr = table.getSelectedRow();
        }
        if (vr < 0 || vr >= table.getRowCount()) return null;
        return visibleRow(vr);
    }

    /** 現在の行の Tag (C# の CurrentRow?.Tag)。 */
    public Object currentTag() {
        var r = getCurrentRow();
        return r == null ? null : r.tag;
    }

    /** 現在のセル (C# の CurrentCell)。無ければ null。 */
    public GridCell getCurrentCell() {
        var r = getCurrentRow();
        if (r == null) return null;
        int vc = table.getColumnModel().getSelectionModel().getLeadSelectionIndex();
        if (vc < 0 || vc >= table.getColumnCount()) vc = Math.max(0, table.getSelectedColumn());
        if (table.getColumnCount() == 0) return null;
        return r.cell(table.convertColumnIndexToModel(Math.min(vc, table.getColumnCount() - 1)));
    }

    /** 現在のセルを移す (C# の CurrentCell = grid.Rows[r].Cells[c])。null で選択解除。 */
    public void setCurrentCell(GridCell cell) {
        if (cell == null) {
            clearSelection();
            return;
        }
        int r = viewIndexOfRow(rows.indexOf(cell.row));
        int c = table.convertColumnIndexToView(cell.columnIndex());
        if (r < 0) return;
        if (c < 0) c = 0;
        table.changeSelection(r, c, false, false);
    }

    /** 行を選んで見える位置へ (C# の CurrentCell = row.Cells[0])。 */
    public void selectRow(int rowIndex) {
        int vr = viewIndexOfRow(rowIndex);
        if (vr < 0) return;
        int vc = Math.max(0, table.getSelectedColumn());
        if (table.getColumnCount() > 0) table.changeSelection(vr, Math.min(vc, table.getColumnCount() - 1), false, false);
        else table.setRowSelectionInterval(vr, vr);
        table.scrollRectToVisible(table.getCellRect(vr, 0, true));
    }

    public void clearSelection() {
        table.clearSelection();
    }

    /** 選ばれている行 (C# の SelectedRows)。並びは表示の順。 */
    public List<GridRow> selectedRows() {
        var list = new ArrayList<GridRow>();
        for (int vr : table.getSelectedRows()) {
            if (vr >= 0 && vr < table.getRowCount()) list.add(visibleRow(vr));
        }
        return list;
    }

    boolean isRowSelected(GridRow row) {
        int vr = viewIndexOfRow(rows.indexOf(row));
        return vr >= 0 && table.isRowSelected(vr);
    }

    void setRowSelected(GridRow row, boolean value) {
        int vr = viewIndexOfRow(rows.indexOf(row));
        if (vr < 0) return;
        if (value) {
            if (multiSelect) table.addRowSelectionInterval(vr, vr);
            else table.setRowSelectionInterval(vr, vr);
        } else {
            table.removeRowSelectionInterval(vr, vr);
        }
    }

    /** 先頭に表示する行 (C# の FirstDisplayedScrollingRowIndex)。 */
    public void setFirstDisplayedScrollingRowIndex(int rowIndex) {
        int vr = viewIndexOfRow(rowIndex);
        if (vr < 0) return;
        var rect = table.getCellRect(vr, 0, true);
        rect.height = getViewport().getHeight();
        table.scrollRectToVisible(rect);
    }

    /*================================================================
     * 編集
     *==============================================================*/

    /** 入力中の値を確定する (C# の CommitEdit / EndEdit)。 */
    public boolean commitEdit() {
        if (table.isEditing()) return table.getCellEditor().stopCellEditing();
        return true;
    }

    public boolean endEdit() {
        return commitEdit();
    }

    public void cancelEdit() {
        if (table.isEditing()) table.getCellEditor().cancelCellEditing();
    }

    public boolean isCurrentCellInEditMode() {
        return table.isEditing();
    }

    /** 現在のセルの編集を始める (C# の BeginEdit)。 */
    public void beginEdit() {
        int r = table.getSelectedRow();
        int c = table.getSelectedColumn();
        if (r >= 0 && c >= 0) table.editCellAt(r, c);
    }

    /*================================================================
     * 並べ替え
     *==============================================================*/

    /** 列で並べ替える (C# の Sort(column, direction))。行そのものが並び替わる。 */
    public void sort(int columnIndex, boolean ascending) {
        commitEdit();
        var selected = getCurrentRow();
        sortColumn = columnIndex;
        sortAscending = ascending;
        var newRow = rows.list.stream().filter(GridRow::isNewRow).toList();
        var normal = new ArrayList<>(rows.list.stream().filter(r -> !r.isNewRow()).toList());
        Comparator<GridRow> cmp = (a, b) -> compareValues(a.cell(columnIndex).value, b.cell(columnIndex).value);
        normal.sort(ascending ? cmp : cmp.reversed());
        rows.list.clear();
        rows.list.addAll(normal);
        rows.list.addAll(newRow);
        suppressEvents = true;
        try {
            rowsChanged();
            if (selected != null) selectRow(rows.indexOf(selected));
        } finally {
            suppressEvents = false;
        }
        table.getTableHeader().repaint();
        fireSelectionChanged();
    }

    public void sort(String columnName, boolean ascending) {
        sort(columns.indexOf(columnName), ascending);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static int compareValues(Object a, Object b) {
        if (a == null || "".equals(a)) return (b == null || "".equals(b)) ? 0 : -1;
        if (b == null || "".equals(b)) return 1;
        if (a instanceof Number na && b instanceof Number nb) {
            return toDecimal(na).compareTo(toDecimal(nb));
        }
        if (a instanceof Comparable ca && a.getClass() == b.getClass()) {
            return ca.compareTo(b);
        }
        return a.toString().compareTo(b.toString());
    }

    private static BigDecimal toDecimal(Number n) {
        if (n instanceof BigDecimal d) return d;
        if (n instanceof Double || n instanceof Float) return BigDecimal.valueOf(n.doubleValue());
        return BigDecimal.valueOf(n.longValue());
    }

    /*================================================================
     * 表示の書式
     *==============================================================*/

    CellStyle effectiveStyle(GridRow row, int columnIndex, int rowIndex) {
        var col = columnIndex >= 0 && columnIndex < columns.count() ? columns.get(columnIndex) : null;
        var cell = columnIndex >= 0 && columnIndex < row.cells.size() ? row.cells.get(columnIndex).styleOrNull() : null;
        var alt = rowIndex % 2 == 1 ? alternatingRowsDefaultCellStyle : null;
        return CellStyle.merge(cell, row.defaultCellStyle, alt, col == null ? null : col.defaultCellStyle, defaultCellStyle);
    }

    /** 値を、列・セルの書式で文字列にする (C# の FormattedValue)。 */
    String format(GridRow row, int columnIndex, Object value) {
        if (value == null) return "";
        var col = columns.get(columnIndex);
        if (col.kind == GridColumn.Kind.COMBO) {
            var item = col.itemForValue(value);
            return item != null ? col.displayOf(item) : value.toString();
        }
        var style = effectiveStyle(row, columnIndex, 0);
        return formatValue(value, style.format);
    }

    /** C# の書式文字列で値を文字列にする。 */
    public static String formatValue(Object value, String format) {
        if (value == null) return "";
        if (value instanceof Boolean b) return b ? "True" : "False";
        if (format == null || format.isEmpty()) {
            if (value instanceof BigDecimal d) return d.toPlainString();
            if (value instanceof java.time.LocalDateTime t) return Fmt.general(t);
            if (value instanceof java.time.LocalDate t) return Fmt.date(t);
            return value.toString();
        }
        if (value instanceof Number) {
            var f = format.trim();
            if (f.length() >= 1 && f.length() <= 3 && Character.isLetter(f.charAt(0))
                    && (f.length() == 1 || f.substring(1).chars().allMatch(Character::isDigit))) {
                int digits = f.length() > 1 ? Integer.parseInt(f.substring(1)) : 2;
                return switch (Character.toUpperCase(f.charAt(0))) {
                    case 'N' -> Fmt.nd(value, digits);
                    case 'F' -> Fmt.f(value, digits);
                    case 'P' -> Fmt.p(value, f.length() > 1 ? digits : 2);
                    case 'C' -> "¥" + Fmt.nd(value, f.length() > 1 ? digits : 0);
                    case 'D' -> {
                        var s = String.valueOf(((Number) value).longValue());
                        yield f.length() > 1 && s.length() < digits ? "0".repeat(digits - s.length()) + s : s;
                    }
                    default -> value.toString();
                };
            }
            return Fmt.n(value, f);
        }
        if (value instanceof TemporalAccessor t) {
            return Fmt.d(t, format);
        }
        return value.toString();
    }

    /*================================================================
     * 列
     *==============================================================*/

    /** 列の集まり (C# の Columns)。 */
    public final class Columns implements Iterable<GridColumn> {
        final List<GridColumn> list = new ArrayList<>();

        public GridColumn add(GridColumn c) {
            c.owner = DataGridView.this;
            list.add(c);
            for (var r : rows.list) r.cell(list.size() - 1);
            columnsChanged();
            return c;
        }

        /** C# の Columns.Add(name, header) (文字の列を足す)。 */
        public GridColumn add(String name, String header) {
            return add(GridColumn.text(name, header, 100));
        }

        public void addRange(GridColumn... cols) {
            for (var c : cols) {
                c.owner = DataGridView.this;
                list.add(c);
            }
            for (var r : rows.list) r.cell(list.size() - 1);
            columnsChanged();
        }

        public void clear() {
            list.clear();
            columnsChanged();
        }

        public void remove(String name) {
            int i = indexOf(name);
            if (i < 0) return;
            list.remove(i);
            for (var r : rows.list) if (r.cells.size() > i) r.cells.remove(i);
            columnsChanged();
        }

        public GridColumn get(int i) {
            return list.get(i);
        }

        /** 名前で列を取る (C# の Columns["名前"])。無ければ null。 */
        public GridColumn get(String name) {
            int i = indexOf(name);
            return i < 0 ? null : list.get(i);
        }

        public int indexOf(String name) {
            for (int i = 0; i < list.size(); i++) {
                if (Objects.equals(list.get(i).name, name)) return i;
            }
            return -1;
        }

        int indexOf(GridColumn c) {
            return list.indexOf(c);
        }

        public boolean contains(String name) {
            return indexOf(name) >= 0;
        }

        public int count() {
            return list.size();
        }

        public List<GridColumn> list() {
            return List.copyOf(list);
        }

        public Stream<GridColumn> stream() {
            return list.stream();
        }

        @Override
        public Iterator<GridColumn> iterator() {
            return List.copyOf(list).iterator();
        }
    }

    void columnsChanged() {
        model.fireTableStructureChanged();
        rebuildColumnModel();
    }

    private void rebuildColumnModel() {
        var cm = table.getColumnModel();
        while (cm.getColumnCount() > 0) cm.removeColumn(cm.getColumn(0));
        for (int i = 0; i < columns.list.size(); i++) {
            var col = columns.list.get(i);
            if (!col.visible) continue;
            var tc = new TableColumn(i, col.width);
            tc.setHeaderValue(col.headerText);
            tc.setPreferredWidth(col.width);
            tc.setMinWidth(Math.max(1, col.minimumWidth));
            tc.setCellRenderer(col.kind == GridColumn.Kind.CHECK ? new CheckRenderer() : new Renderer());
            tc.setCellEditor(editorFor(col));
            cm.addColumn(tc);
        }
        // 列の幅をユーザーが変えたら覚えておく
        table.revalidate();
        table.repaint();
        if (getColumnHeader() != null) getColumnHeader().revalidate();
    }

    private TableCellEditor editorFor(GridColumn col) {
        return switch (col.kind) {
            case CHECK -> new CheckEditor();
            case COMBO -> new ComboEditor(col);
            case BUTTON -> null;
            default -> {
                var tf = new JTextField();
                tf.setFont(col.defaultCellStyle.font != null ? col.defaultCellStyle.font : Ui.FontBase);
                tf.setBorder(BorderFactory.createLineBorder(Ui.Primary));
                if (col.defaultCellStyle.alignment == CellStyle.Align.RIGHT) tf.setHorizontalAlignment(SwingConstants.RIGHT);
                var ed = new DefaultCellEditor(tf) {
                    @Override
                    public Component getTableCellEditorComponent(JTable t, Object value, boolean isSelected, int row, int column) {
                        var c = super.getTableCellEditorComponent(t, value == null ? "" : value instanceof String ? value
                                : formatForEdit(value), isSelected, row, column);
                        SwingUtilities.invokeLater(tf::selectAll);
                        return c;
                    }

                    @Override
                    public boolean isCellEditable(EventObject e) {
                        if (e instanceof MouseEvent me) return me.getClickCount() >= 2;
                        return true;
                    }
                };
                ed.setClickCountToStart(2);
                yield ed;
            }
        };
    }

    private static String formatForEdit(Object value) {
        if (value instanceof BigDecimal d) return d.stripTrailingZeros().toPlainString();
        if (value instanceof java.time.LocalDate d) return Fmt.date(d);
        return value.toString();
    }

    /*================================================================
     * 行
     *==============================================================*/

    /** 行の集まり (C# の Rows)。 */
    public final class Rows implements Iterable<GridRow> {
        final List<GridRow> list = new ArrayList<>();

        /** 行を足して、その行番号を返す (C# の Rows.Add(values))。null は空欄。 */
        public int add(Object... values) {
            var row = new GridRow(DataGridView.this);
            for (int i = 0; i < columns.count(); i++) {
                row.cell(i).value = values != null && i < values.length ? values[i] : null;
            }
            int at = insertionPoint();
            list.add(at, row);
            boolean first = rowCountWithoutNew() == 1;
            // 行の追加だけを知らせる (DataChanged だと JTable が選択を消してしまう)
            int vr = viewIndexOfRow(at);
            if (vr >= 0) model.fireTableRowsInserted(vr, vr);
            if (first && table.getSelectedRow() < 0 && !allowUserToAddRows) autoSelectFirst();
            return at;
        }

        /** 空の行を足す (C# の Rows.Add())。 */
        public int add() {
            return add(new Object[0]);
        }

        /** 何行かまとめて空行を足す (C# の Rows.Add(count))。 */
        public int addEmpty(int count) {
            int last = -1;
            for (int i = 0; i < count; i++) last = add(new Object[0]);
            return last;
        }

        /** C# の Rows.Insert(index, values)。 */
        public void insert(int index, Object... values) {
            var row = new GridRow(DataGridView.this);
            for (int i = 0; i < columns.count(); i++) {
                row.cell(i).value = values != null && i < values.length ? values[i] : null;
            }
            int at = Math.min(index, insertionPoint());
            list.add(at, row);
            int vr = viewIndexOfRow(at);
            if (vr >= 0) model.fireTableRowsInserted(vr, vr);
        }

        private int insertionPoint() {
            int at = list.size();
            if (!list.isEmpty() && list.get(list.size() - 1).isNewRow()) at = list.size() - 1;
            return at;
        }

        private int rowCountWithoutNew() {
            int n = 0;
            for (var r : list) if (!r.isNewRow()) n++;
            return n;
        }

        /** すべての行を消す (入力用の空行は残す)。 */
        public void clear() {
            if (table.isEditing()) table.getCellEditor().cancelCellEditing();
            list.removeIf(r -> !r.isNewRow());
            sortColumn = -1;
            boolean had = table.getSelectedRow() >= 0;
            suppressEvents = true;
            try {
                model.fireTableDataChanged();
            } finally {
                suppressEvents = false;
            }
            if (had) fireSelectionChanged();
            table.getTableHeader().repaint();
        }

        public void remove(GridRow row) {
            if (row.isNewRow()) return;
            if (table.isEditing()) table.getCellEditor().cancelCellEditing();
            int vr = viewIndexOfRow(list.indexOf(row));
            list.remove(row);
            model.fireTableDataChanged();
            if (vr >= 0 && table.getRowCount() > 0) {
                int sel = Math.min(vr, table.getRowCount() - 1);
                table.setRowSelectionInterval(sel, sel);
            }
        }

        public void removeAt(int index) {
            remove(list.get(index));
        }

        public GridRow get(int index) {
            return list.get(index);
        }

        /** 行数 (C# の Rows.Count。入力用の空行も数える)。 */
        public int count() {
            return list.size();
        }

        int indexOf(GridRow r) {
            return list.indexOf(r);
        }

        /** すべての行 (入力用の空行も含む。C# の Rows.Cast&lt;DataGridViewRow&gt;())。 */
        public List<GridRow> list() {
            return List.copyOf(list);
        }

        public Stream<GridRow> stream() {
            return List.copyOf(list).stream();
        }

        @Override
        public Iterator<GridRow> iterator() {
            return List.copyOf(list).iterator();
        }
    }

    private void autoSelectFirst() {
        if (table.getRowCount() == 0) return;
        if (table.getColumnCount() > 0) table.changeSelection(0, 0, false, false);
        else table.setRowSelectionInterval(0, 0);
    }

    void rowsChanged() {
        model.fireTableDataChanged();
    }

    /*--- 非表示の行を飛ばした「表示の行」との対応 ---*/

    private boolean allVisible() {
        for (var r : rows.list) if (!r.visible) return false;
        return true;
    }

    GridRow visibleRow(int viewIndex) {
        if (allVisible()) return rows.list.get(viewIndex);
        int n = -1;
        for (var r : rows.list) {
            if (!r.visible) continue;
            if (++n == viewIndex) return r;
        }
        throw new IndexOutOfBoundsException(viewIndex);
    }

    int viewIndexOfRow(int rowIndex) {
        if (rowIndex < 0) return -1;
        if (allVisible()) return rowIndex;
        if (!rows.list.get(rowIndex).visible) return -1;
        int n = -1;
        for (int i = 0; i <= rowIndex; i++) if (rows.list.get(i).visible) n++;
        return n;
    }

    /*================================================================
     * JTable の中身
     *==============================================================*/

    private final class Model extends AbstractTableModel {
        @Override
        public int getRowCount() {
            if (allVisible()) return rows.list.size();
            int n = 0;
            for (var r : rows.list) if (r.visible) n++;
            return n;
        }

        @Override
        public int getColumnCount() {
            return columns.list.size();
        }

        @Override
        public String getColumnName(int column) {
            return columns.list.get(column).headerText;
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            return visibleRow(rowIndex).cell(columnIndex).value;
        }

        @Override
        public boolean isCellEditable(int rowIndex, int columnIndex) {
            if (readOnly) return false;
            var col = columns.list.get(columnIndex);
            if (col.readOnly || col.kind == GridColumn.Kind.BUTTON) return false;
            var row = visibleRow(rowIndex);
            if (row.readOnly) return false;
            return !row.cell(columnIndex).readOnly;
        }

        @Override
        public void setValueAt(Object aValue, int rowIndex, int columnIndex) {
            var row = visibleRow(rowIndex);
            var col = columns.list.get(columnIndex);
            if (col.kind == GridColumn.Kind.TEXT && "".equals(aValue) && row.cell(columnIndex).value == null) return;
            if (row.isNewRow()) {
                // 入力用の空行に書いたら本物の行にして、新しい空行を足す
                row.newRow = false;
                var fresh = new GridRow(DataGridView.this);
                fresh.newRow = true;
                rows.list.add(fresh);
                fireTableRowsInserted(rows.list.size() - 1, rows.list.size() - 1);
                for (var h : List.copyOf(userAddedRow)) h.accept(row);
            }
            var old = row.cell(columnIndex).value;
            if (Objects.equals(old, aValue)) return;
            row.cell(columnIndex).value = aValue;
            fireTableCellUpdated(rowIndex, columnIndex);
            if (!suppressEvents) {
                for (var h : List.copyOf(dirtyStateChanged)) h.run();
                var ev = new CellEvent(rows.indexOf(row), columnIndex);
                for (var h : List.copyOf(cellValueChanged)) h.accept(ev);
            }
        }
    }

    private final class Table extends JTable {
        Table() {
            super(model);
            setAutoCreateColumnsFromModel(false);
        }

        @Override
        public void doLayout() {
            // 幅いっぱいに広げる列 (Fill) の幅を、残りの幅から決める
            var cm = getColumnModel();
            int avail = getParent() != null ? getParent().getWidth() : getWidth();
            boolean allFill = autoSizeColumnsMode == AutoSizeColumns.FILL;
            float weight = 0;
            int fixed = 0;
            for (int i = 0; i < cm.getColumnCount(); i++) {
                var col = columns.list.get(cm.getColumn(i).getModelIndex());
                if (allFill || col.autoSizeMode == GridColumn.AutoSize.FILL) weight += allFill ? col.width : col.fillWeight;
                else fixed += cm.getColumn(i).getWidth();
            }
            if (weight > 0 && avail > 0) {
                int rest = Math.max(0, avail - fixed);
                for (int i = 0; i < cm.getColumnCount(); i++) {
                    var tc = cm.getColumn(i);
                    var col = columns.list.get(tc.getModelIndex());
                    if (allFill || col.autoSizeMode == GridColumn.AutoSize.FILL) {
                        float w = allFill ? col.width : col.fillWeight;
                        int width = Math.max(col.minimumWidth, (int) (rest * w / weight));
                        tc.setPreferredWidth(width);
                        tc.setWidth(width);
                    }
                }
            }
            super.doLayout();
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            if (autoSizeColumnsMode == AutoSizeColumns.FILL) return true;
            for (var c : columns.list) if (c.visible && c.autoSizeMode == GridColumn.AutoSize.FILL) {
                return getParent() == null || getPreferredSize().width < getParent().getWidth();
            }
            return false;
        }

        @Override
        public String getToolTipText(MouseEvent e) {
            int r = rowAtPoint(e.getPoint());
            int c = columnAtPoint(e.getPoint());
            if (r < 0 || c < 0) return null;
            var cell = visibleRow(r).cell(convertColumnIndexToModel(c));
            return cell.toolTipText;
        }

        @Override
        public void columnMarginChanged(ChangeEvent e) {
            super.columnMarginChanged(e);
            // ユーザーが変えた幅を列に戻す
            var cm = getColumnModel();
            for (int i = 0; i < cm.getColumnCount(); i++) {
                var tc = cm.getColumn(i);
                var col = columns.list.get(tc.getModelIndex());
                if (col.autoSizeMode == GridColumn.AutoSize.NONE && autoSizeColumnsMode == AutoSizeColumns.NONE) col.width = tc.getWidth();
            }
        }

        @Override
        public boolean editCellAt(int row, int column, EventObject e) {
            boolean ok = super.editCellAt(row, column, e);
            if (ok) {
                var ev = new CellEvent(rows.indexOf(visibleRow(row)), convertColumnIndexToModel(column));
                for (var h : List.copyOf(cellBeginEdit)) h.accept(ev);
            }
            return ok;
        }

        @Override
        public void editingStopped(ChangeEvent e) {
            int r = getEditingRow();
            int c = getEditingColumn();
            super.editingStopped(e);
            if (r >= 0 && c >= 0 && r < getRowCount()) {
                var ev = new CellEvent(rows.indexOf(visibleRow(r)), convertColumnIndexToModel(c));
                for (var h : List.copyOf(cellEndEdit)) h.accept(ev);
            }
        }

        @Override
        public void editingCanceled(ChangeEvent e) {
            int r = getEditingRow();
            int c = getEditingColumn();
            super.editingCanceled(e);
            if (r >= 0 && c >= 0 && r < getRowCount()) {
                var ev = new CellEvent(rows.indexOf(visibleRow(r)), convertColumnIndexToModel(c));
                for (var h : List.copyOf(cellEndEdit)) h.accept(ev);
            }
        }
    }

    /*================================================================
     * 描画
     *==============================================================*/

    private class Renderer extends DefaultTableCellRenderer {
        private final JTextArea wrapArea = new JTextArea();

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            int mc = t.convertColumnIndexToModel(column);
            var gr = visibleRow(row);
            var col = columns.list.get(mc);
            var style = effectiveStyle(gr, mc, row);
            String text;
            if (col.kind == GridColumn.Kind.BUTTON) {
                text = value != null ? value.toString() : col.buttonText != null ? col.buttonText : "";
            } else {
                text = format(gr, mc, value);
            }
            var bg = isSelected ? (style.selectionBackColor != null ? style.selectionBackColor : t.getSelectionBackground())
                    : (style.backColor != null ? style.backColor : Color.WHITE);
            var fg = isSelected ? (style.selectionForeColor != null ? style.selectionForeColor : t.getSelectionForeground())
                    : (style.foreColor != null ? style.foreColor : Ui.TextMain);
            var pad = style.padding != null ? style.padding : new Insets(2, 6, 2, 6);
            if (Boolean.TRUE.equals(style.wrap)) {
                wrapArea.setText(text);
                wrapArea.setLineWrap(true);
                wrapArea.setWrapStyleWord(false);
                wrapArea.setFont(style.font != null ? style.font : Ui.FontBase);
                wrapArea.setBackground(bg);
                wrapArea.setForeground(fg);
                wrapArea.setBorder(new EmptyBorder(pad));
                return wrapArea;
            }
            super.getTableCellRendererComponent(t, text, false, false, row, column);
            setFont(Ui.fontFor(style.font != null ? style.font : Ui.FontBase, text));
            setBackground(bg);
            setForeground(fg);
            setBorder(new EmptyBorder(pad));
            setHorizontalAlignment(switch (style.alignment == null ? CellStyle.Align.LEFT : style.alignment) {
                case RIGHT -> SwingConstants.RIGHT;
                case CENTER -> SwingConstants.CENTER;
                default -> SwingConstants.LEFT;
            });
            if (col.kind == GridColumn.Kind.BUTTON) setHorizontalAlignment(SwingConstants.CENTER);
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            ((Graphics2D) g).setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
            super.paintComponent(g);
        }
    }

    private class CheckRenderer implements TableCellRenderer {
        private final JCheckBox box = new JCheckBox();

        CheckRenderer() {
            box.setHorizontalAlignment(SwingConstants.CENTER);
            box.setBorderPainted(false);
            box.setOpaque(true);
        }

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            int mc = t.convertColumnIndexToModel(column);
            var style = effectiveStyle(visibleRow(row), mc, row);
            box.setSelected(Boolean.TRUE.equals(value));
            box.setBackground(isSelected ? (style.selectionBackColor != null ? style.selectionBackColor : t.getSelectionBackground())
                    : (style.backColor != null ? style.backColor : Color.WHITE));
            box.setEnabled(t.isCellEditable(row, column) || readOnly);
            return box;
        }
    }

    private class CheckEditor extends AbstractCellEditor implements TableCellEditor {
        private final JCheckBox box = new JCheckBox();

        CheckEditor() {
            box.setHorizontalAlignment(SwingConstants.CENTER);
            box.addActionListener(e -> stopCellEditing());
        }

        @Override
        public Object getCellEditorValue() {
            return box.isSelected();
        }

        @Override
        public Component getTableCellEditorComponent(JTable t, Object value, boolean isSelected, int row, int column) {
            box.setSelected(Boolean.TRUE.equals(value));
            box.setBackground(t.getSelectionBackground());
            return box;
        }

        @Override
        public boolean isCellEditable(EventObject e) {
            return true;
        }
    }

    private class ComboEditor extends AbstractCellEditor implements TableCellEditor {
        private final GridColumn col;
        private final JComboBox<Object> combo = new JComboBox<>();

        ComboEditor(GridColumn col) {
            this.col = col;
            combo.setFont(Ui.FontBase);
            combo.setRenderer(new javax.swing.DefaultListCellRenderer() {
                @Override
                public Component getListCellRendererComponent(javax.swing.JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                    return super.getListCellRendererComponent(list, col.displayOf(value), index, isSelected, cellHasFocus);
                }
            });
            combo.addActionListener(e -> {
                if (combo.isPopupVisible() || "comboBoxChanged".equals(e.getActionCommand()) && combo.hasFocus()) {
                    // 選んだらすぐ確定する
                }
            });
            combo.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
                @Override public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent e) { }
                @Override public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent e) {
                    SwingUtilities.invokeLater(ComboEditor.this::stopCellEditing);
                }
                @Override public void popupMenuCanceled(javax.swing.event.PopupMenuEvent e) { }
            });
        }

        @Override
        public Object getCellEditorValue() {
            return col.valueOf(combo.getSelectedItem());
        }

        @Override
        public Component getTableCellEditorComponent(JTable t, Object value, boolean isSelected, int row, int column) {
            combo.removeAllItems();
            for (var it : col.items) combo.addItem(it);
            var item = col.itemForValue(value);
            combo.setSelectedItem(item);
            SwingUtilities.invokeLater(() -> {
                if (combo.isShowing()) combo.showPopup();
            });
            return combo;
        }

        @Override
        public boolean isCellEditable(EventObject e) {
            if (e instanceof MouseEvent me) return me.getClickCount() >= 1;
            return true;
        }
    }

    private class HeaderRenderer extends JLabel implements TableCellRenderer {
        HeaderRenderer() {
            setOpaque(true);
        }

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
            var s = columnHeadersDefaultCellStyle;
            setText(value == null ? "" : value.toString());
            setFont(s.font != null ? s.font : Ui.FontBold);
            setForeground(s.foreColor != null ? s.foreColor : Ui.PrimaryDark);
            setBackground(s.backColor != null ? s.backColor : Ui.PrimaryLight);
            var pad = s.padding != null ? s.padding : new Insets(0, 6, 0, 6);
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, column < t.getColumnCount() - 1 ? 1 : 0, Ui.Border),
                    new EmptyBorder(pad)));
            int mc = t.convertColumnIndexToModel(column);
            var a = s.alignment;
            setHorizontalAlignment(a == CellStyle.Align.RIGHT ? SwingConstants.RIGHT
                    : a == CellStyle.Align.CENTER ? SwingConstants.CENTER : SwingConstants.LEFT);
            setIcon(null);
            if (mc == sortColumn) setText(getText() + (sortAscending ? "  ▲" : "  ▼"));
            var col = mc >= 0 && mc < columns.list.size() ? columns.list.get(mc) : null;
            setToolTipText(col == null ? null : col.toolTipText);
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            ((Graphics2D) g).setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
            super.paintComponent(g);
        }
    }

    /** 表全体の大きさを返す (画面の撮影などで使う)。 */
    public Rectangle tableBounds() {
        return table.getBounds();
    }

    static {
        UIManager.put("Table.focusCellHighlightBorder", BorderFactory.createEmptyBorder());
    }
}
