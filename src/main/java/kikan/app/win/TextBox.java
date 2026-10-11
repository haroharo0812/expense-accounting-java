package kikan.app.win;

import kikan.app.Ui;

import javax.swing.BorderFactory;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.function.Consumer;

/**
 * 1 行の入力欄 (C# の TextBox)。PlaceholderText (未入力のときの薄い説明) と TextChanged を持つ。
 * 複数行 (Multiline) は {@link TextArea} を使う。
 */
public class TextBox extends JTextField {
    private String placeholderText;
    private boolean readOnly;

    public TextBox() {
        setFont(Ui.FontBase);
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new java.awt.Color(122, 122, 122)),
                BorderFactory.createEmptyBorder(2, 4, 2, 4)));
    }

    public TextBox(int width) {
        this();
        Win.width(this, width);
    }

    @Override
    public java.awt.Dimension getPreferredSize() {
        var d = super.getPreferredSize();
        d.height = Math.max(d.height, 25);
        return d;
    }

    /** 未入力のときの薄い説明 (C# の PlaceholderText)。 */
    public void setPlaceholderText(String text) {
        placeholderText = text;
        repaint();
    }

    public String getPlaceholderText() {
        return placeholderText;
    }

    /** 読み取り専用 (C# の ReadOnly)。背景は灰色にしない (C# の TextBox は灰色になる)。 */
    public void setReadOnly(boolean value) {
        readOnly = value;
        setEditable(!value);
        setBackground(value ? new java.awt.Color(240, 240, 240) : java.awt.Color.WHITE);
    }

    public boolean isReadOnly() {
        return readOnly;
    }

    /** 右寄せ (C# の TextAlign = Right)。 */
    public TextBox alignRight() {
        setHorizontalAlignment(SwingConstants.RIGHT);
        return this;
    }

    /** 入力欄の最大文字数 (C# の MaxLength)。 */
    public void setMaxLength(int max) {
        ((javax.swing.text.AbstractDocument) getDocument()).setDocumentFilter(new javax.swing.text.DocumentFilter() {
            @Override
            public void insertString(FilterBypass fb, int offset, String s, javax.swing.text.AttributeSet a) throws javax.swing.text.BadLocationException {
                if (s == null) return;
                int room = max - fb.getDocument().getLength();
                if (room <= 0) return;
                super.insertString(fb, offset, s.length() > room ? s.substring(0, room) : s, a);
            }

            @Override
            public void replace(FilterBypass fb, int offset, int length, String s, javax.swing.text.AttributeSet a) throws javax.swing.text.BadLocationException {
                if (s == null) s = "";
                int room = max - fb.getDocument().getLength() + length;
                if (room < 0) room = 0;
                super.replace(fb, offset, length, s.length() > room ? s.substring(0, room) : s, a);
            }
        });
    }

    /** 文字が変わったとき (C# の TextChanged)。 */
    public void onTextChanged(Runnable handler) {
        getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { handler.run(); }
            @Override public void removeUpdate(DocumentEvent e) { handler.run(); }
            @Override public void changedUpdate(DocumentEvent e) { handler.run(); }
        });
    }

    /** Enter キー (C# の KeyDown で Keys.Enter を見ていたもの)。 */
    public void onEnter(Runnable handler) {
        addActionListener(e -> handler.run());
    }

    /** フォーカスが外れたとき (C# の Leave / Validated)。 */
    public void onLeave(Consumer<TextBox> handler) {
        addFocusListener(new java.awt.event.FocusAdapter() {
            @Override
            public void focusLost(java.awt.event.FocusEvent e) {
                handler.accept(TextBox.this);
            }
        });
    }

    @Override
    protected void paintComponent(Graphics g) {
        ((Graphics2D) g).setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
        super.paintComponent(g);
        if (placeholderText != null && !placeholderText.isEmpty() && getText().isEmpty() && !hasFocus()) {
            var g2 = (Graphics2D) g.create();
            g2.setColor(new java.awt.Color(150, 150, 150));
            g2.setFont(getFont());
            var in = getInsets();
            var fm = g2.getFontMetrics();
            g2.drawString(placeholderText, in.left + 1, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
            g2.dispose();
        }
    }

    @Override
    protected void processFocusEvent(java.awt.event.FocusEvent e) {
        super.processFocusEvent(e);
        repaint();
    }
}
