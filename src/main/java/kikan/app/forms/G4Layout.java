package kikan.app.forms;

import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.Win;

import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Dimension;

/**
 * G4 (EDI・EB) の画面を、メイン画面が最小 (中の画面がおよそ 890 幅) のときでも重ならず、
 * 文字が切れないように並べるための小道具。C# 版には無い (C# 版は狭いと重なり・はみ出しがあった)。
 */
final class G4Layout {
    private G4Layout() { }

    /**
     * 下の帯 (ボタンと、その右の説明)。C# は説明を右端の固定幅パネルに置いていたが、
     * 狭いとボタンと重なって切れるため、ボタンに続けて並べ、入りきらなければ次の段に回す。
     */
    static FlowPanel bottomBar(Color back, JLabel summary, javax.swing.JComponent... buttons) {
        var bar = new WrapFlow(48);
        bar.dock(Dock.BOTTOM).back(back).padding(0, 10, 0, 0);
        for (var b : buttons) Win.margin(b, 0, 0, 6, 6);
        bar.addAll(buttons);
        if (summary != null) {
            Win.margin(summary, 18, 8, 0, 6);
            bar.add(summary);
        }
        return bar;
    }

    /**
     * 幅に応じて折り返す帯。上下に置いたときの高さを、親のいまの幅で並べたときの段数から決める
     * (広いときは 1 段、狭いときは 2 段)。
     */
    static final class WrapFlow extends FlowPanel {
        private final int minHeight;

        WrapFlow(int minHeight) {
            this.minHeight = minHeight;
            wrap(true);
        }

        @Override
        public Dimension getPreferredSize() {
            var parent = getParent();
            int width = parent != null && parent.getWidth() > 0
                    ? parent.getWidth() - parent.getInsets().left - parent.getInsets().right
                    : getWidth();
            if (width <= 0) return new Dimension(super.getPreferredSize().width, minHeight);

            var in = getInsets();
            int x = in.left, rowH = 0, total = in.top;
            int right = width - in.right;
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
            total += rowH + in.bottom;
            return new Dimension(width, Math.max(minHeight, total));
        }
    }
}
