package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import kikan.core.Dec;

public final class ProductionPlanLine {
    public int planLineId;
    public int planId;
    public int lineNo;
    public String productCode = "";
    public String productName;
    public String unitName;
    public LocalDate dueDate = LocalDate.now().plusDays(14);
    public BigDecimal planQty = BigDecimal.ZERO;
    public String demandType = Codes.DemandForecast;
    public Integer salesQuotationId;
    public BigDecimal releasedQty = BigDecimal.ZERO;
    public String remarks;

    public String demandTypeName() { return Codes.demandTypeName(demandType); }
    public BigDecimal remainingQty() { return Dec.max(BigDecimal.ZERO, planQty.subtract(releasedQty)); }
    public boolean isFullyReleased() { return releasedQty.compareTo(planQty) >= 0; }
}
