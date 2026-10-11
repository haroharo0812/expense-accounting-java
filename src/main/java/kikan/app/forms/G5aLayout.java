package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.Dock;
import kikan.app.win.WPanel;
import kikan.app.win.Win;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Point;

/**
 * G5a の画面で使う、狭い窓 (メイン画面が最小のとき、中の画面の幅およそ 890) でも
 * 部品が重ならないようにする入れ物。C# 版にはない (C# 版は狭いと重なる・切れる)。
 * 広いときは C# と同じ位置に並ぶ。
 */
final class G5aLayout {
    private G5aLayout() { }

    /**
     * 検索条件の帯 (C# の Height = 58 の白いパネル)。
     * 部品は C# と同じ位置に置き、右端に収まらないときだけ、収まらない見出しから後ろを 2 行目へ回す。
     */
    static final class WrapFilter extends WPanel {
        private static final int BASE = 58;
        private static final int ROW = 38;

        WrapFilter() {
            dock(Dock.TOP);
            back(Color.WHITE);
            padding(12, 8, 12, 8);
            border(Ui.Border);
        }

        /** 2 行目へ回す最初の部品の番号。回さないなら -1。 */
        private int wrapIndex(int width) {
            if (width <= 0) return -1;
            int limit = width - 12;
            int n = getComponentCount();
            for (int i = 0; i < n; i++) {
                var c = getComponent(i);
                var p = Win.locationOf(c);
                if (p.x + Win.widthOf(c) <= limit) continue;
                // 見出し (Ui.caption) の位置まで戻って、見出しと入力欄をまとめて回す
                int k = i;
                while (k > 0 && !isCaption(getComponent(k))) k--;
                return k <= 0 ? -1 : k;
            }
            return -1;
        }

        private static boolean isCaption(Component c) {
            return c instanceof JLabel l && Ui.TextSub.equals(l.getForeground());
        }

        private int availableWidth() {
            var parent = getParent();
            if (parent == null || parent.getWidth() <= 0) return getWidth();
            var in = parent.getInsets();
            return parent.getWidth() - in.left - in.right;
        }

        @Override
        public Dimension getPreferredSize() {
            var d = super.getPreferredSize();
            d.height = wrapIndex(availableWidth()) < 0 ? BASE : BASE + ROW;
            return d;
        }

        @Override
        public void doLayout() {
            super.doLayout();
            int k = wrapIndex(getWidth());
            if (k < 0) return;
            int shift = Win.locationOf(getComponent(k)).x - 14;
            for (int i = k; i < getComponentCount(); i++) {
                var c = getComponent(i);
                Point p = Win.locationOf(c);
                c.setLocation(p.x - shift, p.y + ROW);
            }
        }
    }

    /**
     * 画面下のボタンの帯 (C# の Dock = Bottom のパネル。左にボタン、右に件数などの表示)。
     * ボタンと右の表示が横に並びきらないときは、右の表示をボタンの下の行へ回して高さを増やす。
     */
    static final class StackBar extends WPanel {
        private final int baseHeight;
        private final int extra;
        private final int labelTop;
        private JComponent left;
        private JComponent right;
        private int rightWidth;

        /**
         * @param baseHeight C# の高さ
         * @param extra      2 行にしたときに増やす高さ
         * @param labelTop   右の表示の中で、いちばん上の文字の y (2 行目へ回したとき、そこが帯の下段の頭に来るようにする)
         */
        StackBar(int baseHeight, int extra, int labelTop) {
            this.baseHeight = baseHeight;
            this.extra = extra;
            this.labelTop = labelTop;
            dock(Dock.BOTTOM);
        }

        /** 左のボタンの並び (Dock = Left) と右の表示 (Dock = Right、幅 width) を加える。C# と同じ順に add する。 */
        void set(JComponent leftFlow, WPanel rightPanel, int width) {
            left = leftFlow;
            right = rightPanel;
            rightWidth = width;
            rightPanel.width(width);
            add(leftFlow);
            add(rightPanel);
        }

        private boolean stacked(int width) {
            if (left == null || width <= 0) return false;
            var in = getInsets();
            return left.getPreferredSize().width + rightWidth > width - in.left - in.right;
        }

        /** ボタンの列の下端 (帯の上端から)。 */
        private int buttonsBottom() {
            return getInsets().top + (left == null ? 0 : left.getPreferredSize().height);
        }

        private int availableWidth() {
            var parent = getParent();
            if (parent == null || parent.getWidth() <= 0) return getWidth();
            var in = parent.getInsets();
            return parent.getWidth() - in.left - in.right;
        }

        @Override
        public Dimension getPreferredSize() {
            var d = super.getPreferredSize();
            d.height = stacked(availableWidth()) ? Math.max(baseHeight, buttonsBottom() + 4 + extra) : baseHeight;
            return d;
        }

        @Override
        public void doLayout() {
            super.doLayout();
            if (!stacked(getWidth())) return;
            var in = getInsets();
            int w = getWidth() - in.left - in.right;
            left.setBounds(in.left, in.top, Math.min(w, left.getPreferredSize().width), left.getPreferredSize().height);
            int y = buttonsBottom() + 4 - labelTop;
            right.setBounds(in.left, y, w, Math.max(0, getHeight() - y));
        }
    }
}
