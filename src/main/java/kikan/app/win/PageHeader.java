package kikan.app.win;

import kikan.app.Ui;

import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.util.ArrayList;
import java.util.List;

/**
 * 画面上部の見出し行 (Ui.pageHeader)。
 *
 * C# 版は説明文を 1 行で描くため、狭い窓では右端が切れる。Java 版では幅に合わせて折り返し、
 * そのぶん見出しの高さを伸ばす (広い窓では C# と同じ 62 / 46)。
 * 明示的に高さを指定した画面 (Win.height) ではその高さのまま。
 */
public final class PageHeader extends WPanel {
    private final JLabel title;
    private final JLabel desc;
    private final String description;
    private int lastWidth = -1;
    private int lastLines = 1;

    public PageHeader(String titleText, String description) {
        this.description = description;
        dock(Dock.TOP);
        setBackground(Ui.Surface);
        title = Ui.heading(titleText);
        Win.add(this, title, 0, 4);
        if (description != null) {
            desc = Ui.label(description, Ui.FontSub, Ui.TextSub);
            desc.setVerticalAlignment(JLabel.TOP);
            Win.add(this, desc, 2, 34);
        } else {
            desc = null;
        }
    }

    public JLabel titleLabel() {
        return title;
    }

    public JLabel descriptionLabel() {
        return desc;
    }

    private List<String> wrap(int width) {
        var fm = getFontMetrics(Ui.FontSub);
        var lines = new ArrayList<String>();
        for (var para : description.replace("\r\n", "\n").split("\n", -1)) {
            var cur = new StringBuilder();
            for (int i = 0; i < para.length(); i++) {
                char c = para.charAt(i);
                if (cur.length() > 0 && fm.stringWidth(cur.toString() + c) > width) {
                    lines.add(cur.toString());
                    cur.setLength(0);
                }
                cur.append(c);
            }
            lines.add(cur.toString());
        }
        return lines;
    }

    private int lineHeight() {
        FontMetrics fm = getFontMetrics(Ui.FontSub);
        return fm.getHeight();
    }

    @Override
    public Dimension getPreferredSize() {
        int w = getWidth() > 0 ? getWidth() : 800;
        if (desc == null) return new Dimension(w, 46);
        int n = Math.max(1, wrap(Math.max(50, w - 4)).size());
        return new Dimension(w, n <= 1 ? 62 : 62 + (n - 1) * lineHeight());
    }

    @Override
    public void doLayout() {
        if (desc != null && getWidth() > 0 && getWidth() != lastWidth) {
            lastWidth = getWidth();
            var lines = wrap(Math.max(50, getWidth() - 4));
            if (lines.size() <= 1) {
                desc.setText(description);
            } else {
                var sb = new StringBuilder("<html>");
                for (int i = 0; i < lines.size(); i++) {
                    if (i > 0) sb.append("<br>");
                    sb.append(lines.get(i).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"));
                }
                desc.setText(sb.append("</html>").toString());
            }
            Win.size(desc, getWidth() - 4, Math.max(1, lines.size()) * lineHeight() + 2);
            if (lines.size() != lastLines) {
                lastLines = lines.size();
                // 高さが変わったので、親に並べ直してもらう
                if (!Win.hasHeight(this)) SwingUtilities.invokeLater(() -> {
                    if (getParent() != null) getParent().revalidate();
                });
            }
        }
        super.doLayout();
    }
}
