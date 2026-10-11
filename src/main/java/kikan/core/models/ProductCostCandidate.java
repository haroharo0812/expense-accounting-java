package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import kikan.core.Fmt;

/** 引き継ぎの候補 (完成したロットがあるのに、商品原価が古いままのもの)。 */
public final class ProductCostCandidate {
    public String productCode = "";
    public String productName = "";
    public BigDecimal standardCost = BigDecimal.ZERO;
    public int lotCount;
    public Integer latestLotId;
    public String latestLotNo;
    public LocalDate latestFinishDate;
    public BigDecimal latestUnitCost = BigDecimal.ZERO;
    public BigDecimal averageUnitCost = BigDecimal.ZERO;
    public BigDecimal completedQty = BigDecimal.ZERO;

    /** 選んだ方法での引き継ぎ後の原価。 */
    public BigDecimal newCostFor(String method) {
        return Codes.CostMethodAverage.equals(method) ? averageUnitCost : latestUnitCost;
    }

    public BigDecimal diffFor(String method) { return newCostFor(method).subtract(standardCost); }

    @Override
    public String toString() { return productName + " " + Fmt.n2(standardCost) + " → " + Fmt.n2(latestUnitCost); }
}
