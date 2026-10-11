package kikan.app.controls;

import kikan.app.Ui;
import kikan.app.win.Dock;
import kikan.app.win.Win;
import kikan.core.navigation.MenuGroup;
import kikan.core.navigation.MenuLayout;

import javax.swing.JComponent;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 左のナビゲーション。区分 (見出し) → 流れ (小見出し) → 機能 の 3 段を 1 枚に描く。
 *
 * ボタンを並べると数十個の部品になり、折りたたみや細い表示への切り替えで
 * 再配置がちらつくため、行の位置だけを持って自前で描く。
 *   - 見出しを押すと区分を折りたたむ
 *   - {@link #setCompact(boolean)} にするとアイコンだけの細い表示になる (名前はツールチップ)
 */
public final class SideNav extends JComponent {

    /*--- 色 (濃紺の地に明るい文字) ---*/
    private static final Color Back       = new Color(16, 37, 61);
    private static final Color BackHover  = new Color(27, 54, 86);
    private static final Color BackSelect = new Color(36, 72, 114);
    private static final Color TextItem   = new Color(222, 231, 241);
    private static final Color TextHead   = new Color(150, 172, 197);
    private static final Color TextLane   = new Color(118, 140, 166);
    private static final Color Divider    = new Color(38, 62, 92);

    public static final int WideWidth = 252;
    public static final int CompactWidth = 60;

    private enum RowKind { HEADER, LANE, ITEM, GAP }

    private static final class Row {
        RowKind kind;
        MenuGroup group;
        String text = "";
        String key = "";
        String glyph = "";
        Rectangle bounds;
    }

    private List<MenuGroup> groups = List.of();
    private Map<String, String> names = new HashMap<>();
    private Map<String, String> descriptions = new HashMap<>();
    private final Map<String, Integer> badges = new HashMap<>();
    private final Set<String> collapsed = new HashSet<>();
    private final List<Row> rows = new ArrayList<>();

    private Row hover;
    private int offset;
    private int contentHeight;
    private String selectedKey = "";
    private boolean compact;
    private final List<Consumer<String>> itemClicked = new ArrayList<>();

    private static final Font BadgeFont = Ui.font("Yu Gothic UI", 7.5f, Font.BOLD);

    public SideNav() {
        setOpaque(true);
        setBackground(Back);
        Win.dock(this, Dock.LEFT);
        Win.width(this, WideWidth);
        setFont(Ui.FontBase);
        setToolTipText("");

        var mouse = new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                onMove(e.getPoint());
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hover = null;
                repaint();
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getButton() != MouseEvent.BUTTON1) return;
                onClick(e.getPoint());
            }

            @Override
            public void mouseWheelMoved(MouseWheelEvent e) {
                offset += (int) Math.round(e.getPreciseWheelRotation() * 48);
                clampOffset();
                hover = hitTest(e.getPoint());
                repaint();
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                if (rows.isEmpty() || rows.get(0).bounds.width != getWidth()) relayout();
                clampOffset();
            }
        });
    }

    /** 機能を押したとき (C# の ItemClicked)。 */
    public void onItemClicked(Consumer<String> handler) {
        itemClicked.add(handler);
    }

    /** 表示する機能の数 (機能が 1 つも無い利用者の判定に使う)。 */
    public int itemCount() {
        int n = 0;
        for (var g : groups) n += g.items().size();
        return n;
    }

    /**
     * メニューを差し替える。
     * @param names 機能キー → 表示名。
     * @param descriptions 機能キー → 説明 (ツールチップ)。
     */
    public void setMenu(List<MenuGroup> groups, Map<String, String> names, Map<String, String> descriptions) {
        this.groups = groups;
        this.names = names;
        this.descriptions = descriptions;
        hover = null;
        relayout();
    }

    public String getSelectedKey() {
        return selectedKey;
    }

    /** 選択中の機能。折りたたまれた区分にあれば開く。 */
    public void setSelectedKey(String value) {
        selectedKey = value;
        var g = groups.stream().filter(x -> x.items().stream().anyMatch(i -> i.key().equals(value))).findFirst().orElse(null);
        if (g != null && collapsed.remove(g.id())) relayout();

        // 選んだ行が見えていなければ見える位置まで送る
        var row = rows.stream().filter(r -> r.kind == RowKind.ITEM && r.key.equals(value)).findFirst().orElse(null);
        if (row != null && getHeight() > 0) {
            if (row.bounds.y < offset) offset = row.bounds.y - 40;
            else if (row.bounds.y + row.bounds.height > offset + getHeight()) offset = row.bounds.y + row.bounds.height - getHeight() + 40;
            clampOffset();
        }
        repaint();
    }

    public boolean isCompact() {
        return compact;
    }

    /** アイコンだけの細い表示。 */
    public void setCompact(boolean value) {
        if (compact == value) return;
        compact = value;
        Win.width(this, value ? CompactWidth : WideWidth);
        relayout();
        if (getParent() != null) {
            getParent().revalidate();
            getParent().repaint();
        }
    }

    /** 件数のバッジ (承認待ちなど)。0 で消す。 */
    public void setBadge(String key, int count) {
        if (count <= 0) badges.remove(key);
        else badges.put(key, count);
        repaint();
    }

    public String displayName(String key) {
        if (MenuLayout.HomeKey.equals(key)) return "業務メニュー";
        var n = names.get(key);
        return n != null ? n : key;
    }

    /*================================================================
     * 配置
     *==============================================================*/

    private void relayout() {
        rows.clear();
        int y = 10;
        int w = getWidth() > 0 ? getWidth() : Win.widthOf(this);

        for (var g : groups) {
            if (compact) {
                if (!rows.isEmpty()) {
                    var r = new Row();
                    r.kind = RowKind.GAP;
                    r.group = g;
                    r.bounds = new Rectangle(0, y, w, 13);
                    rows.add(r);
                    y += 13;
                }
            } else {
                var r = new Row();
                r.kind = RowKind.HEADER;
                r.group = g;
                r.text = g.title();
                r.glyph = g.glyph();
                r.bounds = new Rectangle(0, y, w, 34);
                rows.add(r);
                y += 34;
                if (collapsed.contains(g.id())) {
                    y += 2;
                    continue;
                }
            }

            for (var lane : g.lanes()) {
                if (!compact && g.lanes().size() > 1) {
                    var r = new Row();
                    r.kind = RowKind.LANE;
                    r.group = g;
                    r.text = lane.title();
                    r.bounds = new Rectangle(0, y, w, 22);
                    rows.add(r);
                    y += 22;
                }

                for (var item : lane.items()) {
                    int h = compact ? 40 : 32;
                    var r = new Row();
                    r.kind = RowKind.ITEM;
                    r.group = g;
                    r.key = item.key();
                    r.glyph = item.glyph();
                    r.text = displayName(item.key());
                    r.bounds = new Rectangle(0, y, w, h);
                    rows.add(r);
                    y += h;
                }
            }

            if (!compact) y += 6;
        }

        contentHeight = y + 12;
        clampOffset();
        repaint();
    }

    /*================================================================
     * 描画
     *==============================================================*/

    @Override
    protected void paintComponent(Graphics g0) {
        var g = (Graphics2D) g0.create();
        try {
            g.setColor(Back);
            g.fillRect(0, 0, getWidth(), getHeight());
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
            g.translate(0, -offset);

            for (var r : rows) {
                var b = r.bounds;
                var accent = new Color(r.group.accentArgb(), true);
                var accentLight = Ui.blend(accent, Color.WHITE, 0.55f);

                switch (r.kind) {
                    case GAP -> {
                        g.setColor(Divider);
                        g.drawLine(14, b.y + b.height / 2, b.x + b.width - 14, b.y + b.height / 2);
                    }
                    case HEADER -> {
                        if (r == hover) {
                            g.setColor(BackHover);
                            g.fill(b);
                        }
                        Ui.drawGlyph(g, r.glyph, 10.5f, accentLight, new Rectangle2D.Float(12, b.y, 22, b.height));
                        drawText(g, r.text, Ui.FontBold, TextHead, 40, b.y, b.width - 70, b.height);
                        boolean isCollapsed = collapsed.contains(r.group.id());
                        Ui.drawGlyph(g, isCollapsed ? MenuLayout.Glyphs.Chevron : MenuLayout.Glyphs.ChevronDn, 7f, TextLane,
                                new Rectangle2D.Float(b.x + b.width - 30, b.y, 18, b.height));
                    }
                    case LANE -> drawText(g, r.text, Ui.FontSub, TextLane, 40, b.y, b.width - 50, b.height);
                    case ITEM -> {
                        boolean selected = r.key.equals(selectedKey);
                        boolean hov = r == hover;
                        if (selected || hov) {
                            var pill = new Rectangle(b.x + 8, b.y + 2, b.width - 16, b.height - 4);
                            g.setColor(selected ? BackSelect : BackHover);
                            g.fill(Ui.roundedRect(pill, 10));
                            if (selected) {
                                g.setColor(accentLight);
                                g.fillRect(b.x + 8, b.y + 8, 3, b.height - 16);
                            }
                        }

                        var iconRect = compact
                                ? new Rectangle2D.Float(0, b.y, b.width, b.height)
                                : new Rectangle2D.Float(30, b.y, 26, b.height);
                        Ui.drawGlyph(g, r.glyph, compact ? 13f : 11f, selected ? Color.WHITE : accentLight, iconRect);

                        if (!compact) {
                            drawText(g, r.text, selected ? Ui.FontBold : Ui.FontBase, selected ? Color.WHITE : TextItem,
                                    62, b.y, b.width - 100, b.height);
                        }

                        var count = badges.get(r.key);
                        if (count != null) {
                            drawBadge(g, count, compact
                                    ? new Point(b.x + b.width - 14, b.y + 9)
                                    : new Point(b.x + b.width - 30, b.y + b.height / 2));
                        }
                    }
                }
            }

            g.translate(0, offset);
            drawScrollIndicator(g);
        } finally {
            g.dispose();
        }
    }

    /** 1 行の文字を縦中央・省略記号付きで描く (C# の StringFormat { LineAlignment = Center, Trimming = EllipsisCharacter })。 */
    private static void drawText(Graphics2D g, String text, Font font, Color color, int x, int y, int w, int h) {
        g.setFont(font);
        g.setColor(color);
        var fm = g.getFontMetrics();
        var s = ellipsis(text, fm, w);
        g.drawString(s, x, y + (h - fm.getHeight()) / 2 + fm.getAscent());
    }

    private static String ellipsis(String text, FontMetrics fm, int width) {
        if (fm.stringWidth(text) <= width) return text;
        var sb = new StringBuilder(text);
        while (sb.length() > 0 && fm.stringWidth(sb + "…") > width) sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    private void drawBadge(Graphics2D g, int count, Point center) {
        var text = count > 99 ? "99+" : String.valueOf(count);
        g.setFont(BadgeFont);
        var fm = g.getFontMetrics();
        int w = Math.max(18, fm.stringWidth(text) + 8);
        int h = 18;
        var rect = new Rectangle(center.x - w / 2, center.y - h / 2, w, h);
        g.setColor(new Color(220, 53, 69));
        g.fill(Ui.roundedRect(rect, h));
        g.setColor(Color.WHITE);
        g.drawString(text, rect.x + (w - fm.stringWidth(text)) / 2, rect.y + (h - fm.getHeight()) / 2 + fm.getAscent());
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private Row hitTest(Point p) {
        var pt = new Point(p.x, p.y + offset);
        for (var r : rows) {
            if ((r.kind == RowKind.ITEM || r.kind == RowKind.HEADER) && r.bounds.contains(pt)) return r;
        }
        return null;
    }

    private void onMove(Point p) {
        var row = hitTest(p);
        if (row == hover) return;

        hover = row;
        setCursor(row == null ? Cursor.getDefaultCursor() : Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        repaint();
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        var row = hitTest(e.getPoint());
        if (row == null || row.kind != RowKind.ITEM) return null;
        var desc = descriptions.get(row.key);
        var tip = compact
                ? (desc == null || desc.isBlank() ? row.text : row.text + "\n" + desc)
                : desc;
        return tip == null || tip.isBlank() ? null : Ui.toHtml(tip, 0);
    }

    private void onClick(Point p) {
        var row = hitTest(p);
        if (row == null) return;

        if (row.kind == RowKind.HEADER) {
            if (!collapsed.add(row.group.id())) collapsed.remove(row.group.id());
            hover = null;
            relayout();
            return;
        }

        for (var h : List.copyOf(itemClicked)) h.accept(row.key);
    }

    /*--- スクロール : 濃い地にスクロールバーが出ると目立つため、ホイールで動かして細い目印だけ描く ---*/

    private void clampOffset() {
        int max = Math.max(0, contentHeight - getHeight());
        offset = Math.max(0, Math.min(offset, max));
    }

    private void drawScrollIndicator(Graphics2D g) {
        int h = getHeight();
        if (contentHeight <= h) return;
        int thumb = Math.max(30, h * h / contentHeight);
        int top = (int) ((h - thumb) * (offset / (float) (contentHeight - h)));
        g.setColor(new Color(255, 255, 255, 70));
        g.fill(Ui.roundedRect(new Rectangle(getWidth() - 5, top + 2, 3, thumb - 4), 3));
    }
}
