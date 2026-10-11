package kikan.app.win;

import kikan.app.Ui;

import javax.swing.BorderFactory;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.ScrollPaneConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * 複数行の入力欄 (C# の TextBox { Multiline = true, ScrollBars = Vertical })。
 * スクロールバー付きの入れ物ごと親に加える。文字は {@link #getText()} / {@link #setText(String)}。
 */
public class TextArea extends JScrollPane {
    private final JTextArea area = new JTextArea();

    public TextArea() {
        setViewportView(area);
        area.setFont(Ui.FontBase);
        area.setLineWrap(true);
        area.setWrapStyleWord(false);
        area.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
        setBorder(BorderFactory.createLineBorder(new java.awt.Color(122, 122, 122)));
        setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);
        setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
    }

    public TextArea(int width, int height) {
        this();
        Win.size(this, width, height);
    }

    public JTextArea area() {
        return area;
    }

    public String getText() {
        return area.getText().replace("\n", "\r\n").replace("\r\r\n", "\r\n");
    }

    /** C# と同じく改行は \r\n で返す。設定はどちらの改行でもよい。 */
    public void setText(String text) {
        area.setText(text == null ? "" : text.replace("\r\n", "\n"));
        area.setCaretPosition(0);
    }

    public void setReadOnly(boolean value) {
        area.setEditable(!value);
        area.setBackground(value ? new java.awt.Color(240, 240, 240) : java.awt.Color.WHITE);
    }

    /** 折り返すか (C# の WordWrap)。 */
    public void setWordWrap(boolean value) {
        area.setLineWrap(value);
        setHorizontalScrollBarPolicy(value ? ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER : ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
    }

    @Override
    public void setFont(java.awt.Font font) {
        super.setFont(font);
        if (area != null) area.setFont(font);
    }

    public void setTextFont(java.awt.Font font) {
        area.setFont(font);
    }

    public void onTextChanged(Runnable handler) {
        area.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { handler.run(); }
            @Override public void removeUpdate(DocumentEvent e) { handler.run(); }
            @Override public void changedUpdate(DocumentEvent e) { handler.run(); }
        });
    }
}
