package kikan.core.services;

import java.math.BigDecimal;

/** 1明細分の消費税計算結果。 */
public record TaxResult(
        BigDecimal amount,
        BigDecimal taxAmount,
        BigDecimal netAmount,
        BigDecimal deductibleTax,
        BigDecimal nonDeductibleTax) {

    /** 費用として計上する額 (税抜額 + 控除対象外消費税)。 */
    public BigDecimal expenseCharge() {
        return netAmount.add(nonDeductibleTax);
    }
}
