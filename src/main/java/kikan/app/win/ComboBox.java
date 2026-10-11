package kikan.app.win;

import kikan.app.Ui;

import javax.swing.DefaultListCellRenderer;
import javax.swing.JComboBox;
import javax.swing.JList;
import java.awt.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 選択欄 (C# の ComboBox)。既定は選ぶだけ (DropDownList)。
 *
 * <pre>
 * C#: _status.Items.AddRange(new object[] { "すべて", "下書き" }); _status.SelectedIndex = 0;
 * Java: status.addItems("すべて", "下書き"); status.setSelectedIndex(0);
 *
 * C#: _dept.DataSource = depts; _dept.DisplayMember = "DeptName"; _dept.ValueMember = "DeptCode";
 *     _dept.SelectedValue = code;   var d = (Department)_dept.SelectedItem;
 * Java: dept.setItems(depts); dept.displayMember(x -> ((Department) x).deptName); dept.valueMember(x -> ((Department) x).deptCode);
 *     dept.setSelectedValue(code);   var d = (Department) dept.getSelectedItem();
 *
 * C#: _x.SelectedIndexChanged += (_, _) => ...;   Java: x.onSelectedIndexChanged(() -> ...);
 * C#: _x.Text                                       Java: x.getText()   (表示中の文字)
 * </pre>
 */
public class ComboBox extends JComboBox<Object> {
    private Function<Object, String> displayMember;
    private Function<Object, Object> valueMember;
    private boolean suppress;

    public ComboBox() {
        setFont(Ui.FontBase);
        setMaximumRowCount(20);
        setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                return super.getListCellRendererComponent(list, displayOf(value), index, isSelected, cellHasFocus);
            }
        });
    }

    public ComboBox(int width) {
        this();
        Win.width(this, width);
    }

    @Override
    public java.awt.Dimension getPreferredSize() {
        var d = super.getPreferredSize();
        d.height = Math.max(d.height, 25);
        return d;
    }

    /** 表示する文字列の取り方 (C# の DisplayMember)。 */
    public ComboBox displayMember(Function<Object, String> f) {
        displayMember = f;
        repaint();
        return this;
    }

    /** 値の取り方 (C# の ValueMember)。 */
    public ComboBox valueMember(Function<Object, Object> f) {
        valueMember = f;
        return this;
    }

    public String displayOf(Object item) {
        if (item == null) return "";
        return displayMember != null ? displayMember.apply(item) : item.toString();
    }

    /** 選択肢を足す (C# の Items.AddRange)。 */
    public void addItems(Object... items) {
        // C# の Items.Add は選択を変えない (JComboBox は最初の 1 件を勝手に選ぶので戻す)
        boolean none = getSelectedIndex() < 0;
        suppress = true;
        try {
            for (var it : items) addItem(it);
            if (none) setSelectedIndex(-1);
        } finally {
            suppress = false;
        }
    }

    public void addItems(List<?> items) {
        addItems(items.toArray());
    }

    /**
     * 選択肢を入れ替える (C# の DataSource = list)。
     * C# と同じく、先頭が選ばれた状態になる (空なら未選択)。
     */
    public void setItems(List<?> items) {
        suppress = true;
        try {
            removeAllItems();
            for (var it : items) addItem(it);
        } finally {
            suppress = false;
        }
        if (getItemCount() > 0) setSelectedIndex(0);
        else setSelectedIndex(-1);
    }

    /** C# の DataSource = list。 */
    public void setDataSource(List<?> items) {
        setItems(items);
    }

    /** C# の Items.Clear()。 */
    public void clearItems() {
        removeAllItems();
    }

    /** 選択肢の一覧 (C# の Items)。 */
    public List<Object> items() {
        var list = new ArrayList<>();
        for (int i = 0; i < getItemCount(); i++) list.add(getItemAt(i));
        return list;
    }

    public int itemCount() {
        return getItemCount();
    }

    /** 選んでいる値 (C# の SelectedValue)。ValueMember が無ければ選択肢そのもの。 */
    public Object getSelectedValue() {
        var it = getSelectedItem();
        if (it == null) return null;
        return valueMember != null ? valueMember.apply(it) : it;
    }

    /** 値で選ぶ (C# の SelectedValue = v)。見つからなければ未選択。 */
    public void setSelectedValue(Object value) {
        for (int i = 0; i < getItemCount(); i++) {
            var it = getItemAt(i);
            var v = valueMember != null ? valueMember.apply(it) : it;
            if (java.util.Objects.equals(v, value)) {
                setSelectedIndex(i);
                return;
            }
        }
        setSelectedIndex(-1);
    }

    /** 表示中の文字 (C# の Text)。 */
    public String getText() {
        if (isEditable()) {
            var ed = getEditor().getItem();
            return ed == null ? "" : ed.toString();
        }
        return displayOf(getSelectedItem());
    }

    /** 文字で選ぶ (C# の Text = "…")。入力できる欄ならその文字を入れる。 */
    public void setText(String text) {
        if (isEditable()) {
            getEditor().setItem(text);
            return;
        }
        for (int i = 0; i < getItemCount(); i++) {
            if (java.util.Objects.equals(displayOf(getItemAt(i)), text)) {
                setSelectedIndex(i);
                return;
            }
        }
    }

    /** 文字も入力できる欄にする (C# の DropDownStyle = DropDown)。 */
    public ComboBox editable() {
        setEditable(true);
        return this;
    }

    /** 選択が変わったとき (C# の SelectedIndexChanged)。 */
    public void onSelectedIndexChanged(Runnable handler) {
        addItemListener(e -> {
            if (suppress) return;
            if (e.getStateChange() == java.awt.event.ItemEvent.SELECTED) handler.run();
        });
        addActionListener(e -> {
            if (suppress) return;
            if (getSelectedIndex() < 0 && !isEditable()) handler.run();
        });
    }

    /** C# の SelectionChangeCommitted (利用者が選んだときだけ)。 */
    public void onSelectionChangeCommitted(Runnable handler) {
        addActionListener(e -> {
            if (suppress) return;
            if ("comboBoxChanged".equals(e.getActionCommand()) && (isPopupVisible() || hasFocus())) handler.run();
        });
    }
}
