package kikan.core.services;

import java.math.BigDecimal;

/** 税区分ごとの計算内訳。 */
public record VoucherTaxGroup(
        String taxCode,
        String taxName,
        BigDecimal taxRate,
        BigDecimal netAmount,
        BigDecimal lineTax,
        BigDecimal voucherTax,
        int lineCount) {

    public BigDecimal difference() {
        return voucherTax.subtract(lineTax);
    }
}
