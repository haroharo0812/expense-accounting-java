package kikan.core.services;

import kikan.core.models.EdiCodes;
import kikan.core.models.EdiField;
import kikan.core.models.EdiInterface;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** EDI ファイルの読み取り (C# 版 EdiTests.cs の EdiFileReaderTests)。 */
class EdiFileReaderTests {

    private record F(String target, int col, String type, String format) { }

    private static EdiInterface csvDef(F... fields) {
        var def = new EdiInterface();
        def.interfaceCode = "TEST";
        def.fileFormat = EdiCodes.FormatCsv;
        def.fileEncoding = EdiCodes.EncodingUtf8;
        def.hasHeaderLine = true;
        def.dataType = EdiCodes.DataPurchaseOrder;

        var no = 1;
        for (var f : fields) {
            var x = new EdiField();
            x.fieldNo = no;
            x.displayOrder = no;
            x.fieldName = f.target();
            x.targetField = f.target();
            x.columnIndex = f.col();
            x.dataType = f.type();
            x.fieldFormat = f.format();
            def.fields.add(x);
            no++;
        }
        return def;
    }

    private static String writeTemp(String content, Charset encoding) throws IOException {
        var path = Path.of(System.getProperty("java.io.tmpdir"), "edi_" + UUID.randomUUID().toString().replace("-", "") + ".csv");
        Files.write(path, content.getBytes(encoding));
        return path.toString();
    }

    private static String writeTemp(String content) throws IOException {
        return writeTemp(content, StandardCharsets.UTF_8);
    }

    private static void delete(String path) throws IOException {
        Files.deleteIfExists(Path.of(path));
    }

    private static EdiRecord single(List<EdiRecord> list) {
        assertEquals(1, list.size());
        return list.get(0);
    }

    /*================================================================
     * 区切りの解釈
     *==============================================================*/

    @Test
    void 単純なカンマ区切りを分割する() {
        assertEquals(List.of("A", "B", "C"), EdiFileReader.splitDelimited("A,B,C", ',', '"'));
    }

    @Test
    void 囲み文字の中の区切り文字は分割しない() {
        assertEquals(List.of("A", "B,C", "D"), EdiFileReader.splitDelimited("A,\"B,C\",D", ',', '"'));
    }

    @Test
    void 二重にした囲み文字は1文字として扱う() {
        assertEquals(List.of("A", "B\"C"), EdiFileReader.splitDelimited("A,\"B\"\"C\"", ',', '"'));
    }

    @Test
    void 空の項目も列として残す() {
        assertEquals(List.of("A", "", "C"), EdiFileReader.splitDelimited("A,,C", ',', '"'));
    }

    @Test
    void タブ区切りも扱える() {
        assertEquals(List.of("A", "B", "C"), EdiFileReader.splitDelimited("A\tB\tC", '\t', '"'));
    }

    /*================================================================
     * 読み取り
     *==============================================================*/

    @Test
    void 見出し行を読み飛ばして本体だけを取り出す() throws IOException {
        var def = csvDef(new F(EdiCodes.Target.ExternalNo, 0, EdiCodes.TypeString, null));
        var path = writeTemp("伝票番号\nA001\nA002\n");
        try {
            var records = EdiFileReader.read(path, def);
            assertEquals(2, records.size());
            assertEquals("A001", records.get(0).text(EdiCodes.Target.ExternalNo));

            // 行番号はファイル内の実際の位置を指す (見出しを 1 行目とする)
            assertEquals(2, records.get(0).lineNo);
            assertEquals(3, records.get(1).lineNo);
        } finally {
            delete(path);
        }
    }

    @Test
    void 先頭と末尾の読み飛ばし行を除いて読む() throws IOException {
        var def = csvDef(new F(EdiCodes.Target.ExternalNo, 0, EdiCodes.TypeString, null));
        def.hasHeaderLine = false;
        def.skipLines = 1;
        def.skipFooterLines = 1;

        var path = writeTemp("HEADER\nA001\nA002\nTRAILER\n");
        try {
            var records = EdiFileReader.read(path, def);
            assertEquals(List.of("A001", "A002"),
                    records.stream().map(r -> r.text(EdiCodes.Target.ExternalNo)).toList());
        } finally {
            delete(path);
        }
    }

    @Test
    void 日付は設定した書式で読み取る() throws IOException {
        var def = csvDef(new F(EdiCodes.Target.OrderDate, 0, EdiCodes.TypeDate, "yyyyMMdd"));
        var path = writeTemp("日付\n20260910\n");
        try {
            var r = single(EdiFileReader.read(path, def));
            assertFalse(r.hasError());
            assertEquals(LocalDate.of(2026, 9, 10), r.date(EdiCodes.Target.OrderDate));
        } finally {
            delete(path);
        }
    }

    @Test
    void 読み取れない日付はエラーになる() throws IOException {
        var def = csvDef(new F(EdiCodes.Target.OrderDate, 0, EdiCodes.TypeDate, "yyyyMMdd"));
        var path = writeTemp("日付\nBADDATE\n");
        try {
            var r = single(EdiFileReader.read(path, def));
            assertTrue(r.hasError());
            assertTrue(r.errors.get(0).message.contains("日付として読み取れません"));
        } finally {
            delete(path);
        }
    }

    @Test
    void 曖昧な日付は実行環境の地域設定に左右されず拒否する() throws IOException {
        // 「26/09/12」は書式 yyyyMMdd にも不変カルチャの一般形式にも当てはまらない
        var def = csvDef(new F(EdiCodes.Target.OrderDate, 0, EdiCodes.TypeDate, "yyyyMMdd"));
        var path = writeTemp("日付\n26/09/12\n");
        try {
            var r = single(EdiFileReader.read(path, def));
            assertTrue(r.hasError());
        } finally {
            delete(path);
        }
    }

    @Test
    void 数値は桁区切りを外して読み取る() throws IOException {
        var def = csvDef(new F(EdiCodes.Target.UnitPrice, 0, EdiCodes.TypeAmount, null));
        var path = writeTemp("単価\n\"19,800\"\n");
        try {
            var r = single(EdiFileReader.read(path, def));
            assertFalse(r.hasError());
            assertEquals(0, new BigDecimal("19800").compareTo(r.decimal(EdiCodes.Target.UnitPrice)));
        } finally {
            delete(path);
        }
    }

    @Test
    void 数値でない値はエラーになる() throws IOException {
        var def = csvDef(new F(EdiCodes.Target.Quantity, 0, EdiCodes.TypeNumber, null));
        var path = writeTemp("数量\nたくさん\n");
        try {
            var r = single(EdiFileReader.read(path, def));
            assertTrue(r.hasError());
            assertTrue(r.errors.get(0).message.contains("数値として読み取れません"));
        } finally {
            delete(path);
        }
    }

    @Test
    void 必須項目が空ならエラーになる() throws IOException {
        var def = csvDef(new F(EdiCodes.Target.ItemName, 0, EdiCodes.TypeString, null));
        def.fields.get(0).isRequired = true;

        var path = writeTemp("品名\n\n \n");
        try {
            var records = EdiFileReader.read(path, def);
            assertTrue(records.stream().allMatch(EdiRecord::hasError));
        } finally {
            delete(path);
        }
    }

    @Test
    void 空欄は既定値で補われる() throws IOException {
        var def = csvDef(
                new F(EdiCodes.Target.ItemName, 0, EdiCodes.TypeString, null),
                new F(EdiCodes.Target.TaxCode, 1, EdiCodes.TypeString, null));
        def.fields.get(1).defaultValue = "T10";

        var path = writeTemp("品名,税区分\nテスト品,\n");
        try {
            var r = single(EdiFileReader.read(path, def));
            assertFalse(r.hasError());
            assertEquals("T10", r.text(EdiCodes.Target.TaxCode));
        } finally {
            delete(path);
        }
    }

    @Test
    void 空行は読み飛ばす() throws IOException {
        var def = csvDef(new F(EdiCodes.Target.ExternalNo, 0, EdiCodes.TypeString, null));
        var path = writeTemp("伝票番号\nA001\n\n   \nA002\n");
        try {
            var records = EdiFileReader.read(path, def);
            assertEquals(List.of("A001", "A002"),
                    records.stream().map(r -> r.text(EdiCodes.Target.ExternalNo)).toList());
        } finally {
            delete(path);
        }
    }

    @Test
    void 固定長は開始位置と文字数で切り出す() throws IOException {
        var def = new EdiInterface();
        def.fileFormat = EdiCodes.FormatFixed;
        def.fileEncoding = EdiCodes.EncodingShiftJis;
        def.dataType = EdiCodes.DataOrderReceipt;
        var f1 = new EdiField();
        f1.fieldNo = 1;
        f1.displayOrder = 1;
        f1.fieldName = "発注番号";
        f1.targetField = EdiCodes.Target.OrderNo;
        f1.startPos = 1;
        f1.fieldLength = 20;
        f1.dataType = EdiCodes.TypeString;
        def.fields.add(f1);
        var f2 = new EdiField();
        f2.fieldNo = 2;
        f2.displayOrder = 2;
        f2.fieldName = "検収日";
        f2.targetField = EdiCodes.Target.ReceivedDate;
        f2.startPos = 21;
        f2.fieldLength = 8;
        f2.dataType = EdiCodes.TypeDate;
        f2.fieldFormat = "yyyyMMdd";
        def.fields.add(f2);

        // C# の File.WriteAllLines : 行の後ろに改行 (\r\n)
        var line = String.format("%-20s", "PO-202609-0001") + "20260918";
        var path = writeTemp(line + "\r\n", EdiFileReader.resolveEncoding(EdiCodes.EncodingShiftJis));

        try {
            var r = single(EdiFileReader.read(path, def));
            assertFalse(r.hasError());
            assertEquals("PO-202609-0001", r.text(EdiCodes.Target.OrderNo));
            assertEquals(LocalDate.of(2026, 9, 18), r.date(EdiCodes.Target.ReceivedDate));
        } finally {
            delete(path);
        }
    }

    @Test
    void 行が短くても取れる範囲だけ切り出す() throws IOException {
        var def = new EdiInterface();
        def.fileFormat = EdiCodes.FormatFixed;
        def.dataType = EdiCodes.DataOrderReceipt;
        var f = new EdiField();
        f.fieldNo = 1;
        f.displayOrder = 1;
        f.fieldName = "メモ";
        f.targetField = EdiCodes.Target.ReceiptNote;
        f.startPos = 5;
        f.fieldLength = 40;
        f.dataType = EdiCodes.TypeString;
        def.fields.add(f);

        var path = writeTemp("1234ABC\r\n");
        try {
            var r = single(EdiFileReader.read(path, def));
            assertEquals("ABC", r.text(EdiCodes.Target.ReceiptNote));
        } finally {
            delete(path);
        }
    }

    @Test
    void ShiftJisのファイルを読める() throws IOException {
        var def = csvDef(new F(EdiCodes.Target.ItemName, 0, EdiCodes.TypeString, null));
        def.fileEncoding = EdiCodes.EncodingShiftJis;

        var path = writeTemp("品名\nデジタル風量計\n", EdiFileReader.resolveEncoding(EdiCodes.EncodingShiftJis));
        try {
            var r = single(EdiFileReader.read(path, def));
            assertEquals("デジタル風量計", r.text(EdiCodes.Target.ItemName));
        } finally {
            delete(path);
        }
    }

    /*--- 移植で足した確認 (C# と同じ挙動か) ---*/

    @Test
    void UTF8のBOMが付いていても読める() throws IOException {
        var def = csvDef(new F(EdiCodes.Target.ExternalNo, 0, EdiCodes.TypeString, null));
        def.hasHeaderLine = false;
        var path = writeTemp("﻿A001\r\nA002\r\n");
        try {
            var records = EdiFileReader.read(path, def);
            assertEquals(List.of("A001", "A002"),
                    records.stream().map(r -> r.text(EdiCodes.Target.ExternalNo)).toList());
        } finally {
            delete(path);
        }
    }

    @Test
    void 数値の正規化はCSharpのdecimalと同じ文字にする() throws IOException {
        var def = csvDef(new F(EdiCodes.Target.UnitPrice, 0, EdiCodes.TypeAmount, null));
        var path = writeTemp("単価\n\"1,234.50円\"\n");
        try {
            var r = single(EdiFileReader.read(path, def));
            assertFalse(r.hasError());
            assertEquals("1234.50", r.values.get(EdiCodes.Target.UnitPrice));
        } finally {
            delete(path);
        }
    }
}
