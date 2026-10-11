package kikan.app.win;

import javax.swing.JComponent;
import javax.swing.border.Border;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.Point;

/**
 * WinForms のレイアウト指定 (Dock / Location / Size / Padding / Margin / Anchor) を
 * Swing の部品に付けるための小道具。
 *
 * {@link WinLayout} を使うコンテナ ({@link WPanel} / {@link FormBase} の中身 / {@link kikan.app.forms.ViewBase})
 * に入れた部品は、ここで付けた指定どおりに並ぶ。
 *
 * <pre>
 * C#: var p = new Panel { Dock = DockStyle.Top, Height = 60 };
 * Java: var p = new WPanel(); Win.dock(p, Dock.TOP); Win.height(p, 60);   (WPanel なら p.dock(Dock.TOP).height(60))
 *
 * C#: lbl.Location = new Point(14, 10); parent.Controls.Add(lbl);
 * Java: Win.add(parent, lbl, 14, 10);
 * </pre>
 */
public final class Win {
    private Win() { }

    static final String DOCK = "win.dock";
    static final String LOCATION = "win.location";
    static final String WIDTH = "win.width";
    static final String HEIGHT = "win.height";
    static final String MARGIN = "win.margin";
    static final String ANCHOR = "win.anchor";
    static final String ANCHOR_GAP = "win.anchorGap";

    /** 配置の仕方 (C# の DockStyle)。 */
    public static <T extends JComponent> T dock(T c, Dock dock) {
        c.putClientProperty(DOCK, dock);
        revalidate(c);
        return c;
    }

    public static Dock dockOf(Component c) {
        if (c instanceof JComponent j && j.getClientProperty(DOCK) instanceof Dock d) return d;
        return Dock.NONE;
    }

    /** 位置 (C# の Location)。親の左上からの座標。Padding は関係しない (WinForms と同じ)。 */
    public static <T extends JComponent> T location(T c, int x, int y) {
        c.putClientProperty(LOCATION, new Point(x, y));
        revalidate(c);
        return c;
    }

    public static Point locationOf(Component c) {
        if (c instanceof JComponent j && j.getClientProperty(LOCATION) instanceof Point p) return new Point(p);
        return new Point(c.getX(), c.getY());
    }

    /** 幅と高さ (C# の Size)。0 以下を渡した辺は推奨サイズのまま。 */
    public static <T extends JComponent> T size(T c, int width, int height) {
        width(c, width);
        height(c, height);
        return c;
    }

    /** 幅 (C# の Width)。 */
    public static <T extends JComponent> T width(T c, int width) {
        c.putClientProperty(WIDTH, width > 0 ? width : null);
        revalidate(c);
        return c;
    }

    /** 高さ (C# の Height)。 */
    public static <T extends JComponent> T height(T c, int height) {
        c.putClientProperty(HEIGHT, height > 0 ? height : null);
        revalidate(c);
        return c;
    }

    /** 指定された幅。無ければ推奨サイズの幅。 */
    public static int widthOf(Component c) {
        if (c instanceof JComponent j && j.getClientProperty(WIDTH) instanceof Integer w) return w;
        return c.getPreferredSize().width;
    }

    /** 指定された高さ。無ければ推奨サイズの高さ。 */
    public static int heightOf(Component c) {
        if (c instanceof JComponent j && j.getClientProperty(HEIGHT) instanceof Integer h) return h;
        return c.getPreferredSize().height;
    }

    public static boolean hasWidth(Component c) {
        return c instanceof JComponent j && j.getClientProperty(WIDTH) instanceof Integer;
    }

    public static boolean hasHeight(Component c) {
        return c instanceof JComponent j && j.getClientProperty(HEIGHT) instanceof Integer;
    }

    /** レイアウトに使う大きさ (指定があればそれ、無ければ推奨サイズ)。 */
    public static Dimension sizeOf(Component c) {
        return new Dimension(widthOf(c), heightOf(c));
    }

    /** 位置と大きさをまとめて (C# の Bounds / Location + Size)。 */
    public static <T extends JComponent> T bounds(T c, int x, int y, int width, int height) {
        location(c, x, y);
        size(c, width, height);
        return c;
    }

    /** 親へ位置を指定して加える (C# の child.Location = ...; parent.Controls.Add(child))。 */
    public static <T extends JComponent> T add(Container parent, T child, int x, int y) {
        location(child, x, y);
        parent.add(child);
        return child;
    }

    /** 親へ位置と大きさを指定して加える。 */
    public static <T extends JComponent> T add(Container parent, T child, int x, int y, int width, int height) {
        bounds(child, x, y, width, height);
        parent.add(child);
        return child;
    }

    /** 内側の余白 (C# の Padding)。既にある枠線の内側に足す。 */
    public static <T extends JComponent> T padding(T c, int left, int top, int right, int bottom) {
        var pad = new EmptyBorder(top, left, bottom, right);
        var old = c.getBorder();
        if (old instanceof PaddingBorder pb) old = pb.outer;
        c.setBorder(old == null ? new PaddingBorder(null, pad) : new PaddingBorder(old, pad));
        revalidate(c);
        return c;
    }

    public static <T extends JComponent> T padding(T c, int all) {
        return padding(c, all, all, all, all);
    }

    /** 余白を取り除いた枠線。 */
    static final class PaddingBorder extends CompoundBorder {
        final Border outer;

        PaddingBorder(Border outer, Border inner) {
            super(outer, inner);
            this.outer = outer;
        }
    }

    /** 外側の余白 (C# の Margin)。FlowPanel で並べるときの間隔に使う。 */
    public static <T extends JComponent> T margin(T c, int left, int top, int right, int bottom) {
        c.putClientProperty(MARGIN, new Insets(top, left, bottom, right));
        revalidate(c);
        return c;
    }

    public static <T extends JComponent> T margin(T c, int all) {
        return margin(c, all, all, all, all);
    }

    /** 外側の余白。指定が無ければ WinForms の既定 (3)。 */
    public static Insets marginOf(Component c) {
        if (c instanceof JComponent j && j.getClientProperty(MARGIN) instanceof Insets m) return m;
        return new Insets(3, 3, 3, 3);
    }

    /**
     * 親の右端・下端からの距離を保つ (C# の Anchor = Right / Bottom)。
     * 位置 (location) は「親の今の大きさ」に対する初期位置として扱い、距離は最初の配置で決める。
     */
    public static <T extends JComponent> T anchor(T c, Anchor... anchors) {
        int flags = 0;
        for (var a : anchors) flags |= a.bit;
        c.putClientProperty(ANCHOR, flags);
        c.putClientProperty(ANCHOR_GAP, null);
        revalidate(c);
        return c;
    }

    public enum Anchor {
        TOP(1), BOTTOM(2), LEFT(4), RIGHT(8);
        final int bit;

        Anchor(int bit) {
            this.bit = bit;
        }
    }

    /** 最前面へ (C# の BringToFront)。ドッキングでは最後に配置される。 */
    public static void bringToFront(Component c) {
        var parent = c.getParent();
        if (parent == null) return;
        parent.setComponentZOrder(c, 0);
        parent.revalidate();
        parent.repaint();
    }

    /** 最背面へ (C# の SendToBack)。ドッキングでは最初に配置される。 */
    public static void sendToBack(Component c) {
        var parent = c.getParent();
        if (parent == null) return;
        parent.setComponentZOrder(c, parent.getComponentCount() - 1);
        parent.revalidate();
        parent.repaint();
    }

    private static void revalidate(JComponent c) {
        if (c.getParent() != null) c.getParent().revalidate();
        c.revalidate();
    }
}
