package kikan.core.services;

import java.math.BigDecimal;

/**
 * 給与計算に使う料率。システム設定から読み込む。
 * 料率が改定されたときに設定を書き換えるだけで済むよう、コードに数値を埋め込まない。
 */
public final class PayrollRates {

    /** 健康保険料率(%)。労使折半のため本人負担はこの半分。 */
    public BigDecimal healthRate = new BigDecimal("9.98");

    /** 介護保険料率(%)。対象年齢以上に加算する。労使折半。 */
    public BigDecimal careRate = new BigDecimal("1.59");

    /** 介護保険料の加算が始まる年齢。 */
    public int careAge = 40;

    /** 厚生年金保険料率(%)。労使折半。 */
    public BigDecimal pensionRate = new BigDecimal("18.30");

    /** 雇用保険料率(%)。本人負担分 (折半ではない)。 */
    public BigDecimal employmentRate = new BigDecimal("0.55");

    /** 時間外手当の割増率(%)。 */
    public BigDecimal overtimeRate = new BigDecimal("125");

    /** 時間単価を求めるときの月間所定労働時間。 */
    public BigDecimal monthlyHours = new BigDecimal("160");

    /** 基礎控除 (年額)。 */
    public BigDecimal basicDeduction = new BigDecimal("480000");

    /** 扶養親族等 1 人あたりの控除 (年額)。 */
    public BigDecimal dependentDeduction = new BigDecimal("380000");
}
