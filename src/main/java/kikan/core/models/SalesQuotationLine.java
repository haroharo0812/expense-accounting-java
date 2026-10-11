package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;

/** 販売見積の明細。売価と原価を 1 行に並べて持つ。 */
public final class SalesQuotationLine {
    public int salesQuotationLineId;
    public int salesQuotationId;
    public int lineNo;
    public String productCode;
    public String itemName = "";
    public String spec;
    public BigDecimal quantity = BigDecimal.ONE;
    public String unitName;

    public BigDecimal unitPrice = BigDecimal.ZERO;   // 売価 (税込)
    public BigDecimal amount = BigDecimal.ZERO;
    public String taxCode = "";
    public BigDecimal taxAmount = BigDecimal.ZERO;
    public BigDecimal netAmount = BigDecimal.ZERO;

    public String supplierPartnerCode;
    public String supplierName;
    public BigDecimal costUnitPrice = BigDecimal.ZERO;   // 仕入単価 (税込)
    public BigDecimal costAmount = BigDecimal.ZERO;
    public BigDecimal costTaxAmount = BigDecimal.ZERO;
    public BigDecimal costNetAmount = BigDecimal.ZERO;

    public String accountCode = "";
    public String deptCode = "";
    public String remarks;

    /** 明細の粗利 (税抜)。 */
    public BigDecimal grossProfit() { return netAmount.subtract(costNetAmount); }

    /** 明細の粗利率 (%)。 */
    public BigDecimal marginRate() {
        return netAmount.signum() == 0 ? BigDecimal.ZERO
            : Dec.roundHalfUp(Dec.div(grossProfit().multiply(Dec.HUNDRED), netAmount), 1);
    }
}
