package kikan.app.forms;

import kikan.app.win.Dock;
import kikan.app.win.WPanel;
import kikan.app.win.Win;

import javax.swing.JComponent;
import java.awt.Component;
import java.awt.Point;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * 工事 (G6) の画面で、狭い窓 (メイン画面の最小 1180×720) でも部品が重ならないようにする補助。
 * 広い窓では C# 版と同じ並びのまま、収まらないときだけ 2 段に折り返す。
 */
final class G6Layout {
    private G6Layout() { }

    /**
     * 下段の「ボタンの並び (左) + 集計ラベルの入れ物 (右)」で、右が左のボタンに重なるときは、
     * 右の入れ物をボタンの下へ回して下段を高くする。
     *
     * @param bottom      下段の入れ物 (Dock = Bottom)
     * @param left        左のボタンの並び (Dock = Left)
     * @param right       右の入れ物 (Dock = Right)
     * @param rightWidth  広いときの右の幅 (C# と同じ値)
     * @param rightHeight 折り返したときに右の入れ物に取る高さ
     */
    static void wrapRight(WPanel bottom, JComponent left, WPanel right, int rightWidth, int rightHeight) {
        int baseHeight = Win.heightOf(bottom);
        var state = new boolean[] {false};
        Runnable apply = () -> {
            var in = bottom.getInsets();
            int width = widthInParent(bottom) - in.left - in.right;
            if (width <= 0) return;
            int avail = width - left.getPreferredSize().width;
            // 集計の文字は読み込みのたびに変わるので、C# と同じ右の幅が取れるかで決める
            boolean narrow = avail < rightWidth;
            if (narrow == state[0]) return;
            state[0] = narrow;
            if (narrow) {
                Win.dock(right, Dock.BOTTOM);
                right.height(rightHeight);
                // ボタンの段 (上の余白 + ボタンの高さ) の下に、集計の段を足した高さにする
                bottom.height(in.top + left.getPreferredSize().height + rightHeight + in.bottom);
            } else {
                Win.dock(right, Dock.RIGHT);
                right.width(rightWidth);
                bottom.height(baseHeight);
            }
        };
        onParentLayout(bottom, apply);
    }

    /**
     * 位置指定で 1 行に並べた部品のうち、後ろの部品 (items) が入れ物の幅をはみ出すときは、
     * それらを 2 段目へ回して入れ物を高くする。
     *
     * @param panel     入れ物
     * @param items     2 段目へ回す部品 (左から順)
     * @param startX    2 段目の左端
     * @param rowHeight 1 段の高さ
     */
    static void wrapRow(WPanel panel, List<? extends JComponent> items, int startX, int rowHeight) {
        int baseHeight = Win.heightOf(panel);
        var original = new ArrayList<Point>();
        for (var c : items) original.add(Win.locationOf(c));
        int shift = original.get(0).x - startX;
        var state = new boolean[] {false};
        onParentLayout(panel, () -> {
                int width = widthInParent(panel);
                if (width <= 0) return;
                int right = 0;
                for (int i = 0; i < items.size(); i++) {
                    right = Math.max(right, original.get(i).x + Win.widthOf(items.get(i)));
                }
                boolean narrow = right > width - 4;
                if (narrow == state[0]) return;
                state[0] = narrow;
                for (int i = 0; i < items.size(); i++) {
                    var p = original.get(i);
                    Win.location(items.get(i), narrow ? p.x - shift : p.x, narrow ? p.y + rowHeight : p.y);
                }
                Win.height(panel, narrow ? baseHeight + rowHeight : baseHeight);
        });
    }

    /**
     * 上下に寄せた (Dock = Top / Bottom) 部品の幅 = 親の内側の幅。親が並べる前に分かる。
     */
    static int widthInParent(JComponent c) {
        var parent = c.getParent();
        if (parent == null) return c.getWidth();
        var in = parent.getInsets();
        return parent.getWidth() - in.left - in.right;
    }

    /**
     * 部品が親に入ったら、親が子を並べる直前に check を走らせる。
     * 子の高さを変えても、親がそのまま新しい高さで並べるので、1 回の表示で正しくなる。
     */
    static void onParentLayout(JComponent child, Runnable check) {
        child.addHierarchyListener(new java.awt.event.HierarchyListener() {
            private boolean installed;

            @Override
            public void hierarchyChanged(java.awt.event.HierarchyEvent e) {
                if (installed || (e.getChangeFlags() & java.awt.event.HierarchyEvent.PARENT_CHANGED) == 0) return;
                if (child.getParent() == null) return;
                installed = true;
                onLayout(child.getParent(), check);
            }
        });
    }

    /**
     * 入れ物の部品を並べる直前に check を走らせる (大きさが決まった直後に、同じ流れの中で判定するため。
     * ComponentListener の resized は後から届くので、最初の表示に間に合わない)。
     */
    static void onLayout(java.awt.Container panel, Runnable check) {
        var inner = panel.getLayout();
        panel.setLayout(new java.awt.LayoutManager2() {
            @Override public void addLayoutComponent(String name, Component comp) { inner.addLayoutComponent(name, comp); }
            @Override public void removeLayoutComponent(Component comp) { inner.removeLayoutComponent(comp); }
            @Override public java.awt.Dimension preferredLayoutSize(java.awt.Container parent) { return inner.preferredLayoutSize(parent); }
            @Override public java.awt.Dimension minimumLayoutSize(java.awt.Container parent) { return inner.minimumLayoutSize(parent); }
            @Override public void layoutContainer(java.awt.Container parent) {
                check.run();
                inner.layoutContainer(parent);
            }
            @Override public void addLayoutComponent(Component comp, Object constraints) {
                if (inner instanceof java.awt.LayoutManager2 l2) l2.addLayoutComponent(comp, constraints);
                else inner.addLayoutComponent(null, comp);
            }
            @Override public java.awt.Dimension maximumLayoutSize(java.awt.Container target) {
                return inner instanceof java.awt.LayoutManager2 l2 ? l2.maximumLayoutSize(target) : new java.awt.Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE);
            }
            @Override public float getLayoutAlignmentX(java.awt.Container target) { return inner instanceof java.awt.LayoutManager2 l2 ? l2.getLayoutAlignmentX(target) : 0.5f; }
            @Override public float getLayoutAlignmentY(java.awt.Container target) { return inner instanceof java.awt.LayoutManager2 l2 ? l2.getLayoutAlignmentY(target) : 0.5f; }
            @Override public void invalidateLayout(java.awt.Container target) { if (inner instanceof java.awt.LayoutManager2 l2) l2.invalidateLayout(target); }
        });
    }

    /** 部品の右端 (位置 + 幅)。 */
    static int rightOf(Component c) {
        return Win.locationOf(c).x + Win.widthOf(c);
    }
}
