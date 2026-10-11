package kikan.core.services;

import kikan.core.Dec;
import kikan.core.models.InsuranceGrade;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** C# 版 HrTests.cs の PayrollCalculatorTests の移植。 */
class PayrollCalculatorTest {

    static BigDecimal d(long v) { return BigDecimal.valueOf(v); }
    static BigDecimal d(String v) { return new BigDecimal(v); }

    static void assertDec(long expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), () -> "expected " + expected + " but was " + actual);
    }

    static InsuranceGrade g(int no, Integer pensionNo, long standard, long lower, Long upper) {
        var x = new InsuranceGrade();
        x.gradeNo = no;
        x.pensionGradeNo = pensionNo;
        x.standardAmount = d(standard);
        x.lowerAmount = d(lower);
        x.upperAmount = upper == null ? null : d(upper);
        return x;
    }

    /** 健康保険の等級表 (端の等級と、真ん中の等級をいくつか)。 */
    private static List<InsuranceGrade> grades() {
        return List.of(
                g(1, null, 58000, 0, 63000L),
                g(4, 1, 88000, 83000, 93000L),
                g(22, 19, 300000, 290000, 310000L),
                g(28, 25, 440000, 425000, 455000L),
                g(35, 32, 650000, 635000, 665000L),
                g(50, null, 1390000, 1355000, null));
    }

    private static PayrollRates rates() {
        return new PayrollRates();
    }

    @Test
    void 報酬月額が当たる等級の標準報酬を返す() {
        assertDec(440000, PayrollCalculator.standardAmount(grades(), d(438032)));
        assertDec(300000, PayrollCalculator.standardAmount(grades(), d(290000)));   // 下限は含む
    }

    @Test
    void 上限をこえたら最上位の等級を使う() {
        assertDec(1390000, PayrollCalculator.standardAmount(grades(), d(2000000)));
    }

    @Test
    void 等級表が無ければ報酬月額をそのまま使う() {
        assertDec(300000, PayrollCalculator.standardAmount(new ArrayList<>(), d(300000)));
    }

    @Test
    void 厚生年金は上限の等級で頭打ちになる() {
        // 健康保険は 1,390,000 円まで上がるが、厚生年金は 650,000 円で止まる
        assertDec(1390000, PayrollCalculator.standardAmount(grades(), d(1400000)));
        assertDec(650000, PayrollCalculator.pensionStandardAmount(grades(), d(1400000)));
    }

    @Test
    void 厚生年金は下限の等級より下がらない() {
        assertDec(88000, PayrollCalculator.pensionStandardAmount(grades(), d(50000)));
    }

    @Test
    void 健康保険料は労使折半で1円未満を切り捨てる() {
        // 440,000 × 9.98% ÷ 2 = 21,956
        assertDec(21956, PayrollCalculator.healthInsurance(d(440000), rates(), 39));
    }

    @Test
    void 介護保険の対象年齢になると健康保険料に上乗せする() {
        // 500,000 × (9.98% + 1.59%) ÷ 2 = 28,925
        assertDec(28925, PayrollCalculator.healthInsurance(d(500000), rates(), 40));
        assertDec(24950, PayrollCalculator.healthInsurance(d(500000), rates(), 39));
    }

    @Test
    void 生年月日が分からなければ介護保険は上乗せしない() {
        assertDec(24950, PayrollCalculator.healthInsurance(d(500000), rates(), null));
    }

    @Test
    void 厚生年金保険料は労使折半で求める() {
        // 440,000 × 18.3% ÷ 2 = 40,260
        assertDec(40260, PayrollCalculator.pensionInsurance(d(440000), rates()));
    }

    @Test
    void 雇用保険料は標準報酬ではなく総支給額にかかる() {
        // 438,032 × 0.55% = 2,409.176 → 2,409
        assertDec(2409, PayrollCalculator.employmentInsurance(d(438032), rates()));
    }

    @Test
    void 時間外手当は割増賃金の基礎から時間単価を出す() {
        // (330,000 + 15,000 + 20,000) ÷ 160 × 1.25 × 20 = 57,031.25 → 切り上げ 57,032
        assertDec(57032, PayrollCalculator.overtime(d(365000), d(20), rates()));
    }

    @Test
    void 時間外が0なら手当も0にする() {
        assertDec(0, PayrollCalculator.overtime(d(365000), d(0), rates()));
    }

    @ParameterizedTest
    @CsvSource({
        "1000000, 550000",      // 最低保障の 55 万円
        "1700000, 580000",      // 40% − 10 万円
        "3000000, 980000",      // 30% + 8 万円
        "5000000, 1440000",     // 20% + 44 万円
        "8000000, 1900000",     // 10% + 110 万円
        "10000000, 1950000",    // 上限
    })
    void 給与所得控除は収入の段階で決まる(int payment, int expected) {
        assertDec(expected, PayrollCalculator.employmentIncomeDeduction(d(payment)));
    }

    @Test
    void 収入が控除額より少なければ収入までしか控除しない() {
        assertDec(300_000, PayrollCalculator.employmentIncomeDeduction(d(300_000)));
        assertDec(0, PayrollCalculator.employmentIncomeDeduction(d(0)));
    }

    @ParameterizedTest
    @CsvSource({
        "1000000, 50000",          // 5%
        "3000000, 202500",         // 10% − 97,500
        "5000000, 572500",         // 20% − 427,500
        "8000000, 1204000",        // 23% − 636,000
    })
    void 所得税は速算表で求める(int income, int expected) {
        assertDec(expected, PayrollCalculator.annualIncomeTax(d(income)));
    }

    @Test
    void 課税所得が0以下なら税額も0にする() {
        assertDec(0, PayrollCalculator.annualIncomeTax(d(0)));
        assertDec(0, PayrollCalculator.annualIncomeTax(d(-100_000)));
    }

    @Test
    void 課税される所得金額は1000円未満を切り捨てる() {
        var rates = rates();

        // 年収 500 万円 / 社会保険料 70 万円 / 扶養 0 人
        // 5,000,000 − (1,440,000 + 700,000 + 480,000) = 2,380,000
        assertDec(2_380_000, PayrollCalculator.taxableIncome(d(5_000_000), d(700_000), 0, rates));

        // 扶養 2 人なら 380,000 × 2 が減る
        assertDec(1_620_000, PayrollCalculator.taxableIncome(d(5_000_000), d(700_000), 2, rates));
    }

    @Test
    void 控除が収入を超えたら課税所得は0にする() {
        assertDec(0, PayrollCalculator.taxableIncome(d(1_000_000), d(150_000), 3, rates()));
    }

    @Test
    void 月の源泉所得税は年税額の12分の1で10円未満を切り捨てる() {
        var rates = rates();

        // 課税支給 400,000 / 社会保険料 60,000 の 12 か月分で年税額を求める
        var annual = PayrollCalculator.taxableIncome(d(400_000 * 12), d(60_000 * 12), 0, rates);
        var expected = Dec.floor(Dec.div(Dec.div(PayrollCalculator.withReconstructionTax(
                PayrollCalculator.annualIncomeTax(annual)), d(12)), d(10))).multiply(d(10));

        var actual = PayrollCalculator.monthlyIncomeTax(d(400_000), d(60_000), 0, rates);
        assertEquals(0, expected.compareTo(actual));
        assertEquals(0, actual.remainder(d(10)).signum());
    }

    @Test
    void 扶養が増えると源泉所得税は減る() {
        var rates = rates();
        var none = PayrollCalculator.monthlyIncomeTax(d(400_000), d(60_000), 0, rates);
        var three = PayrollCalculator.monthlyIncomeTax(d(400_000), d(60_000), 3, rates);

        assertTrue(three.compareTo(none) < 0);
    }

    @Test
    void 年間の源泉徴収税額は100円未満を切り捨てる() {
        var tax = PayrollCalculator.annualWithholdingTax(d(5_000_000), d(700_000), 0, rates());

        assertTrue(tax.signum() > 0);
        assertEquals(0, tax.remainder(d(100)).signum());
    }

    @Test
    void 復興特別所得税は2点1パーセント上乗せする() {
        assertDec(102_100, PayrollCalculator.withReconstructionTax(d(100_000)));
    }
}
