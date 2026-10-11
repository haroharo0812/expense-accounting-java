package kikan.app.forms;

import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;

import javax.swing.JComponent;
import java.awt.Dimension;

/**
 * G5b の画面で、窓が狭いときに部品が重なったり切れたりしないための小道具 (Java 版で足したもの)。
 *
 * C# 版は固定の幅・座標で並べているため、メイン画面を最小 (中の画面の幅およそ 890) にすると
 * ボタン列が右の集計の下に入り込んだり、左の表が右の表を押しつぶしたりする。
 * 広い窓では C# と同じ並び・幅のまま、狭いときだけ折り返す・縮める。
 */
final class G5bLayout {
    private G5bLayout() { }

    /**
     * 横に並べる 2 枚 (side は左右どちらかにドッキング、fill は残り)。
     * side の幅は C# と同じ max を上限に、fill に reserve だけ残るよう縮める。
     */
    static WPanel row(JComponent fill, JComponent side, int max, int reserve) {
        var row = new WPanel() {
            @Override
            public void doLayout() {
                int w = Math.max(160, Math.min(max, getWidth() - reserve));
                if (getWidth() > 0 && Win.widthOf(side) != w) Win.width(side, w);
                super.doLayout();
            }
        };
        row.dock(Dock.FILL);
        row.setOpaque(false);
        row.add(fill);
        row.add(side);
        return row;
    }

    /**
     * 上下にドッキングした高さ固定のカード (cards、C# の高さ heights) を、窓が低いときだけ縮めて、
     * 残り (Fill のカード) に minFill の高さが残るようにする。親の doLayout の先頭で呼ぶ。
     */
    static void fitHeights(java.awt.Container parent, int minFill, JComponent[] cards, int[] heights) {
        if (parent.getHeight() <= 0) return;
        var in = parent.getInsets();
        int avail = parent.getHeight() - in.top - in.bottom;
        int sum = 0;
        for (var c : parent.getComponents()) {
            if (!c.isVisible()) continue;
            var d = Win.dockOf(c);
            if (d != Dock.TOP && d != Dock.BOTTOM) continue;
            boolean mine = false;
            for (var x : cards) if (x == c) mine = true;
            if (!mine) avail -= Win.heightOf(c);
        }
        for (var h : heights) sum += h;
        double scale = sum + minFill <= avail ? 1.0 : Math.max(0, avail - minFill) / (double) sum;
        for (int i = 0; i < cards.length; i++) {
            int h = scale >= 1.0 ? heights[i] : Math.max(110, (int) (heights[i] * scale));
            if (Win.heightOf(cards[i]) != h) Win.height(cards[i], h);
        }
    }

    /**
     * 画面上部の見出し (Ui.pageHeader) の説明が窓の幅に入らないときは、折り返して見出しを高くする。
     * 親の doLayout の先頭で呼ぶ。
     */
    static void fitHeader(java.awt.Container parent, WPanel header, String description) {
        // 見出しの折り返しは共通部品 (PageHeader) が行うようになったので、ここでは何もしない
        if (header instanceof kikan.app.win.PageHeader) return;
        if (parent.getWidth() <= 0 || header.getComponentCount() < 2
                || !(header.getComponent(1) instanceof javax.swing.JLabel label)) return;
        var in = parent.getInsets();
        int width = parent.getWidth() - in.left - in.right - 4;
        int textWidth = label.getFontMetrics(label.getFont()).stringWidth(description);
        boolean wrap = textWidth > width;
        var text = wrap ? kikan.app.Ui.toHtml(description, width - 8) : description;
        if (!text.equals(label.getText())) {
            label.setText(text);
            int lines = wrap ? (int) Math.ceil(textWidth / (double) (width - 8)) : 1;
            int lineH = label.getFontMetrics(label.getFont()).getHeight();
            Win.size(label, wrap ? width : 0, wrap ? lineH * lines + 2 : 0);
            Win.height(header, 62 + (lines - 1) * lineH);
        }
    }

    /**
     * 幅が足りないときに次の行へ折り返すボタン列。上下にドッキングしたときの高さを、
     * 親の幅で折り返した行数から決める (FlowPanel は自分の幅が決まるまで 1 行として高さを出すため)。
     */
    static FlowPanel wrapBar() {
        var bar = new FlowPanel() {
            @Override
            public Dimension getPreferredSize() {
                var pref = super.getPreferredSize();
                var parent = getParent();
                int width = getWidth() > 0 ? getWidth()
                        : parent != null ? parent.getWidth() - parent.getInsets().left - parent.getInsets().right : 0;
                if (width > 0) pref.height = wrappedHeight(width);
                return pref;
            }

            private int wrappedHeight(int width) {
                var in = getInsets();
                int right = width - in.right;
                int x = in.left, rowH = 0, total = 0;
                for (var c : getComponents()) {
                    if (!c.isVisible()) continue;
                    var m = Win.marginOf(c);
                    var s = Win.sizeOf(c);
                    int w = m.left + s.width + m.right;
                    if (x + w > right && x > in.left) {
                        total += rowH;
                        x = in.left;
                        rowH = 0;
                    }
                    x += w;
                    rowH = Math.max(rowH, m.top + s.height + m.bottom);
                }
                return in.top + total + rowH + in.bottom;
            }
        };
        bar.wrap(true);
        return bar;
    }
}
