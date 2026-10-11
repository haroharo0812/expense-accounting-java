package kikan.core.services;

import kikan.core.models.ExpenseLine;
import kikan.core.models.InvoiceTransition;
import kikan.core.models.TaxClass;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** C# 版 TaxCalculatorTests の移植。 */
class TaxCalculatorTest {

    static BigDecimal d(String s) { return new BigDecimal(s); }

    /** decimal の比較 (桁数の違いは無視する)。 */
    static void assertDec(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), () -> "expected " + expected + " but was " + actual);
    }

    static TaxClass tax(String code, String name, int type, String rate, boolean deductible) {
        var t = new TaxClass();
        t.taxCode = code;
        t.taxName = name;
        t.taxType = type;
        t.taxRate = d(rate);
        t.isDeductible = deductible;
        return t;
    }

    static TaxClass tax10() { return tax("T10", "課税仕入10%", 1, "0.10", true); }
    static TaxClass tax8() { return tax("T08", "課税仕入8%", 1, "0.08", true); }
    static TaxClass taxFree() { return tax("T00", "対象外", 0, "0", false); }
    static TaxClass taxNonDeductible() { return tax("T10S", "課税売上10%", 2, "0.10", false); }

    @ParameterizedTest
    @CsvSource({
        "1100, 100, 1000",
        "1000, 90, 910",      // 1000 * 10/110 = 90.909… → 切捨て 90
        "1580, 143, 1437",    // 1580 * 10/110 = 143.63… → 143
        "1, 0, 1",
        "11, 1, 10",
    })
    void 税込金額から10パーセントの消費税を切捨てで求める(String amount, String expectedTax, String expectedNet) {
        var r = TaxCalculator.calculate(d(amount), tax10(), true, d("0.8"));

        assertDec(expectedTax, r.taxAmount());
        assertDec(expectedNet, r.netAmount());
        assertDec(amount, r.netAmount().add(r.taxAmount()));
    }

    @Test
    void 軽減税率8パーセントを計算できる() {
        var r = TaxCalculator.calculate(d("1080"), tax8(), true, d("0.8"));

        assertDec("80", r.taxAmount());
        assertDec("1000", r.netAmount());
        assertDec("80", r.deductibleTax());
        assertDec("0", r.nonDeductibleTax());
    }

    @Test
    void 対象外の税区分では税額が発生しない() {
        var r = TaxCalculator.calculate(d("5000"), taxFree(), false, d("0.8"));

        assertDec("0", r.taxAmount());
        assertDec("5000", r.netAmount());
        assertDec("5000", r.expenseCharge());
    }

    @Test
    void 適格請求書があれば全額が控除対象になる() {
        var r = TaxCalculator.calculate(d("11000"), tax10(), true, d("0.8"));

        assertDec("1000", r.taxAmount());
        assertDec("1000", r.deductibleTax());
        assertDec("0", r.nonDeductibleTax());
        assertDec("10000", r.expenseCharge());
    }

    @Test
    void 適格請求書がない場合は経過措置の割合だけ控除し残りを費用に算入する() {
        // 8800円 → 税額800円 / 80%控除 → 控除640円・控除対象外160円
        var r = TaxCalculator.calculate(d("8800"), tax10(), false, d("0.8"));

        assertDec("800", r.taxAmount());
        assertDec("640", r.deductibleTax());
        assertDec("160", r.nonDeductibleTax());
        assertDec("8160", r.expenseCharge());   // 税抜8000 + 控除対象外160
        assertEquals(0, r.amount().compareTo(r.expenseCharge().add(r.deductibleTax())));
    }

    @Test
    void 経過措置50パーセントの期間では半分だけ控除する() {
        var r = TaxCalculator.calculate(d("11000"), tax10(), false, d("0.5"));

        assertDec("500", r.deductibleTax());
        assertDec("500", r.nonDeductibleTax());
        assertDec("10500", r.expenseCharge());
    }

    @Test
    void 経過措置が終了すると全額が控除対象外になる() {
        var r = TaxCalculator.calculate(d("11000"), tax10(), false, d("0"));

        assertDec("0", r.deductibleTax());
        assertDec("1000", r.nonDeductibleTax());
        assertDec("11000", r.expenseCharge());
    }

    @Test
    void 控除対象外の税区分では控除額が0になる() {
        var r = TaxCalculator.calculate(d("11000"), taxNonDeductible(), true, d("0.8"));

        assertDec("1000", r.taxAmount());
        assertDec("0", r.deductibleTax());
        assertDec("1000", r.nonDeductibleTax());
    }

    @ParameterizedTest
    @CsvSource({ "Floor, 143", "Round, 144", "Ceiling, 144" })
    void 端数処理の方式を切り替えられる(TaxRounding mode, String expected) {
        // 1580 * 10 / 110 = 143.636…
        var r = TaxCalculator.calculate(d("1580"), tax10(), true, d("0.8"), mode);
        assertDec(expected, r.taxAmount());
    }

    @ParameterizedTest
    @CsvSource({ "FLOOR, Floor", "ROUND, Round", "ceiling, Ceiling" })
    void 端数処理の設定値を解釈できる(String value, TaxRounding expected) {
        assertEquals(expected, TaxCalculator.parseRounding(value));
    }

    @ParameterizedTest
    @NullAndEmptySource
    void 端数処理の設定値を解釈できる_空とnull(String value) {
        assertEquals(TaxRounding.Floor, TaxCalculator.parseRounding(value));
    }

    static InvoiceTransition tr(LocalDate start, LocalDate end, String rate) {
        var t = new InvoiceTransition();
        t.startDate = start;
        t.endDate = end;
        t.deductionRate = d(rate);
        return t;
    }

    @Test
    void 発生日から適用される経過措置の割合を判定する() {
        var transitions = List.of(
                tr(LocalDate.of(2023, 10, 1), LocalDate.of(2026, 9, 30), "0.8"),
                tr(LocalDate.of(2026, 10, 1), LocalDate.of(2029, 9, 30), "0.5"),
                tr(LocalDate.of(2029, 10, 1), LocalDate.of(2999, 12, 31), "0"));

        assertDec("0.8", TaxCalculator.findTransitionRate(transitions, LocalDate.of(2026, 9, 30)));
        assertDec("0.5", TaxCalculator.findTransitionRate(transitions, LocalDate.of(2026, 10, 1)));
        assertDec("0", TaxCalculator.findTransitionRate(transitions, LocalDate.of(2030, 4, 1)));
        assertDec("0", TaxCalculator.findTransitionRate(transitions, LocalDate.of(2020, 1, 1)));
    }

    @Test
    void 明細に計算結果を反映できる() {
        var line = new ExpenseLine();
        line.amount = d("8800");
        line.expenseDate = LocalDate.of(2026, 8, 1);

        TaxCalculator.apply(line, tax10(), false, d("0.8"), TaxRounding.Floor);

        assertEquals("T10", line.taxCode);
        assertDec("800", line.taxAmount);
        assertDec("8000", line.netAmount);
        assertDec("640", line.deductibleTax);
        assertDec("160", line.nonDeductibleTax);
        assertDec("8160", line.expenseChargeAmount());
        assertFalse(line.hasInvoiceReg);
    }

    @Test
    void 税額が金額を超えないようにする() {
        var extreme = tax("X", "極端", 1, "0.999", true);
        var r = TaxCalculator.calculate(d("10"), extreme, true, d("1"));

        assertTrue(r.taxAmount().compareTo(d("10")) <= 0);
        assertTrue(r.netAmount().signum() >= 0);
    }
}
