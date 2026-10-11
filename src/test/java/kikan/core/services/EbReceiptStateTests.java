package kikan.core.services;

import kikan.core.models.EbCodes;
import kikan.core.models.EbLine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 入金伝票を作ったあとの状態の検証 (C# 版 EbTests.cs の EbReceiptStateTests)。
 *
 * 入金は外部キーで行に結び付くため、入金の画面から消そうとすると止まる。
 * EB の画面から取り消すと結び付きが外れ、行は「確定」に戻って作り直せる。
 */
class EbReceiptStateTests {

    private static EbLine line(String status, Integer receiptId) {
        var l = new EbLine();
        l.matchStatus = status;
        l.receiptId = receiptId;
        l.partnerCode = "P001";
        l.amount = new BigDecimal("100000");
        return l;
    }

    @Test
    void 入金を作った行は_もう作れない() {
        assertFalse(line(EbCodes.MatchDone, 10).canCreateReceipt());
        assertEquals("入金済", line(EbCodes.MatchDone, 10).matchStatusName());
    }

    @Test
    void 入金を取り消した行は_確定に戻って作り直せる() {
        /* 外部キーが ON DELETE SET NULL なので、入金を消すと結び付きだけ外れる。
           「入金済なのに伝票が無い」という見え方にならないよう、確定として扱う。 */
        var l = line(EbCodes.MatchDone, null);

        assertTrue(l.canCreateReceipt());
        assertEquals("確定", l.matchStatusName());
    }

    @Test
    void 不明と対象外の行は_入金を作れない() {
        assertFalse(line(EbCodes.MatchUnknown, null).canCreateReceipt());
        assertFalse(line(EbCodes.MatchIgnored, null).canCreateReceipt());
    }

    @Test
    void 取引先が決まっていない行は_入金を作れない() {
        var l = line(EbCodes.MatchAuto, null);
        l.partnerCode = null;

        assertFalse(l.canCreateReceipt());
    }

    @Test
    void 金額が0の行は_入金を作れない() {
        var l = line(EbCodes.MatchAuto, null);
        l.amount = BigDecimal.ZERO;

        assertFalse(l.canCreateReceipt());
    }
}
