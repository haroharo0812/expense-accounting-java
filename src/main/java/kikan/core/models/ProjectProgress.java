package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import kikan.core.Fmt;

/** 出来高査定。月次で累計の進捗率と出来高金額を確定する。 */
public final class ProjectProgress {
    public int progressId;
    public int projectId;
    public String projectCode;
    public String projectName;
    public String periodYm = Fmt.d(LocalDate.now(), "yyyyMM");
    public LocalDate assessmentDate = LocalDate.now();

    /** 累計の出来高率 (%)。 */
    public BigDecimal progressRate = BigDecimal.ZERO;

    /** 累計の出来高金額 (税抜)。 */
    public BigDecimal assessedAmount = BigDecimal.ZERO;

    /** 前回までの累計出来高。当月の増加分を出すために持つ。 */
    public BigDecimal previousAmount = BigDecimal.ZERO;

    public String status = Codes.BudgetDraft;
    public Integer assessedByUserId;
    public String assessedByName;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public boolean isFixed() { return Codes.BudgetFixed.equals(status); }
    public String statusName() { return isFixed() ? "確定" : "査定中"; }

    /** 当月の出来高 (累計 − 前回累計)。 */
    public BigDecimal monthlyAmount() { return assessedAmount.subtract(previousAmount); }

    public String periodText() {
        return periodYm.length() == 6
            ? periodYm.substring(0, 4) + "年" + periodYm.substring(4) + "月"
            : periodYm;
    }
}
