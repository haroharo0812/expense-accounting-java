package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;

/** 消費税額試算表。 */
public class ConsumptionTaxTrialBalance {
    public int fiscalYear;
    public LocalDate from;
    public LocalDate to;

    public List<ConsumptionTaxRow> rows = new ArrayList<>();

    public List<ConsumptionTaxRow> sales() {
        return rows.stream().filter(r -> r.taxType == TaxCodes.TypeSales).toList();
    }

    public List<ConsumptionTaxRow> purchases() {
        return rows.stream().filter(r -> r.taxType == TaxCodes.TypePurchase).toList();
    }

    public List<ConsumptionTaxRow> others() {
        return rows.stream().filter(r -> !(r.taxType == TaxCodes.TypeSales || r.taxType == TaxCodes.TypePurchase)).toList();
    }

    public BigDecimal taxableSalesNet() {
        return Dec.sum(sales(), r -> r.netAmount);
    }
    public BigDecimal taxableSalesTax() {
        return Dec.sum(sales(), r -> r.taxAmount);
    }
    public BigDecimal taxablePurchaseNet() {
        return Dec.sum(purchases(), r -> r.netAmount);
    }
    public BigDecimal taxablePurchaseTax() {
        return Dec.sum(purchases(), r -> r.taxAmount);
    }

    /** 非課税売上 (課税売上割合の計算に使う)。 */
    public BigDecimal exemptSales() {
        return Dec.sum(rows.stream().filter(r -> r.taxType == TaxCodes.TypeExempt && r.netAmount.signum() > 0).toList(), r -> r.netAmount);
    }

    /** 免税売上 (輸出等)。課税売上割合では分子に含める。 */
    public BigDecimal exportSales() {
        return Dec.sum(rows.stream().filter(r -> r.taxType == TaxCodes.TypeExport).toList(), r -> r.netAmount);
    }
}
