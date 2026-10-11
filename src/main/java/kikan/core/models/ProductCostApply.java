package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import kikan.core.Dec;
import kikan.core.Fmt;

/** 製造ロットの原価を商品原価へ引き継いだ記録。 */
public final class ProductCostApply {
    public int costId;
    public String productCode = "";
    public String productName;
    public LocalDateTime appliedAt;
    public Integer lotId;
    public String lotNo;
    public BigDecimal completedQty = BigDecimal.ZERO;
    public BigDecimal lotUnitCost = BigDecimal.ZERO;
    public BigDecimal beforeCost = BigDecimal.ZERO;
    public BigDecimal afterCost = BigDecimal.ZERO;
    public String method = Codes.CostMethodLatest;
    public String remarks;
    public String appliedByName;

    public String methodName() { return Codes.costMethodName(method); }
    public BigDecimal diff() { return afterCost.subtract(beforeCost); }

    public BigDecimal diffRate() {
        return beforeCost.signum() == 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(diff().multiply(Dec.HUNDRED), beforeCost), 1);
    }

    @Override
    public String toString() {
        return (productName != null ? productName : productCode) + " " + Fmt.n2(beforeCost) + " → " + Fmt.n2(afterCost);
    }
}
