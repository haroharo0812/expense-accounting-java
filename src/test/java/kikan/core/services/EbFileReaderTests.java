package kikan.core.services;

import kikan.core.models.EbCodes;
import kikan.core.models.EbField;
import kikan.core.models.EbFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** ファイルの読み取りの検証 (C# 版 EbTests.cs の EbFileReaderTests)。 */
class EbFileReaderTests {

    private static EbField field(String recordType, String name, String target, Integer start, Integer length,
                                 Integer column, String dataType) {
        var f = new EbField();
        f.recordType = recordType;
        f.fieldName = name;
        f.targetField = target;
        f.startPos = start;
        f.fieldLength = length;
        f.columnIndex = column;
        if (dataType != null) f.dataType = dataType;
        return f;
    }

    private static EbFormat fixedFormat() {
        var format = new EbFormat();
        format.formatCode = "T";
        format.fileFormat = EbCodes.FormatFixed;
        format.fileEncoding = "SHIFT_JIS";
        format.lengthUnit = EbCodes.UnitByte;
        format.recordTypePos = 1;
        format.recordTypeLen = 1;
        format.dataRecordValue = "2";
        format.headerRecordValue = "1";
        format.dateFormat = "yyMMdd";

        format.fields.addAll(List.of(
                field(EbCodes.RecordHeader, "口座番号", EbCodes.SelfAccountNo, 2, 7, null, null),
                field(EbCodes.RecordData, "勘定日", EbCodes.ValueDate, 2, 6, null, EbCodes.TypeDate),
                field(EbCodes.RecordData, "入払区分", EbCodes.InOut, 8, 1, null, null),
                field(EbCodes.RecordData, "金額", EbCodes.Amount, 9, 10, null, EbCodes.TypeAmount),
                field(EbCodes.RecordData, "依頼人名", EbCodes.PayerName, 19, 20, null, EbCodes.TypeKana)));

        return format;
    }

    private static EbFormat csvFormat() {
        var format = new EbFormat();
        format.formatCode = "C";
        format.fileFormat = EbCodes.FormatCsv;
        format.fileEncoding = "UTF-8";
        format.lengthUnit = EbCodes.UnitChar;
        format.hasHeaderLine = true;
        format.dateFormat = "yyyy/MM/dd";

        format.fields.addAll(List.of(
                field(EbCodes.RecordData, "日付", EbCodes.ValueDate, null, null, 0, EbCodes.TypeDate),
                field(EbCodes.RecordData, "区分", EbCodes.InOut, null, null, 1, null),
                field(EbCodes.RecordData, "金額", EbCodes.Amount, null, null, 2, EbCodes.TypeAmount),
                field(EbCodes.RecordData, "依頼人", EbCodes.PayerName, null, null, 3, EbCodes.TypeKana)));

        return format;
    }

    private static String padRight(String s, int n) {
        return s.length() >= n ? s : s + " ".repeat(n - s.length());
    }

    private static String padLeft(String s, int n, char c) {
        return s.length() >= n ? s : String.valueOf(c).repeat(n - s.length()) + s;
    }

    /** 明細行を組み立てる。桁を手で数えると必ずどこかずれるため。 */
    private static String dataLine(String date, String inOut, long amount, String payer, String remarks) {
        return "2" + date + inOut + padLeft(String.valueOf(amount), 10, '0')
                + padRight(payer, 20) + padRight(remarks, 8);
    }

    private static String dataLine(String date, String inOut, long amount, String payer) {
        return dataLine(date, inOut, amount, payer, "");
    }

    @Test
    void レコード区分で_ヘッダーと明細とその他を見分ける() {
        var lines = new String[] {
            "11234567",                                   // ヘッダー
            dataLine("260401", "1", 1234, "ﾔﾏﾀﾞｼｮｳｼﾞ"),   // 明細
            "8000000000",                                 // トレーラ
            "9         ",                                 // エンド
        };

        var result = EbFileReader.read(lines, fixedFormat());

        assertNotNull(result.header);
        assertEquals("1234567", result.header.text(EbCodes.SelfAccountNo));
        assertEquals(1, result.records.size());
        assertEquals(2, result.skippedCount);
    }

    @Test
    void 固定長の桁を_正しく切り出す() {
        var lines = new String[] { dataLine("260401", "1", 1234, "ﾔﾏﾀﾞｼｮｳｼﾞ") };
        var records = EbFileReader.read(lines, fixedFormat()).records;
        assertEquals(1, records.size());
        var rec = records.get(0);

        assertEquals(LocalDate.of(2026, 4, 1), rec.date(EbCodes.ValueDate));
        assertEquals("1", rec.text(EbCodes.InOut));
        assertEquals(0, new BigDecimal("1234").compareTo(rec.money(EbCodes.Amount)));
        assertEquals("ﾔﾏﾀﾞｼｮｳｼﾞ", rec.text(EbCodes.PayerName));
    }

    @Test
    void バイトで数える設定なら_全角が混じっても桁がずれない() {
        /* 全銀の桁はバイトで決まっている。文字数で切ると、
           摘要に全角が入ったとたんに後ろの項目が全部ずれる。 */
        var format = fixedFormat();
        format.fields.add(field(EbCodes.RecordData, "摘要", EbCodes.Remarks, 39, 8, null, null));

        /* 依頼人名の欄に全角を 2 文字 (= 4 バイト) 入れる。
           文字数で切ると、ここで 2 桁ずれて摘要が読めなくなる。 */
        var line = "2" + "260401" + "1" + "0000001234"
                + "全角ﾔﾏﾀﾞｼｮｳｼﾞ" + " ".repeat(20 - 4 - 9)
                + "ﾃｷﾖｳ    ";

        var records = EbFileReader.read(new String[] { line }, format).records;
        assertEquals(1, records.size());

        assertEquals("ﾃｷﾖｳ", records.get(0).text(EbCodes.Remarks));
    }

    @Test
    void CSVは_見出し行を読み飛ばす() {
        var lines = new String[] {
            "日付,区分,金額,依頼人",
            "2026/04/01,1,123456,ｶ)ﾔﾏﾀﾞｼｮｳｼﾞ",
        };

        var records = EbFileReader.read(lines, csvFormat()).records;

        assertEquals(1, records.size());
        assertEquals(0, new BigDecimal("123456").compareTo(records.get(0).money(EbCodes.Amount)));
        assertEquals("ｶ)ﾔﾏﾀﾞｼｮｳｼﾞ", records.get(0).text(EbCodes.PayerName));
    }

    @Test
    void 囲み文字の中の区切りは_分けない() {
        var values = EbFileReader.splitDelimited("a,\"b,c\",d", ",", '"');
        assertEquals(List.of("a", "b,c", "d"), values);
    }

    @Test
    void 囲みの中の囲み文字は_2つ並べて表す() {
        var values = EbFileReader.splitDelimited("\"a\"\"b\",c", ",", '"');
        assertEquals(List.of("a\"b", "c"), values);
    }

    @ParameterizedTest
    @CsvSource({
        "260401, yyMMdd, 80, 2026",
        "990401, yyMMdd, 80, 1999",   // 基準 80 より大きいので 1900 年代
        "790401, yyMMdd, 80, 2079",
        "20260401, yyyyMMdd, 80, 2026",
    })
    void 年2桁は_基準で世紀を決める(String raw, String pattern, int pivot, int expectedYear) {
        var date = EbFileReader.parseDate(raw, pattern, pivot);

        assertNotNull(date);
        assertEquals(expectedYear, date.getYear());
    }

    @Test
    void 書式が違っても_よくある形なら読める() {
        // 銀行ごとの細かな違いで取り込めない、という事態を避ける
        assertNotNull(EbFileReader.parseDate("2026/04/01", "yyMMdd", 80));
        assertNotNull(EbFileReader.parseDate("2026-04-01", "yyMMdd", 80));
        assertNull(EbFileReader.parseDate("ではない", "yyMMdd", 80));
    }

    @Test
    void 必須の項目が空なら_注記を残す() {
        var format = csvFormat();
        format.fields.stream().filter(f -> EbCodes.Amount.equals(f.targetField)).findFirst().orElseThrow().isRequired = true;

        var records = EbFileReader.read(new String[] { "見出し", "2026/04/01,1,,ﾔﾏﾀﾞ" }, format).records;
        assertEquals(1, records.size());

        assertFalse(records.get(0).errors.isEmpty());
    }

    @Test
    void 読み飛ばしの指定が効く() {
        var format = csvFormat();
        format.hasHeaderLine = false;
        format.skipLines = 2;
        format.skipFooterLines = 1;

        var lines = new String[] {
            "捨てる1", "捨てる2",
            "2026/04/01,1,100,ｱ", "2026/04/02,1,200,ｲ",
            "捨てる3",
        };

        var records = EbFileReader.read(lines, format).records;
        assertEquals(2, records.size());
    }
}
