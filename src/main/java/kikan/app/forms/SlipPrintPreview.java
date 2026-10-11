package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;

import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.SwingConstants;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.print.PageFormat;
import java.awt.print.Printable;
import java.awt.print.PrinterJob;
import java.util.function.BiConsumer;

/**
 * 給与明細書・源泉徴収票の 1 枚の印刷 (C# の PrintDocument + PrintPreviewDialog { Width = 900, Height = 700 })。
 *
 * 座標は 1/100 インチ (C# の GDI+ の印刷の既定と同じ)。用紙は A4 縦、余白は C# の既定の 1 インチ。
 * 描く側は {@link #text} / {@link #textRight} で、C# の DrawString と同じく「y = 文字の上端」で書く。
 */
final class SlipPrintPreview extends FormBase {

    /** 用紙 (A4 縦、1/100 インチ)。 */
    static final int PAGE_W = 827;
    static final int PAGE_H = 1169;
    /** 余白を除いた範囲 (C# の PrintPageEventArgs.MarginBounds)。 */
    static final Rectangle MARGIN_BOUNDS = new Rectangle(100, 100, PAGE_W - 200, PAGE_H - 200);

    private final BiConsumer<Graphics2D, Rectangle> draw;

    SlipPrintPreview(BiConsumer<Graphics2D, Rectangle> draw) {
        this.draw = draw;
        setText("印刷プレビュー");
        size(900, 700);

        var page = new JLabel(new ImageIcon(renderPage(draw, 1.0)));
        page.setHorizontalAlignment(SwingConstants.CENTER);
        page.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        var holder = new WPanel(new java.awt.BorderLayout());
        holder.setBackground(new Color(171, 171, 171));
        holder.add(page, java.awt.BorderLayout.CENTER);
        var scroll = new JScrollPane(holder);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        Win.dock(scroll, Dock.FILL);

        var bar = new FlowPanel().dock(Dock.TOP).wrap(false).back(Ui.Surface).padding(8, 6, 8, 6);
        var printBtn = Ui.primaryButton("印刷...", 90);
        printBtn.addActionListener(e -> doPrint());
        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> close());
        bar.addAll(printBtn, close);

        add(scroll);
        add(bar);
        cancelButton(close);
    }

    /** 1 ページを画像にする (zoom = 1 で 96dpi の実物大)。 */
    static BufferedImage renderPage(BiConsumer<Graphics2D, Rectangle> draw, double zoom) {
        double scale = 0.96 * zoom;
        int w = (int) Math.ceil(PAGE_W * scale);
        int h = (int) Math.ceil(PAGE_H * scale);
        var img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, w, h);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.scale(scale, scale);
            draw.accept(g, MARGIN_BOUNDS);
        } finally {
            g.dispose();
        }
        return img;
    }

    private void doPrint() {
        try {
            var job = PrinterJob.getPrinterJob();
            var pf = job.defaultPage();
            var paper = pf.getPaper();
            paper.setSize(PAGE_W * 0.72, PAGE_H * 0.72);
            paper.setImageableArea(0, 0, PAGE_W * 0.72, PAGE_H * 0.72);
            pf.setPaper(paper);
            pf.setOrientation(PageFormat.PORTRAIT);
            job.setPrintable((graphics, pageFormat, pageIndex) -> {
                if (pageIndex > 0) return Printable.NO_SUCH_PAGE;
                var g = (Graphics2D) graphics.create();
                try {
                    // 用紙の左上を原点にして 1/100 インチで描く (1/72 インチへ縮める)
                    g.scale(0.72, 0.72);
                    draw.accept(g, MARGIN_BOUNDS);
                } finally {
                    g.dispose();
                }
                return Printable.PAGE_EXISTS;
            }, pf);
            if (job.printDialog()) job.print();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- 描画の小道具 (1/100 インチの座標系) ---*/

    /** ポイント指定のフォント (C# の new Font("Yu Gothic UI", pt, style)) を 1/100 インチの大きさで作る。 */
    static Font pointFont(float points, int style) {
        return new Font("Yu Gothic UI", style, 1).deriveFont(style, points * 100f / 72f);
    }

    /** C# の DrawString(text, font, Brushes.Black, x, y) (y は文字の上端)。 */
    static void text(Graphics2D g, String s, Font f, float x, float y) {
        g.setFont(f);
        g.setColor(Color.BLACK);
        g.drawString(s == null ? "" : s, x, y + g.getFontMetrics().getAscent());
    }

    /** 矩形の右端に寄せて書く (C# の StringFormat { Alignment = Far })。 */
    static void textRight(Graphics2D g, String s, Font f, float x, float y, float width) {
        g.setFont(f);
        g.setColor(Color.BLACK);
        var fm = g.getFontMetrics();
        var t = s == null ? "" : s;
        g.drawString(t, x + width - fm.stringWidth(t), y + fm.getAscent());
    }

    /** C# の DrawLine(Pens.Black, ...)。 */
    static void line(Graphics2D g, float x1, float y1, float x2, float y2) {
        g.setColor(Color.BLACK);
        g.drawLine(Math.round(x1), Math.round(y1), Math.round(x2), Math.round(y2));
    }
}
