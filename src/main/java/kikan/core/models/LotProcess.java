package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** ロットの工程実績。 */
public final class LotProcess {
    public int lotProcessId;
    public int lotId;
    public int lineNo;
    public String processCode = "";
    public String processName;
    public String status = Codes.ProcWaiting;
    public BigDecimal planHours = BigDecimal.ZERO;
    public BigDecimal actualHours = BigDecimal.ZERO;
    public Integer userId;
    public String userName;
    public LocalDateTime startAt;
    public LocalDateTime finishAt;
    public BigDecimal laborCost = BigDecimal.ZERO;
    public BigDecimal overheadCost = BigDecimal.ZERO;
    public String outputState = Codes.StockWip;
    public String remarks;

    public String statusName() { return Codes.processStatusName(status); }
    public String outputStateName() { return Codes.stockStateName(outputState); }
    public BigDecimal totalCost() { return laborCost.add(overheadCost); }

    /** 標準時間との差。プラスなら余計にかかった。 */
    public BigDecimal hourDifference() { return actualHours.subtract(planHours); }
}
