package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.Dock;
import kikan.app.win.WPanel;
import kikan.app.win.Win;

import javax.swing.JComponent;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.LayoutManager;
import java.util.ArrayList;
import java.util.List;

/**
 * G2 (レポート・決算・税務) の画面で使う、幅に合わせて並びを変える入れ物。
 *
 * C# 版は部品を座標で置いているため、メイン画面を最小 (中の画面の幅およそ 890) にすると
 * 条件の欄やボタンが右にはみ出したり重なったりする (C# 版の見た目の不具合)。
 * 広いときは C# と同じ座標に置き、入りきらないときだけ次の行へ送る。
 */
final class G2Layouts {
    private G2Layouts() { }

    /*================================================================
     * 上の条件の欄 (C# の Panel { Dock = Top, Height = 58 } + 座標で配置)
     *==============================================================*/

    /**
     * 条件の欄。{@link #put} で C# と同じ座標に置く。{@link #wrapPoint} から次の {@link #wrapPoint} までを
     * ひとまとまり (見出し + 入力欄など) とし、右端に入りきらないまとまりは次の行の左端へ送る。
     * 行が増えた分だけ欄の高さを伸ばす。
     */
    static final class FilterPanel extends WPanel {
        private static final int ROW_STEP = 36;
        private final int baseHeight;
        private final List<List<JComponent>> groups = new ArrayList<>();
        private final List<int[]> origins = new ArrayList<>();

        FilterPanel(int baseHeight) {
            super(null);
            this.baseHeight = baseHeight;
            setLayout(new Layout());
            dock(Dock.TOP);
            back(Color.WHITE);
            padding(12, 8, 12, 8);
            border(Ui.Border);
            groups.add(new ArrayList<>());
        }

        /** 次に置く部品から、新しいまとまりにする。 */
        FilterPanel wrapPoint() {
            if (!groups.get(groups.size() - 1).isEmpty()) groups.add(new ArrayList<>());
            return this;
        }

        /** C# の child.Location = new Point(x, y); panel.Controls.Add(child)。 */
        <T extends JComponent> T put(T child, int x, int y) {
            Win.location(child, x, y);
            child.putClientProperty("g2.origin", new int[] {x, y});
            groups.get(groups.size() - 1).add(child);
            add(child);
            return child;
        }

        private int innerWidth(int width) {
            return width - 12;
        }

        /** 幅 width のときの行数と、各部品の位置 (apply なら置く)。 */
        private int arrange(int width, boolean apply) {
            int shift = 0, row = 0;
            var limit = innerWidth(width);
            for (var g : groups) {
                if (g.isEmpty()) continue;
                int minX = Integer.MAX_VALUE, maxRight = 0;
                for (var c : g) {
                    if (!c.isVisible()) continue;
                    var o = (int[]) c.getClientProperty("g2.origin");
                    minX = Math.min(minX, o[0]);
                    maxRight = Math.max(maxRight, o[0] + Win.widthOf(c));
                }
                if (minX == Integer.MAX_VALUE) continue;
                if (width > 0 && maxRight + shift > limit && minX + shift > 14) {
                    row++;
                    shift = 14 - minX;
                }
                if (apply) {
                    for (var c : g) {
                        var o = (int[]) c.getClientProperty("g2.origin");
                        var s = Win.sizeOf(c);
                        c.setBounds(o[0] + shift, o[1] + row * ROW_STEP, s.width, s.height);
                    }
                }
            }
            return row;
        }

        @Override
        public Dimension getPreferredSize() {
            var parent = getParent();
            int width = getWidth();
            if (parent != null && parent.getWidth() > 0) {
                var in = parent.getInsets();
                width = parent.getWidth() - in.left - in.right;
            }
            return new Dimension(Math.max(width, 100), baseHeight + arrange(width, false) * ROW_STEP);
        }

        private final class Layout implements LayoutManager {
            @Override public void addLayoutComponent(String name, Component comp) { }
            @Override public void removeLayoutComponent(Component comp) { }
            @Override public Dimension preferredLayoutSize(Container parent) { return getPreferredSize(); }
            @Override public Dimension minimumLayoutSize(Container parent) { return new Dimension(0, 0); }

            @Override
            public void layoutContainer(Container parent) {
                arrange(getWidth(), true);
            }
        }
    }

    /*================================================================
     * 下のボタンの並び + 右の集計 (C# の Panel { Dock = Bottom } に FlowLayoutPanel (Left) と Panel (Right))
     *==============================================================*/

    /**
     * 下の帯。広いときは C# と同じく左にボタン、右 (幅 rightWidth) に集計の文字。
     * ボタンと集計が並びきらないときは、集計をボタンの下の行に回し、帯の高さを narrowExtra だけ伸ばす。
     */
    static final class BottomBar extends WPanel {
        private final int baseHeight;
        private final int rightWidth;
        private final int narrowExtra;
        private final JComponent flow;
        private final JComponent right;

        BottomBar(int baseHeight, int padTop, JComponent flow, JComponent right, int rightWidth, int narrowExtra) {
            super(null);
            this.baseHeight = baseHeight;
            this.rightWidth = rightWidth;
            this.narrowExtra = narrowExtra;
            this.flow = flow;
            this.right = right;
            setLayout(new Layout());
            dock(Dock.BOTTOM);
            back(Ui.Surface);
            padding(0, padTop, 0, 0);
            add(flow);
            add(right);
        }

        private boolean narrow(int width) {
            return width > 0 && flow.getPreferredSize().width + rightWidth > width;
        }

        @Override
        public Dimension getPreferredSize() {
            var parent = getParent();
            int width = getWidth();
            if (parent != null && parent.getWidth() > 0) {
                var in = parent.getInsets();
                width = parent.getWidth() - in.left - in.right;
            }
            return new Dimension(Math.max(width, 100), baseHeight + (narrow(width) ? narrowExtra : 0));
        }

        private final class Layout implements LayoutManager {
            @Override public void addLayoutComponent(String name, Component comp) { }
            @Override public void removeLayoutComponent(Component comp) { }
            @Override public Dimension preferredLayoutSize(Container parent) { return getPreferredSize(); }
            @Override public Dimension minimumLayoutSize(Container parent) { return new Dimension(0, 0); }

            @Override
            public void layoutContainer(Container parent) {
                var in = getInsets();
                int w = getWidth() - in.left - in.right;
                int rowH = baseHeight - in.top - in.bottom;
                var fw = Math.min(flow.getPreferredSize().width, w);
                flow.setBounds(in.left, in.top, fw, rowH);
                if (narrow(getWidth())) {
                    right.setBounds(in.left + 3, in.top + rowH - 8, w - 3, narrowExtra + 8);
                } else {
                    right.setBounds(in.left + w - rightWidth, in.top, rightWidth, rowH);
                }
            }
        }
    }
}
