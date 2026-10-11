package kikan.app.win;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * 表の列 (C# の DataGridViewColumn と、その種類)。
 *
 * <pre>
 * C#: new DataGridViewTextBoxColumn { Name = "Code", HeaderText = "コード", Width = 80, ReadOnly = true }
 * Java: GridColumn.text("Code", "コード", 80).readOnly(true)
 *
 * C#: new DataGridViewComboBoxColumn { Name = "Account", HeaderText = "科目", DataSource = items, DisplayMember = "Name", ValueMember = "Code" }
 * Java: GridColumn.combo("Account", "科目", 160).items(items).displayMember(x -> ((Account) x).name).valueMember(x -> ((Account) x).code)
 *
 * C#: new DataGridViewCheckBoxColumn { Name = "Use", HeaderText = "使用", Width = 50 }
 * Java: GridColumn.check("Use", "使用", 50)
 * </pre>
 */
public class GridColumn {

    public enum Kind { TEXT, COMBO, CHECK, BUTTON }

    /** 列の幅の決め方 (C# の DataGridViewAutoSizeColumnMode)。 */
    public enum AutoSize { NONE, FILL }

    /** 並べ替え (C# の DataGridViewColumnSortMode)。 */
    public enum SortMode { AUTOMATIC, NOT_SORTABLE, PROGRAMMATIC }

    public final Kind kind;
    public String name;
    public String headerText;
    int width;
    public boolean readOnly;
    boolean visible = true;
    public boolean frozen;
    public SortMode sortMode = SortMode.AUTOMATIC;
    public AutoSize autoSizeMode = AutoSize.NONE;
    public float fillWeight = 100f;
    public int minimumWidth = 5;
    public Object tag;
    public String toolTipText;
    /** 列の既定の見た目 (C# の DefaultCellStyle)。 */
    public final CellStyle defaultCellStyle = new CellStyle();

    /*--- コンボ (DataGridViewComboBoxColumn) ---*/
    final List<Object> items = new ArrayList<>();
    Function<Object, String> displayMember;
    Function<Object, Object> valueMember;

    /*--- ボタン (DataGridViewButtonColumn) ---*/
    public String buttonText;

    DataGridView owner;

    protected GridColumn(Kind kind, String name, String headerText, int width) {
        this.kind = kind;
        this.name = name;
        this.headerText = headerText;
        this.width = width;
    }

    public static GridColumn text(String name, String header, int width) {
        return new GridColumn(Kind.TEXT, name, header, width);
    }

    public static GridColumn combo(String name, String header, int width) {
        return new GridColumn(Kind.COMBO, name, header, width);
    }

    public static GridColumn check(String name, String header, int width) {
        return new GridColumn(Kind.CHECK, name, header, width);
    }

    public static GridColumn button(String name, String header, int width, String buttonText) {
        var c = new GridColumn(Kind.BUTTON, name, header, width);
        c.buttonText = buttonText;
        return c;
    }

    /*--- 流れるように書ける設定 ---*/

    public GridColumn readOnly(boolean value) {
        readOnly = value;
        return this;
    }

    public GridColumn visible(boolean value) {
        setVisible(value);
        return this;
    }

    public GridColumn fill() {
        autoSizeMode = AutoSize.FILL;
        if (owner != null) owner.columnsChanged();
        return this;
    }

    public GridColumn fill(float weight) {
        fillWeight = weight;
        return fill();
    }

    public GridColumn sortMode(SortMode mode) {
        sortMode = mode;
        return this;
    }

    public GridColumn align(CellStyle.Align a) {
        defaultCellStyle.alignment = a;
        return this;
    }

    public GridColumn format(String f) {
        defaultCellStyle.format = f;
        return this;
    }

    public GridColumn frozen(boolean value) {
        frozen = value;
        return this;
    }

    /** コンボの選択肢 (C# の Items.AddRange / DataSource)。 */
    public GridColumn items(List<?> values) {
        items.clear();
        items.addAll(values);
        if (owner != null) owner.columnsChanged();
        return this;
    }

    public GridColumn items(Object... values) {
        return items(List.of(values));
    }

    /** C# の DataSource = ... (items と同じ)。 */
    public GridColumn dataSource(List<?> values) {
        return items(values);
    }

    public List<Object> items() {
        return items;
    }

    /** 表示する文字列の取り方 (C# の DisplayMember)。 */
    public GridColumn displayMember(Function<Object, String> f) {
        displayMember = f;
        return this;
    }

    /** セルの値の取り方 (C# の ValueMember)。無ければ選択肢そのものが値。 */
    public GridColumn valueMember(Function<Object, Object> f) {
        valueMember = f;
        return this;
    }

    /*--- 幅・表示 ---*/

    public int getWidth() {
        return width;
    }

    public void setWidth(int w) {
        width = w;
        if (owner != null) owner.columnsChanged();
    }

    public GridColumn width(int w) {
        setWidth(w);
        return this;
    }

    public boolean isVisible() {
        return visible;
    }

    public void setVisible(boolean value) {
        if (visible == value) return;
        visible = value;
        if (owner != null) owner.columnsChanged();
    }

    public void setHeaderText(String text) {
        headerText = text;
        if (owner != null) owner.columnsChanged();
    }

    /** 列番号 (C# の Index)。 */
    public int index() {
        return owner == null ? -1 : owner.columns.indexOf(this);
    }

    /*--- コンボの値と表示の変換 ---*/

    String displayOf(Object item) {
        if (item == null) return "";
        return displayMember != null ? displayMember.apply(item) : item.toString();
    }

    Object valueOf(Object item) {
        if (item == null) return null;
        return valueMember != null ? valueMember.apply(item) : item;
    }

    /** セルの値に当たる選択肢。無ければ null。 */
    Object itemForValue(Object value) {
        for (var it : items) {
            if (Objects.equals(valueOf(it), value)) return it;
        }
        return null;
    }
}
