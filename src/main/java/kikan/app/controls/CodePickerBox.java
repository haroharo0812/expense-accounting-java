package kikan.app.controls;

import kikan.app.Ui;
import kikan.app.win.TextBox;
import kikan.app.win.Win;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * コードの直接入力と候補表示を組み合わせた選択コントロール。
 *
 * <ul>
 *   <li>コードを入力すると前方一致で確定する (例: 6210 → 旅費交通費)</li>
 *   <li>名称・カナの一部を入力すると候補リストを表示する</li>
 *   <li>▼ ボタンまたは Alt+↓ で全件のプルダウンを表示する</li>
 *   <li>Enter / Tab で確定、Esc で取消</li>
 * </ul>
 *
 * <pre>
 * C#: _partner = new CodePickerBox { Width = 320, PlaceholderText = "発注者", AllowEmpty = false };
 *     _partner.SetSource(list.Select(CodeItem.From)); _partner.SelectByCode(code); var c = _partner.SelectedCode;
 *     _partner.SelectionChanged += (_, _) =&gt; ...;
 * Java: var partner = new CodePickerBox(); Win.width(partner, 320); partner.setPlaceholderText("発注者"); partner.allowEmpty = false;
 *     partner.setSource(list.stream().map(CodeItem::from)); partner.selectByCode(code); var c = partner.selectedCode();
 *     partner.onSelectionChanged(() -&gt; ...);
 * </pre>
 */
public final class CodePickerBox extends JPanel {

    private final TextBox input = new TextBox();
    private final JLabel name = new JLabel();
    private final JButton drop = new JButton("▼");

    private final DefaultListModel<CodeItem> listModel = new DefaultListModel<>();
    private final JList<CodeItem> list = new JList<>(listModel);
    private final JScrollPane listScroll = new JScrollPane(list);
    private final JPopupMenu popup = new JPopupMenu();

    private List<CodeItem> source = new ArrayList<>();
    private CodeItem selected;
    private boolean suppress;
    private final List<Runnable> selectionChanged = new ArrayList<>();

    private static final int MaxNameWidth = 130;
    private static final int MinCodeWidth = 40;
    private static final int MaxCandidates = 200;

    /** 空欄を許可するか。false の場合、入力が解決できないと元の値に戻す。 */
    public boolean allowEmpty = true;

    public CodePickerBox() {
        super(null);
        setOpaque(true);
        setBackground(Color.WHITE);
        Win.size(this, 200, 24);
        setBorder(BorderFactory.createEmptyBorder(1, 1, 1, 1));   // Padding = new Padding(1)

        input.setBorder(BorderFactory.createEmptyBorder());
        input.setFont(Ui.FontBase);
        input.setFocusTraversalKeysEnabled(false);   // Tab を自分で受ける (候補の確定のため)

        name.setFont(Ui.FontSub);
        name.setForeground(Ui.TextSub);
        name.setHorizontalAlignment(SwingConstants.LEFT);
        name.setVerticalAlignment(SwingConstants.CENTER);

        drop.setFont(Ui.font("Yu Gothic UI", 7f));
        drop.setFocusable(false);           // TabStop = false
        drop.setBackground(Color.WHITE);
        drop.setForeground(Ui.TextSub);
        drop.setMargin(new Insets(0, 0, 0, 0));
        drop.setContentAreaFilled(false);
        drop.setOpaque(true);
        drop.setFocusPainted(false);
        drop.setBorder(BorderFactory.createLineBorder(Ui.TextSub));

        list.setFont(Ui.FontBase);
        list.setBorder(BorderFactory.createEmptyBorder());
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFocusable(false);
        listScroll.setBorder(BorderFactory.createEmptyBorder());

        popup.setFocusable(false);           // 入力欄のフォーカスを奪わない
        popup.setBorder(BorderFactory.createLineBorder(Ui.Border));
        popup.setLayout(new java.awt.BorderLayout());
        popup.add(listScroll);

        add(input);
        add(name);
        add(drop);

        input.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { onInputChanged(); }
            @Override public void removeUpdate(DocumentEvent e) { onInputChanged(); }
            @Override public void changedUpdate(DocumentEvent e) { onInputChanged(); }
        });
        input.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                onInputKeyDown(e);
            }
        });
        input.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                input.selectAll();
                repaint();
            }

            @Override
            public void focusLost(FocusEvent e) {
                if (e.isTemporary()) return;
                resolveOnLeave();
                repaint();
            }
        });

        drop.addActionListener(e -> showPopup(source));
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int i = list.locationToIndex(e.getPoint());
                if (i >= 0) list.setSelectedIndex(i);
                commitFromList();
            }
        });
    }

    /*================================================================
     * 公開プロパティ
     *==============================================================*/

    /** 候補の一覧 (C# の Source)。 */
    public List<CodeItem> source() {
        return List.copyOf(source);
    }

    /** 選択されている項目。未選択なら null (C# の Selected)。 */
    public CodeItem getSelected() {
        return selected;
    }

    /** 選択を変える (C# の Selected = value)。SelectionChanged は起きない。 */
    public void setSelected(CodeItem value) {
        selected = value;
        suppress = true;
        try {
            input.setText(value == null ? "" : value.code());
            input.setCaretPosition(0);
        } finally {
            suppress = false;
        }
        name.setText(value == null ? "" : value.name());
        var tip = value == null ? null : value.display();
        input.setToolTipText(tip == null || tip.isEmpty() ? null : tip);
        name.setToolTipText(tip == null || tip.isEmpty() ? null : tip);
        repaint();
    }

    /** 選択されているコード (C# の SelectedCode)。 */
    public String selectedCode() {
        return selected == null ? null : selected.code();
    }

    /** 未入力時に表示する案内文 (C# の PlaceholderText)。 */
    public String getPlaceholderText() {
        return input.getPlaceholderText();
    }

    public void setPlaceholderText(String value) {
        input.setPlaceholderText(value);
    }

    /** C# の SelectionChanged。 */
    public void onSelectionChanged(Runnable handler) {
        selectionChanged.add(handler);
    }

    private void fireSelectionChanged() {
        for (var h : List.copyOf(selectionChanged)) h.run();
    }

    public void setSource(Iterable<CodeItem> items) {
        var l = new ArrayList<CodeItem>();
        for (var i : items) l.add(i);
        source = l;
        if (selected != null && source.stream().noneMatch(x -> Objects.equals(x.code(), selected.code())))
            setSelected(null);
    }

    public void setSource(Stream<CodeItem> items) {
        setSource(items.toList());
    }

    public void selectByCode(String code) {
        setSelected(code == null || code.isBlank()
                ? null
                : source.stream().filter(x -> x.code().equalsIgnoreCase(code)).findFirst().orElse(null));
    }

    public void clear() {
        setSelected(null);
    }

    /** 入力欄へフォーカスを移す (C# の Focus)。 */
    public void focus() {
        input.requestFocusInWindow();
    }

    /** 入力欄 (テスト・画面からの細かい操作用)。 */
    public TextBox input() {
        return input;
    }

    /** 名称の表示 (テスト用)。 */
    public String nameText() {
        return name.getText();
    }

    /** 候補が出ているか。 */
    public boolean isPopupVisible() {
        return popup.isVisible();
    }

    /** 候補として出ている項目 (テスト用)。 */
    public List<CodeItem> candidates() {
        var l = new ArrayList<CodeItem>();
        for (int i = 0; i < listModel.size(); i++) l.add(listModel.get(i));
        return l;
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        input.setEnabled(enabled);
        drop.setEnabled(enabled);
        name.setEnabled(enabled);
        input.setBackground(Color.WHITE);
    }

    /*================================================================
     * レイアウトと描画
     *==============================================================*/

    @Override
    public void doLayout() {
        layout_();
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(Win.widthOf(this) > 0 && Win.hasWidth(this) ? Win.widthOf(this) : 200,
                Win.hasHeight(this) ? Win.heightOf(this) : 24);
    }

    private void layout_() {
        int w = getWidth(), hh = getHeight();
        var h = hh - 2;
        drop.setBounds(w - 19, 1, 18, h);

        // コード欄の幅を確保できないときは名称欄を出さず、内容はツールチップで補う
        var available = w - 19 - MinCodeWidth - 8;
        var nameW = available >= 40 ? Math.min(MaxNameWidth, available) : 0;

        name.setVisible(nameW > 0);
        name.setBounds(w - 19 - nameW, 1, nameW, h);
        int ih = input.getFontMetrics(input.getFont()).getHeight() + 1;
        input.setBounds(4, (hh - ih) / 2, Math.max(24, w - 19 - nameW - 8), ih);
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        var focused = input.isFocusOwner() || list.isFocusOwner();
        g.setColor(focused ? Ui.Primary : Ui.Border);
        g.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
    }

    /*================================================================
     * 入力の解釈
     *==============================================================*/

    private void onInputChanged() {
        if (suppress) return;

        var text = input.getText().strip();
        if (text.isEmpty()) {
            name.setText("");
            closePopup();
            return;
        }

        var matches = filter(text);

        // コードが完全一致したら確定する (候補は出さない)
        var exact = matches.stream().filter(x -> x.code().equalsIgnoreCase(text)).findFirst().orElse(null);
        if (exact != null) {
            name.setText(exact.name());
            if (selected == null || !Objects.equals(selected.code(), exact.code())) {
                selected = exact;
                fireSelectionChanged();
            }
            closePopup();
            return;
        }

        name.setText(matches.isEmpty() ? "該当なし" : "候補 " + matches.size() + " 件");
        if (!matches.isEmpty()) showPopup(matches);
        else closePopup();
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean startsWithIgnoreCase(String s, String t) {
        return s != null && s.regionMatches(true, 0, t, 0, t.length());
    }

    private static boolean containsIgnoreCase(String s, String t) {
        if (s == null) return false;
        if (t.isEmpty()) return true;
        for (int i = 0; i + t.length() <= s.length(); i++) {
            if (s.regionMatches(true, i, t, 0, t.length())) return true;
        }
        return false;
    }

    /** 入力から候補を絞る。数字だけならコードの前方一致、それ以外は名称・カナの部分一致。 */
    public List<CodeItem> filter(String text) {
        var t = text.strip();
        if (t.isEmpty()) return new ArrayList<>(source);

        // 数字だけならコードの前方一致を優先する
        if (t.chars().allMatch(c -> isAsciiDigit((char) c))) {
            var byCode = source.stream().filter(x -> startsWithIgnoreCase(x.code(), t)).toList();
            if (!byCode.isEmpty()) return new ArrayList<>(byCode);
        }

        return new ArrayList<>(source.stream().filter(x ->
                startsWithIgnoreCase(x.code(), t)
                        || containsIgnoreCase(x.name(), t)
                        || (x.kana() != null && containsIgnoreCase(x.kana(), t))).toList());
    }

    private void closePopup() {
        if (popup.isVisible()) popup.setVisible(false);
    }

    private void showPopup(List<CodeItem> items) {
        if (items.isEmpty()) {
            closePopup();
            return;
        }

        listModel.clear();
        for (var i : items.stream().limit(MaxCandidates).toList()) listModel.addElement(i);

        var rows = Math.min(items.size(), 10);
        var width = Math.max(getWidth(), 280);
        var itemHeight = list.getFontMetrics(list.getFont()).getHeight() + 2;
        list.setFixedCellHeight(itemHeight);
        var height = rows * itemHeight + 4;

        listScroll.setPreferredSize(new Dimension(width, height));
        popup.setPopupSize(width, height);

        if (selected != null) {
            int idx = -1;
            for (int i = 0; i < listModel.size(); i++) {
                if (Objects.equals(listModel.get(i).code(), selected.code())) {
                    idx = i;
                    break;
                }
            }
            if (idx >= 0) {
                list.setSelectedIndex(idx);
                list.ensureIndexIsVisible(idx);
            }
        } else if (listModel.size() > 0) {
            list.setSelectedIndex(0);
        }

        if (!popup.isVisible() && isShowing()) popup.show(this, 0, getHeight());
        else if (popup.isVisible()) popup.pack();
        input.requestFocusInWindow();
    }

    private void commitFromList() {
        var item = list.getSelectedValue();
        if (item == null) return;

        setSelected(item);
        fireSelectionChanged();
        closePopup();
        input.requestFocusInWindow();
        input.setCaretPosition(input.getText().length());
    }

    private void onInputKeyDown(KeyEvent e) {
        var code = e.getKeyCode();
        var visible = popup.isVisible();
        if (code == KeyEvent.VK_DOWN && (e.isAltDown() || !visible)) {
            showPopup(filter(input.getText()));
            e.consume();
        } else if (code == KeyEvent.VK_DOWN && visible) {
            if (list.getSelectedIndex() < listModel.size() - 1) list.setSelectedIndex(list.getSelectedIndex() + 1);
            list.ensureIndexIsVisible(list.getSelectedIndex());
            e.consume();
        } else if (code == KeyEvent.VK_UP && visible) {
            if (list.getSelectedIndex() > 0) list.setSelectedIndex(list.getSelectedIndex() - 1);
            list.ensureIndexIsVisible(list.getSelectedIndex());
            e.consume();
        } else if (code == KeyEvent.VK_ENTER && visible && e.getModifiersEx() == 0) {
            commitFromList();
            e.consume();
        } else if (code == KeyEvent.VK_ESCAPE && visible) {
            closePopup();
            e.consume();
        } else if (code == KeyEvent.VK_TAB) {
            // Tab : 候補が出ていれば確定してから次の欄へ (フォーカス移動は Swing では自分で行う)
            if (visible) commitFromList();
            e.consume();
            if (e.isShiftDown()) input.transferFocusBackward();
            else input.transferFocus();
        } else if (code == KeyEvent.VK_DELETE && e.isControlDown()) {
            setSelected(null);
            fireSelectionChanged();
            e.consume();
        }
    }

    /** フォーカスが外れたときに入力内容を確定する。 */
    private void resolveOnLeave() {
        closePopup();

        var text = input.getText().strip();

        if (text.isEmpty()) {
            if (allowEmpty) {
                if (selected != null) {
                    setSelected(null);
                    fireSelectionChanged();
                }
            } else {
                setSelected(selected);   // 元の値に戻す
            }
            return;
        }

        var matches = filter(text);
        var exact = matches.stream().filter(x -> x.code().equalsIgnoreCase(text)).findFirst().orElse(null);
        var resolved = exact != null ? exact : (matches.size() == 1 ? matches.get(0) : null);

        if (resolved != null) {
            var changed = selected == null || !Objects.equals(selected.code(), resolved.code());
            setSelected(resolved);
            if (changed) fireSelectionChanged();
        } else {
            // 解決できないときは直前の選択に戻す
            setSelected(selected);
        }
    }

    /** フォーカスが外れたときと同じ確定を行う (テスト用)。 */
    public void commitInput() {
        resolveOnLeave();
    }

    @Override
    public void removeNotify() {
        closePopup();
        super.removeNotify();
    }
}
