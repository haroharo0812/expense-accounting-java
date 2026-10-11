package kikan.app.win;

import javax.swing.JComponent;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.LayoutManager2;
import java.awt.Point;
import java.awt.Rectangle;

/**
 * WinForms と同じ並べ方をするレイアウト。
 *
 * <ul>
 *   <li>Dock の付いた部品は、<b>後から加えたもの (= 背面) から順に</b>端へ沿わせる (WinForms と同じ)。
 *       よくある「Fill を先に Add、Top を後に Add」で、Top が上・Fill が残りになる。</li>
 *   <li>Dock の無い部品は Location (親の左上からの座標) と Size に置く。Padding は関係しない。
 *       Size の指定が無ければ推奨サイズ (C# の AutoSize = true)。</li>
 *   <li>Padding (枠線の内側の余白) はドッキングする領域だけを狭める。</li>
 * </ul>
 */
public final class WinLayout implements LayoutManager2 {

    @Override
    public void addLayoutComponent(Component comp, Object constraints) {
        if (constraints instanceof Dock d && comp instanceof JComponent j) Win.dock(j, d);
    }

    @Override
    public void addLayoutComponent(String name, Component comp) { }

    @Override
    public void removeLayoutComponent(Component comp) { }

    @Override
    public Dimension maximumLayoutSize(Container target) {
        return new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    @Override
    public float getLayoutAlignmentX(Container target) {
        return 0f;
    }

    @Override
    public float getLayoutAlignmentY(Container target) {
        return 0f;
    }

    @Override
    public void invalidateLayout(Container target) { }

    @Override
    public Dimension preferredLayoutSize(Container parent) {
        // 推奨サイズ : ドッキングした部品を積み上げた大きさと、絶対配置の部品の右下の大きい方
        var in = parent.getInsets();
        int w = 0, h = 0;      // ドッキング分
        int fillW = 0, fillH = 0;
        int count = parent.getComponentCount();
        // 後ろから順に積み上げた量を、前から逆算する
        int usedTop = 0, usedLeft = 0;
        for (int i = count - 1; i >= 0; i--) {
            var c = parent.getComponent(i);
            if (!c.isVisible()) continue;
            var d = Win.dockOf(c);
            var size = Win.sizeOf(c);
            switch (d) {
                case TOP, BOTTOM -> {
                    usedTop += size.height;
                    w = Math.max(w, usedLeft + size.width);
                }
                case LEFT, RIGHT -> {
                    usedLeft += size.width;
                    h = Math.max(h, usedTop + size.height);
                }
                case FILL -> {
                    fillW = Math.max(fillW, size.width);
                    fillH = Math.max(fillH, size.height);
                }
                default -> { }
            }
        }
        w = Math.max(w, usedLeft + fillW);
        h = Math.max(h, usedTop + fillH);
        int absW = 0, absH = 0;
        for (int i = 0; i < count; i++) {
            var c = parent.getComponent(i);
            if (!c.isVisible() || Win.dockOf(c) != Dock.NONE) continue;
            var p = Win.locationOf(c);
            var s = Win.sizeOf(c);
            absW = Math.max(absW, p.x + s.width);
            absH = Math.max(absH, p.y + s.height);
        }
        return new Dimension(Math.max(w + in.left + in.right, absW), Math.max(h + in.top + in.bottom, absH));
    }

    @Override
    public Dimension minimumLayoutSize(Container parent) {
        return new Dimension(0, 0);
    }

    @Override
    public void layoutContainer(Container parent) {
        var in = parent.getInsets();
        var area = new Rectangle(in.left, in.top,
                Math.max(0, parent.getWidth() - in.left - in.right),
                Math.max(0, parent.getHeight() - in.top - in.bottom));

        int count = parent.getComponentCount();
        for (int i = count - 1; i >= 0; i--) {
            var c = parent.getComponent(i);
            if (!c.isVisible()) continue;
            var d = Win.dockOf(c);
            switch (d) {
                case TOP -> {
                    int h = Win.heightOf(c);   // WinForms と同じく、残りより大きくても詰めない (はみ出して重なる)
                    c.setBounds(area.x, area.y, area.width, h);
                    area.y += h;
                    area.height -= h;
                }
                case BOTTOM -> {
                    int h = Win.heightOf(c);   // WinForms と同じく、残りより大きくても詰めない (はみ出して重なる)
                    c.setBounds(area.x, area.y + area.height - h, area.width, h);
                    area.height -= h;
                }
                case LEFT -> {
                    int w = Win.widthOf(c);
                    c.setBounds(area.x, area.y, w, area.height);
                    area.x += w;
                    area.width -= w;
                }
                case RIGHT -> {
                    int w = Win.widthOf(c);
                    c.setBounds(area.x + area.width - w, area.y, w, area.height);
                    area.width -= w;
                }
                case FILL -> c.setBounds(area.x, area.y, Math.max(0, area.width), Math.max(0, area.height));
                default -> placeAbsolute(parent, c);
            }
        }
    }

    private static void placeAbsolute(Container parent, Component c) {
        var p = Win.locationOf(c);
        var s = Win.sizeOf(c);
        if (c instanceof JComponent j && j.getClientProperty(Win.ANCHOR) instanceof Integer flags && flags != 0
                && parent.getWidth() > 0) {
            // 最初の配置で右端・下端からの距離を覚え、以後それを保つ
            var gap = j.getClientProperty(Win.ANCHOR_GAP) instanceof Point g ? g : null;
            if (gap == null) {
                gap = new Point(parent.getWidth() - p.x - s.width, parent.getHeight() - p.y - s.height);
                j.putClientProperty(Win.ANCHOR_GAP, gap);
            }
            boolean right = (flags & Win.Anchor.RIGHT.bit) != 0;
            boolean left = (flags & Win.Anchor.LEFT.bit) != 0;
            boolean bottom = (flags & Win.Anchor.BOTTOM.bit) != 0;
            boolean top = (flags & Win.Anchor.TOP.bit) != 0;
            int x = p.x, y = p.y, w = s.width, h = s.height;
            if (right && left) w = Math.max(0, parent.getWidth() - gap.x - p.x);
            else if (right) x = parent.getWidth() - gap.x - w;
            if (bottom && top) h = Math.max(0, parent.getHeight() - gap.y - p.y);
            else if (bottom) y = parent.getHeight() - gap.y - h;
            c.setBounds(x, y, w, h);
            return;
        }
        c.setBounds(p.x, p.y, s.width, s.height);
    }
}
