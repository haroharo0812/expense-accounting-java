package kikan.core.services;

import kikan.core.Dec;
import kikan.core.models.Codes;
import kikan.core.models.ConsumptionTaxRow;
import kikan.core.models.ConsumptionTaxTrialBalance;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.TaxClass;
import kikan.core.models.TaxCodes;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/** C# 版 TaxReturnTests.cs (伝票単位の消費税・端数処理・消費税額試算表・簡易課税・仕訳の税計算モード)。 */
class TaxReturnTests {

    static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    static void assertDec(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, d(expected).compareTo(actual), () -> "期待 " + expected + " / 実際 " + actual);
    }

    record LineSpec(String amount, String taxCode) { }

    @Nested
    class VoucherTaxCalculatorTests {
        private Map<String, TaxClass> taxes() {
            var m = new TreeMap<String, TaxClass>(String.CASE_INSENSITIVE_ORDER);
            m.put("T10", tax("T10", "課税仕入10%", "0.10", "0.078"));
            m.put("T08", tax("T08", "課税仕入8%", "0.08", "0.0624"));
            m.put("T00", tax("T00", "対象外", "0", "0"));
            return m;
        }

        private TaxClass tax(String code, String name, String rate, String national) {
            var t = new TaxClass();
            t.taxCode = code;
            t.taxName = name;
            t.taxRate = d(rate);
            t.nationalRate = d(national);
            return t;
        }

        private Journal withLines(LineSpec... lines) {
            var taxes = taxes();
            var j = new Journal();
            j.journalDate = LocalDate.of(2026, 9, 20);
            var no = 1;
            for (var spec : lines) {
                var amount = d(spec.amount());
                var t = spec.taxCode() == null ? null : taxes.get(spec.taxCode());
                var rate = t != null ? t.taxRate : BigDecimal.ZERO;
                var l = new JournalLine();
                l.lineNo = no++;
                l.drCr = Codes.Debit;
                l.accountCode = "6250";
                l.amount = amount;
                l.taxCode = spec.taxCode();
                l.taxAmount = Dec.floor(amount.multiply(rate));
                j.lines.add(l);
            }
            return j;
        }

        @Test
        void 端数が出ない場合は伝票単位でも差が出ない() {
            var j = withLines(new LineSpec("1000", "T10"), new LineSpec("2000", "T10"));
            var result = VoucherTaxCalculator.calculate(j, taxes(), false);

            assertDec("300", result.beforeTax());
            assertDec("300", result.afterTax());
            assertFalse(result.hasAdjustment());
        }

        @Test
        void 明細ごとの切捨てで生じた差を伝票単位で埋める() {
            // 1,005 × 10% = 100.5 → 明細単位では 100 が 3 つで 300
            // 伝票単位では 3,015 × 10% = 301.5 → 301
            var j = withLines(new LineSpec("1005", "T10"), new LineSpec("1005", "T10"), new LineSpec("1005", "T10"));
            var result = VoucherTaxCalculator.calculate(j, taxes(), false);

            assertDec("300", result.beforeTax());
            assertDec("301", result.afterTax());
            assertDec("1", result.adjustment());
        }

        @Test
        void 適用すると差額は金額が最大の明細に寄せる() {
            var j = withLines(new LineSpec("500", "T10"), new LineSpec("1005", "T10"), new LineSpec("1005", "T10"));
            VoucherTaxCalculator.calculate(j, taxes(), true);

            // 合計 2,510 × 10% = 251。明細単位は 50 + 100 + 100 = 250 なので +1
            assertDec("251", Dec.sum(j.lines, l -> l.taxAmount));
            assertDec("1", j.taxAdjustment);
            assertEquals(TaxCodes.CalcVoucher, j.taxCalcMode);

            // 最大金額の明細 (1,005 の最初の行) に寄せる
            var biggest = j.lines.stream().filter(l -> Dec.eq(l.amount, d("1005")))
                    .sorted(Comparator.comparingInt(l -> l.lineNo)).findFirst().orElseThrow();
            assertDec("101", biggest.taxAmount);
        }

        @Test
        void 税区分ごとに別々に計算する() {
            var j = withLines(new LineSpec("1005", "T10"), new LineSpec("1005", "T10"),
                    new LineSpec("1005", "T08"), new LineSpec("1005", "T08"));
            var result = VoucherTaxCalculator.calculate(j, taxes(), true);

            assertEquals(2, result.groups().size());

            var ten = result.groups().stream().filter(g -> g.taxCode().equals("T10")).reduce((a, b) -> { throw new AssertionError(); }).orElseThrow();
            assertDec("2010", ten.netAmount());
            assertDec("201", ten.voucherTax());   // floor(2,010 × 10%)

            var eight = result.groups().stream().filter(g -> g.taxCode().equals("T08")).reduce((a, b) -> { throw new AssertionError(); }).orElseThrow();
            assertDec("2010", eight.netAmount());
            assertDec("160", eight.voucherTax()); // floor(2,010 × 8%) = 160.8 → 160
        }

        @Test
        void 税区分のない明細は計算の対象にしない() {
            var j = withLines(new LineSpec("1005", "T10"), new LineSpec("50000", null), new LineSpec("10000", "T00"));
            var result = VoucherTaxCalculator.calculate(j, taxes(), true);

            assertEquals(1, result.groups().size());
            assertDec("100", j.lines.get(0).taxAmount);   // floor(1,005 × 10%) のまま
            assertDec("0", j.lines.get(1).taxAmount);
            assertDec("0", j.lines.get(2).taxAmount);
        }

        @Test
        void 明細単位に戻すと各明細で計算し直す() {
            var j = withLines(new LineSpec("1005", "T10"), new LineSpec("1005", "T10"), new LineSpec("1005", "T10"));
            VoucherTaxCalculator.calculate(j, taxes(), true);
            assertDec("301", Dec.sum(j.lines, l -> l.taxAmount));

            VoucherTaxCalculator.reset(j, taxes());

            assertDec("300", Dec.sum(j.lines, l -> l.taxAmount));
            for (var l : j.lines) assertDec("100", l.taxAmount);
            assertEquals(TaxCodes.CalcLine, j.taxCalcMode);
            assertDec("0", j.taxAdjustment);
        }

        @Test
        void 計算だけの場合は明細を書き換えない() {
            var j = withLines(new LineSpec("1005", "T10"), new LineSpec("1005", "T10"), new LineSpec("1005", "T10"));
            VoucherTaxCalculator.calculate(j, taxes(), false);

            for (var l : j.lines) assertDec("100", l.taxAmount);
            assertEquals(TaxCodes.CalcLine, j.taxCalcMode);
            assertDec("0", j.taxAdjustment);
        }
    }

    @Nested
    class TaxRoundingTests {
        @Test
        void 千円未満を切り捨てる() {
            assertDec("139820000", TaxReturnService.floorTo(d("139820999"), d("1000")));
            assertDec("0", TaxReturnService.floorTo(d("999"), d("1000")));
            assertDec("1000", TaxReturnService.floorTo(d("1000"), d("1000")));
        }

        @Test
        void 百円未満を切り捨てる() {
            assertDec("3866800", TaxReturnService.floorTo(d("3866899"), d("100")));
            assertDec("0", TaxReturnService.floorTo(d("99"), d("100")));
        }

        @Test
        void 負の値は0に丸める() {
            assertDec("0", TaxReturnService.floorTo(d("-1500"), d("1000")));
            assertDec("0", TaxReturnService.floorTo(d("0"), d("1000")));
        }
    }

    @Nested
    class ConsumptionTaxModelTests {
        private ConsumptionTaxRow row(String code, int type, String rate, String national, String net, String tax) {
            var r = new ConsumptionTaxRow();
            r.taxCode = code;
            r.taxName = code;
            r.taxType = type;
            r.taxRate = d(rate);
            r.nationalRate = d(national);
            r.netAmount = d(net);
            r.taxAmount = d(tax);
            r.lineCount = 1;
            return r;
        }

        private ConsumptionTaxTrialBalance sample() {
            var tb = new ConsumptionTaxTrialBalance();
            tb.rows.add(row("T10S", TaxCodes.TypeSales, "0.10", "0.078", "10000000", "1000000"));
            tb.rows.add(row("TFRS", TaxCodes.TypeExempt, "0", "0", "500000", "0"));
            tb.rows.add(row("TEXP", TaxCodes.TypeExport, "0", "0", "2000000", "0"));
            tb.rows.add(row("T10", TaxCodes.TypePurchase, "0.10", "0.078", "6000000", "600000"));
            return tb;
        }

        @Test
        void 種別ごとに集計を切り分ける() {
            var tb = sample();

            assertDec("10000000", tb.taxableSalesNet());
            assertDec("1000000", tb.taxableSalesTax());
            assertDec("6000000", tb.taxablePurchaseNet());
            assertDec("500000", tb.exemptSales());
            assertDec("2000000", tb.exportSales());
        }

        @Test
        void 帳簿の税額と理論値の差を出す() {
            var r = row("T10", TaxCodes.TypePurchase, "0.10", "0.078", "1000000", "999999");
            assertDec("100000", r.theoreticalTax());
            assertDec("899999", r.difference());
        }

        @Test
        void 税込金額は税抜と消費税の合計になる() {
            var r = row("T10", TaxCodes.TypePurchase, "0.10", "0.078", "1000000", "100000");
            assertDec("1100000", r.grossAmount());
        }

        @Test
        void 国税相当額は国税率で計算する() {
            var r = row("T10S", TaxCodes.TypeSales, "0.10", "0.078", "10000000", "1000000");
            assertDec("780000", r.nationalTax());
        }
    }

    @Nested
    class SimpleTaxationTests {
        @ParameterizedTest
        @CsvSource({"1, 0.90", "2, 0.80", "3, 0.70", "4, 0.60", "5, 0.50", "6, 0.40"})
        void 事業区分ごとのみなし仕入率を返す(int category, String expected) {
            assertDec(expected, TaxCodes.deemedPurchaseRate(category));
        }

        @Test
        void 想定外の事業区分は第5種として扱う() {
            assertDec("0.50", TaxCodes.deemedPurchaseRate(99));
        }

        @Test
        void 事業区分の表示名を返す() {
            assertTrue(TaxCodes.simpleCategoryName(1).contains("卸売業"));
            assertTrue(TaxCodes.simpleCategoryName(3).contains("製造業"));
            assertTrue(TaxCodes.simpleCategoryName(6).contains("不動産業"));
        }

        @Test
        void 課税方式と申告書の表示名を返す() {
            assertEquals("原則課税", TaxCodes.methodName(TaxCodes.MethodGeneral));
            assertEquals("簡易課税", TaxCodes.methodName(TaxCodes.MethodSimple));
            assertEquals("消費税申告書", TaxCodes.returnTypeName(TaxCodes.ReturnConsumption));
            assertEquals("法人税申告書", TaxCodes.returnTypeName(TaxCodes.ReturnCorporate));
            assertEquals("確定", TaxCodes.returnStatusName(TaxCodes.ReturnFixed));
            assertEquals("伝票単位", TaxCodes.calcModeName(TaxCodes.CalcVoucher));
            assertEquals("留保", TaxCodes.dispositionName(TaxCodes.DispositionReserve));
            assertEquals("社外流出", TaxCodes.dispositionName(TaxCodes.DispositionOutflow));
        }

        @Test
        void 税区分の種別名を返す() {
            assertEquals("課税売上", TaxCodes.taxTypeName(TaxCodes.TypeSales));
            assertEquals("課税仕入", TaxCodes.taxTypeName(TaxCodes.TypePurchase));
            assertEquals("非課税", TaxCodes.taxTypeName(TaxCodes.TypeExempt));
            assertEquals("免税", TaxCodes.taxTypeName(TaxCodes.TypeExport));
            assertEquals("対象外", TaxCodes.taxTypeName(TaxCodes.TypeOutOfScope));
        }
    }

    @Nested
    class JournalTaxModeTests {
        @Test
        void 仕訳は既定で明細単位になる() {
            var j = new Journal();
            assertEquals(TaxCodes.CalcLine, j.taxCalcMode);
            assertEquals("明細単位", j.taxCalcModeName());
            assertDec("0", j.taxAdjustment);
        }

        @Test
        void 明細の消費税額を合計できる() {
            var j = new Journal();
            var a = new JournalLine();
            a.taxAmount = d("100");
            var b = new JournalLine();
            b.taxAmount = d("201");
            j.lines.add(a);
            j.lines.add(b);
            assertDec("301", j.totalTax());
        }
    }
}
