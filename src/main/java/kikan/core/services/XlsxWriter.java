package kikan.core.services;

import kikan.core.Fmt;
import kikan.core.models.ReportLayout;
import kikan.core.models.ReportLayoutColumn;
import kikan.core.models.ReportTable;
import kikan.core.models.ValueFormats;

import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 表を Excel のファイル (.xlsx) に書き出す。
 *
 * .xlsx は「XML を何枚か入れた ZIP」なので、部品を入れずに自分で組む。
 * 入れないのは、配布物を増やしたくないのと、
 * 表を 1 枚書くのに必要な部分がごく限られているため。
 *
 * 数字は文字列にせず数値のまま入れる。そうしないと
 * 受け取った側で並べ替えや合計ができない (CSV の一番の不満がこれだった)。
 * 日付も同じで、Excel の通し番号で入れて表示形式で日付に見せる。
 *
 * 書式は m_report_layout の設定をそのまま使う。
 * 列の順・幅・寄せ・表示形式は、印刷したときと揃う。
 */
public final class XlsxWriter {
    private XlsxWriter() { }

    /*--- 書式の番号。styles.xml に書いた cellXfs の並びと合わせる ---*/
    @SuppressWarnings("unused")
    private static final int StyleDefault = 0;
    private static final int StyleTitle = 1;
    private static final int StyleSubtitle = 2;
    private static final int StyleHeader = 3;
    private static final int StyleText = 4;
    private static final int StyleMoney = 5;
    private static final int StyleNumber = 6;
    private static final int StyleDate = 7;
    private static final int StylePercent = 8;
    private static final int StyleTotalText = 9;
    private static final int StyleTotalMoney = 10;
    private static final int StyleTotalNumber = 11;

    /** 1 文字ぶんのおおよその幅 (mm)。列幅の mm を Excel の文字数に直すのに使う。 */
    private static final double MmPerChar = 2.1;

    public static void write(String path, ReportTable table, ReportLayout layout) {
        try (var stream = new FileOutputStream(path)) {
            write(stream, table, layout);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public static byte[] toBytes(ReportTable table, ReportLayout layout) {
        var ms = new ByteArrayOutputStream();
        write(ms, table, layout);
        return ms.toByteArray();
    }

    /** 書き出す。output は閉じない (C# の leaveOpen: true)。 */
    public static void write(OutputStream output, ReportTable table, ReportLayout layout) {
        try {
            var zip = new ZipOutputStream(new NonClosing(output), StandardCharsets.UTF_8);
            zip.setLevel(Deflater.BEST_COMPRESSION);

            put(zip, "[Content_Types].xml", contentTypes());
            put(zip, "_rels/.rels", rootRels());
            put(zip, "xl/workbook.xml", workbook(table.title));
            put(zip, "xl/_rels/workbook.xml.rels", workbookRels());
            put(zip, "xl/styles.xml", styles());
            put(zip, "xl/worksheets/sheet1.xml", sheet(table, layout));
            zip.close();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    /** ZIP を閉じても元のストリームは閉じない。 */
    private static final class NonClosing extends java.io.FilterOutputStream {
        NonClosing(OutputStream out) { super(out); }
        @Override public void write(byte[] b, int off, int len) throws IOException { out.write(b, off, len); }
        @Override public void close() throws IOException { flush(); }
    }

    /*================================================================
     * 入れ物 (ZIP の中の決まりきった部分)
     *==============================================================*/

    private static String contentTypes() {
        return """
<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
<Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>""";
    }

    private static String rootRels() {
        return """
<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>""";
    }

    private static String workbookRels() {
        return """
<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>""";
    }

    private static String workbook(String title) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "\n<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\""
                + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                + "<sheets><sheet name=\"" + escape(sheetName(title)) + "\" sheetId=\"1\" r:id=\"rId1\"/></sheets>"
                + "</workbook>";
    }

    /** シート名に使えない文字を落とし、31 文字までに切る。 */
    public static String sheetName(String title) {
        var sb = new StringBuilder();
        for (var c : (title == null ? "" : title).toCharArray()) {
            if ("\\/?*[]:".indexOf(c) < 0) sb.append(c);
        }
        var name = sb.toString().strip();
        if (name.isEmpty()) name = "帳票";
        return name.length() > 31 ? name.substring(0, 31) : name;
    }

    /*================================================================
     * 書式
     *==============================================================*/

    private static String styles() {
        return """
<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
<numFmts count="4">
<numFmt numFmtId="164" formatCode="#,##0;&quot;△&quot;#,##0"/>
<numFmt numFmtId="165" formatCode="yyyy/mm/dd"/>
<numFmt numFmtId="166" formatCode="#,##0.0&quot;%&quot;"/>
<numFmt numFmtId="167" formatCode="#,##0"/>
</numFmts>
<fonts count="4">
<font><sz val="11"/><name val="Meiryo UI"/></font>
<font><b/><sz val="11"/><name val="Meiryo UI"/></font>
<font><b/><sz val="14"/><name val="Meiryo UI"/></font>
<font><sz val="9"/><color rgb="FF666666"/><name val="Meiryo UI"/></font>
</fonts>
<fills count="3">
<fill><patternFill patternType="none"/></fill>
<fill><patternFill patternType="gray125"/></fill>
<fill><patternFill patternType="solid"><fgColor rgb="FFEDF2F7"/><bgColor indexed="64"/></patternFill></fill>
</fills>
<borders count="3">
<border><left/><right/><top/><bottom/><diagonal/></border>
<border><left style="thin"><color rgb="FFB0B8C0"/></left><right style="thin"><color rgb="FFB0B8C0"/></right><top style="thin"><color rgb="FFB0B8C0"/></top><bottom style="thin"><color rgb="FFB0B8C0"/></bottom><diagonal/></border>
<border><left style="thin"><color rgb="FFB0B8C0"/></left><right style="thin"><color rgb="FFB0B8C0"/></right><top style="double"><color rgb="FF666666"/></top><bottom style="thin"><color rgb="FFB0B8C0"/></bottom><diagonal/></border>
</borders>
<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
<cellXfs count="12">
<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
<xf numFmtId="0" fontId="2" fillId="0" borderId="0" xfId="0" applyFont="1"/>
<xf numFmtId="0" fontId="3" fillId="0" borderId="0" xfId="0" applyFont="1"/>
<xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>
<xf numFmtId="0" fontId="0" fillId="0" borderId="1" xfId="0" applyBorder="1" applyAlignment="1"><alignment vertical="center"/></xf>
<xf numFmtId="164" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
<xf numFmtId="167" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
<xf numFmtId="165" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
<xf numFmtId="166" fontId="0" fillId="0" borderId="1" xfId="0" applyNumberFormat="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
<xf numFmtId="0" fontId="1" fillId="2" borderId="2" xfId="0" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center"/></xf>
<xf numFmtId="164" fontId="1" fillId="2" borderId="2" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
<xf numFmtId="167" fontId="1" fillId="2" borderId="2" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center"/></xf>
</cellXfs>
</styleSheet>""";
    }

    /*================================================================
     * シート本体
     *==============================================================*/

    private static String sheet(ReportTable table, ReportLayout layout) {
        var cols = table.columns;
        var lastCol = Math.max(1, cols.size());

        /* 1 行目 : 表題 / 2 行目 : 副題 / 3 行目 : 空 / 4 行目 : 見出し */
        var headerRow = 4;
        var firstData = headerRow + 1;
        var lastRow = firstData + table.rows.size() - 1;

        var sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>").append('\n');
        sb.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");

        sb.append("<dimension ref=\"A1:").append(colName(lastCol)).append(Math.max(lastRow, firstData)).append("\"/>");

        /* 見出しの行までを固定して、下へ送っても列名が見えるようにする */
        sb.append("<sheetViews><sheetView workbookViewId=\"0\">")
          .append("<pane ySplit=\"").append(headerRow)
          .append("\" topLeftCell=\"A").append(firstData)
          .append("\" activePane=\"bottomLeft\" state=\"frozen\"/>")
          .append("</sheetView></sheetViews>");

        sb.append("<sheetFormatPr defaultRowHeight=\"18\"/>");

        /*--- 列幅 ---*/
        sb.append("<cols>");
        for (var i = 0; i < cols.size(); i++) {
            var chars = Math.rint(cols.get(i).widthMm.doubleValue() / MmPerChar * 10) / 10;
            chars = Math.clamp(chars, 4, 90);
            sb.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1)
              .append("\" width=\"").append(String.format(Locale.ROOT, "%.1f", chars))
              .append("\" customWidth=\"1\"/>");
        }
        sb.append("</cols>");

        /*--- 中身 ---*/
        sb.append("<sheetData>");

        sb.append("<row r=\"1\" ht=\"22\" customHeight=\"1\">")
          .append(textCell("A1", table.title, StyleTitle)).append("</row>");

        sb.append("<row r=\"2\">")
          .append(textCell("A2", table.subtitle != null ? table.subtitle : "", StyleSubtitle)).append("</row>");

        sb.append("<row r=\"3\">")
          .append(textCell("A3", stamp(layout), StyleSubtitle)).append("</row>");

        /*--- 見出し ---*/
        sb.append("<row r=\"").append(headerRow).append("\" ht=\"22\" customHeight=\"1\">");
        for (var i = 0; i < cols.size(); i++)
            sb.append(textCell(colName(i + 1) + headerRow, cols.get(i).effectiveCaption(), StyleHeader));
        sb.append("</row>");

        /*--- 明細 ---*/
        var r = firstData;
        for (var row : table.rows) {
            sb.append("<row r=\"").append(r).append("\">");
            for (var i = 0; i < cols.size(); i++) {
                var value = i < row.length ? row[i] : null;
                sb.append(cell(colName(i + 1) + r, value, cols.get(i), false));
            }
            sb.append("</row>");
            r++;
        }

        /*--- 合計 ---*/
        var totalRow = layout.showTotalRow ? table.buildTotalRow() : null;
        if (totalRow != null) {
            sb.append("<row r=\"").append(r).append("\">");
            for (var i = 0; i < cols.size(); i++) {
                var cellRef = colName(i + 1) + r;
                if (i == 0 && totalRow[i] == null) {
                    sb.append(textCell(cellRef, "合計", StyleTotalText));
                    continue;
                }
                sb.append(cell(cellRef, totalRow[i], cols.get(i), true));
            }
            sb.append("</row>");
            lastRow = r;
        }

        sb.append("</sheetData>");

        /*--- 絞り込み ---*/
        if (!table.rows.isEmpty()) {
            sb.append("<autoFilter ref=\"A").append(headerRow).append(':')
              .append(colName(lastCol)).append(lastRow).append("\"/>");
        }

        /*--- 印刷の設定。Excel から刷っても、この画面から刷ったときと揃う ---*/
        sb.append("<printOptions horizontalCentered=\"0\"/>");
        sb.append("<pageMargins")
          .append(" left=\"").append(inch(layout.marginLeftMm)).append('"')
          .append(" right=\"").append(inch(layout.marginRightMm)).append('"')
          .append(" top=\"").append(inch(layout.marginTopMm)).append('"')
          .append(" bottom=\"").append(inch(layout.marginBottomMm)).append('"')
          .append(" header=\"0.3\" footer=\"0.3\"/>");
        sb.append("<pageSetup paperSize=\"").append(excelPaperCode(layout.paperSize))
          .append("\" orientation=\"").append(layout.isLandscape() ? "landscape" : "portrait")
          .append("\" fitToWidth=\"1\" fitToHeight=\"0\"/>");

        sb.append("</worksheet>");
        return sb.toString();
    }

    private static String stamp(ReportLayout layout) {
        var parts = new ArrayList<String>();
        if (layout.headerText != null && !layout.headerText.isBlank()) parts.add(layout.headerText);
        if (layout.showPrintedAt) parts.add("出力 " + Fmt.d(LocalDateTime.now(), "yyyy/MM/dd HH:mm"));
        return String.join("　", parts);
    }

    /** Excel の用紙番号。知らない用紙なら A4 にする。 */
    public static int excelPaperCode(String paper) {
        if (paper == null) return 9;
        return switch (paper) {
            case "A3" -> 8;
            case "A4" -> 9;
            case "A5" -> 11;
            case "B4" -> 12;
            case "B5" -> 13;
            case "LETTER" -> 1;
            default -> 9;
        };
    }

    private static String inch(int mm) {
        var f = new DecimalFormat("0.###", DecimalFormatSymbols.getInstance(Locale.ROOT));
        f.setRoundingMode(RoundingMode.HALF_UP);
        return f.format(BigDecimal.valueOf(mm / 25.4));
    }

    /*================================================================
     * セル
     *==============================================================*/

    private static String textCell(String reference, String text, int style) {
        return text == null || text.isEmpty()
                ? "<c r=\"" + reference + "\" s=\"" + style + "\"/>"
                : "<c r=\"" + reference + "\" s=\"" + style + "\" t=\"inlineStr\"><is><t xml:space=\"preserve\">" + escape(text) + "</t></is></c>";
    }

    private static String cell(String reference, Object value, ReportLayoutColumn col, boolean total) {
        if (value == null) return "<c r=\"" + reference + "\" s=\"" + styleFor(col, total) + "\"/>";

        var fmt = col.valueFormat == null ? "" : col.valueFormat;
        switch (fmt) {
            case ValueFormats.Money:
            case ValueFormats.Number:
            case ValueFormats.Percent: {
                var number = new BigDecimal[1];
                if (ReportTable.tryDecimal(value, number)) {
                    return "<c r=\"" + reference + "\" s=\"" + styleFor(col, total) + "\"><v>"
                            + number[0].toPlainString() + "</v></c>";
                }
                /* 数字として読めないものは、そのまま文字で置く (「−」などが入ることがある) */
                return textCell(reference, toText(value), total ? StyleTotalText : StyleText);
            }

            case ValueFormats.Date: {
                var date = new LocalDateTime[1];
                if (tryDate(value, date)) {
                    var f = new DecimalFormat("0.####", DecimalFormatSymbols.getInstance(Locale.ROOT));
                    f.setRoundingMode(RoundingMode.HALF_UP);
                    return "<c r=\"" + reference + "\" s=\"" + styleFor(col, total) + "\"><v>"
                            + f.format(BigDecimal.valueOf(toOADate(date[0]))) + "</v></c>";
                }
                return textCell(reference, toText(value), total ? StyleTotalText : StyleText);
            }

            default:
                return textCell(reference, toText(value), total ? StyleTotalText : StyleText);
        }
    }

    private static int styleFor(ReportLayoutColumn col, boolean total) {
        var fmt = col.valueFormat == null ? "" : col.valueFormat;
        return switch (fmt) {
            case ValueFormats.Money -> total ? StyleTotalMoney : StyleMoney;
            case ValueFormats.Number -> total ? StyleTotalNumber : StyleNumber;
            case ValueFormats.Percent -> total ? StyleTotalNumber : StylePercent;
            case ValueFormats.Date -> total ? StyleTotalText : StyleDate;
            default -> total ? StyleTotalText : StyleText;
        };
    }

    /** C# の DateTime.ToOADate (1899/12/30 からの日数。時刻は小数部。それより前の日付は「日数は負・時刻は足し込まず引く」)。 */
    static double toOADate(LocalDateTime d) {
        long days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.of(1899, 12, 30), d.toLocalDate());
        double frac = (d.toLocalTime().toNanoOfDay() / 1_000_000L) / 86_400_000.0;
        return days < 0 ? days - frac : days + frac;
    }

    private static final DateTimeFormatter[] DateFormats = {
        DateTimeFormatter.ofPattern("y/M/d H:m:s"),
        DateTimeFormatter.ofPattern("y/M/d H:m"),
        DateTimeFormatter.ofPattern("y-M-d H:m:s"),
        DateTimeFormatter.ofPattern("y-M-d'T'H:m:s"),
        DateTimeFormatter.ofPattern("y-M-d H:m"),
    };

    private static final DateTimeFormatter[] DateOnlyFormats = {
        DateTimeFormatter.ofPattern("y/M/d"),
        DateTimeFormatter.ofPattern("y-M-d"),
        DateTimeFormatter.ofPattern("y年M月d日"),
    };

    /**
     * 日付として読めるか (C# の TryDate と同じ。結果は result[0] に入る)。
     * LocalDate / LocalDateTime / java.util.Date と、ja-JP で読める文字列 (2026/09/30 など) を受け付ける。
     */
    public static boolean tryDate(Object value, LocalDateTime[] result) {
        if (value instanceof LocalDateTime d) {
            result[0] = d;
            return true;
        }
        if (value instanceof LocalDate d) {
            result[0] = d.atStartOfDay();
            return true;
        }
        if (value instanceof java.sql.Timestamp ts) {
            result[0] = ts.toLocalDateTime();
            return true;
        }
        if (value instanceof java.util.Date d) {
            result[0] = LocalDateTime.ofInstant(d.toInstant(), ZoneId.systemDefault());
            return true;
        }
        if (value == null) {
            result[0] = null;
            return false;
        }
        var s = value.toString().strip();
        for (var f : DateFormats) {
            try {
                result[0] = LocalDateTime.parse(s, f);
                return true;
            } catch (DateTimeParseException ignored) { }
        }
        for (var f : DateOnlyFormats) {
            try {
                result[0] = LocalDate.parse(s, f).atTime(LocalTime.MIDNIGHT);
                return true;
            } catch (DateTimeParseException ignored) { }
        }
        result[0] = null;
        return false;
    }

    /**
     * 値を文字にする (C# の value.ToString() にあたる)。
     * decimal は指数表記にしない。日時は ja-JP の既定 (yyyy/MM/dd H:mm:ss)。
     */
    public static String toText(Object value) {
        if (value == null) return "";
        if (value instanceof BigDecimal b) return b.toPlainString();
        if (value instanceof LocalDateTime d) return Fmt.general(d);
        if (value instanceof LocalDate d) return Fmt.general(d.atStartOfDay());
        if (value instanceof Boolean b) return b ? "True" : "False";
        return value.toString();
    }

    /** 1 → A、27 → AA。 */
    public static String colName(int index) {
        var name = "";
        while (index > 0) {
            var rem = (index - 1) % 26;
            name = (char) ('A' + rem) + name;
            index = (index - 1) / 26;
        }
        return name;
    }

    public static String escape(String s) {
        var sb = new StringBuilder(s.length());
        for (var c : s.toCharArray()) {
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> {
                    /* XML に入れられない制御文字は落とす。
                       貼り付けで紛れ込むことがあり、そのままだと開けないファイルになる */
                    if (c < 0x20 && c != '\t' && c != '\n' && c != '\r') break;
                    sb.append(c);
                }
            }
        }
        return sb.toString();
    }
}
