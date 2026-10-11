package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;

/** 消費税額試算表の 1 行 (税区分ごとの集計)。 */
public class ConsumptionTaxRow {
    public String taxCode = "";
    public String taxName = "";
    public int taxType;
    public BigDecimal taxRate = BigDecimal.ZERO;

    /** 国税分の税率 (10% なら 0.078)。 */
    public BigDecimal nationalRate = BigDecimal.ZERO;

    /** 課税標準となる金額 (税抜)。 */
    public BigDecimal netAmount = BigDecimal.ZERO;

    /** 帳簿に計上されている消費税額。 */
    public BigDecimal taxAmount = BigDecimal.ZERO;

    /** 仕訳の件数。 */
    public int lineCount;

    public String taxTypeName() {
        return TaxCodes.taxTypeName(taxType);
    }

    public BigDecimal grossAmount() {
        return netAmount.add(taxAmount);
    }

    /** 税抜額から計算し直した理論上の消費税額 (帳簿値との差を確認するため)。 */
    public BigDecimal theoreticalTax() {
        return Dec.floor(netAmount.multiply(taxRate));
    }

    public BigDecimal difference() {
        return taxAmount.subtract(theoreticalTax());
    }

    /** 国税相当額 (課税標準 × 国税率)。 */
    public BigDecimal nationalTax() {
        return Dec.floor(netAmount.multiply(nationalRate));
    }
}
