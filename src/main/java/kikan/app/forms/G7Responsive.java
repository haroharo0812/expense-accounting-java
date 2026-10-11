package kikan.app.forms;

import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.LayoutManager;
import java.awt.LayoutManager2;
import java.awt.event.HierarchyEvent;

/**
 * G7 の一覧画面の下のボタン行で、ボタン (左) と件数などの表示欄 (右) が並びきらないときに、
 * 表示欄をボタンの下の行へ回す。
 *
 * C# 版はメイン画面を狭くするとボタンと表示欄が重なり、文字が切れていた (Java 版で修正)。
 * 幅が足りるときは C# 版と同じ並び (表示欄は右端・決まった幅) のまま。
 *
 * ボタン行の高さは親 (画面) が並べるときに決まるので、親の並べ方の直前に判定する。
 */
final class G7Responsive {
    private G7Responsive() { }

    /**
     * @param bottom        ボタン行 (Dock.BOTTOM。画面へ直接加える)
     * @param flow          ボタンの並び (Dock.LEFT)
     * @param info          表示欄 (Dock.RIGHT。flow より後に bottom へ加えてあること)
     * @param infoWidth     表示欄の幅 (C# 版の Width)
     * @param normalHeight  ボタン行の高さ (C# 版の Height)
     * @param infoRowHeight 表示欄を下の行へ回したときの、その行の高さ
     */
    static void wrapInfo(WPanel bottom, FlowPanel flow, WPanel info, int infoWidth, int normalHeight, int infoRowHeight) {
        var state = new int[] {-1};   // 0 = 横並び、1 = 下の行

        java.util.function.IntConsumer apply = width -> {
            var in = bottom.getInsets();
            int avail = width - in.left - in.right;
            int wanted = avail <= 0 || flow.getPreferredSize().width + infoWidth <= avail ? 0 : 1;
            if (wanted == state[0]) return;
            state[0] = wanted;
            if (wanted == 0) {
                Win.dock(info, Dock.RIGHT);
                Win.width(info, infoWidth);
                Win.height(info, 0);
                Win.height(bottom, normalHeight);
            } else {
                Win.dock(info, Dock.BOTTOM);
                Win.width(info, 0);
                Win.height(info, infoRowHeight);
                Win.height(bottom, normalHeight + infoRowHeight);
            }
        };

        bottom.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.PARENT_CHANGED) == 0) return;
            var parent = bottom.getParent();
            if (parent == null || parent.getLayout() instanceof Hooked) return;
            parent.setLayout(new Hooked(parent.getLayout(), p -> {
                var pin = p.getInsets();
                apply.accept(p.getWidth() - pin.left - pin.right);
            }));
        });
    }

    /** 親の並べ方の前に判定を挟む (中身はもとの並べ方のまま)。 */
    private static final class Hooked implements LayoutManager2 {
        private final LayoutManager inner;
        private final java.util.function.Consumer<Container> before;

        Hooked(LayoutManager inner, java.util.function.Consumer<Container> before) {
            this.inner = inner;
            this.before = before;
        }

        @Override
        public void layoutContainer(Container parent) {
            before.accept(parent);
            inner.layoutContainer(parent);
        }

        @Override public void addLayoutComponent(String name, Component comp) { inner.addLayoutComponent(name, comp); }
        @Override public void removeLayoutComponent(Component comp) { inner.removeLayoutComponent(comp); }
        @Override public Dimension preferredLayoutSize(Container parent) { return inner.preferredLayoutSize(parent); }
        @Override public Dimension minimumLayoutSize(Container parent) { return inner.minimumLayoutSize(parent); }

        @Override
        public void addLayoutComponent(Component comp, Object constraints) {
            if (inner instanceof LayoutManager2 l) l.addLayoutComponent(comp, constraints);
            else inner.addLayoutComponent(null, comp);
        }

        @Override
        public Dimension maximumLayoutSize(Container target) {
            return inner instanceof LayoutManager2 l ? l.maximumLayoutSize(target) : new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE);
        }

        @Override
        public float getLayoutAlignmentX(Container target) {
            return inner instanceof LayoutManager2 l ? l.getLayoutAlignmentX(target) : 0f;
        }

        @Override
        public float getLayoutAlignmentY(Container target) {
            return inner instanceof LayoutManager2 l ? l.getLayoutAlignmentY(target) : 0f;
        }

        @Override
        public void invalidateLayout(Container target) {
            if (inner instanceof LayoutManager2 l) l.invalidateLayout(target);
        }
    }
}
