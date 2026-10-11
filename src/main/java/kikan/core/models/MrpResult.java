package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 所要量計算の結果 1 行 (品目 × 期日)。 */
public final class MrpResult {
    public int mrpResultId;
    public int mrpRunId;
    public String productCode = "";
    public String productName;
    public String unitName;

    /** 部品表の階層。0 = 製品。 */
    public int bomLevel;

    public LocalDate dueDate;
    public BigDecimal grossQty = BigDecimal.ZERO;
    public BigDecimal onHandQty = BigDecimal.ZERO;
    public BigDecimal scheduledQty = BigDecimal.ZERO;
    public BigDecimal safetyQty = BigDecimal.ZERO;
    public BigDecimal netQty = BigDecimal.ZERO;
    public BigDecimal orderQty = BigDecimal.ZERO;
    public String sourceType = Codes.SourceMake;
    public int leadTimeDays;
    public LocalDate startDate;
    public String partnerCode;
    public String partnerName;
    public boolean isReleased;
    public Integer lotId;
    public Integer purchaseOrderId;
    public Integer subcontractId;
    public String remarks;

    public String sourceTypeName() { return Codes.sourceTypeName(sourceType); }
    public boolean hasShortage() { return netQty.signum() > 0; }

    /** 着手日が今日より前 = 間に合わない。 */
    public boolean isLate() { return hasShortage() && startDate != null && startDate.isBefore(LocalDate.now()); }

    public String levelIndent() { return "　".repeat(Math.max(0, Math.min(bomLevel, 6))); }
}
