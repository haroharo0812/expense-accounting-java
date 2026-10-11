package kikan.app.forms;

import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;

import javax.swing.JSplitPane;
import java.util.function.IntConsumer;

/**
 * 画面を狭く・低くしたときに部品が重なったり切れたりしないための調整 (Java 版で追加。G1b の画面で使う)。
 *
 * C# 版は座標・幅が固定のため、メイン画面を最小 (1180×720) にするとボタンが右の集計欄に重なる・
 * 検索条件が右で切れる・下の明細が見えなくなる。C# の並びは保ったまま、足りないときだけ
 * 折り返す・2 段にする・分割位置を詰める。
 *
 * どれも「配置されたとき (setBounds)」にその場で調整するので、画面を開いた直後から正しい形になる。
 */
final class G1bLayoutFit {
    private G1bLayoutFit() { }

    /**
     * 折り返すボタンの並び。holder (下の帯) の高さを、並びが何行になったかに合わせて変える。
     * 並びは holder の中で Dock = Fill にして使う。
     *
     * @param holder    下の帯 (Dock = Bottom)
     * @param minHeight 1 行のときの帯の高さ (C# と同じ値)
     * @param extra     帯の上下の余白 (Padding の上 + 下)
     */
    static FlowPanel wrappingFlow(WPanel holder, int minHeight, int extra) {
        var flow = new FlowPanel() {
            @Override
            public void setBounds(int x, int y, int width, int height) {
                super.setBounds(x, y, width, height);
                if (width <= 0) return;
                int h = Math.max(minHeight, getLayout().preferredLayoutSize(this).height + extra);
                if (Win.heightOf(holder) != h) Win.height(holder, h);
            }
        };
        flow.wrap(true);
        return flow;
    }

    /** 幅に合わせて中の配置を変える入れ物 (検索条件の欄を 2 段にするなど)。layout は幅が変わるたびに呼ばれる。 */
    static WPanel widthAware(IntConsumer layout) {
        return new WPanel() {
            private int lastWidth = -1;

            @Override
            public void setBounds(int x, int y, int width, int height) {
                super.setBounds(x, y, width, height);
                if (width > 0 && width != lastWidth) {
                    lastWidth = width;
                    layout.accept(width);
                }
            }
        };
    }

    /**
     * 上下に分けた画面。分割位置は C# の SplitterDistance を基本にし、下側が minBottom より狭くなるときは
     * 上下を 55 : 45 に分ける (最小の窓でも下の明細が数行見えるように)。
     */
    static JSplitPane verticalSplit(int distance, int minBottom) {
        var split = new JSplitPane(JSplitPane.VERTICAL_SPLIT) {
            private int lastHeight = -1;

            @Override
            public void setBounds(int x, int y, int width, int height) {
                super.setBounds(x, y, width, height);
                if (height > 0 && height != lastHeight) {
                    lastHeight = height;
                    int h = height - getDividerSize();
                    setDividerLocation(h - distance < minBottom ? (int) (h * 0.55) : distance);
                }
            }
        };
        split.setDividerLocation(distance);
        return split;
    }
}
