package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import kikan.core.Dec;

/** 販売見積の予定粗利と、そこから展開した請求・発注の実績粗利。 */
public final class SalesProfitRow {
    public int salesQuotationId;
    public String quoteNo = "";
    public String partnerCode = "";
    public String partnerName = "";
    public String deptCode = "";
    public String title = "";
    public LocalDate quoteDate;
    public String status = "";

    public BigDecimal planSalesNet = BigDecimal.ZERO;
    public BigDecimal planCostNet = BigDecimal.ZERO;
    public BigDecimal planGrossProfit = BigDecimal.ZERO;
    public BigDecimal actualSalesNet = BigDecimal.ZERO;
    public BigDecimal actualCostNet = BigDecimal.ZERO;
    public BigDecimal actualGrossProfit = BigDecimal.ZERO;
    public int invoiceCount;
    public int orderCount;

    public String statusName() { return Codes.salesQuoteStatusName(status); }

    public BigDecimal planMarginRate() {
        return planSalesNet.signum() == 0 ? BigDecimal.ZERO
            : Dec.roundHalfUp(Dec.div(planGrossProfit.multiply(Dec.HUNDRED), planSalesNet), 1);
    }

    public BigDecimal actualMarginRate() {
        return actualSalesNet.signum() == 0 ? BigDecimal.ZERO
            : Dec.roundHalfUp(Dec.div(actualGrossProfit.multiply(Dec.HUNDRED), actualSalesNet), 1);
    }

    /** 実績と予定の差 (プラスなら予定より儲かった)。 */
    public BigDecimal profitDifference() { return actualGrossProfit.subtract(planGrossProfit); }

    /** 請求も発注もまだ無い = 実績が出ていない。 */
    public boolean hasActual() { return invoiceCount > 0 || orderCount > 0; }
}
