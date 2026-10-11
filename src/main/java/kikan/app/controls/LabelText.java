package kikan.app.controls;

/**
 * 複数行のラベル (C# の Label { AutoSize = false } や改行入りの Label) を JLabel の HTML で出すための文字列。
 *
 * Swing の HTML は既定で CSS の「px」を 1.3 倍に広げて扱う (「pt」が画面の 1 ピクセルになる)。
 * C# と同じ幅で折り返すため、幅は pt で指定する。
 */
public final class LabelText {
    private LabelText() { }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** 幅 (ピクセル) で折り返す。改行 (\r\n / \n) はそのまま改行。 */
    public static String wrap(String text, int width) {
        if (text == null || text.isEmpty()) return "";
        var esc = escape(text).replace("\r\n", "\n").replace("\n", "<br>");
        return "<html><div style='width:" + Math.max(1, width) + "pt'>" + esc + "</div></html>";
    }

    /**
     * 一覧 (入力チェックの結果など) の各行を幅で折り返して表示する。
     * C# の ListBox は折り返さず、長い警告が右で切れていた。
     */
    public static javax.swing.JList<String> wrappingList(javax.swing.ListModel<String> model) {
        var list = new javax.swing.JList<String>(model) {
            @Override
            public boolean getScrollableTracksViewportWidth() {
                return true;
            }

            @Override
            public void setBounds(int x, int y, int width, int height) {
                boolean changed = width != getWidth();
                super.setBounds(x, y, width, height);
                if (changed) {
                    // 幅が変わったら行の高さを計算し直させる
                    setFixedCellHeight(10);
                    setFixedCellHeight(-1);
                }
            }
        };
        list.setCellRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> l, Object value, int index,
                                                                   boolean isSelected, boolean cellHasFocus) {
                int w = Math.max(80, l.getWidth() - 12);
                return super.getListCellRendererComponent(l, wrap(String.valueOf(value), w), index, isSelected, cellHasFocus);
            }
        });
        return list;
    }

    /** 折り返さず、空白と改行をそのまま見せる (C# の Label の文字の並びのまま)。 */
    public static String pre(String text) {
        if (text == null || text.isEmpty()) return "";
        var esc = escape(text).replace(" ", "&nbsp;").replace("\r\n", "\n").replace("\n", "<br>");
        return "<html>" + esc + "</html>";
    }
}
