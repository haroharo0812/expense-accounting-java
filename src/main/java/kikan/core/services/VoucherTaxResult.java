package kikan.core.services;

import java.math.BigDecimal;
import java.util.List;

/** 伝票単位で消費税を計算し直した結果。 */
public record VoucherTaxResult(
        BigDecimal beforeTax,
        BigDecimal afterTax,
        List<VoucherTaxGroup> groups) {

    /** 明細単位の合計と、伝票単位で計算し直した額との差。 */
    public BigDecimal adjustment() {
        return afterTax.subtract(beforeTax);
    }

    public boolean hasAdjustment() {
        return adjustment().signum() != 0;
    }
}
