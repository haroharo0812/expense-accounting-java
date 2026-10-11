package kikan.core.services;

import kikan.core.models.Codes;
import kikan.core.models.OpeningCheckResult;
import kikan.core.models.OpeningCheckRow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 導入残高の検算の検証 (C# 版 OpeningTests.cs の OpeningCheckTests)。
 *
 * 移行の失敗は、たいてい「合計は合っているが中身が合っていない」で起きる。
 * 売掛金 1,000 万円と入れたのに取引先別の合計が 980 万円なら、
 * 20 万円ぶんは誰にも請求できない。ここで気づけるかどうかを押さえる。
 */
class OpeningCheckTests {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static OpeningCheckRow row(String section, String account, String accountAmount, String detailAmount) {
        var r = new OpeningCheckRow();
        r.section = section;
        r.accountCode = account;
        r.accountName = account;
        r.accountAmount = d(accountAmount);
        r.detailAmount = d(detailAmount);
        r.detailCount = 1;
        return r;
    }

    @Test
    void 科目残高と補助明細が同じなら_一致とする() {
        var row = row(Codes.OpeningAr, "1140", "10000000", "10000000");

        assertEquals(0, row.diff().signum());
        assertTrue(row.isMatched(BigDecimal.ZERO));
    }

    @Test
    void 差があれば_一致していないとする() {
        var row = row(Codes.OpeningAr, "1140", "10000000", "9800000");

        assertEquals(0, d("200000").compareTo(row.diff()));
        assertFalse(row.isMatched(BigDecimal.ZERO));
    }

    @Test
    void 許容差の中なら_一致として扱う() {
        // 前のシステムと端数処理が違うと 1 円ずれる。
        // 1 円を追い続けて移行が止まるほうが困るので、許容差を持てるようにしてある
        var row = row(Codes.OpeningAp, "2110", "5000001", "5000000");

        assertTrue(row.isMatched(BigDecimal.ONE));
        assertFalse(row.isMatched(BigDecimal.ZERO));
    }

    @Test
    void 許容差はマイナス側にも効く() {
        var row = row(Codes.OpeningAp, "2110", "4999999", "5000000");

        assertEquals(0, d("-1").compareTo(row.diff()));
        assertTrue(row.isMatched(BigDecimal.ONE));
    }

    @Test
    void 貸借が合っていないと_確定できない() {
        var result = new OpeningCheckResult();
        result.totalDebit = d("100000000");
        result.totalCredit = d("99000000");

        assertFalse(result.isBalanced());
        assertFalse(result.canFix());
        assertTrue(result.summary().contains("1,000,000"));
    }

    @Test
    void 貸借が合っていても_補助明細が合わなければ確定できない() {
        var result = new OpeningCheckResult();
        result.strict = true;
        result.totalDebit = d("100000000");
        result.totalCredit = d("100000000");
        result.rows.add(row(Codes.OpeningAr, "1140", "10000000", "9800000"));

        assertTrue(result.isBalanced());
        assertEquals(1, result.mismatched().size());
        assertFalse(result.canFix());
    }

    @Test
    void 注意だけにする設定なら_合わなくても確定できる() {
        var result = new OpeningCheckResult();
        result.strict = false;
        result.totalDebit = d("100000000");
        result.totalCredit = d("100000000");
        result.rows.add(row(Codes.OpeningAr, "1140", "10000000", "9800000"));

        assertTrue(result.canFix());
        assertEquals(1, result.mismatched().size());
    }

    @Test
    void すべて合っていれば_そう伝える() {
        var result = new OpeningCheckResult();
        result.totalDebit = BigDecimal.ONE;
        result.totalCredit = BigDecimal.ONE;
        result.rows.add(row(Codes.OpeningAr, "1140", "100", "100"));

        assertTrue(result.canFix());
        assertEquals("貸借も補助明細も一致しています。", result.summary());
    }
}
