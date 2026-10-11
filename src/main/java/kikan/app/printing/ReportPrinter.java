package kikan.app.printing;

import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.ColumnAligns;
import kikan.core.models.PaperSize;
import kikan.core.models.ReportLayout;
import kikan.core.models.ReportLayoutColumn;
import kikan.core.models.ReportTable;
import kikan.core.services.ReportFormatter;

import javax.print.attribute.HashPrintRequestAttributeSet;
import javax.print.attribute.standard.JobName;
import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.KeyEvent;
import java.awt.font.FontRenderContext;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.print.PageFormat;
import java.awt.print.Paper;
import java.awt.print.Printable;
import java.awt.print.PrinterException;
import java.awt.print.PrinterJob;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 帳票を紙に出す。
 *
 * 用紙・余白・列の幅は m_report_layout の設定をそのまま使うので、
 * Excel に出したものと同じ形で刷れる。
 *
 * 座標の単位は 1/100 インチ (C# 版の GDI+ の既定と同じ)。
 * 描く前に Graphics2D を拡大縮小して、印刷 (1/72 インチ) とプレビュー (画面の画素) のどちらにも同じ座標で描く。
 * 設定はミリで持っているため、描く直前に {@link #mm} で換算する。
 * 文字の大きさはポイントで指定する (1/100 インチの座標系に合わせて {@link #pointFont} で直す)。
 *
 * C# の PrintDocument + PrintPreviewDialog の代わりに、java.awt.print の {@link Printable} と、
 * ページを画像にして見せる {@link PreviewForm} を使う。
 */
public final class ReportPrinter {
    private final ReportTable table;
    private final ReportLayout layout;
    private final String companyName;

    /** 次のページで最初に刷る明細の位置。 */
    private int nextRow;

    /** 刷っているページ。 */
    private int page;

    /** 列の幅が用紙に収まらないときに掛ける倍率。 */
    private double scale = 1.0;

    /** 各ページの先頭の明細の位置 (ページ割りを先に計算しておく。Printable は同じページを何度も呼ぶため)。 */
    private List<Integer> pageStarts;

    /** 刷った時刻 (どのページにも同じ時刻を出す)。 */
    private LocalDateTime printedAt = LocalDateTime.now();

    public ReportPrinter(ReportTable table, ReportLayout layout, String companyName) {
        this.table = table;
        this.layout = layout;
        this.companyName = companyName;
    }

    public ReportPrinter(ReportTable table, ReportLayout layout) {
        this(table, layout, null);
    }

    /** 列の幅が用紙に収まらず、縮めて刷った場合に true。 */
    public boolean shrunk() {
        return scale < 0.999;
    }

    /*================================================================
     * 入口
     *==============================================================*/

    /** 用紙の大きさ (1/100 インチ。向きを反映した幅・高さ)。 */
    public int pageWidth() {
        var paper = PaperSize.find(layout.paperSize);
        return mm(layout.isLandscape() ? paper.heightMm : paper.widthMm);
    }

    public int pageHeight() {
        var paper = PaperSize.find(layout.paperSize);
        return mm(layout.isLandscape() ? paper.widthMm : paper.heightMm);
    }

    /** 余白を除いた範囲 (C# の PrintPageEventArgs.MarginBounds)。1/100 インチ。 */
    public Rectangle marginBounds() {
        var left = mm(layout.marginLeftMm);
        var top = mm(layout.marginTopMm);
        var right = mm(layout.marginRightMm);
        var bottom = mm(layout.marginBottomMm);
        return new Rectangle(left, top, pageWidth() - left - right, pageHeight() - top - bottom);
    }

    /**
     * 印刷の用紙設定 (C# の CreateDocument の DefaultPageSettings)。
     * 用紙の大きさは設定の用紙そのもの。プリンターが同じ用紙を持っていなければ、ドライバーが近いものを選ぶ
     * (用紙が見つからないだけで失敗させない)。
     */
    public PageFormat createPageFormat() {
        var paper = PaperSize.find(layout.paperSize);
        var p = new Paper();
        double w = paper.widthMm / 25.4 * 72;
        double h = paper.heightMm / 25.4 * 72;
        p.setSize(w, h);
        /* 描く範囲は余白も含めて用紙全体にしておき、余白は自分で空ける (MarginBounds と同じ) */
        p.setImageableArea(0, 0, w, h);
        var pf = new PageFormat();
        pf.setPaper(p);
        pf.setOrientation(layout.isLandscape() ? PageFormat.LANDSCAPE : PageFormat.PORTRAIT);
        return pf;
    }

    /** 印刷に渡すもの (C# の PrintDocument)。 */
    public Printable createPrintable() {
        printedAt = LocalDateTime.now();
        pageStarts = null;
        return (graphics, pf, pageIndex) -> {
            var g = (Graphics2D) graphics.create();
            try {
                ensurePaginated();
                if (pageIndex >= pageStarts.size()) return Printable.NO_SUCH_PAGE;
                /* Printable の座標は 1/72 インチで、原点は用紙の左上。1/100 インチで描くので 0.72 倍にする */
                g.scale(0.72, 0.72);
                renderPage(g, pageIndex);
                return Printable.PAGE_EXISTS;
            } finally {
                g.dispose();
            }
        };
    }

    /** ページ数。 */
    public int pageCount() {
        ensurePaginated();
        return pageStarts.size();
    }

    /**
     * 1 ページを描く。g は 1/100 インチ単位で、原点が用紙の左上になっていること。
     * 戻り値は、続きのページがあるか (C# の HasMorePages)。
     */
    public boolean renderPage(Graphics2D g, int pageIndex) {
        ensurePaginated();
        nextRow = pageStarts.get(Math.max(0, Math.min(pageIndex, pageStarts.size() - 1)));
        page = pageIndex + 1;
        return onPrintPage(g, marginBounds(), true);
    }

    /** ページを画像にする (プレビュー・撮影用)。zoom = 1 で 96dpi の実物大。 */
    public BufferedImage renderPageImage(int pageIndex, double zoom) {
        double s = 96.0 / 100.0 * zoom;
        int w = Math.max(1, (int) Math.round(pageWidth() * s));
        int h = Math.max(1, (int) Math.round(pageHeight() * s));
        var img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, w, h);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.scale(s, s);
            renderPage(g, pageIndex);
        } finally {
            g.dispose();
        }
        return img;
    }

    /** ページ割りを計算する (描かずに C# と同じ手順をなぞる)。 */
    private void ensurePaginated() {
        if (pageStarts != null) return;
        var starts = new ArrayList<Integer>();
        var img = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            nextRow = 0;
            page = 0;
            boolean more;
            do {
                starts.add(nextRow);
                page++;
                more = onPrintPage(g, marginBounds(), false);
                if (starts.size() > 10_000) break;   // 念のため (1 行も入らない設定で止まらないように)
            } while (more);
        } finally {
            g.dispose();
        }
        pageStarts = starts;
    }

    public void showPreview(Component owner) {
        var dlg = new PreviewForm(this, table.title);
        dlg.showDialog(owner);
    }

    /** プリンターを選んで刷る。選ばずに閉じたら false。 */
    public boolean print(Component owner) {
        var job = PrinterJob.getPrinterJob();
        job.setJobName(table.title);
        var attrs = new HashPrintRequestAttributeSet();
        attrs.add(new JobName(table.title, null));
        job.setPrintable(createPrintable(), createPageFormat());

        if (!job.printDialog(attrs)) return false;

        try {
            job.print(attrs);
        } catch (PrinterException ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        }
        return true;
    }

    /*================================================================
     * 1 ページぶん
     *==============================================================*/

    /** ポイント指定のフォントを、1/100 インチの座標系の大きさで作る。 */
    private static Font pointFont(int style, float points) {
        return new Font("Meiryo UI", style, 1).deriveFont(style, points * 100f / 72f);
    }

    /** C# の Font.GetHeight(g) (行の高さ)。 */
    private static float heightOf(Graphics2D g, Font f) {
        return f.getLineMetrics("あAg", g.getFontRenderContext()).getHeight();
    }

    private static float widthOf(Graphics2D g, Font f, String s) {
        return (float) f.getStringBounds(s, g.getFontRenderContext()).getWidth();
    }

    /** C# の DrawString(text, font, brush, x, y) (y は文字の上端)。 */
    private static void drawText(Graphics2D g, String s, Font f, Color c, float x, float y, boolean draw) {
        if (!draw || s == null || s.isEmpty()) return;
        g.setFont(f);
        g.setColor(c);
        var lm = f.getLineMetrics(s, g.getFontRenderContext());
        g.drawString(s, x, y + lm.getAscent());
    }

    private boolean onPrintPage(Graphics2D g, Rectangle bounds, boolean draw) {
        var size = layout.fontSize.floatValue();
        var bodyFont = pointFont(Font.PLAIN, size);
        var headFont = pointFont(Font.BOLD, size);
        var titleFont = pointFont(Font.BOLD, size + 5f);
        var smallFont = pointFont(Font.PLAIN, Math.max(6f, size - 1.5f));
        var black = Color.BLACK;
        var gray = new Color(90, 90, 90);
        var line = new Color(150, 150, 150);
        var zebra = new Color(244, 247, 250);
        var headFill = new Color(232, 238, 245);
        if (draw) g.setStroke(new BasicStroke(0.6f * 100f / 72f));

        var columns = table.columns;
        var widths = columnWidths(bounds.width, columns);
        float widthSum = 0;
        for (var w : widths) widthSum += w;

        float y = bounds.y;

        /*--- 表題まわり。1 ページ目だけ ---*/
        if (page == 1) {
            drawText(g, table.title, titleFont, black, bounds.x, y, draw);

            if (layout.showCompanyName && companyName != null && !companyName.isBlank()) {
                var w = widthOf(g, bodyFont, companyName);
                drawText(g, companyName, bodyFont, gray, bounds.x + bounds.width - w, y + 4, draw);
            }
            y += heightOf(g, titleFont) + 4;

            var notes = new ArrayList<String>();
            if (table.subtitle != null && !table.subtitle.isBlank()) notes.add(table.subtitle);
            if (layout.headerText != null && !layout.headerText.isBlank()) notes.add(layout.headerText);
            if (layout.showPrintedAt) notes.add("出力 " + Fmt.d(printedAt, "yyyy/MM/dd HH:mm"));

            if (!notes.isEmpty()) {
                drawText(g, String.join("　", notes), smallFont, gray, bounds.x, y, draw);
                y += heightOf(g, smallFont) + 4;
            }
            y += 4;
        }

        /*--- 列の見出し ---*/
        var rowHeight = heightOf(g, bodyFont) + 6;
        var headerHeight = heightOf(g, headFont) + 8;

        if (page == 1 || layout.repeatHeader) {
            float x = bounds.x;
            if (draw) {
                g.setColor(headFill);
                g.fill(new Rectangle2D.Float(x, y, widthSum, headerHeight));
            }
            for (var i = 0; i < columns.size(); i++) {
                var rect = new Rectangle2D.Float(x, y, widths[i], headerHeight);
                if (draw && layout.gridLines) drawRect(g, line, rect);
                if (draw) drawCell(g, columns.get(i).effectiveCaption(), headFont, black, rect, ColumnAligns.Center);
                x += widths[i];
            }
            y += headerHeight;
        }

        /*--- 明細 ---*/
        var bottomLimit = bounds.y + bounds.height - rowHeight;
        var even = nextRow % 2 == 1;

        while (nextRow < table.rows.size()) {
            if (y > bottomLimit) {
                drawFooter(g, smallFont, gray, bounds, draw);
                return true;
            }

            var row = table.rows.get(nextRow);
            float x = bounds.x;

            if (draw && layout.zebraStripe && even) {
                g.setColor(zebra);
                g.fill(new Rectangle2D.Float(x, y, widthSum, rowHeight));
            }

            for (var i = 0; i < columns.size(); i++) {
                var rect = new Rectangle2D.Float(x, y, widths[i], rowHeight);
                if (draw && layout.gridLines) drawRect(g, line, rect);

                var value = i < row.length ? row[i] : null;
                if (draw) drawCell(g, ReportFormatter.text(value, columns.get(i).valueFormat),
                        bodyFont, black, rect, columns.get(i).align);
                x += widths[i];
            }

            y += rowHeight;
            nextRow++;
            even = !even;
        }

        /*--- 合計 ---*/
        var total = layout.showTotalRow ? table.buildTotalRow() : null;
        if (total != null) {
            if (y > bottomLimit) {
                /* 合計だけが次のページに残るのは読みにくいが、
                   切り詰めて重ねるよりは分かりやすい */
                drawFooter(g, smallFont, gray, bounds, draw);
                return true;
            }

            float x = bounds.x;
            if (draw) {
                g.setColor(headFill);
                g.fill(new Rectangle2D.Float(x, y, widthSum, rowHeight));
            }

            for (var i = 0; i < columns.size(); i++) {
                var rect = new Rectangle2D.Float(x, y, widths[i], rowHeight);
                if (draw && layout.gridLines) drawRect(g, line, rect);

                var text = i == 0 && total[i] == null
                        ? "合計"
                        : ReportFormatter.text(total[i], columns.get(i).valueFormat);

                if (draw) drawCell(g, text, headFont, black, rect,
                        i == 0 && total[i] == null ? ColumnAligns.Left : columns.get(i).align);
                x += widths[i];
            }
        }

        drawFooter(g, smallFont, gray, bounds, draw);
        return false;
    }

    private void drawFooter(Graphics2D g, Font font, Color color, Rectangle bounds, boolean draw) {
        if (!draw) return;
        var y = bounds.y + bounds.height + 6;

        var left = layout.footerText == null ? "" : layout.footerText;
        if (!left.isEmpty()) drawText(g, left, font, color, bounds.x, y, true);

        if (layout.showPageNo) {
            var text = "- " + page + " -";
            var w = widthOf(g, font, text);
            drawText(g, text, font, color, bounds.x + (bounds.width - w) / 2, y, true);
        }

        if (shrunk()) {
            var note = "列の幅を縮めて収めています";
            var w = widthOf(g, font, note);
            drawText(g, note, font, color, bounds.x + bounds.width - w, y, true);
        }
    }

    /*================================================================
     * 補助
     *==============================================================*/

    /** ミリ → 1/100 インチ。 */
    private static int mm(double mm) {
        return (int) Math.rint(mm / 25.4 * 100);
    }

    /**
     * 列の幅を 1/100 インチで返す。
     * 合計が用紙の内側より広ければ、全体を同じ割合で縮めて収める
     * (1 列だけ削ると、その列だけ読めなくなるため)。
     */
    private float[] columnWidths(int available, List<ReportLayoutColumn> columns) {
        var raw = new double[columns.size()];
        double sum = 0;
        for (var i = 0; i < raw.length; i++) {
            raw[i] = columns.get(i).widthMm.doubleValue() / 25.4 * 100;
            sum += raw[i];
        }

        scale = sum > available && sum > 0 ? available / sum : 1.0;
        var result = new float[raw.length];
        for (var i = 0; i < raw.length; i++) result[i] = (float) (raw[i] * scale);
        return result;
    }

    private static void drawRect(Graphics2D g, Color c, Rectangle2D.Float r) {
        g.setColor(c);
        g.draw(r);
    }

    /** セルに 1 行で書く。はみ出すときは末尾を「…」にする (C# の StringTrimming.EllipsisCharacter)。 */
    private static void drawCell(Graphics2D g, String text, Font font, Color color, Rectangle2D.Float rect, String align) {
        if (text == null || text.isEmpty()) return;
        var inner = new Rectangle2D.Float(rect.x + 3, rect.y + 2, Math.max(1, rect.width - 6), rect.height - 3);
        var frc = g.getFontRenderContext();

        var s = text;
        if (font.getStringBounds(s, frc).getWidth() > inner.width) {
            var ell = "…";
            int n = s.length();
            while (n > 0 && font.getStringBounds(s.substring(0, n) + ell, frc).getWidth() > inner.width) n--;
            s = n == 0 ? "" : s.substring(0, n) + ell;
            if (s.isEmpty()) return;
        }

        var w = font.getStringBounds(s, frc).getWidth();
        var lm = font.getLineMetrics(s, frc);
        double x = switch (align == null ? "" : align) {
            case ColumnAligns.Right -> inner.x + inner.width - w;
            case ColumnAligns.Center -> inner.x + (inner.width - w) / 2;
            default -> inner.x;
        };
        double y = inner.y + (inner.height - lm.getHeight()) / 2 + lm.getAscent();

        var clip = g.getClip();
        g.clip(inner);
        g.setFont(font);
        g.setColor(color);
        g.drawString(s, (float) x, (float) y);
        g.setClip(clip);
    }

    /*================================================================
     * 印刷プレビュー (C# の PrintPreviewDialog の代わり)
     *==============================================================*/

    /**
     * ページを画像にして見せる画面。前後のページ・倍率・印刷ができる。
     * 既定の倍率は 100% (C# 版の PrintPreviewControl.Zoom = 1.0 と同じ)。
     */
    public static final class PreviewForm extends FormBase {
        private static final String[] ZOOM_TEXTS = {"25%", "50%", "75%", "100%", "150%", "200%", "幅に合わせる", "ページ全体"};
        private static final double[] ZOOMS = {0.25, 0.5, 0.75, 1.0, 1.5, 2.0, -1, -2};

        private final ReportPrinter printer;
        private final JLabel pageImage = new JLabel();
        private final JScrollPane scroll;
        private final JLabel pageLabel = Ui.label("", Ui.FontBase, Ui.TextMain);
        private final ComboBox zoom = Ui.combo(130);
        private final JButton prev = Ui.normalButton("< 前", 70);
        private final JButton next = Ui.normalButton("次 >", 70);
        private int current;

        public PreviewForm(ReportPrinter printer, String title) {
            this.printer = printer;
            setText("印刷プレビュー - " + title);
            size(1100, 800);
            sizable(true);
            minimumSize(600, 400);

            /*--- 上の道具バー ---*/
            var bar = new FlowPanel().dock(Dock.TOP).wrap(false).back(Ui.Surface).padding(8, 6, 8, 6);
            var printBtn = Ui.primaryButton("印刷...", 90);
            printBtn.setToolTipText("プリンターを選んで印刷します (Ctrl+P)");
            printBtn.addActionListener(e -> doPrint());
            zoom.addItems((Object[]) ZOOM_TEXTS);
            zoom.setSelectedIndex(3);
            zoom.setToolTipText("表示の倍率");
            zoom.onSelectedIndexChanged(this::showPage);
            prev.setToolTipText("前のページ (PageUp)");
            next.setToolTipText("次のページ (PageDown)");
            prev.addActionListener(e -> move(-1));
            next.addActionListener(e -> move(1));
            var close = Ui.normalButton("閉じる", 90);
            close.addActionListener(e -> close());
            Win.margin(pageLabel, 10, 9, 10, 3);
            bar.addAll(printBtn, Ui.caption("倍率"), zoom, prev, pageLabel, next, close);
            for (var c : bar.getComponents()) {
                if (c instanceof JLabel l && l != pageLabel) Win.margin(l, 12, 9, 3, 3);
            }

            /*--- ページ ---*/
            pageImage.setHorizontalAlignment(SwingConstants.CENTER);
            pageImage.setVerticalAlignment(SwingConstants.CENTER);
            pageImage.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
            var holder = new WPanel(new java.awt.BorderLayout());
            holder.setBackground(new Color(171, 171, 171));
            holder.add(pageImage, java.awt.BorderLayout.CENTER);
            scroll = new JScrollPane(holder);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.getVerticalScrollBar().setUnitIncrement(24);
            scroll.getHorizontalScrollBar().setUnitIncrement(24);
            Win.dock(scroll, Dock.FILL);

            add(scroll);
            add(bar);

            cancelButton(close);
            onKey(KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_DOWN, 0), () -> move(1));
            onKey(KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_UP, 0), () -> move(-1));
            onKey(KeyStroke.getKeyStroke(KeyEvent.VK_P, java.awt.event.InputEvent.CTRL_DOWN_MASK), this::doPrint);

            showPage();
            onShown(this::showPage);
        }

        /** 表示しているページ (0 始まり)。 */
        public int currentPage() {
            return current;
        }

        public int pageCount() {
            return printer.pageCount();
        }

        /** ページを移る (テストからも呼ぶ)。 */
        public void move(int delta) {
            var n = Math.max(0, Math.min(printer.pageCount() - 1, current + delta));
            if (n == current) return;
            current = n;
            showPage();
            scroll.getVerticalScrollBar().setValue(0);
        }

        /** 倍率を選ぶ (ZOOM_TEXTS の番号)。 */
        public void setZoomIndex(int index) {
            zoom.setSelectedIndex(index);
            showPage();
        }

        private double effectiveZoom() {
            int i = Math.max(0, zoom.getSelectedIndex());
            var z = ZOOMS[i];
            if (z > 0) return z;
            var view = scroll == null ? null : scroll.getViewport().getExtentSize();
            if (view == null || view.width <= 0 || view.height <= 0) return 1.0;
            double pw = printer.pageWidth() * 0.96;
            double ph = printer.pageHeight() * 0.96;
            double byWidth = (view.width - 40) / pw;
            if (z == -1) return Math.max(0.1, byWidth);
            return Math.max(0.1, Math.min(byWidth, (view.height - 40) / ph));
        }

        private void showPage() {
            var count = printer.pageCount();
            current = Math.max(0, Math.min(current, count - 1));
            var img = printer.renderPageImage(current, effectiveZoom());
            pageImage.setIcon(new ImageIcon(img) {
                @Override
                public synchronized void paintIcon(Component c, Graphics g, int x, int y) {
                    /* 紙の影 */
                    g.setColor(new Color(120, 120, 120));
                    g.fillRect(x + 3, y + 3, getIconWidth(), getIconHeight());
                    super.paintIcon(c, g, x, y);
                    g.setColor(new Color(90, 90, 90));
                    g.drawRect(x, y, getIconWidth() - 1, getIconHeight() - 1);
                }
            });
            pageLabel.setText((current + 1) + " / " + count + " ページ");
            prev.setEnabled(current > 0);
            next.setEnabled(current < count - 1);
            pageImage.revalidate();
            pageImage.repaint();
        }

        private void doPrint() {
            try {
                printer.print(this);
            } catch (Exception ex) {
                Ui.showException(this, ex);
            }
        }

        /** 中身 (撮影用)。 */
        public JComponent pageView() {
            return pageImage;
        }
    }
}
