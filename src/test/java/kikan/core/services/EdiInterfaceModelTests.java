package kikan.core.services;

import kikan.core.models.EdiCodes;
import kikan.core.models.EdiField;
import kikan.core.models.EdiInterface;
import kikan.core.models.EdiJobLog;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 連携定義のモデル (C# 版 EdiTests.cs の EdiInterfaceModelTests)。 */
class EdiInterfaceModelTests {

    private static EdiInterface def(String direction, String source, String dataType) {
        var d = new EdiInterface();
        d.direction = direction;
        d.sourceType = source;
        d.dataType = dataType;
        return d;
    }

    @Test
    void 実装済みの取得方法とデータ種別だけ実行できる() {
        var ok = def(EdiCodes.Inbound, EdiCodes.SourceLocalFolder, EdiCodes.DataPurchaseOrder);
        assertNull(ok.unsupported());

        var ftp = def(EdiCodes.Inbound, EdiCodes.SourceSftp, EdiCodes.DataPurchaseOrder);
        assertTrue(ftp.unsupported().contains("拡張枠"));

        var outbound = def(EdiCodes.Outbound, EdiCodes.SourceLocalFolder, EdiCodes.DataPurchaseOrder);
        assertTrue(outbound.unsupported().contains("送信"));
    }

    @Test
    void 区切り文字は形式と設定から決まる() {
        var csv = new EdiInterface();
        csv.fileFormat = EdiCodes.FormatCsv;
        assertEquals(',', csv.effectiveDelimiter());
        var tsv = new EdiInterface();
        tsv.fileFormat = EdiCodes.FormatTsv;
        assertEquals('\t', tsv.effectiveDelimiter());
        var pipe = new EdiInterface();
        pipe.fileFormat = EdiCodes.FormatCsv;
        pipe.delimiter = "|";
        assertEquals('|', pipe.effectiveDelimiter());
        assertEquals('"', new EdiInterface().effectiveQuote());
        var q = new EdiInterface();
        q.quoteChar = "'";
        assertEquals('\'', q.effectiveQuote());
    }

    @Test
    void 通知先はカンマでもセミコロンでも区切れる() {
        var def = new EdiInterface();
        def.notifyEmail = "a@example.com, b@example.com; c@example.com";
        assertEquals(List.of("a@example.com", "b@example.com", "c@example.com"), def.notifyAddresses());
        assertTrue(new EdiInterface().notifyAddresses().isEmpty());
    }

    @Test
    void データ種別ごとの必須の取り込み先が決まっている() {
        var order = EdiCodes.Target.forDataType(EdiCodes.DataPurchaseOrder).stream()
                .filter(EdiCodes.Target.Entry::required).map(EdiCodes.Target.Entry::field).toList();
        assertTrue(order.contains(EdiCodes.Target.ExternalNo));
        assertTrue(order.contains(EdiCodes.Target.PartnerCode));
        assertTrue(order.contains(EdiCodes.Target.ItemName));
        assertTrue(order.contains(EdiCodes.Target.UnitPrice));

        var receipt = EdiCodes.Target.forDataType(EdiCodes.DataOrderReceipt).stream()
                .filter(EdiCodes.Target.Entry::required).map(EdiCodes.Target.Entry::field).toList();
        assertEquals(List.of(EdiCodes.Target.OrderNo, EdiCodes.Target.ReceivedDate), receipt);
    }

    @Test
    void 項目の位置を表示できる() {
        var a = new EdiField();
        a.columnIndex = 2;
        assertEquals("3 列目", a.positionText());
        var b = new EdiField();
        b.startPos = 21;
        b.fieldLength = 8;
        assertEquals("21 文字目から 8 文字", b.positionText());
        assertEquals("", new EdiField().positionText());
    }

    @Test
    void 実行結果の判定に使う状態を返す() {
        var f = new EdiJobLog();
        f.status = EdiCodes.StatusFailed;
        assertTrue(f.isFailure());
        var p = new EdiJobLog();
        p.status = EdiCodes.StatusPartial;
        assertTrue(p.isFailure());
        var s = new EdiJobLog();
        s.status = EdiCodes.StatusSuccess;
        assertFalse(s.isFailure());
    }
}
