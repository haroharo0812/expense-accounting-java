package kikan.core.services;

import kikan.core.Dec;
import kikan.core.models.ExpenseLine;
import kikan.core.models.InvoiceTransition;
import kikan.core.models.TaxClass;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Locale;

/**
 * 税抜経理方式・税込入力を前提とした消費税計算。
 *
 * ・税額     = 税込額 × 税率 ÷ (1 + 税率)  を明細単位で端数処理
 * ・適格請求書発行事業者以外からの課税仕入れは、経過措置の控除割合を適用し、
 *   控除できない部分は費用に算入する。
 */
public final class TaxCalculator {
    private TaxCalculator() { }

    public static TaxRounding parseRounding(String value) {
        if (value == null) return TaxRounding.Floor;
        return switch (value.strip().toUpperCase(Locale.ROOT)) {
            case "ROUND" -> TaxRounding.Round;
            case "CEILING" -> TaxRounding.Ceiling;
            default -> TaxRounding.Floor;
        };
    }

    public static BigDecimal roundYen(BigDecimal value, TaxRounding mode) {
        return switch (mode) {
            case Round -> Dec.roundHalfUp(value);
            case Ceiling -> Dec.ceiling(value);
            default -> Dec.floor(value);
        };
    }

    public static TaxResult calculate(BigDecimal amount, TaxClass tax, boolean hasInvoiceReg, BigDecimal transitionRate) {
        return calculate(amount, tax, hasInvoiceReg, transitionRate, TaxRounding.Floor);
    }

    /**
     * 明細1件の税額を計算する。
     *
     * @param amount         税込金額
     * @param tax            税区分
     * @param hasInvoiceReg  適格請求書 (インボイス) があるか
     * @param transitionRate 適格請求書がない場合の控除割合 (0.8 / 0.5 / 0)。hasInvoiceReg が true の場合は使用しない。
     * @param mode           端数処理
     */
    public static TaxResult calculate(BigDecimal amount, TaxClass tax, boolean hasInvoiceReg,
                                      BigDecimal transitionRate, TaxRounding mode) {
        if (tax.taxRate.signum() <= 0) {
            // 対象外・非課税・免税 : 税額なし
            return new TaxResult(amount, BigDecimal.ZERO, amount, BigDecimal.ZERO, BigDecimal.ZERO);
        }

        var taxAmount = roundYen(Dec.div(amount.multiply(tax.taxRate), BigDecimal.ONE.add(tax.taxRate)), mode);
        if (taxAmount.compareTo(amount) > 0) taxAmount = amount;
        var netAmount = amount.subtract(taxAmount);

        if (!tax.isDeductible) {
            // 仕入税額控除の対象外 (課税売上の税区分を経費に使った場合など)
            return new TaxResult(amount, taxAmount, netAmount, BigDecimal.ZERO, taxAmount);
        }

        if (hasInvoiceReg) {
            return new TaxResult(amount, taxAmount, netAmount, taxAmount, BigDecimal.ZERO);
        }

        var rate = Dec.min(Dec.max(transitionRate, BigDecimal.ZERO), BigDecimal.ONE);
        var deductible = roundYen(taxAmount.multiply(rate), mode);
        return new TaxResult(amount, taxAmount, netAmount, deductible, taxAmount.subtract(deductible));
    }

    /** 指定日に適用される経過措置の控除割合を求める。該当がなければ 0。 */
    public static BigDecimal findTransitionRate(Iterable<InvoiceTransition> transitions, LocalDate date) {
        var d = date;
        for (var t : transitions) {
            if (!d.isBefore(t.startDate) && !d.isAfter(t.endDate)) return t.deductionRate;
        }
        return BigDecimal.ZERO;
    }

    /** 明細に税計算結果を反映する。 */
    public static void apply(ExpenseLine line, TaxClass tax, boolean hasInvoiceReg, BigDecimal transitionRate, TaxRounding mode) {
        var r = calculate(line.amount, tax, hasInvoiceReg, transitionRate, mode);
        line.taxCode = tax.taxCode;
        line.taxAmount = r.taxAmount();
        line.netAmount = r.netAmount();
        line.deductibleTax = r.deductibleTax();
        line.nonDeductibleTax = r.nonDeductibleTax();
        line.hasInvoiceReg = hasInvoiceReg;
    }
}
