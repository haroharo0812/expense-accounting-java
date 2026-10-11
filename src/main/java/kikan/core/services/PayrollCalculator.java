package kikan.core.services;

import kikan.core.Dec;
import kikan.core.models.InsuranceGrade;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

/**
 * 給与計算の計算部分。データベースに触れないため、値を入れるだけで結果を確かめられる。
 *
 * 所得税は源泉徴収税額表 (月額表) を持たず、
 * 「年間の税額を求めて 12 で割る」方法で概算する。
 * 年末調整で精算されることを前提とした近似であり、税額表とは 1 円単位で一致しない。
 * この割り切りは設計書の制約事項にも記載している。
 */
public final class PayrollCalculator {
    private PayrollCalculator() { }

    private static final BigDecimal TWO = BigDecimal.valueOf(2);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal TWELVE = BigDecimal.valueOf(12);
    private static final BigDecimal TEN = BigDecimal.TEN;
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    /*================================================================
     * 社会保険
     *==============================================================*/

    /** 報酬月額に当たる健康保険の等級を返す。表の外なら上下限の等級を返す。 */
    public static InsuranceGrade findGrade(List<InsuranceGrade> grades, BigDecimal monthly) {
        if (grades.isEmpty()) return null;

        var hit = grades.stream().filter(g -> g.matches(monthly)).findFirst().orElse(null);
        if (hit != null) return hit;

        var ordered = grades.stream().sorted(Comparator.comparing((InsuranceGrade g) -> g.standardAmount)).toList();
        return monthly.compareTo(ordered.get(0).lowerAmount) < 0 ? ordered.get(0) : ordered.get(ordered.size() - 1);
    }

    /** 標準報酬月額。等級表が無いときは報酬月額をそのまま使う。 */
    public static BigDecimal standardAmount(List<InsuranceGrade> grades, BigDecimal monthly) {
        var g = findGrade(grades, monthly);
        return g != null ? g.standardAmount : monthly;
    }

    /**
     * 厚生年金の標準報酬月額。健康保険より等級の幅が狭く、
     * 下限・上限の外側は下限額・上限額に丸められる。
     */
    public static BigDecimal pensionStandardAmount(List<InsuranceGrade> grades, BigDecimal monthly) {
        var withPension = grades.stream().filter(InsuranceGrade::hasPension)
                .sorted(Comparator.comparing((InsuranceGrade g) -> g.standardAmount)).toList();
        if (withPension.isEmpty()) return standardAmount(grades, monthly);

        var hit = withPension.stream().filter(g -> g.matches(monthly)).findFirst().orElse(null);
        if (hit != null) return hit.standardAmount;

        return monthly.compareTo(withPension.get(0).lowerAmount) < 0
                ? withPension.get(0).standardAmount
                : withPension.get(withPension.size() - 1).standardAmount;
    }

    /** 健康保険料 (本人負担)。介護保険の対象年齢なら介護保険料を上乗せする。 */
    public static BigDecimal healthInsurance(BigDecimal standardAmount, PayrollRates rates, Integer age) {
        var rate = rates.healthRate;
        if (age != null && age >= rates.careAge) rate = rate.add(rates.careRate);

        return floor(Dec.div(Dec.div(standardAmount.multiply(rate), HUNDRED), TWO));
    }

    /** 厚生年金保険料 (本人負担)。 */
    public static BigDecimal pensionInsurance(BigDecimal pensionStandardAmount, PayrollRates rates) {
        return floor(Dec.div(Dec.div(pensionStandardAmount.multiply(rates.pensionRate), HUNDRED), TWO));
    }

    /** 雇用保険料 (本人負担)。標準報酬ではなく、その月の総支給額にかかる。 */
    public static BigDecimal employmentInsurance(BigDecimal totalEarning, PayrollRates rates) {
        return floor(Dec.div(totalEarning.multiply(rates.employmentRate), HUNDRED));
    }

    /*================================================================
     * 時間外手当
     *==============================================================*/

    /**
     * 時間外手当。割増賃金の基礎になる手当の合計を月間所定労働時間で割り、
     * 割増率を掛けて時間数を掛ける。1 円未満は切り上げる (本人に不利にしない)。
     */
    public static BigDecimal overtime(BigDecimal overtimeBase, BigDecimal hours, PayrollRates rates) {
        if (hours.signum() <= 0 || rates.monthlyHours.signum() <= 0) return BigDecimal.ZERO;

        var hourly = Dec.div(overtimeBase, rates.monthlyHours);
        return Dec.ceiling(Dec.div(hourly.multiply(rates.overtimeRate), HUNDRED).multiply(hours));
    }

    /*================================================================
     * 所得税
     *==============================================================*/

    /** 給与所得控除額 (年額)。 */
    public static BigDecimal employmentIncomeDeduction(BigDecimal annualPayment) {
        var a = annualPayment;
        if (a.signum() <= 0) return BigDecimal.ZERO;
        if (a.compareTo(d("1625000")) <= 0) return Dec.min(d("550000"), a);
        if (a.compareTo(d("1800000")) <= 0) return a.multiply(d("0.40")).subtract(d("100000"));
        if (a.compareTo(d("3600000")) <= 0) return a.multiply(d("0.30")).add(d("80000"));
        if (a.compareTo(d("6600000")) <= 0) return a.multiply(d("0.20")).add(d("440000"));
        if (a.compareTo(d("8500000")) <= 0) return a.multiply(d("0.10")).add(d("1100000"));
        return d("1950000");
    }

    /** 所得税の速算表 (復興特別所得税を含まない年額)。 */
    public static BigDecimal annualIncomeTax(BigDecimal taxableIncome) {
        var t = taxableIncome;
        if (t.signum() <= 0) return BigDecimal.ZERO;
        if (t.compareTo(d("1950000")) <= 0) return t.multiply(d("0.05"));
        if (t.compareTo(d("3300000")) <= 0) return t.multiply(d("0.10")).subtract(d("97500"));
        if (t.compareTo(d("6950000")) <= 0) return t.multiply(d("0.20")).subtract(d("427500"));
        if (t.compareTo(d("9000000")) <= 0) return t.multiply(d("0.23")).subtract(d("636000"));
        if (t.compareTo(d("18000000")) <= 0) return t.multiply(d("0.33")).subtract(d("1536000"));
        if (t.compareTo(d("40000000")) <= 0) return t.multiply(d("0.40")).subtract(d("2796000"));
        return t.multiply(d("0.45")).subtract(d("4796000"));
    }

    /** 復興特別所得税 (2.1%) を上乗せした税額。 */
    public static BigDecimal withReconstructionTax(BigDecimal tax) {
        return tax.multiply(d("1.021"));
    }

    /** 課税される所得金額。1,000 円未満は切り捨てる。 */
    public static BigDecimal taxableIncome(BigDecimal annualPayment, BigDecimal socialInsurance,
                                           int dependents, PayrollRates rates) {
        var deduction = employmentIncomeDeduction(annualPayment)
                .add(socialInsurance)
                .add(rates.basicDeduction)
                .add(BigDecimal.valueOf(dependents).multiply(rates.dependentDeduction));

        var income = annualPayment.subtract(deduction);
        return income.signum() <= 0 ? BigDecimal.ZERO : Dec.floor(Dec.div(income, THOUSAND)).multiply(THOUSAND);
    }

    /**
     * その月の源泉所得税。課税支給額と社会保険料を 12 倍して年間の税額を求め、
     * 12 で割って 10 円未満を切り捨てる。
     */
    public static BigDecimal monthlyIncomeTax(BigDecimal taxableEarning, BigDecimal socialInsurance,
                                              int dependents, PayrollRates rates) {
        var annual = taxableIncome(taxableEarning.multiply(TWELVE), socialInsurance.multiply(TWELVE), dependents, rates);
        var tax = withReconstructionTax(annualIncomeTax(annual));
        if (tax.signum() <= 0) return BigDecimal.ZERO;

        return Dec.floor(Dec.div(Dec.div(tax, TWELVE), TEN)).multiply(TEN);
    }

    /** 年間の源泉徴収税額。源泉徴収票に載せる金額で、100 円未満を切り捨てる。 */
    public static BigDecimal annualWithholdingTax(BigDecimal annualPayment, BigDecimal socialInsurance,
                                                  int dependents, PayrollRates rates) {
        var taxable = taxableIncome(annualPayment, socialInsurance, dependents, rates);
        var tax = withReconstructionTax(annualIncomeTax(taxable));
        if (tax.signum() <= 0) return BigDecimal.ZERO;

        return Dec.floor(Dec.div(tax, HUNDRED)).multiply(HUNDRED);
    }

    /** 1 円未満の切り捨て。社会保険料はこの丸めで統一する。 */
    private static BigDecimal floor(BigDecimal value) {
        return Dec.floor(value);
    }
}
