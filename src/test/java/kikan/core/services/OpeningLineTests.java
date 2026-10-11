package kikan.core.services;

import kikan.core.models.Codes;
import kikan.core.models.OpeningAccountLine;
import kikan.core.models.OpeningLotLine;
import kikan.core.models.OpeningNoteLine;
import kikan.core.models.OpeningPartnerLine;
import kikan.core.models.OpeningProjectLine;
import kikan.core.models.OpeningStockLine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/** 導入残高の明細そのものの検証 (C# 版 OpeningTests.cs の OpeningLineTests)。 */
class OpeningLineTests {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static void assertDec(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    @Test
    void 科目残高は_借方から貸方を引いた値を持つ() {
        var a = new OpeningAccountLine();
        a.debitAmount = d("1000");
        assertDec("1000", a.netAmount());

        var b = new OpeningAccountLine();
        b.creditAmount = d("800");
        assertDec("-800", b.netAmount());
    }

    @Test
    void 基準日より前の期日は_期限切れとする() {
        var line = new OpeningPartnerLine();
        line.dueDate = LocalDate.of(2026, 8, 31);

        assertTrue(line.isOverdueOn(LocalDate.of(2026, 9, 1)));
        assertFalse(line.isOverdueOn(LocalDate.of(2026, 8, 31)));
        var none = new OpeningPartnerLine();
        none.dueDate = null;
        assertFalse(none.isOverdueOn(LocalDate.now()));
    }

    @Test
    void 在庫の金額は_数量かける単価で検算できる() {
        var line = new OpeningStockLine();
        line.quantity = d("12.5");
        line.unitCost = d("3200");
        line.amount = d("40000");

        assertDec("40000", line.calculatedAmount());
    }

    @Test
    void 店舗を指定しない在庫は_本部として扱う() {
        assertEquals("本部", new OpeningStockLine().placeLabel());
        var s = new OpeningStockLine();
        s.storeCode = "S001";
        s.storeName = "本店";
        assertEquals("本店", s.placeLabel());
    }

    @Test
    void 手形は_基準日から期日までの日数を出せる() {
        var note = new OpeningNoteLine();
        note.dueDate = LocalDate.of(2026, 12, 31);

        assertEquals(91, note.daysToDue(LocalDate.of(2026, 10, 1)));
    }

    @Test
    void 工事は_原価と出来高の進みをそれぞれ出す() {
        var p = new OpeningProjectLine();
        p.contractAmount = d("100000000");
        p.budgetAmount = d("80000000");
        p.costToDate = d("40000000");
        p.progressAmount = d("45000000");
        p.billedAmount = d("30000000");

        assertDec("50.0", p.costRate());
        assertDec("45.0", p.progressRate());
        assertDec("15000000", p.unbilledAmount());
    }

    @Test
    void 原価だけ先に進んでいる工事を_見分けられる() {
        // 予算の 7 割を使っているのに出来高は 4 割 ＝ このままなら赤字になる
        var risky = new OpeningProjectLine();
        risky.contractAmount = d("100000000");
        risky.budgetAmount = d("80000000");
        risky.costToDate = d("56000000");
        risky.progressAmount = d("40000000");

        var normal = new OpeningProjectLine();
        normal.contractAmount = d("100000000");
        normal.budgetAmount = d("80000000");
        normal.costToDate = d("40000000");
        normal.progressAmount = d("48000000");

        assertTrue(risky.isCostAhead());
        assertFalse(normal.isCostAhead());
    }

    @Test
    void 金額の入っていない工事は_危険と判定しない() {
        // 受注も予算も 0 の行で「原価が先行」と出ると、意味のない注意が並ぶ
        assertFalse(new OpeningProjectLine().isCostAhead());
    }

    @Test
    void 仕掛ロットの単価は_できている数で割る() {
        var lot = new OpeningLotLine();
        lot.plannedQty = d("100");
        lot.completedQty = d("40");
        lot.materialCost = d("200000");
        lot.laborCost = d("120000");
        lot.overheadCost = d("80000");

        assertDec("400000", lot.totalCost());
        assertDec("10000", lot.unitCost());
        assertDec("40.0", lot.progressRate());
    }

    @Test
    void まだ1個もできていないロットの単価は_ゼロ割りにせずゼロ() {
        var lot = new OpeningLotLine();
        lot.plannedQty = d("100");
        lot.completedQty = BigDecimal.ZERO;
        lot.materialCost = d("200000");

        assertDec("0", lot.unitCost());
    }

    @Test
    void 補助明細の名前が_すべて付いている() {
        for (var s : new String[] { Codes.OpeningAccount, Codes.OpeningAr, Codes.OpeningAp,
                                    Codes.OpeningStock, Codes.OpeningNote,
                                    Codes.OpeningProject, Codes.OpeningLot }) {
            assertNotEquals(s, Codes.openingSectionName(s));
        }
    }
}
