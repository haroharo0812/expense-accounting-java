package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 工事進行基準による収益・原価の計上。 */
public final class ProjectRevenue {
    public int projectRevenueId;
    public int projectId;
    public String projectCode;
    public String projectName;
    public int fiscalYear;
    public int periodNo;
    public BigDecimal recognizedRate = BigDecimal.ZERO;
    public BigDecimal revenueAmount = BigDecimal.ZERO;
    public BigDecimal costAmount = BigDecimal.ZERO;
    public Integer journalId;
    public String journalNo;
    public String status = Codes.BudgetDraft;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;

    public boolean isPosted() { return Codes.AllocPosted.equals(status); }
    public String statusName() { return isPosted() ? "計上済" : "未計上"; }
    public BigDecimal grossProfit() { return revenueAmount.subtract(costAmount); }
}
