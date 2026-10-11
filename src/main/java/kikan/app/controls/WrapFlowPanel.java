package kikan.app.controls;

import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;

import java.awt.Color;
import java.awt.Dimension;

/**
 * 幅が足りないときに折り返して、行数に合わせて高さが伸びる並び (上・下にドッキングして使う)。
 *
 * C# の FlowLayoutPanel { WrapContents = true, AutoSize = true } と同じ動き。
 * 中の画面の幅が狭いとき (メイン画面を最小にしたとき) に、検索条件やボタンが重なったり
 * 画面の外へはみ出したりしないよう、G1a の画面で使う。
 * 最初の配置のときは自分の幅がまだ決まっていないので、親の内側の幅で折り返しを計算する。
 */
public class WrapFlowPanel extends FlowPanel {

    public WrapFlowPanel() {
        wrap(true);
    }

    @Override
    public WrapFlowPanel dock(Dock d) {
        super.dock(d);
        return this;
    }

    @Override
    public WrapFlowPanel back(Color c) {
        super.back(c);
        return this;
    }

    @Override
    public WrapFlowPanel padding(int left, int top, int right, int bottom) {
        super.padding(left, top, right, bottom);
        return this;
    }

    /**
     * 検索条件の「見出し + 入力欄」をひとまとめにする (折り返すときに見出しと入力欄が離れないように)。
     * 見出しは入力欄より 4 下げる (C# の y=14 と y=10 の差)。右に 12 空ける。
     */
    public static FlowPanel group(javax.swing.JComponent... items) {
        var g = new FlowPanel().wrap(false);
        g.setOpaque(false);
        for (int i = 0; i < items.length; i++) {
            var c = items[i];
            boolean label = c instanceof javax.swing.JLabel;
            kikan.app.win.Win.margin(c, 0, label ? 7 : 3, i == items.length - 1 ? 12 : 6, 3);
            g.add(c);
        }
        kikan.app.win.Win.margin(g, 0, 0, 0, 0);
        return g;
    }

    @Override
    public Dimension getPreferredSize() {
        var parent = getParent();
        if (parent != null && parent.getWidth() > 0) {
            var in = parent.getInsets();
            int w = parent.getWidth() - in.left - in.right;
            if (w > 0 && w != getWidth()) setSize(w, Math.max(1, getHeight()));
        }
        return super.getPreferredSize();
    }
}
