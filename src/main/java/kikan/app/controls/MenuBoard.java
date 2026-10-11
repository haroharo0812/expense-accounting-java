package kikan.app.controls;

import kikan.app.Ui;
import kikan.core.navigation.LaneFlow;
import kikan.core.navigation.MenuGroup;
import kikan.core.navigation.MenuItemDef;
import kikan.core.navigation.MenuLane;
import kikan.core.navigation.MenuLayout;

import javax.swing.JComponent;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 業務メニューの盤面。区分ごとのカードに、流れ (レーン) を 1 行ずつ並べ、
 * 機能をアイコンのタイルで描く。業務の流れのレーンはタイルを矢印でつなぎ、番号を振る。
 *
 * 幅に合わせて折り返し、必要な高さを推奨サイズの高さにする
 * (縦のスクロールは親のスクロール枠に任せる)。
 */
public final class MenuBoard extends JComponent {

    /** 上の帯に出す操作 (よく使う機能への近道)。 */
    public record QuickAction(String key, String glyph, String text, boolean emphasis) {
        public QuickAction(String key, String glyph, String text) {
            this(key, glyph, text, false);
        }
    }

    private record Hit(Rectangle bounds, String key) { }

    private List<MenuGroup> groups = List.of();
    private Map<String, String> names = new HashMap<>();
    private List<QuickAction> actions = List.of();
    private final Map<String, Integer> badges = new HashMap<>();
    private final List<Hit> hits = new ArrayList<>();
    private Map<String, String> descriptions = new HashMap<>();

    private String greeting = "";
    private String subline = "";
    private String hoverKey;
    private boolean layoutOnly;
    private int measuredHeight = 400;
    private int measuredWidth = -1;
    /** 測るときだけ使う幅 (0 なら今の幅)。 */
    private int renderWidth;
    private final List<Consumer<String>> itemClicked = new ArrayList<>();

    private static final Font HeroFont = Ui.font("Yu Gothic UI", 15f, Font.BOLD);
    private static final Font TitleFont = Ui.font("Yu Gothic UI", 12.5f, Font.BOLD);
    private static final Font StepFont = Ui.font("Segoe UI", 7.5f, Font.BOLD);
    private static final Font BadgeFont = Ui.font("Yu Gothic UI", 7.5f, Font.BOLD);

    public MenuBoard() {
        setOpaque(true);
        setBackground(Ui.Surface);
        setFont(Ui.FontBase);
        setToolTipText("");

        var mouse = new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                var key = keyAt(e.getPoint());
                if (java.util.Objects.equals(key, hoverKey)) return;
                hoverKey = key;
                setCursor(key == null ? Cursor.getDefaultCursor() : Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                if (hoverKey == null) return;
                hoverKey = null;
                repaint();
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() != MouseEvent.BUTTON1) return;
                var key = keyAt(e.getPoint());
                if (key != null) for (var h : List.copyOf(itemClicked)) h.accept(key);
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
    }

    /** 機能を押したとき (C# の ItemClicked)。 */
    public void onItemClicked(Consumer<String> handler) {
        itemClicked.add(handler);
    }

    private String keyAt(Point p) {
        for (var h : hits) if (h.bounds.contains(p)) return h.key;
        return null;
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        var key = keyAt(e.getPoint());
        if (key == null) return null;
        var d = descriptions.get(key);
        return d == null || d.isBlank() ? null : d;
    }

    public void setContent(String greeting, String subline, List<QuickAction> actions, List<MenuGroup> groups,
                           Map<String, String> names, Map<String, String> descriptions) {
        this.greeting = greeting;
        this.subline = subline;
        this.actions = actions;
        this.groups = groups;
        this.names = names;
        this.descriptions = descriptions;
        updateHeight();
        repaint();
    }

    public void setBadge(String key, int count) {
        if (count <= 0) badges.remove(key);
        else badges.put(key, count);
        repaint();
    }

    /** 指定の幅で並べたときに必要な高さ (スクロールの中身の推奨サイズに使う)。 */
    public int heightFor(int width) {
        if (width <= 0) return measuredHeight;
        if (width != measuredWidth) {
            measuredWidth = width;
            renderWidth = width;
            try {
                measuredHeight = measureHeight();
            } finally {
                renderWidth = 0;
            }
        }
        return measuredHeight;
    }

    /** 描画せずに配置だけ計算し、必要な高さを返す。 */
    public int measureHeight() {
        var img = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        layoutOnly = true;
        try {
            return render(g);
        } finally {
            layoutOnly = false;
            g.dispose();
        }
    }

    private void updateHeight() {
        if (getWidth() <= 0) return;
        int h = measureHeight();
        measuredWidth = getWidth();
        if (measuredHeight != h) {
            measuredHeight = h;
            revalidate();
        }
    }

    @Override
    public Dimension getPreferredSize() {
        // 親 (スクロールの中身) の幅が決まっていれば、その幅で高さを測り直す
        int w = getParent() != null && getParent().getWidth() > 0 ? getParent().getWidth() : getWidth();
        if (w > 0 && w != measuredWidth) {
            measuredWidth = w;
            renderWidth = w;
            try {
                measuredHeight = measureHeight();
            } finally {
                renderWidth = 0;
            }
        }
        return new Dimension(w > 0 ? w : 800, measuredHeight);
    }

    @Override
    public void setBounds(int x, int y, int width, int height) {
        super.setBounds(x, y, width, height);
        if (width > 0 && width != measuredWidth) {
            measuredWidth = width;
            int h = measureHeight();
            if (h != measuredHeight) {
                measuredHeight = h;
                javax.swing.SwingUtilities.invokeLater(this::revalidate);
            }
        }
    }

    private String nameOf(String key) {
        var n = names.get(key);
        return n != null ? n : key;
    }

    /*================================================================
     * 描画 (配置の計算も兼ねる)
     *==============================================================*/

    @Override
    protected void paintComponent(Graphics g0) {
        var g = (Graphics2D) g0.create();
        try {
            g.setColor(getBackground());
            g.fillRect(0, 0, getWidth(), getHeight());
            render(g);
        } finally {
            g.dispose();
        }
    }

    /** 盤面を描き、使った高さを返す。layoutOnly のときは位置だけ求める。 */
    private int render(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        hits.clear();

        int width = renderWidth > 0 ? renderWidth : getWidth() > 0 ? getWidth() : 800;
        int y = 0;

        y = renderHero(g, width, y);
        y += 18;

        for (var group : groups) {
            y = renderGroup(g, group, width, y);
            y += 16;
        }

        return y + 8;
    }

    /** C# の DrawString(text, font, brush, x, y) (y は文字の上端)。 */
    private static void text(Graphics2D g, String s, Font font, Color color, float x, float y) {
        g.setFont(font);
        g.setColor(color);
        g.drawString(s, x, y + g.getFontMetrics().getAscent());
    }

    /*--- 上の帯 : あいさつと近道 ---*/
    private int renderHero(Graphics2D g, int width, int top) {
        int height = actions.isEmpty() ? 84 : 132;
        var rect = new Rectangle(0, top, width - 1, height);

        if (!layoutOnly) {
            var path = Ui.roundedRect(rect, 16);
            g.setPaint(new GradientPaint(rect.x, 0, new Color(19, 64, 112), rect.x + rect.width, 0, new Color(28, 110, 140)));
            g.fill(path);

            // 右側に大きな飾りのアイコン
            var deco = new Rectangle2D.Float(width - 180, top, 150, height);
            var clip = g.getClip();
            g.clip(path);
            Ui.drawGlyph(g, MenuLayout.Glyphs.Apps, 60f, new Color(255, 255, 255, 26), deco);
            g.setClip(clip);

            text(g, greeting, HeroFont, Color.WHITE, 24, top + 16);
            text(g, subline, Ui.FontBase, new Color(200, 222, 240), 26, top + 50);
        }

        // 近道のボタン
        int x = 24;
        int by = top + 84;
        g.setFont(Ui.FontBold);
        var fmBold = g.getFontMetrics(Ui.FontBold);
        for (var a : actions) {
            int w = fmBold.stringWidth(a.text()) + 48;
            var b = new Rectangle(x, by, w, 34);
            if (b.x + b.width > width - 16) break;

            hits.add(new Hit(b, a.key()));
            if (!layoutOnly) {
                boolean hover = a.key().equals(hoverKey);
                var fill = a.emphasis()
                        ? (hover ? new Color(255, 255, 255) : new Color(240, 248, 255))
                        : (hover ? new Color(255, 255, 255, 70) : new Color(255, 255, 255, 40));
                g.setColor(fill);
                g.fill(Ui.roundedRect(b, 34));
                var fore = a.emphasis() ? Ui.PrimaryDark : Color.WHITE;
                Ui.drawGlyph(g, a.glyph(), 10f, fore, new Rectangle2D.Float(b.x + 10, b.y, 20, b.height));
                g.setFont(Ui.FontBold);
                g.setColor(fore);
                g.drawString(a.text(), b.x + 34, b.y + (b.height - fmBold.getHeight()) / 2 + fmBold.getAscent());

                var count = badges.get(a.key());
                if (count != null) drawBadge(g, count, new Point(b.x + b.width - 4, b.y + 3));
            }
            x = b.x + b.width + 10;
        }

        return top + height;
    }

    private record Tile(Rectangle rect, MenuItemDef item, int step, boolean steps, boolean wrappedStart) { }

    private record LaneBox(MenuLane lane, int top, int bottom) { }

    /*--- 区分のカード ---*/
    private int renderGroup(Graphics2D g, MenuGroup group, int width, int top) {
        var accent = new Color(group.accentArgb(), true);
        int pad = 20;
        int labelWidth = 128;
        int tileW = 132;
        int tileH = 104;
        int stepGap = 30;
        int setGap = 12;
        int rowGap = 14;

        // 中身の高さを先に求めるため、配置を 2 回に分けず y を進めながら矩形を集める
        var tiles = new ArrayList<Tile>();
        var lanes = new ArrayList<LaneBox>();

        int y = top + 70;
        int areaLeft = pad + labelWidth;
        int areaRight = width - pad;

        for (var lane : group.lanes()) {
            boolean steps = lane.flow() == LaneFlow.Steps && lane.items().size() > 1;
            int gap = steps ? stepGap : setGap;
            int laneTop = y;
            int x = areaLeft;
            int step = 0;

            for (var item : lane.items()) {
                step++;
                boolean wrapped = false;
                if (x + tileW > areaRight && x > areaLeft) {
                    // 折り返し : 次の行の先頭にも矢印を出して、流れが続くことを示す
                    y += tileH + rowGap;
                    x = areaLeft + (steps ? stepGap : 0);
                    wrapped = true;
                }
                tiles.add(new Tile(new Rectangle(x, y, tileW, tileH), item, step, steps, wrapped));
                x += tileW + gap;
            }

            y += tileH;
            lanes.add(new LaneBox(lane, laneTop, y));
            y += 18;
        }

        int bottom = y - 18 + pad;
        var card = new Rectangle(0, top, width - 1, bottom - top);

        if (!layoutOnly) {
            /*--- カード ---*/
            g.setColor(new Color(20, 40, 70, 14));
            g.fill(Ui.roundedRect(new Rectangle(card.x + 1, card.y + 2, card.width - 2, card.height), 14));

            var cardPath = Ui.roundedRect(card, 14);
            g.setColor(Color.WHITE);
            g.fill(cardPath);
            g.setColor(new Color(226, 231, 238));
            g.setStroke(new BasicStroke(1f));
            g.draw(cardPath);

            // 左端の色の帯
            var clip = g.getClip();
            g.clip(cardPath);
            g.setColor(accent);
            g.fillRect(card.x, card.y, 5, card.height);
            g.setClip(clip);

            /*--- 見出し ---*/
            var circle = new Rectangle(pad, top + 16, 38, 38);
            g.setColor(Ui.blend(accent, Color.WHITE, 0.86f));
            g.fillOval(circle.x, circle.y, circle.width, circle.height);
            Ui.drawGlyph(g, group.glyph(), 13f, accent, circle);

            text(g, group.title(), TitleFont, Ui.TextMain, circle.x + circle.width + 12, top + 14);
            text(g, group.description(), Ui.FontSub, Ui.TextSub, circle.x + circle.width + 13, top + 38);

            /*--- レーン ---*/
            for (int i = 0; i < lanes.size(); i++) {
                var lb = lanes.get(i);
                if (i > 0) {
                    g.setColor(new Color(236, 239, 244));
                    g.drawLine(pad, lb.top - 9, width - pad, lb.top - 9);
                }

                drawWrapped(g, lb.lane.title(), Ui.FontBold, Ui.TextMain, pad, lb.top + 30, labelWidth - 10, 40, false);

                boolean steps = lb.lane.flow() == LaneFlow.Steps && lb.lane.items().size() > 1;
                var tag = steps ? "業務の流れ" : "機能";
                var fmSub = g.getFontMetrics(Ui.FontSub);
                var tagRect = new Rectangle(pad, lb.top + 56, fmSub.stringWidth(tag) + 14, 20);
                g.setColor(steps ? Ui.blend(accent, Color.WHITE, 0.88f) : new Color(240, 242, 245));
                g.fill(Ui.roundedRect(tagRect, 20));
                g.setFont(Ui.FontSub);
                g.setColor(steps ? accent : Ui.TextSub);
                g.drawString(tag, tagRect.x + (tagRect.width - fmSub.stringWidth(tag)) / 2,
                        tagRect.y + (tagRect.height - fmSub.getHeight()) / 2 + fmSub.getAscent());
            }
        }

        /*--- タイルと矢印 ---*/
        for (int i = 0; i < tiles.size(); i++) {
            var t = tiles.get(i);
            hits.add(new Hit(t.rect, t.item.key()));
            if (layoutOnly) continue;

            if (t.steps && t.step > 1) {
                var prev = tiles.get(i - 1).rect;
                var arrowColor = Ui.blend(accent, Color.WHITE, 0.35f);
                if (t.wrappedStart)
                    drawArrow(g, new Point(t.rect.x - stepGap + 6, t.rect.y + t.rect.height / 2), new Point(t.rect.x - 6, t.rect.y + t.rect.height / 2), arrowColor);
                else
                    drawArrow(g, new Point(prev.x + prev.width + 6, prev.y + prev.height / 2), new Point(t.rect.x - 6, t.rect.y + t.rect.height / 2), arrowColor);
            }

            drawTile(g, t.rect, t.item, accent, t.steps ? t.step : 0);
        }

        return bottom;
    }

    /** 矩形の中に折り返して描く (C# の DrawString(text, font, brush, RectangleF))。center なら中央寄せ、2 行目以降で収まらなければ … */
    private static void drawWrapped(Graphics2D g, String s, Font font, Color color, int x, int y, int w, int h, boolean center) {
        g.setFont(font);
        g.setColor(color);
        var fm = g.getFontMetrics();
        var lines = wrap(s, fm, w);
        int maxLines = Math.max(1, h / fm.getHeight());
        if (lines.size() > maxLines) {
            lines = new ArrayList<>(lines.subList(0, maxLines));
            var last = lines.get(maxLines - 1);
            while (!last.isEmpty() && fm.stringWidth(last + "…") > w) last = last.substring(0, last.length() - 1);
            lines.set(maxLines - 1, last + "…");
        }
        int ly = y;
        for (var line : lines) {
            int lx = center ? x + (w - fm.stringWidth(line)) / 2 : x;
            g.drawString(line, lx, ly + fm.getAscent());
            ly += fm.getHeight();
        }
    }

    private static List<String> wrap(String s, FontMetrics fm, int w) {
        var lines = new ArrayList<String>();
        var cur = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\n') {
                lines.add(cur.toString());
                cur.setLength(0);
                continue;
            }
            if (fm.stringWidth(cur.toString() + c) > w && cur.length() > 0) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
            cur.append(c);
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }

    private void drawTile(Graphics2D g, Rectangle r, MenuItemDef item, Color accent, int step) {
        boolean hover = item.key().equals(hoverKey);

        var path = Ui.roundedRect(r, 12);
        if (hover) {
            g.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 30));
            g.fill(Ui.roundedRect(new Rectangle(r.x - 1, r.y + 2, r.width + 2, r.height + 1), 12));
        }
        g.setColor(hover ? Ui.blend(accent, Color.WHITE, 0.94f) : new Color(250, 251, 253));
        g.fill(path);
        g.setColor(hover ? accent : new Color(222, 227, 234));
        g.setStroke(new BasicStroke(hover ? 1.5f : 1f));
        g.draw(path);
        g.setStroke(new BasicStroke(1f));

        // アイコン
        var circle = new Rectangle(r.x + (r.width - 46) / 2, r.y + 12, 46, 46);
        g.setColor(hover ? accent : Ui.blend(accent, Color.WHITE, 0.86f));
        g.fillOval(circle.x, circle.y, circle.width, circle.height);
        Ui.drawGlyph(g, item.glyph(), 15f, hover ? Color.WHITE : accent, circle);

        // 手順の番号
        if (step > 0) text(g, String.valueOf(step), StepFont, Ui.blend(accent, Color.WHITE, 0.25f), r.x + 7, r.y + 5);

        // 名前 (2 行まで)
        var name = MenuLayout.HomeKey.equals(item.key()) ? "業務メニュー" : nameOf(item.key());
        drawWrapped(g, name, Ui.FontSub, Ui.TextMain, r.x + 6, r.y + 64, r.width - 12, 36, true);

        var count = badges.get(item.key());
        if (count != null) drawBadge(g, count, new Point(r.x + r.width - 10, r.y + 10));
    }

    private static void drawArrow(Graphics2D g, Point from, Point to, Color color) {
        g.setColor(color);
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        double ang = Math.atan2(to.y - from.y, to.x - from.x);
        double len = 6.4;   // C# の AdjustableArrowCap(3.2, 3.2) × 線の太さ 2
        int bx = (int) Math.round(to.x - Math.cos(ang) * len);
        int by = (int) Math.round(to.y - Math.sin(ang) * len);
        g.drawLine(from.x, from.y, bx, by);
        var head = new Polygon();
        head.addPoint(to.x, to.y);
        head.addPoint((int) Math.round(bx + Math.sin(ang) * len / 2 * 1.0), (int) Math.round(by - Math.cos(ang) * len / 2 * 1.0));
        head.addPoint((int) Math.round(bx - Math.sin(ang) * len / 2 * 1.0), (int) Math.round(by + Math.cos(ang) * len / 2 * 1.0));
        g.fillPolygon(head);
        g.setStroke(new BasicStroke(1f));
    }

    private static void drawBadge(Graphics2D g, int count, Point center) {
        var s = count > 99 ? "99+" : String.valueOf(count);
        g.setFont(BadgeFont);
        var fm = g.getFontMetrics();
        int w = Math.max(20, fm.stringWidth(s) + 8);
        int h = 20;
        var rect = new Rectangle(center.x - w / 2, center.y - h / 2, w, h);
        var path = Ui.roundedRect(rect, h);
        g.setColor(new Color(220, 53, 69));
        g.fill(path);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(2f));
        g.draw(path);
        g.setStroke(new BasicStroke(1f));
        g.drawString(s, rect.x + (w - fm.stringWidth(s)) / 2, rect.y + (h - fm.getHeight()) / 2 + fm.getAscent());
    }
}
