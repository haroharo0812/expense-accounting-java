package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import kikan.core.Dec;

/** 工事の予算・実績・進捗をまとめた行 (v_project_cost)。 */
public final class ProjectCostRow {
    public int projectId;
    public String projectCode = "";
    public String projectName = "";
    public String partnerCode = "";
    public String partnerName = "";
    public String deptCode = "";
    public String status = "";
    public String recognitionMethod = "";
    public BigDecimal contractAmount = BigDecimal.ZERO;
    public LocalDate startDate;
    public LocalDate endDate;
    public LocalDate actualEndDate;
    public BigDecimal budgetAmount = BigDecimal.ZERO;
    public BigDecimal actualCost = BigDecimal.ZERO;
    public BigDecimal laborCost = BigDecimal.ZERO;
    public BigDecimal laborHours = BigDecimal.ZERO;
    public BigDecimal progressRate = BigDecimal.ZERO;
    public BigDecimal assessedAmount = BigDecimal.ZERO;
    public BigDecimal recognizedRevenue = BigDecimal.ZERO;
    public BigDecimal recognizedCost = BigDecimal.ZERO;

    public String statusName() { return Codes.projectStatusName(status); }
    public String recognitionName() { return Codes.recognitionName(recognitionMethod); }

    /** 実行予算に対する消化率 (%)。 */
    public BigDecimal costRate() {
        return budgetAmount.signum() == 0 ? BigDecimal.ZERO
            : Dec.roundHalfUp(Dec.div(actualCost.multiply(Dec.HUNDRED), budgetAmount), 1);
    }

    /** 予算の残り。マイナスなら予算超過。 */
    public BigDecimal budgetRemaining() { return budgetAmount.subtract(actualCost); }

    public boolean isOverBudget() { return budgetAmount.signum() > 0 && actualCost.compareTo(budgetAmount) > 0; }

    /** 完成時の見込み利益 (請負金額 − 実行予算)。 */
    public BigDecimal plannedProfit() { return contractAmount.subtract(budgetAmount); }
}
