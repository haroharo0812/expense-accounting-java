package kikan.app.win;

import javax.swing.JComponent;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.LayoutManager;

/**
 * C# の FlowLayoutPanel。部品を順に並べる。各部品の外側の余白 (Margin、既定 3) を空ける。
 *
 * <pre>
 * C#: var flow = new FlowLayoutPanel { Dock = DockStyle.Left, AutoSize = true, WrapContents = false };
 *     flow.Controls.AddRange(new Control[] { a, b, c });
 * Java: var flow = new FlowPanel().dock(Dock.LEFT).wrap(false);   (AutoSize は既定で有効 = 中身の大きさ)
 *     flow.addAll(a, b, c);
 * </pre>
 *
 * 左右にドッキングしたときの幅、上下にドッキングしたときの高さは、
 * 明示的な指定 (width / height) が無ければ中身から決まる (C# の AutoSize = true)。
 */
public class FlowPanel extends WPanel {

    public enum Direction { LEFT_TO_RIGHT, TOP_DOWN, RIGHT_TO_LEFT }

    private Direction direction = Direction.LEFT_TO_RIGHT;
    private boolean wrap = true;

    public FlowPanel() {
        super(null);
        setLayout(new Layout());
    }

    @Override
    public FlowPanel dock(Dock d) {
        super.dock(d);
        return this;
    }

    @Override
    public FlowPanel height(int h) {
        super.height(h);
        return this;
    }

    @Override
    public FlowPanel width(int w) {
        super.width(w);
        return this;
    }

    @Override
    public FlowPanel back(Color c) {
        super.back(c);
        return this;
    }

    @Override
    public FlowPanel padding(int left, int top, int right, int bottom) {
        super.padding(left, top, right, bottom);
        return this;
    }

    /** 並べる向き (C# の FlowDirection)。 */
    public FlowPanel direction(Direction d) {
        direction = d;
        revalidate();
        return this;
    }

    /** 折り返すか (C# の WrapContents)。 */
    public FlowPanel wrap(boolean value) {
        wrap = value;
        revalidate();
        return this;
    }

    /** C# の Controls.AddRange。 */
    public FlowPanel addAll(Component... items) {
        for (var c : items) add(c);
        revalidate();
        return this;
    }

    private final class Layout implements LayoutManager {
        @Override
        public void addLayoutComponent(String name, Component comp) { }

        @Override
        public void removeLayoutComponent(Component comp) { }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return new Dimension(0, 0);
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            return arrange(parent, false, wrap && parent.getWidth() > 0 ? parent.getWidth() : Integer.MAX_VALUE);
        }

        @Override
        public void layoutContainer(Container parent) {
            arrange(parent, true, wrap ? parent.getWidth() : Integer.MAX_VALUE);
        }

        private Dimension arrange(Container parent, boolean apply, int limitWidth) {
            var in = parent.getInsets();
            int count = parent.getComponentCount();
            if (direction == Direction.TOP_DOWN) {
                int x = in.left, y = in.top, colW = 0, maxH = 0, maxW = 0;
                int limitH = wrap && parent.getHeight() > 0 ? parent.getHeight() - in.bottom : Integer.MAX_VALUE;
                for (int i = 0; i < count; i++) {
                    var c = parent.getComponent(i);
                    if (!c.isVisible()) continue;
                    var m = Win.marginOf(c);
                    var s = Win.sizeOf(c);
                    int h = m.top + s.height + m.bottom;
                    if (y + h > limitH && y > in.top) {
                        x += colW;
                        y = in.top;
                        colW = 0;
                    }
                    if (apply) c.setBounds(x + m.left, y + m.top, s.width, s.height);
                    y += h;
                    colW = Math.max(colW, m.left + s.width + m.right);
                    maxH = Math.max(maxH, y);
                    maxW = Math.max(maxW, x + colW);
                }
                return new Dimension(maxW + in.right, maxH + in.bottom);
            }

            int x = in.left, y = in.top, rowH = 0, maxW = 0, maxH = 0;
            int right = limitWidth == Integer.MAX_VALUE ? Integer.MAX_VALUE : limitWidth - in.right;
            boolean rtl = direction == Direction.RIGHT_TO_LEFT;
            for (int i = 0; i < count; i++) {
                var c = parent.getComponent(i);
                if (!c.isVisible()) continue;
                var m = Win.marginOf(c);
                var s = Win.sizeOf(c);
                int w = m.left + s.width + m.right;
                if (x + w > right && x > in.left) {
                    x = in.left;
                    y += rowH;
                    rowH = 0;
                }
                if (apply) {
                    int cx = rtl ? parent.getWidth() - in.right - (x - in.left) - w + m.left : x + m.left;
                    c.setBounds(cx, y + m.top, s.width, s.height);
                }
                x += w;
                rowH = Math.max(rowH, m.top + s.height + m.bottom);
                maxW = Math.max(maxW, x);
                maxH = Math.max(maxH, y + rowH);
            }
            return new Dimension(maxW + in.right, maxH + in.bottom);
        }
    }

    /** 中身の大きさ (AutoSize)。明示的な大きさがあればそちら。 */
    @Override
    public Dimension getPreferredSize() {
        var pref = getLayout().preferredLayoutSize(this);
        if (Win.hasWidth(this)) pref.width = Win.widthOf(this);
        if (Win.hasHeight(this)) pref.height = Win.heightOf(this);
        return pref;
    }

    /** 子の大きさ・余白が変わったら並べ直す。 */
    @Override
    protected void addImpl(Component comp, Object constraints, int index) {
        super.addImpl(comp, constraints, index);
        if (comp instanceof JComponent) revalidate();
    }
}
