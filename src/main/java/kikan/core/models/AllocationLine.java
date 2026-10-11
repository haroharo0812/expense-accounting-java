package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;

/** 配賦の明細 (工事ごとの配賦額)。 */
public final class AllocationLine {
    public int allocationLineId;
    public int allocationId;
    public int projectId;
    public String projectCode;
    public String projectName;
    public BigDecimal basisValue = BigDecimal.ZERO;
    public BigDecimal ratio = BigDecimal.ZERO;
    public BigDecimal amount = BigDecimal.ZERO;

    public BigDecimal ratioPercent() { return Dec.roundHalfUp(ratio.multiply(Dec.HUNDRED), 2); }
}
