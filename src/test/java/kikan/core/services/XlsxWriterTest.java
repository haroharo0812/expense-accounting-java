package kikan.core.services;

import kikan.core.models.ReportCatalog;
import kikan.core.models.ReportLayout;
import kikan.core.models.ReportTable;
import kikan.core.models.ValueFormats;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Excel ファイルの組み立ての検証 (C# 版 LayoutTests.cs の XlsxWriterTests と、
 * ReportTableTests のうち ReportFormatter の部分)。
 */
class XlsxWriterTest {

    private record Sample(ReportTable table, ReportLayout layout) { }

    private static Sample sample() {
        var layout = ReportCatalog.defaultLayout(ReportCatalog.InvoiceList);
        var table = new ReportTable();
        table.title = "請求一覧";
        table.subtitle = "2026/04/01 〜 2026/04/30";
        table.columns = layout.visibleColumns();

        var row = new Object[table.columns.size()];
        for (var i = 0; i < table.columns.size(); i++) {
            row[i] = switch (table.columns.get(i).valueFormat) {
                case ValueFormats.Money -> new BigDecimal("123456");
                case ValueFormats.Date -> LocalDate.of(2026, 4, 1);
                default -> "あ&い<う>";
            };
        }
        table.rows.add(row);
        return new Sample(table, layout);
    }

    private static Map<String, String> unzip(byte[] bytes) throws IOException {
        var result = new LinkedHashMap<String, String>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
            for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                result.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return result;
    }

    private static String sheetOf(Sample s) throws IOException {
        return unzip(XlsxWriter.toBytes(s.table(), s.layout())).get("xl/worksheets/sheet1.xml");
    }

    @Test
    void 決まった部品が_すべて入っている() throws IOException {
        var s = sample();
        var files = unzip(XlsxWriter.toBytes(s.table(), s.layout()));

        for (var name : List.of(
                "[Content_Types].xml", "_rels/.rels", "xl/workbook.xml",
                "xl/_rels/workbook.xml.rels", "xl/styles.xml", "xl/worksheets/sheet1.xml")) {
            assertTrue(files.containsKey(name), name + " が入っていない");
        }
    }

    @Test
    void 金額は_文字ではなく数で書かれる() throws IOException {
        /* ここが CSV との一番の違い。文字で入れると、
           受け取った側で並べ替えも合計もできない */
        var sheet = sheetOf(sample());

        assertTrue(sheet.contains("<v>123456</v>"));
        assertFalse(sheet.contains("<t xml:space=\"preserve\">123,456</t>"));
    }

    @Test
    void 日付は_Excelの通し番号で書かれる() throws IOException {
        var sheet = sheetOf(sample());

        // 2026/04/01 の OADate は 46113 (C# の new DateTime(2026, 4, 1).ToOADate())
        assertEquals(46113.0, XlsxWriter.toOADate(LocalDateTime.of(2026, 4, 1, 0, 0)));
        assertTrue(sheet.contains("<v>46113</v>"), sheet);
    }

    @Test
    void 記号は_XMLとして書けるように逃がす() throws IOException {
        var sheet = sheetOf(sample());

        assertTrue(sheet.contains("あ&amp;い&lt;う&gt;"));
    }

    @Test
    void 用紙と向きが_印刷の設定に入る() throws IOException {
        var s = sample();
        s.layout().paperSize = "A3";
        s.layout().orientation = "LANDSCAPE";

        var sheet = sheetOf(s);

        assertTrue(sheet.contains("paperSize=\"8\""));
        assertTrue(sheet.contains("orientation=\"landscape\""));
    }

    @Test
    void 合計を出さない設定なら_合計行を書かない() throws IOException {
        var s = sample();
        s.layout().showTotalRow = false;

        var sheet = sheetOf(s);

        assertFalse(sheet.contains("合計"));
    }

    @Test
    void 列の名前は_26列を越えても続く() {
        assertEquals("A", XlsxWriter.colName(1));
        assertEquals("Z", XlsxWriter.colName(26));
        assertEquals("AA", XlsxWriter.colName(27));
        assertEquals("AZ", XlsxWriter.colName(52));
        assertEquals("BA", XlsxWriter.colName(53));
    }

    @Test
    void シート名は_使えない文字を落として31文字までにする() {
        assertEquals("請求一覧", XlsxWriter.sheetName("請求/一覧[]"));
        assertEquals(31, XlsxWriter.sheetName("あ".repeat(40)).length());
        assertEquals("帳票", XlsxWriter.sheetName("   "));
    }

    @Test
    void 制御文字は_落とす() {
        // 貼り付けで紛れ込むと、そのままでは開けないファイルになる
        assertEquals("ab", XlsxWriter.escape("a\u0001b"));
    }

    @Test
    void 知らない用紙は_A4の番号にする() {
        assertEquals(9, XlsxWriter.excelPaperCode("A4"));
        assertEquals(9, XlsxWriter.excelPaperCode("KAMI"));
        assertEquals(1, XlsxWriter.excelPaperCode("LETTER"));
    }

    @Test
    void 明細が0件でも_ファイルは作れる() throws IOException {
        // 絞り込みの結果が空でも、様式だけ欲しいことがある
        var layout = sample().layout();
        var empty = new ReportTable();
        empty.title = "請求一覧";
        empty.columns = layout.visibleColumns();

        var files = unzip(XlsxWriter.toBytes(empty, layout));

        assertTrue(files.containsKey("xl/worksheets/sheet1.xml"));
        assertFalse(files.get("xl/worksheets/sheet1.xml").contains("<autoFilter"));
    }

    /*--- ReportFormatter (C# 版 ReportTableTests の一部) ---*/

    @Test
    void 金額は_マイナスを三角で書く() {
        assertEquals("1,234,567", ReportFormatter.text(new BigDecimal("1234567"), ValueFormats.Money));
        assertEquals("△1,000", ReportFormatter.text(new BigDecimal("-1000"), ValueFormats.Money));
        assertEquals("0", ReportFormatter.text(BigDecimal.ZERO, ValueFormats.Money));
    }

    @Test
    void 率と日付と数値も_決まった形にする() {
        assertEquals("12.5%", ReportFormatter.text(new BigDecimal("12.5"), ValueFormats.Percent));
        assertEquals("1,200", ReportFormatter.text(new BigDecimal("1200"), ValueFormats.Number));
        assertEquals("2026/09/20", ReportFormatter.text(LocalDate.of(2026, 9, 20), ValueFormats.Date));
        assertEquals("2026/09/20", ReportFormatter.text(LocalDateTime.of(2026, 9, 20, 0, 0), ValueFormats.Date));
    }

    @Test
    void 空の値は_空のまま() {
        assertEquals("", ReportFormatter.text(null, ValueFormats.Money));
        assertEquals("", ReportFormatter.text(null, ValueFormats.Text));
    }

    /**
     * Excel で開ける形か。ここでは zip と XML の整形を確かめ、
     * 見本を target/xlsx-sample.xlsx に書き出す (Excel で開く確認は手動か COM で)。
     */
    @Test
    void 各部品は整形式のXMLになっている() throws Exception {
        var s = sample();
        var out = java.nio.file.Path.of("target", "xlsx-sample.xlsx");
        java.nio.file.Files.createDirectories(out.getParent());
        XlsxWriter.write(out.toString(), s.table(), s.layout());
        var files = unzip(XlsxWriter.toBytes(s.table(), s.layout()));
        var factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        for (var e : files.entrySet()) {
            var builder = factory.newDocumentBuilder();
            assertDoesNotThrow(() -> builder.parse(new ByteArrayInputStream(e.getValue().getBytes(StandardCharsets.UTF_8))), e.getKey());
        }
    }
}
