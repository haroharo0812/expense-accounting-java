package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

public final class SubcontractLine {
    public int subcontractLineId;
    public int subcontractId;
    public int lineNo;
    public String productCode = "";
    public String productName;
    public String unitName;
    public BigDecimal supplyQty = BigDecimal.ZERO;
    public BigDecimal unitPrice = BigDecimal.ZERO;
    public BigDecimal amount = BigDecimal.ZERO;
    public LocalDate suppliedDate;
    public Integer inventoryMoveId;
    public String remarks;

    public boolean isSupplied() { return suppliedDate != null; }
}
