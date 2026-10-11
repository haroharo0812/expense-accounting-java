package kikan.app.controls;

import kikan.app.Ui;
import kikan.app.win.WPanel;
import kikan.core.Dec;
import kikan.core.Fmt;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * グラフ表示。外部ライブラリを足さずに済むよう Java2D で自前描画する (C# 版は GDI+)。
 *
 * 業務データのグラフに要るのは
 *   ・月次の推移 (棒 + 折れ線)
 *   ・部門別の比較 (横棒)
 *   ・構成比 (円)
 * の 3 つなので、その範囲に絞っている。
 *
 * 金額は桁が大きいので、縦軸は千円・百万円へ自動で丸めて表示する。
 *
 * <pre>
 * C#: _chart.Kind = ChartKind.Pie; _chart.Title = "…"; _chart.SetData(labels, s1, s2);
 * Java: chart.kind = ChartKind.Pie; chart.title = "…"; chart.setData(labels, s1, s2);
 * </pre>
 */
public final class ChartPanel extends WPanel {

    private final List<ChartSeries> series = new ArrayList<>();
    private List<String> labels = new ArrayList<>();

    public ChartPanel() {
        setDoubleBuffered(true);
        setBackground(Color.WHITE);
        setFont(Ui.FontBase);
    }

    public ChartKind kind = ChartKind.Bar;

    /** グラフの見出し。空なら描かない。 */
    public String title = "";

    /** 値の単位 (凡例の下に出す説明)。 */
    public String valueSuffix = "円";

    /** 横軸の目盛りに出す文字列。 */
    public List<String> labels() {
        return Collections.unmodifiableList(labels);
    }

    public List<ChartSeries> series() {
        return Collections.unmodifiableList(series);
    }

    /** データが 1 件も無いときに中央へ出す文言。 */
    public String emptyText = "表示するデータがありません。";

    /** 凡例を出すか。BI 画面の表示設定から切り替える。 */
    public boolean showLegend = true;

    /** 棒のそばに数字を書くか。BI 画面の表示設定から切り替える。 */
    public boolean showValues;

    public void setData(Iterable<String> labels, ChartSeries... series) {
        var l = new ArrayList<String>();
        for (var s : labels) l.add(s);
        this.labels = l;
        this.series.clear();
        Collections.addAll(this.series, series);
        repaint();
    }

    public void setData(Iterable<String> labels, List<ChartSeries> series) {
        setData(labels, series.toArray(new ChartSeries[0]));
    }

    public void clear() {
        labels.clear();
        series.clear();
        repaint();
    }

    /*--- C# の DrawString (y は文字の上端) ---*/

    private static void drawString(Graphics2D g, String text, Font font, Color color, double x, double y) {
        g.setFont(font);
        g.setColor(color);
        g.drawString(text, (float) x, (float) (y + g.getFontMetrics().getAscent()));
    }

    /** C# の MeasureString の幅と高さ。 */
    private static Point2D.Double measure(Graphics2D g, String text, Font font) {
        var fm = g.getFontMetrics(font);
        return new Point2D.Double(fm.stringWidth(text), fm.getHeight());
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);

        var g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

            var area = new Rectangle(10, 10, getWidth() - 20, getHeight() - 20);

            if (title != null && !title.isEmpty()) {
                drawString(g, title, Ui.FontBold, Ui.TextMain, area.x, area.y);
                area = new Rectangle(area.x, area.y + 24, area.width, area.height - 24);
            }

            if (series.isEmpty() || series.stream().allMatch(s -> s.values.isEmpty())) {
                var size = measure(g, emptyText, getFont());
                drawString(g, emptyText, getFont(), Ui.TextSub,
                        area.x + (area.width - size.x) / 2,
                        area.y + (area.height - size.y) / 2);
                return;
            }

            // 凡例は系列が 2 つ以上あるときだけ出す (設定で消すこともできる)
            if (showLegend && (series.size() > 1 || kind == ChartKind.Pie)) {
                var legendHeight = drawLegend(g, area);
                area = new Rectangle(area.x, area.y, area.width, area.height - legendHeight);
            }

            switch (kind) {
                case Pie -> drawPie(g, area);
                case HorizontalBar -> drawHorizontalBar(g, area);
                default -> drawBarAndLine(g, area);
            }
        } finally {
            g.dispose();
        }
    }

    /*================================================================
     * 縦棒・折れ線
     *==============================================================*/

    private void drawBarAndLine(Graphics2D g, Rectangle area) {
        var count = series.stream().mapToInt(s -> s.values.size()).max().orElse(0);
        if (count == 0) return;

        var range = range();
        var max = range[0];
        var min = range[1];
        var unit = unitOf(max.abs().max(min.abs()));

        final int axisWidth = 74;
        final int labelHeight = 26;
        // 縦軸の単位を書く分だけ上に空ける。C# は 16px で、いちばん上の目盛りの数字と重なっていたので 24px にした
        final int unitHeight = 24;

        var plot = new Rectangle(area.x + axisWidth, area.y + unitHeight,
                area.width - axisWidth - 10, area.height - labelHeight - unitHeight);

        if (plot.width <= 0 || plot.height <= 0) return;

        drawYAxis(g, plot, max, min, unit);

        var slot = (float) plot.width / count;
        var bars = (int) series.stream().filter(s -> !isLine(s)).count();
        var barWidth = bars == 0 ? 0f : Math.min(slot * 0.7f / bars, 46f);

        // 棒
        var barIndex = 0;
        for (var s : series.stream().filter(s -> !isLine(s)).toList()) {
            for (int i = 0; i < s.values.size(); i++) {
                var value = s.values.get(i).floatValue();
                var y0 = valueToY(0, plot, max, min);
                var y1 = valueToY(value, plot, max, min);

                var x = plot.x + slot * i + (slot - barWidth * bars) / 2 + barWidth * barIndex;
                var top = Math.min(y0, y1);
                var height = Math.max(1f, Math.abs(y1 - y0));

                g.setColor(s.color);
                g.fill(new Rectangle2D.Float(x, top, barWidth, height));

                // 数字を書く。棒が細いと重なって読めないので、幅があるときだけ
                if (showValues && barWidth >= 22f) {
                    var own = unitOf(s.values.get(i).abs());
                    var text = Fmt.n(Dec.div(s.values.get(i), own.divisor()), "#,##0.#") + own.name();
                    var size = measure(g, text, Ui.FontSub);
                    drawString(g, text, Ui.FontSub, Ui.TextSub,
                            x + (barWidth - size.x) / 2,
                            (value >= 0 ? top - size.y : top + height) + 1);
                }
            }
            barIndex++;
        }

        // 折れ線
        for (var s : series.stream().filter(s -> isLine(s)).toList()) {
            var points = new ArrayList<Point2D.Float>();
            for (int i = 0; i < s.values.size(); i++) {
                points.add(new Point2D.Float(
                        plot.x + slot * i + slot / 2,
                        valueToY(s.values.get(i).floatValue(), plot, max, min)));
            }

            g.setColor(s.color);
            if (points.size() >= 2) {
                var path = new Path2D.Float();
                path.moveTo(points.get(0).x, points.get(0).y);
                for (int i = 1; i < points.size(); i++) path.lineTo(points.get(i).x, points.get(i).y);
                g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
                g.draw(path);
                g.setStroke(new BasicStroke(1f));
            }
            for (var p : points) g.fill(new Ellipse2D.Float(p.x - 3.5f, p.y - 3.5f, 7, 7));
        }

        // 横軸のラベル。狭いときは間引く。
        // C# 版の不具合を修正: 60px を目安に間引いていたため、会社名のような長いラベルが重なっていた。
        // いちばん長いラベルの幅 (と 8px の間) を目安にする
        var longest = 60f;
        for (int i = 0; i < count && i < labels.size(); i++)
            longest = Math.max(longest, (float) measure(g, labels.get(i), Ui.FontSub).x + 8);
        var step = Math.max(1, (int) Math.ceil(longest / slot));

        for (int i = 0; i < count && i < labels.size(); i += step) {
            var text = labels.get(i);
            var size = measure(g, text, Ui.FontSub);
            drawString(g, text, Ui.FontSub, Ui.TextSub,
                    plot.x + slot * i + (slot - size.x) / 2, plot.y + plot.height + 4);
        }
    }

    private void drawYAxis(Graphics2D g, Rectangle plot, BigDecimal max, BigDecimal min, Unit unit) {
        var gridPen = new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {1f, 1f}, 0f);

        // 目盛りは C# と同じく 5 本。グラフが低いと数字が重なるので、1 本あたり 24px 取れる数まで減らす
        final int steps = Math.max(1, Math.min(5, plot.height / 24));
        for (int i = 0; i <= steps; i++) {
            var value = min.add(Dec.div(max.subtract(min).multiply(BigDecimal.valueOf(i)), steps));
            var y = valueToY(value.floatValue(), plot, max, min);

            g.setColor(Ui.Border);
            g.setStroke(gridPen);
            g.draw(new Line2D.Float(plot.x, y, plot.x + plot.width, y));
            g.setStroke(new BasicStroke(1f));

            var text = Fmt.n(Dec.div(value, unit.divisor()), "#,##0.#");
            var size = measure(g, text, Ui.FontSub);
            drawString(g, text, Ui.FontSub, Ui.TextSub, plot.x - size.x - 6, y - size.y / 2);
        }

        g.setColor(Ui.Border);
        g.drawLine(plot.x, plot.y, plot.x, plot.y + plot.height);

        // 単位はいちばん上に出す
        drawString(g, "(" + unit.name() + valueSuffix + ")", Ui.FontSub, Ui.TextSub, plot.x - 70, plot.y - 26);

        // 0 の線は濃くする (赤字が下へ抜けるのを見せるため)
        if (min.signum() < 0 && max.signum() > 0) {
            g.setColor(Ui.TextSub);
            g.setStroke(new BasicStroke(1.2f));
            var zeroY = valueToY(0, plot, max, min);
            g.draw(new Line2D.Float(plot.x, zeroY, plot.x + plot.width, zeroY));
            g.setStroke(new BasicStroke(1f));
        }
    }

    /*================================================================
     * 横棒
     *==============================================================*/

    private void drawHorizontalBar(Graphics2D g, Rectangle area) {
        var s = series.get(0);
        var count = s.values.size();
        if (count == 0) return;

        var range = range();
        var max = range[0];
        var min = range[1];

        // C# 版の不具合を修正: 項目名の欄を 110px に固定していたため、長い名前は左端で切れていた。
        // 欄の幅を中身に合わせ (最小 110px、最大はグラフの幅の 35%)、それでも入らない名前は末尾を「…」にする
        var longest = 0;
        for (int i = 0; i < count && i < labels.size(); i++)
            longest = Math.max(longest, (int) Math.ceil(measure(g, labels.get(i), getFont()).x));
        final int labelWidth = Math.max(110, Math.min(longest + 16, (int) (area.width * 0.35)));
        var plot = new Rectangle(area.x + labelWidth, area.y,
                area.width - labelWidth - 80, area.height - 20);

        if (plot.width <= 0 || plot.height <= 0) return;

        var slot = (float) plot.height / count;
        var barHeight = Math.min(slot * 0.62f, 30f);

        var zeroX = valueToX(0, plot, max, min);
        g.setColor(Ui.Border);
        g.draw(new Line2D.Float(zeroX, plot.y, zeroX, plot.y + plot.height));

        for (int i = 0; i < count; i++) {
            var value = s.values.get(i).floatValue();
            var x1 = valueToX(value, plot, max, min);
            var y = plot.y + slot * i + (slot - barHeight) / 2;

            // マイナスの棒は色を変えて、赤字だと分かるようにする
            var color = s.values.get(i).signum() < 0 ? Ui.Danger : s.color;
            g.setColor(color);
            g.fill(new Rectangle2D.Float(Math.min(zeroX, x1), y, Math.max(1f, Math.abs(x1 - zeroX)), barHeight));

            if (i < labels.size()) {
                var text = ellipsize(g, labels.get(i), getFont(), labelWidth - 12);
                var size = measure(g, text, getFont());
                drawString(g, text, getFont(), Ui.TextMain,
                        area.x + labelWidth - size.x - 8, y + (barHeight - size.y) / 2);
            }

            // 棒ごとに桁が大きく違うことがあるので、値は 1 本ずつ桁に合った単位で書く
            if (showValues) {
                var own = unitOf(s.values.get(i).abs());
                var valueText = Fmt.n(Dec.div(s.values.get(i), own.divisor()), "#,##0.#") + " " + own.name() + valueSuffix;
                drawString(g, valueText, Ui.FontSub, Ui.TextSub,
                        Math.max(zeroX, x1) + 6, y + (barHeight - 14) / 2);
            }
        }
    }

    /*================================================================
     * 円
     *==============================================================*/

    private void drawPie(Graphics2D g, Rectangle area) {
        var s = series.get(0);
        var total = Dec.sum(s.values.stream().map(BigDecimal::abs).toList());
        if (total.signum() == 0) return;

        var size = Math.min(area.width - 200, area.height) - 20;
        if (size <= 20) size = Math.min(area.width, area.height) - 20;
        if (size <= 0) return;

        var rect = new Rectangle(area.x + 10, area.y + (area.height - size) / 2, size, size);

        var start = -90f;
        for (int i = 0; i < s.values.size(); i++) {
            var sweep = Dec.div(s.values.get(i).abs(), total).floatValue() * 360f;

            // GDI+ の角度は時計回り、Java2D は反時計回りなので向きを反転する
            var arc = new Arc2D.Float(rect.x, rect.y, rect.width, rect.height, -start, -sweep, Arc2D.PIE);
            g.setColor(paletteAt(i));
            g.fill(arc);
            g.setColor(Color.WHITE);
            g.draw(arc);
            start += sweep;
        }

        // 内訳は右側に並べる (円の中に文字を入れると細い区画で潰れるため)
        var x = rect.x + rect.width + 24;
        var y = (float) area.y + 4;

        for (int i = 0; i < s.values.size() && y < area.y + area.height - 16; i++) {
            g.setColor(paletteAt(i));
            g.fill(new Rectangle2D.Float(x, y + 3, 12, 12));

            var name = i < labels.size() ? labels.get(i) : "項目" + (i + 1);
            var rate = Dec.div(s.values.get(i).abs(), total).multiply(Dec.HUNDRED);

            drawString(g, name, getFont(), Ui.TextMain, x + 18, y);
            drawString(g, Fmt.n(rate, "0.0") + "%  " + Fmt.n(s.values.get(i), "#,##0") + " " + valueSuffix,
                    Ui.FontSub, Ui.TextSub, x + 18, y + 16);
            y += 36;
        }
    }

    /*================================================================
     * 共通
     *==============================================================*/

    private int drawLegend(Graphics2D g, Rectangle area) {
        if (kind == ChartKind.Pie) return 0;   // 円は内訳を右側に出すので凡例は要らない

        var x = (float) area.x + 74;
        var y = (float) (area.y + area.height) - 18;

        for (var s : series) {
            g.setColor(s.color);
            if (isLine(s)) {
                g.setStroke(new BasicStroke(2.5f));
                g.draw(new Line2D.Float(x, y + 7, x + 16, y + 7));
                g.setStroke(new BasicStroke(1f));
                g.fill(new Ellipse2D.Float(x + 5, y + 3.5f, 7, 7));
            } else {
                g.fill(new Rectangle2D.Float(x, y + 2, 14, 12));
            }

            var text = s.name;
            drawString(g, text, Ui.FontSub, Ui.TextSub, x + 20, y);
            x += 24 + (float) measure(g, text, Ui.FontSub).x;
        }

        return 22;
    }

    /**
     * 線で描く系列か。C# 版の不具合を修正: 種類を Line にしても、系列ごとに AsLine を付けないと
     * 棒で描かれていた。種類が Line なら、すべての系列を線で描く。
     */
    private boolean isLine(ChartSeries s) {
        return s.asLine || kind == ChartKind.Line;
    }

    /** 幅に入らない文字は末尾を「…」にする。 */
    private static String ellipsize(Graphics2D g, String text, Font font, int width) {
        if (text == null) return "";
        var fm = g.getFontMetrics(font);
        if (fm.stringWidth(text) <= width) return text;
        var sb = new StringBuilder(text);
        while (sb.length() > 1 && fm.stringWidth(sb + "…") > width) sb.setLength(sb.length() - 1);
        return sb + "…";
    }

    /** 目盛りの上下限。0 を必ず含め、少し余白を取る。戻り値は {Max, Min}。 */
    private BigDecimal[] range() {
        var all = series.stream().flatMap(s -> s.values.stream()).toList();
        if (all.isEmpty()) return new BigDecimal[] {BigDecimal.ONE, BigDecimal.ZERO};

        var max = Dec.max(BigDecimal.ZERO, all.stream().max(BigDecimal::compareTo).orElse(BigDecimal.ZERO));
        var min = Dec.min(BigDecimal.ZERO, all.stream().min(BigDecimal::compareTo).orElse(BigDecimal.ZERO));

        if (max.compareTo(min) == 0) max = min.add(BigDecimal.ONE);

        var margin = max.subtract(min).multiply(new BigDecimal("0.1"));
        max = max.add(margin);
        if (min.signum() < 0) min = min.subtract(margin);

        return new BigDecimal[] {max, min};
    }

    /** 金額の桁に合わせた単位 (C# のタプル (decimal Divisor, string Name))。 */
    private record Unit(BigDecimal divisor, String name) { }

    private static Unit unitOf(BigDecimal maxAbs) {
        if (maxAbs.compareTo(BigDecimal.valueOf(100_000_000L)) >= 0) return new Unit(BigDecimal.valueOf(100_000_000L), "億");
        if (maxAbs.compareTo(BigDecimal.valueOf(1_000_000L)) >= 0) return new Unit(BigDecimal.valueOf(1_000_000L), "百万");
        if (maxAbs.compareTo(BigDecimal.valueOf(10_000L)) >= 0) return new Unit(BigDecimal.valueOf(1_000L), "千");
        return new Unit(BigDecimal.ONE, "");
    }

    private static float valueToY(float value, Rectangle plot, BigDecimal max, BigDecimal min) {
        var span = max.subtract(min).floatValue();
        if (span == 0f) return plot.y + plot.height;
        return plot.y + plot.height - (value - min.floatValue()) / span * plot.height;
    }

    private static float valueToX(float value, Rectangle plot, BigDecimal max, BigDecimal min) {
        var span = max.subtract(min).floatValue();
        if (span == 0f) return plot.x;
        return plot.x + (value - min.floatValue()) / span * plot.width;
    }

    /** 円グラフや系列の色。区別しやすい順に並べている。 */
    public static final Color[] Palette = {
        new Color(23, 78, 128),    // 濃紺 (基準色)
        new Color(0, 130, 114),    // 緑
        new Color(184, 118, 0),    // 橙
        new Color(122, 78, 158),   // 紫
        new Color(178, 40, 40),    // 赤
        new Color(70, 130, 180),   // 水色
        new Color(140, 140, 90),   // 黄土
        new Color(90, 110, 130),   // 灰青
        new Color(150, 90, 120),   // 桃
    };

    public static Color paletteAt(int index) {
        return Palette[index % Palette.length];
    }
}
