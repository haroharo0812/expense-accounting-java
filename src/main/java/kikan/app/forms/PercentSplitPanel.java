package kikan.app.forms;

import kikan.app.win.WPanel;
import kikan.app.win.Win;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.LayoutManager;

/**
 * C# の TableLayoutPanel (1 行・列幅は割合指定) の代わり。
 *
 * <pre>
 * C#: var split = new TableLayoutPanel { Dock = Fill, ColumnCount = 2, RowCount = 1, Padding = new Padding(0, 8, 0, 0) };
 *     split.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 48)); ... (52)
 *     split.Controls.Add(a, 0, 0); split.Controls.Add(b, 1, 0);
 * Java: var split = new PercentSplitPanel(48, 52); split.padding(0, 8, 0, 0); split.add(a); split.add(b);
 * </pre>
 *
 * 子は加えた順に列へ入る。セルの中では子の外側の余白 (Win.margin。既定 3) を空けて、残りいっぱいに広げる
 * (C# で Dock = Fill の部品をセルに入れたときと同じ)。
 */
final class PercentSplitPanel extends WPanel {

    PercentSplitPanel(float... percents) {
        super(null);
        setLayout(new Layout(percents));
    }

    private static final class Layout implements LayoutManager {
        private final float[] percents;

        Layout(float[] percents) {
            this.percents = percents;
        }

        @Override
        public void addLayoutComponent(String name, Component comp) { }

        @Override
        public void removeLayoutComponent(Component comp) { }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            return new Dimension(100, 100);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return new Dimension(0, 0);
        }

        @Override
        public void layoutContainer(Container parent) {
            var in = parent.getInsets();
            int width = Math.max(0, parent.getWidth() - in.left - in.right);
            int height = Math.max(0, parent.getHeight() - in.top - in.bottom);
            float total = 0;
            for (var p : percents) total += p;
            int x = in.left;
            int n = Math.min(parent.getComponentCount(), percents.length);
            for (int i = 0; i < n; i++) {
                int w = i == n - 1 ? in.left + width - x : Math.round(width * percents[i] / total);
                var c = parent.getComponent(i);
                var m = Win.marginOf(c);
                c.setBounds(x + m.left, in.top + m.top,
                        Math.max(0, w - m.left - m.right), Math.max(0, height - m.top - m.bottom));
                x += w;
            }
        }
    }
}
