package kikan.app.forms;

import kikan.app.win.Win;

import javax.swing.JComponent;
import java.util.List;

/**
 * 横 1 列に並べた部品を、幅が足りないときだけ次の行へ折り返す (G8 の画面用)。
 *
 * C# の画面は 1440 幅を前提に部品を固定の位置へ置いているが、メイン画面を小さくすると
 * 右端の部品が切れたり重なったりする。画面の doLayout で、いまの幅に合わせて
 * 位置を決め直し、必要な高さを返す。幅が足りていれば C# と同じ位置になる。
 *
 * 部品は「まとまり」(見出しと入力欄など) ごとに折り返し、まとまりの途中では切らない。
 */
public final class RowWrap {
    private RowWrap() { }

    /**
     * 1 つの部品。advance は次の部品までの幅 (C# の Add(c, width) の width。0 以下なら部品の幅 + gap)、
     * dy は行の上端からのずれ。
     */
    public record Item(JComponent c, int advance, int dy) {
        public static Item of(JComponent c, int advance, int dy) {
            return new Item(c, advance, dy);
        }
    }

    /** 部品のまとまりを並べる。戻り値は使った行数。 */
    public static int place(int x0, int y0, int width, int lineHeight, int gap, List<List<Item>> groups) {
        int x = x0, line = 0;
        for (var group : groups) {
            int groupWidth = 0;
            for (var it : group) groupWidth += advanceOf(it, gap);
            if (x > x0 && x + groupWidth - gap > width) {
                x = x0;
                line++;
            }
            for (var it : group) {
                move(it.c(), x, y0 + line * lineHeight + it.dy());
                x += advanceOf(it, gap);
            }
        }
        return line + 1;
    }

    private static int advanceOf(Item it, int gap) {
        return it.advance() > 0 ? it.advance() : Win.widthOf(it.c()) + gap;
    }

    /** 位置が変わるときだけ動かす (並べ直しを繰り返さないように)。 */
    public static void move(JComponent c, int x, int y) {
        var p = Win.locationOf(c);
        if (p.x != x || p.y != y) Win.location(c, x, y);
    }

    /** 高さが変わるときだけ変える。 */
    public static void height(JComponent c, int h) {
        if (!Win.hasHeight(c) || Win.heightOf(c) != h) Win.height(c, h);
    }

    /** 幅が変わるときだけ変える。 */
    public static void width(JComponent c, int w) {
        if (!Win.hasWidth(c) || Win.widthOf(c) != w) Win.width(c, w);
    }

    /**
     * 下端の行 (左にボタン、右に説明) を、幅が足りないときだけ 2 段にする。
     * 足りていれば C# と同じく右に置き、足りなければ説明をボタンの下の段へ回す。
     *
     * @param bottom    下端の行
     * @param right     右側の説明 (Dock.RIGHT で置いたもの)
     * @param rightWidth 右側の幅 (C# の Width)。ボタンと重なるときは残りの幅に縮める
     * @param contentWidth 右側の中身 (説明の文字) の幅
     * @param buttons   左側のボタン (FlowPanel)
     * @param baseHeight 1 段のときの高さ
     * @param lowerHeight 2 段にしたときの下の段の高さ
     * @param width     使える幅
     * @return 2 段にしたか
     */
    public static boolean stack(JComponent bottom, JComponent right, int rightWidth, int contentWidth, JComponent buttons,
                         int baseHeight, int lowerHeight, int width) {
        var buttonsWidth = Win.widthOf(buttons);
        var narrow = buttonsWidth + contentWidth > width;
        var dock = narrow ? kikan.app.win.Dock.BOTTOM : kikan.app.win.Dock.RIGHT;
        if (Win.dockOf(right) != dock) Win.dock(right, dock);
        if (narrow) {
            height(right, lowerHeight);
        } else {
            width(right, Math.max(contentWidth, Math.min(rightWidth, width - buttonsWidth)));
        }
        height(bottom, narrow ? baseHeight + lowerHeight : baseHeight);
        return narrow;
    }

    /** 下の表と上下に分け合う高さ (グラフなど)。残りの半分を超えず、最小 min、最大 max。 */
    public static int share(int available, int min, int max) {
        return Math.max(min, Math.min(max, available / 2));
    }
}
