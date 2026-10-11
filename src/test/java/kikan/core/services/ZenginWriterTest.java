package kikan.core.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** C# 版 ZenginWriterTests の移植。 */
class ZenginWriterTest {

    static ZenginHeader sampleHeader() {
        var h = new ZenginHeader();
        h.requestorCode = "1234567890";
        h.requestorName = "ｻﾝﾌﾟﾙｸｳﾁｮｳｾﾂﾋﾞ(ｶ";
        h.transferDate = LocalDate.of(2026, 9, 25);
        h.bankCode = "0001";
        h.bankName = "ﾐｽﾞﾎ";
        h.branchCode = "001";
        h.branchName = "ﾎﾝﾃﾝ";
        h.accountType = "1";
        h.accountNo = "1234567";
        return h;
    }

    static ZenginRecord sampleRecord() {
        var r = new ZenginRecord();
        r.bankCode = "0005";
        r.bankName = "ﾐﾂｲｽﾐﾄﾓ";
        r.branchCode = "123";
        r.branchName = "ｼﾌﾞﾔ";
        r.accountType = "1";
        r.accountNo = "2000002";
        r.payeeName = "ﾔﾏﾀﾞ ｲﾁﾛｳ";
        r.amount = new BigDecimal("9320");
        r.customerCode1 = "PAY-202609-0001";
        return r;
    }

    static List<String> buildLines(int recordCount) {
        var records = new ArrayList<ZenginRecord>();
        for (int i = 0; i < recordCount; i++) records.add(sampleRecord());
        var text = ZenginWriter.build(sampleHeader(), records);
        return Arrays.stream(text.split("\r\n")).filter(s -> !s.isEmpty()).toList();
    }

    static List<String> buildLines() {
        return buildLines(1);
    }

    @Test
    void 全レコードが120バイト固定長になる() {
        var lines = buildLines(3);
        var sjis = ZenginWriter.shiftJis();

        assertEquals(6, lines.size());   // ヘッダ + データ3 + トレーラ + エンド
        for (var line : lines) {
            assertEquals(120, line.getBytes(sjis).length);
        }
    }

    @Test
    void レコード区分が仕様どおりに並ぶ() {
        var lines = buildLines(2);

        assertEquals('1', lines.get(0).charAt(0));   // ヘッダ
        assertEquals('2', lines.get(1).charAt(0));   // データ
        assertEquals('2', lines.get(2).charAt(0));
        assertEquals('8', lines.get(3).charAt(0));   // トレーラ
        assertEquals('9', lines.get(4).charAt(0));   // エンド
    }

    @Test
    void ヘッダに種別コード21と取組日が入る() {
        var header = buildLines().get(0);

        assertEquals("21", header.substring(1, 3));
        assertEquals("0", header.substring(3, 4));
        assertEquals("1234567890", header.substring(4, 14));
        assertEquals("0925", header.substring(54, 58));   // 取組日 MMDD
    }

    @Test
    void データレコードの金額は右詰めゼロ埋め10桁になる() {
        var data = buildLines().get(1);

        assertEquals("0005", data.substring(1, 5));
        assertEquals("123", data.substring(20, 23));
        assertEquals("2000002", data.substring(43, 50));
        assertEquals("0000009320", data.substring(80, 90));
    }

    @Test
    void トレーラに件数と合計金額が入る() {
        var lines = buildLines(3);
        var trailer = lines.get(lines.size() - 2);

        assertEquals("000003", trailer.substring(1, 7));
        assertEquals("000000027960", trailer.substring(7, 19));   // 9320 * 3
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', ignoreLeadingAndTrailingWhitespace = false, value = {
        "ヤマダ|ﾔﾏﾀﾞ",
        "カブシキガイシャ|ｶﾌﾞｼｷｶﾞｲｼﾔ",   // 拗音は大文字に変換する
        "やまだ|ﾔﾏﾀﾞ",
        "ヴィラ|ｳﾞｲﾗ",
        "ａｂｃ|ABC",
        "株式会社|'    '",          // 変換できない漢字は空白
        "ﾀﾅｶ ｼﾞﾛｳ|ﾀﾅｶ ｼﾞﾛｳ",
    })
    void 全角カナや小書き文字を全銀で使える文字に変換する(String input, String expected) {
        assertEquals(expected, ZenginWriter.toHalfWidthKana(input));
    }

    @ParameterizedTest
    @CsvSource({
        "キャッシュ, ｷﾔﾂｼﾕ",
        "ジョウホウ, ｼﾞﾖｳﾎｳ",
        "ファイル, ﾌｱｲﾙ",
    })
    void 拗音促音は全銀の慣行にあわせて大文字に変換する(String input, String expected) {
        assertEquals(expected, ZenginWriter.toHalfWidthKana(input));
    }

    @Test
    void カナ項目は指定桁で切り詰め左詰めされる() {
        var s = ZenginWriter.kana("ヤマダイチロウ", 10);

        assertEquals(10, s.length());
        assertTrue(s.startsWith("ﾔﾏﾀﾞ"));
        assertTrue(s.endsWith(" "));
    }

    @Test
    void ファイルはShiftJISで書き出される() throws Exception {
        var path = Path.of(System.getProperty("java.io.tmpdir"), "zengin_test_" + UUID.randomUUID().toString().replace("-", "") + ".txt");
        try {
            ZenginWriter.writeFile(path.toString(), sampleHeader(), List.of(sampleRecord()));

            var bytes = Files.readAllBytes(path);
            assertEquals((120 + 2) * 4, bytes.length);   // 4レコード × (120 + CRLF)

            var text = new String(bytes, ZenginWriter.shiftJis());
            assertTrue(text.startsWith("121"));
        } finally {
            Files.deleteIfExists(path);
        }
    }
}
