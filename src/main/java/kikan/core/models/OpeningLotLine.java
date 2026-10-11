package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import kikan.core.Dec;
import kikan.core.Fmt;

/** 仕掛の製造ロット 1 件。 */
public final class OpeningLotLine {
    public int lineId;
    public int openingId;
    public int lineNo;

    public String lotNo = "";
    public String productCode = "";
    public String productName;

    public BigDecimal plannedQty = BigDecimal.ZERO;
    public BigDecimal completedQty = BigDecimal.ZERO;

    public BigDecimal materialCost = BigDecimal.ZERO;
    public BigDecimal laborCost = BigDecimal.ZERO;
    public BigDecimal overheadCost = BigDecimal.ZERO;

    public LocalDate startDate;
    public LocalDate planDate;

    public String accountCode = "";
    public String deptCode = "";
    public String deptName;
    public String remarks;

    public BigDecimal totalCost() { return materialCost.add(laborCost).add(overheadCost); }

    /** できている数での単価。0 個なら計算できないので 0。 */
    public BigDecimal unitCost() {
        return completedQty.signum() == 0 ? BigDecimal.ZERO : Dec.round(Dec.div(totalCost(), completedQty), 4);
    }

    public BigDecimal progressRate() {
        return plannedQty.signum() == 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(completedQty.multiply(Dec.HUNDRED), plannedQty), 1);
    }

    @Override
    public String toString() { return lotNo + " " + (productName != null ? productName : productCode) + " " + Fmt.n0(totalCost()); }
}
