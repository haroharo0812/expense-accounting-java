package kikan.app.forms;

import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.Win;

import javax.swing.JComponent;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;

/**
 * 折り返して並べる行 (G3 の一覧画面の検索条件・下のボタン列)。
 *
 * C# 版は座標を固定して並べているため、メイン画面を狭くすると右側の部品が隠れたり、
 * ボタン列と右の集計が重なったりする。Java 版では幅に応じて次の行へ折り返し、
 * 高さも中身に合わせて伸ばす (上下にドッキングして使う)。
 */
final class G3WrapPanel extends FlowPanel {

    G3WrapPanel(Dock dock, Color back) {
        dock(dock);
        wrap(true);
        back(back);
    }

    /** 見出しと入力欄の組 (折り返しても離れないようにまとめる)。見出しは入力欄より 4px 下げる (C# と同じ)。 */
    static FlowPanel group(JComponent... items) {
        var g = new FlowPanel().wrap(false);
        g.setOpaque(false);
        for (var c : items) {
            boolean label = c instanceof javax.swing.JLabel || c instanceof javax.swing.JCheckBox;
            Win.margin(c, 0, label ? 4 : 0, label ? 8 : 6, 0);
            g.add(c);
        }
        Win.margin(g, 0, 3, 16, 3);
        return g;
    }

    /** 親の幅で折り返したときの高さ。 */
    @Override
    public Dimension getPreferredSize() {
        var parent = getParent();
        int width = getWidth();
        if (parent != null) {
            var in = parent.getInsets();
            int pw = parent.getWidth() - in.left - in.right;
            if (pw > 0) width = pw;
        }
        if (width <= 0) return super.getPreferredSize();

        var in = getInsets();
        int right = width - in.right;
        int x = in.left, y = in.top, rowH = 0;
        for (Component c : getComponents()) {
            if (!c.isVisible()) continue;
            var m = Win.marginOf(c);
            var s = Win.sizeOf(c);
            int w = m.left + s.width + m.right;
            if (x + w > right && x > in.left) {
                x = in.left;
                y += rowH;
                rowH = 0;
            }
            x += w;
            rowH = Math.max(rowH, m.top + s.height + m.bottom);
        }
        return new Dimension(width, y + rowH + in.bottom);
    }
}
