package kikan.app.forms;

import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;

import java.util.function.IntConsumer;

/**
 * 画面の幅に合わせて、操作の帯 (ボタンの並び + 右の集計) を組み替える (G9b の画面で共通)。
 *
 * C# 版は幅が足りないと、右に寄せた集計の欄が最後のボタンの上に重なっていた。
 * 広いときは C# と同じ 1 段 (ボタンの並びの右に集計)、狭いときはボタンを折り返し、
 * 集計をその下の段に移す。
 */
final class G9bLayout {
    private G9bLayout() { }

    /** 部品を左から並べたときの 1 段の幅 (余白込み)。 */
    static int singleRowWidth(FlowPanel flow) {
        var in = flow.getInsets();
        int w = in.left + in.right;
        for (var c : flow.getComponents()) {
            if (!c.isVisible()) continue;
            var m = Win.marginOf(c);
            w += m.left + Win.widthOf(c) + m.right;
        }
        return w;
    }

    /** 指定の幅で折り返したときの高さ。 */
    static int wrappedHeight(FlowPanel flow, int width) {
        var in = flow.getInsets();
        int x = in.left, y = in.top, rowH = 0;
        for (var c : flow.getComponents()) {
            if (!c.isVisible()) continue;
            var m = Win.marginOf(c);
            int w = m.left + Win.widthOf(c) + m.right;
            int h = m.top + Win.heightOf(c) + m.bottom;
            if (x + w > width - in.right && x > in.left) {
                x = in.left;
                y += rowH;
                rowH = 0;
            }
            x += w;
            rowH = Math.max(rowH, h);
        }
        return y + rowH + in.bottom;
    }

    /**
     * 帯を幅に合わせて組み替える処理を返す。画面の doLayout から、帯の幅を渡して呼ぶ
     * (配置の前に高さを決めるため。大きさが変わった通知を待つと、1 回遅れて並ぶ)。
     *
     * @param bar        帯 (Dock = Top)。広いときの高さは wideHeight
     * @param flow       ボタンの並び (Dock = Fill、折り返す)
     * @param info       右の集計 (広いときは Dock = Right で幅 infoWidth、狭いときは Dock = Bottom で高さ infoHeight)
     * @param topPadding 帯の上の余白
     */
    static IntConsumer responsiveBar(WPanel bar, FlowPanel flow, WPanel info, int wideHeight, int infoWidth, int infoHeight,
                                     int topPadding) {
        flow.dock(Dock.FILL).wrap(true);
        return width -> {
            if (width <= 0) return;
            boolean wide = singleRowWidth(flow) + infoWidth <= width;
            if (wide) {
                if (Win.dockOf(info) != Dock.RIGHT || Win.heightOf(bar) != wideHeight) {
                    info.dock(Dock.RIGHT).width(infoWidth);
                    Win.height(info, 0);
                    Win.height(bar, wideHeight);
                }
            } else {
                int h = topPadding + wrappedHeight(flow, width) + infoHeight;
                if (Win.dockOf(info) != Dock.BOTTOM || Win.heightOf(bar) != h) {
                    info.dock(Dock.BOTTOM).height(infoHeight);
                    Win.width(info, 0);
                    Win.height(bar, h);
                }
            }
        };
    }

    /** 位置が変わるときだけ動かす (doLayout の中で呼ぶので、毎回並べ直しを起こさない)。 */
    static void moveTo(javax.swing.JComponent c, int x, int y) {
        var now = Win.locationOf(c);
        if (now.x != x || now.y != y) Win.location(c, x, y);
    }

    /** 高さ h に応じて、(h1 → v1) から (h2 → v2) の間で比例させた値 (範囲の外は端の値)。 */
    static int scale(int h, int h1, int v1, int h2, int v2) {
        if (h <= h1) return v1;
        if (h >= h2) return v2;
        return v1 + (h - h1) * (v2 - v1) / (h2 - h1);
    }

    /** 高さが変わるときだけ変える (doLayout の中で呼ぶので、毎回並べ直しを起こさない)。 */
    static void setHeight(javax.swing.JComponent c, int h) {
        if (Win.heightOf(c) != h) Win.height(c, h);
    }
}
