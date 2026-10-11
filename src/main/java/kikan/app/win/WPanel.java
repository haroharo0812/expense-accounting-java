package kikan.app.win;

import javax.swing.JPanel;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.LayoutManager;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * C# の Panel にあたる入れ物。{@link WinLayout} で Dock / Location どおりに並べる。
 *
 * <pre>
 * C#: var p = new Panel { Dock = DockStyle.Top, Height = 60, BackColor = Color.White, Padding = new Padding(12, 8, 12, 8) };
 *     p.Paint += (s, e) => { ...e.Graphics... };
 * Java: var p = new WPanel().dock(Dock.TOP).height(60).back(Color.WHITE).padding(12, 8, 12, 8);
 *     p.onPaint((panel, g) -> { ... });
 * </pre>
 */
public class WPanel extends JPanel {

    private final List<BiConsumer<WPanel, Graphics2D>> painters = new ArrayList<>();
    private final List<BiConsumer<WPanel, Graphics2D>> backgroundPainters = new ArrayList<>();

    public WPanel() {
        super(new WinLayout());
        setOpaque(true);
    }

    /** 別のレイアウトで使う (TableLayoutPanel の代わりに GridBagLayout 等)。 */
    public WPanel(LayoutManager layout) {
        super(layout);
        setOpaque(true);
    }

    /*--- 流れるように書ける設定 ---*/

    public WPanel dock(Dock d) {
        Win.dock(this, d);
        return this;
    }

    public WPanel height(int h) {
        Win.height(this, h);
        return this;
    }

    public WPanel width(int w) {
        Win.width(this, w);
        return this;
    }

    public WPanel size(int w, int h) {
        Win.size(this, w, h);
        return this;
    }

    public WPanel location(int x, int y) {
        Win.location(this, x, y);
        return this;
    }

    public WPanel back(Color c) {
        setBackground(c);
        return this;
    }

    public WPanel padding(int left, int top, int right, int bottom) {
        Win.padding(this, left, top, right, bottom);
        return this;
    }

    public WPanel padding(int all) {
        Win.padding(this, all);
        return this;
    }

    /** 背景を塗らない (C# の BackColor = Transparent)。 */
    public WPanel transparent() {
        setOpaque(false);
        return this;
    }

    /** C# の Paint イベント。背景を塗った後、子部品より先に描く。 */
    public WPanel onPaint(BiConsumer<WPanel, Graphics2D> painter) {
        painters.add(painter);
        repaint();
        return this;
    }

    /** C# の OnPaintBackground。背景の代わりに描く。 */
    public WPanel onPaintBackground(BiConsumer<WPanel, Graphics2D> painter) {
        backgroundPainters.add(painter);
        repaint();
        return this;
    }

    /** 1px の枠線を描く (よくある Paint の書き方の省略形)。 */
    public WPanel border(Color color) {
        return onPaint((p, g) -> {
            g.setColor(color);
            g.drawRect(0, 0, p.getWidth() - 1, p.getHeight() - 1);
        });
    }

    /** 上端に 1px の線を描く。 */
    public WPanel topLine(Color color) {
        return onPaint((p, g) -> {
            g.setColor(color);
            g.drawLine(0, 0, p.getWidth(), 0);
        });
    }

    @Override
    protected void paintComponent(Graphics g) {
        var g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
            if (!backgroundPainters.isEmpty()) {
                for (var p : backgroundPainters) p.accept(this, g2);
            } else if (isOpaque()) {
                g2.setColor(getBackground());
                g2.fillRect(0, 0, getWidth(), getHeight());
            }
            if (!painters.isEmpty()) {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
                for (var p : painters) p.accept(this, g2);
            }
        } finally {
            g2.dispose();
        }
    }
}
