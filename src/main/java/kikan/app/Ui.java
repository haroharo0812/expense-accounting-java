package kikan.app;

import kikan.app.win.CellStyle;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.Dock;
import kikan.app.win.FlatButton;
import kikan.app.win.GridColumn;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.data.DbException;
import kikan.core.services.BusinessException;

import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Window;
import java.awt.font.FontRenderContext;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 画面共通の色・フォント・部品生成 (C# 版 Ui クラスと同じ)。
 *
 * フォントの大きさは C# と同じポイント数で指定する。Java は 72dpi で計算するため、
 * {@link #font(String, float, int)} で 96dpi 相当 (×4/3) に直して作る。
 */
public final class Ui {
    private Ui() { }

    public static final Color Primary      = new Color(23, 78, 128);
    public static final Color PrimaryDark  = new Color(15, 55, 92);
    public static final Color PrimaryLight = new Color(232, 240, 248);
    public static final Color Accent       = new Color(0, 130, 114);
    public static final Color Danger       = new Color(178, 40, 40);
    public static final Color Warning      = new Color(184, 118, 0);
    public static final Color Surface      = new Color(248, 249, 251);
    public static final Color Border       = new Color(214, 219, 226);
    public static final Color TextMain     = new Color(32, 38, 46);
    public static final Color TextSub      = new Color(104, 112, 122);
    public static final Color GridAlt      = new Color(245, 247, 250);

    /** C# の Font(family, ポイント, style)。 */
    public static Font font(String family, float points, int style) {
        return new Font(family, style, 1).deriveFont(style, points * 96f / 72f);
    }

    public static Font font(String family, float points) {
        return font(family, points, Font.PLAIN);
    }

    /** 同じ書体で大きさ・太さだけ変える (C# の new Font(Ui.FontBase, FontStyle.Bold) など)。 */
    public static Font derive(Font base, float points, int style) {
        return base.deriveFont(style, points * 96f / 72f);
    }

    public static Font derive(Font base, int style) {
        return base.deriveFont(style);
    }

    public static final Font FontBase    = font("Yu Gothic UI", 9.5f, Font.PLAIN);
    public static final Font FontBold    = font("Yu Gothic UI", 9.5f, Font.BOLD);
    public static final Font FontHeading = font("Yu Gothic UI", 15f, Font.BOLD);
    public static final Font FontSub     = font("Yu Gothic UI", 9f, Font.PLAIN);
    public static final Font FontNumber  = font("Consolas", 10f, Font.PLAIN);
    public static final Font FontBigNum  = font("Yu Gothic UI", 20f, Font.BOLD);

    /** Swing 全体の既定 (起動時に 1 回呼ぶ)。 */
    public static void installDefaults() {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // 既定の見た目のまま
        }
        var keys = UIManager.getDefaults().keys();
        var list = new ArrayList<Object>();
        while (keys.hasMoreElements()) list.add(keys.nextElement());
        for (var k : list) {
            if (UIManager.get(k) instanceof javax.swing.plaf.FontUIResource) {
                UIManager.put(k, new javax.swing.plaf.FontUIResource(FontBase));
            }
        }
        UIManager.put("Table.focusCellHighlightBorder", javax.swing.BorderFactory.createEmptyBorder());
        UIManager.put("ToolTip.font", new javax.swing.plaf.FontUIResource(FontSub));
        javax.swing.ToolTipManager.sharedInstance().setDismissDelay(12000);
        javax.swing.ToolTipManager.sharedInstance().setInitialDelay(500);
        UIManager.put("OptionPane.yesButtonText", "はい(Y)");
        UIManager.put("OptionPane.noButtonText", "いいえ(N)");
        UIManager.put("OptionPane.cancelButtonText", "キャンセル");
        UIManager.put("OptionPane.okButtonText", "OK");
    }

    /*================================================================
     * アイコン (Segoe Fluent Icons)
     *==============================================================*/

    private static String iconFamily;

    /**
     * アイコン用のフォント名。Windows 11 の Segoe Fluent Icons を優先し、
     * 無い環境 (Windows 10) では同じ文字コードを持つ Segoe MDL2 Assets を使う。
     */
    public static synchronized String iconFamily() {
        if (iconFamily != null) return iconFamily;
        var names = Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        iconFamily = names.stream().anyMatch(n -> n.equalsIgnoreCase("Segoe Fluent Icons")) ? "Segoe Fluent Icons" : "Segoe MDL2 Assets";
        return iconFamily;
    }

    private static final Map<Float, Font> ICON_FONTS = new HashMap<>();

    /** アイコン用フォント (サイズごとに使い回す)。 */
    public static synchronized Font iconFont(float size) {
        return ICON_FONTS.computeIfAbsent(size, s -> font(iconFamily(), s, Font.PLAIN));
    }

    /** アイコン 1 文字を矩形の中央に描く。 */
    public static void drawGlyph(Graphics2D g, String glyph, float size, Color color, Rectangle2D rect) {
        var old = g.getRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        var f = iconFont(size);
        g.setFont(f);
        g.setColor(color);
        var frc = g.getFontRenderContext();
        var gv = f.createGlyphVector(frc, glyph);
        var vb = gv.getVisualBounds();
        float x = (float) (rect.getX() + (rect.getWidth() - vb.getWidth()) / 2 - vb.getX());
        float y = (float) (rect.getY() + (rect.getHeight() - vb.getHeight()) / 2 - vb.getY());
        g.drawGlyphVector(gv, x, y);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, old);
    }

    /** 文字列を矩形に収めて描く (C# の DrawString(text, font, brush, rect, StringFormat))。 */
    public static void drawString(Graphics2D g, String text, Font font, Color color, Rectangle2D rect,
                                  CellStyle.Align horizontal, boolean vCenter) {
        if (text == null) return;
        font = fontFor(font, text);
        g.setFont(font);
        g.setColor(color);
        var fm = g.getFontMetrics();
        int w = fm.stringWidth(text);
        double x = switch (horizontal) {
            case CENTER -> rect.getX() + (rect.getWidth() - w) / 2;
            case RIGHT -> rect.getX() + rect.getWidth() - w;
            default -> rect.getX();
        };
        double y = vCenter ? rect.getY() + (rect.getHeight() - fm.getHeight()) / 2 + fm.getAscent() : rect.getY() + fm.getAscent();
        var clip = g.getClip();
        g.clip(rect);
        g.drawString(text, (float) x, (float) y);
        g.setClip(clip);
    }

    /**
     * その文字を表示できるフォント。Consolas などに無い文字 (日本語) があれば、
     * 同じ大きさ・太さの Yu Gothic UI に替える (Windows の GDI+ が自動で行うフォールバックの代わり)。
     */
    public static Font fontFor(Font font, String text) {
        if (font == null || text == null || text.isEmpty()) return font;
        if (font.canDisplayUpTo(text) < 0) return font;
        return new Font("Yu Gothic UI", font.getStyle(), 1).deriveFont(font.getStyle(), font.getSize2D());
    }

    /** 文字列の大きさ (C# の Graphics.MeasureString / TextRenderer.MeasureText)。 */
    public static Rectangle2D measure(String text, Font font) {
        var frc = new FontRenderContext(null, true, true);
        return font.getStringBounds(text == null ? "" : text, frc);
    }

    /** 2 色を混ぜる (amount = 0 で a、1 で b)。 */
    public static Color blend(Color a, Color b, float amount) {
        return new Color(
                (int) (a.getRed() + (b.getRed() - a.getRed()) * amount),
                (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * amount),
                (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * amount));
    }

    /** 透明度付きの色 (C# の Color.FromArgb(alpha, r, g, b))。 */
    public static Color argb(int alpha, int r, int g, int b) {
        return new Color(r, g, b, alpha);
    }

    /*================================================================
     * アプリケーションのアイコン
     *==============================================================*/

    private static List<Image> appIcons;

    /** アプリケーションのアイコン (C# 版と同じ絵)。取れなければ空。 */
    public static synchronized List<Image> appIcons() {
        if (appIcons != null) return appIcons;
        appIcons = new ArrayList<>();
        for (var size : new int[] {16, 24, 32, 48, 64, 128, 256}) {
            try (var in = Ui.class.getResourceAsStream("/icons/app-" + size + ".png")) {
                if (in != null) appIcons.add(ImageIO.read(in));
            } catch (IOException ignored) {
                // 無い大きさは飛ばす
            }
        }
        return appIcons;
    }

    /** 画面にアプリケーションのアイコンを設定する。 */
    public static void applyIcon(Window window) {
        var icons = appIcons();
        if (!icons.isEmpty()) window.setIconImages(icons);
    }

    /*================================================================
     * ボタン
     *==============================================================*/

    public static JButton primaryButton(String text, int width) {
        return styledButton(text, Primary, Color.WHITE, width, null);
    }

    public static JButton primaryButton(String text) {
        return primaryButton(text, 110);
    }

    public static JButton dangerButton(String text, int width) {
        return styledButton(text, Danger, Color.WHITE, width, null);
    }

    public static JButton dangerButton(String text) {
        return dangerButton(text, 110);
    }

    public static JButton normalButton(String text, int width) {
        return styledButton(text, Color.WHITE, TextMain, width, Border);
    }

    public static JButton normalButton(String text) {
        return normalButton(text, 110);
    }

    private static JButton styledButton(String text, Color back, Color fore, int width, Color border) {
        var b = new FlatButton(text, back, fore, border == null ? back : border);
        b.setFont(FontBase);
        Win.size(b, width, 32);
        return b;
    }

    /*================================================================
     * ラベル・入力
     *==============================================================*/

    public static JLabel heading(String text) {
        var l = new JLabel(text);
        l.setFont(FontHeading);
        l.setForeground(Primary);
        return l;
    }

    public static JLabel caption(String text) {
        var l = new JLabel(text);
        l.setFont(FontBase);
        l.setForeground(TextSub);
        return l;
    }

    public static JLabel value(String text) {
        var l = new JLabel(text);
        l.setFont(FontBase);
        l.setForeground(TextMain);
        return l;
    }

    /** 自由な文字のラベル (C# の new Label { Text = ..., Font = ..., ForeColor = ..., AutoSize = true })。 */
    public static JLabel label(String text, Font font, Color fore) {
        var l = new JLabel(text);
        l.setFont(font);
        l.setForeground(fore);
        return l;
    }

    /** 複数行の文字のラベル (改行 \n をそのまま改行として出す)。幅を指定すると折り返す。 */
    public static JLabel multiline(String text, Font font, Color fore, int width) {
        var l = new JLabel(toHtml(text, width));
        l.setFont(font);
        l.setForeground(fore);
        l.setVerticalAlignment(JLabel.TOP);
        return l;
    }

    /** 改行入りの文字を JLabel で出せる HTML にする。 */
    public static String toHtml(String text, int width) {
        if (text == null) return "";
        var esc = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\r\n", "\n").replace("\n", "<br>");
        // Swing の HTML は px を 1.3 倍に広げるので pt で指定する (1pt = 1px 相当)
        return width > 0 ? "<html><div style='width:" + width + "pt'>" + esc + "</div></html>" : "<html>" + esc + "</html>";
    }

    public static TextBox text(int width) {
        return new TextBox(width);
    }

    public static TextBox text() {
        return text(200);
    }

    public static ComboBox combo(int width) {
        return new ComboBox(width);
    }

    public static ComboBox combo() {
        return combo(200);
    }

    public static DatePicker datePicker(int width) {
        return new DatePicker(width);
    }

    public static DatePicker datePicker() {
        return datePicker(130);
    }

    public static NumericUpDown money(int width) {
        var n = new NumericUpDown();
        Win.width(n, width);
        n.setMaximum(new BigDecimal("999999999"));
        n.setMinimum(BigDecimal.ZERO);
        n.setDecimalPlaces(0);
        n.setThousandsSeparator(true);
        n.setTextAlignRight(true);
        return n;
    }

    public static NumericUpDown money() {
        return money(130);
    }

    /*================================================================
     * 表 (DataGridView)
     *==============================================================*/

    public static DataGridView grid() {
        var g = new DataGridView();
        Win.dock(g, Dock.FILL);
        g.setReadOnly(true);
        g.setMultiSelect(false);
        g.setFont(FontBase);
        g.alternatingRowsDefaultCellStyle.backColor = GridAlt;
        g.setRowHeight(26);
        g.setColumnHeadersHeight(32);
        return g;
    }

    public static GridColumn col(String name, String header, int width, boolean rightAlign, String format) {
        var c = GridColumn.text(name, header, width);
        if (rightAlign) {
            c.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
            c.defaultCellStyle.font = FontNumber;
        }
        if (format != null) c.defaultCellStyle.format = format;
        return c;
    }

    public static GridColumn col(String name, String header, int width, boolean rightAlign) {
        return col(name, header, width, rightAlign, null);
    }

    public static GridColumn col(String name, String header, int width) {
        return col(name, header, width, false, null);
    }

    /** 金額列。会計慣行に合わせ、負数は △ で表示する。 */
    public static GridColumn moneyCol(String name, String header, int width) {
        return col(name, header, width, true, "#,##0;△#,##0");
    }

    public static GridColumn moneyCol(String name, String header) {
        return moneyCol(name, header, 110);
    }

    /*================================================================
     * パネル
     *==============================================================*/

    /** 枠付きのカードパネル。 */
    public static WPanel card(String title) {
        var p = new WPanel();
        p.setBackground(Color.WHITE);
        p.padding(14, title == null ? 12 : 38, 14, 12);
        p.onPaint((panel, g) -> {
            g.setColor(Border);
            g.drawRect(0, 0, panel.getWidth() - 1, panel.getHeight() - 1);
            if (title != null) {
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
                g.setFont(FontBold);
                g.setColor(PrimaryDark);
                var fm = g.getFontMetrics();
                g.drawString(title, 14, 12 + fm.getAscent());
                g.setColor(Border);
                g.drawLine(14, 32, panel.getWidth() - 14, 32);
            }
        });
        return p;
    }

    public static WPanel card() {
        return card(null);
    }

    public static WPanel separator() {
        var p = new WPanel();
        p.dock(Dock.TOP).height(1).back(Border);
        return p;
    }

    /** 画面上部の見出し行。 */
    public static WPanel pageHeader(String title, String description) {
        var p = new WPanel().dock(Dock.TOP).height(description == null ? 46 : 62).back(Surface);
        var lbl = heading(title);
        Win.add(p, lbl, 0, 4);
        if (description != null) {
            var d = label(description, FontSub, TextSub);
            Win.add(p, d, 2, 34);
        }
        return p;
    }

    public static WPanel pageHeader(String title) {
        return pageHeader(title, null);
    }

    /*================================================================
     * メッセージ
     *==============================================================*/

    private static Component ownerOf(Component c) {
        if (c == null) {
            var w = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
            return w;
        }
        return c;
    }

    /*--- テスト用 : メッセージを画面に出さずに記録する ---*/

    /** true ならメッセージ画面を出さずに {@link #testMessages} に記録する (自動テスト・画面撮影用)。 */
    public static volatile boolean testMode = Boolean.getBoolean("kikan.test");
    /** テスト中に出たメッセージ ("種類|タイトル|本文")。 */
    public static final List<String> testMessages = java.util.Collections.synchronizedList(new ArrayList<>());
    /** テスト中の確認 (はい/いいえ) の答え。 */
    public static volatile boolean testConfirmAnswer = true;

    private static boolean record(String kind, String title, String message) {
        if (!testMode) return false;
        testMessages.add(kind + "|" + title + "|" + message);
        return true;
    }

    private static Object messageBody(String message) {
        var area = new javax.swing.JTextArea(message);
        area.setEditable(false);
        area.setOpaque(false);
        area.setFont(FontBase);
        area.setBorder(null);
        area.setLineWrap(false);
        return area;
    }

    public static void info(Component owner, String message, String title) {
        if (record("INFO", title, message)) return;
        JOptionPane.showMessageDialog(ownerOf(owner), messageBody(message), title, JOptionPane.INFORMATION_MESSAGE);
    }

    public static void info(Component owner, String message) {
        info(owner, message, "情報");
    }

    public static void warn(Component owner, String message, String title) {
        if (record("WARN", title, message)) return;
        JOptionPane.showMessageDialog(ownerOf(owner), messageBody(message), title, JOptionPane.WARNING_MESSAGE);
    }

    public static void warn(Component owner, String message) {
        warn(owner, message, "確認");
    }

    public static void error(Component owner, String message, String title) {
        if (record("ERROR", title, message)) return;
        JOptionPane.showMessageDialog(ownerOf(owner), messageBody(message), title, JOptionPane.ERROR_MESSAGE);
    }

    public static void error(Component owner, String message) {
        error(owner, message, "エラー");
    }

    /** はい / いいえ。既定は「いいえ」(C# の MessageBoxDefaultButton.Button2)。 */
    public static boolean confirm(Component owner, String message, String title) {
        if (record("CONFIRM", title, message)) return testConfirmAnswer;
        Object[] options = {UIManager.getString("OptionPane.yesButtonText"), UIManager.getString("OptionPane.noButtonText")};
        int r = JOptionPane.showOptionDialog(ownerOf(owner), messageBody(message), title, JOptionPane.YES_NO_OPTION,
                JOptionPane.QUESTION_MESSAGE, null, options, options[1]);
        return r == 0;
    }

    public static boolean confirm(Component owner, String message) {
        return confirm(owner, message, "確認");
    }

    /** はい / いいえ / キャンセル。戻り値は JOptionPane.YES_OPTION / NO_OPTION / CANCEL_OPTION。 */
    public static int ask(Component owner, String message, String title) {
        if (record("ASK", title, message)) return testConfirmAnswer ? JOptionPane.YES_OPTION : JOptionPane.NO_OPTION;
        return JOptionPane.showConfirmDialog(ownerOf(owner), messageBody(message), title, JOptionPane.YES_NO_CANCEL_OPTION,
                JOptionPane.QUESTION_MESSAGE);
    }

    /** 業務例外は内容をそのまま、想定外の例外は種別を添えて表示する。 */
    public static void showException(Component owner, Throwable ex) {
        if (testMode) {
            var sw = new java.io.StringWriter();
            ex.printStackTrace(new java.io.PrintWriter(sw));
            record(ex instanceof BusinessException ? "BUSINESS" : "EXCEPTION", ex.getClass().getSimpleName(),
                    ex.getMessage() + (ex instanceof BusinessException ? "" : "\n" + sw));
            return;
        }
        if (ex instanceof BusinessException) {
            JOptionPane.showMessageDialog(ownerOf(owner), messageBody(ex.getMessage()), "処理できません", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (ex instanceof UncheckedIOException u && u.getCause() != null) ex = u.getCause();
        var detail = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        if (ex.getCause() != null && !(ex instanceof DbException) && ex.getCause().getMessage() != null
                && !ex.getCause().getMessage().equals(detail)) {
            detail += "\n\n" + ex.getCause().getMessage();
        }
        Program.logFatal(ex);
        JOptionPane.showMessageDialog(ownerOf(owner), messageBody("処理中にエラーが発生しました。\n\n" + detail),
                "エラー", JOptionPane.ERROR_MESSAGE);
    }

    /** 処理中カーソルで実行し、結果を返す。 */
    public static <T> T busyResult(Component owner, Supplier<T> func) {
        var root = owner == null ? null : SwingUtilities.getRoot(owner);
        var prev = root == null ? null : root.getCursor();
        if (root != null) root.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        try {
            return func.get();
        } finally {
            if (root != null) root.setCursor(prev);
        }
    }

    /** 処理中カーソルで実行する。 */
    public static void busy(Component owner, Runnable action) {
        busyResult(owner, () -> {
            action.run();
            return null;
        });
    }

    /*================================================================
     * その他
     *==============================================================*/

    /** 金額の表示 (負数は △)。 */
    public static String yen(BigDecimal value) {
        return Fmt.yen(value);
    }

    /** 角丸の四角 (C# の Ui.RoundedRect)。radius は角の円の直径。 */
    public static Shape roundedRect(Rectangle r, int radius) {
        return new RoundRectangle2D.Float(r.x, r.y, r.width, r.height, radius, radius);
    }

    /** 表に 1 行足す。null は空欄。 */
    public static int addRow(DataGridView grid, Object... values) {
        return grid.rows.add(values);
    }

    /** KB を、桁に応じて読みやすい単位にする。 */
    public static String size(long kb) {
        return kikan.core.models.SizeText.of(kb);
    }

    /** グリッドの内容を CSV (UTF-8 BOM 付き) に書き出す。 */
    public static void exportGridToCsv(DataGridView grid, Path path) {
        var sb = new StringBuilder("﻿");
        var headers = grid.columns.stream().filter(GridColumn::isVisible).toList();
        sb.append(String.join(",", headers.stream().map(h -> csv(h.headerText)).toList())).append("\r\n");
        for (var row : grid.rows) {
            if (row.isNewRow()) continue;
            var cells = new ArrayList<String>();
            for (var h : headers) cells.add(csv(row.cells(h.index()).formattedValue()));
            sb.append(String.join(",", cells)).append("\r\n");
        }
        try {
            Files.writeString(path, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static String csv(String s) {
        if (s == null) s = "";
        return s.contains(",") || s.contains("\"") || s.contains("\n")
                ? "\"" + s.replace("\"", "\"\"") + "\""
                : s;
    }

    /** ツールチップ (C# の ToolTip.SetToolTip)。 */
    public static void tip(JComponent c, String text) {
        c.setToolTipText(text);
    }
}
