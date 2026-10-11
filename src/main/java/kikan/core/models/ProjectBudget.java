package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import kikan.core.Dec;

/** 実行予算 (版管理)。着工前に組み、変更のたびに版を上げる。 */
public final class ProjectBudget {
    public int budgetId;
    public int projectId;
    public String projectCode;
    public String projectName;
    public int version = 1;
    public String title = "当初予算";
    public LocalDate budgetDate = LocalDate.now();
    public BigDecimal totalAmount = BigDecimal.ZERO;
    public BigDecimal netAmount = BigDecimal.ZERO;
    public String status = Codes.BudgetDraft;
    public boolean isCurrent;
    public LocalDateTime fixedAt;
    public Integer fixedByUserId;
    public String fixedByName;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<ProjectBudgetLine> lines = new ArrayList<>();

    public boolean isFixed() { return Codes.BudgetFixed.equals(status); }
    public String statusName() { return isFixed() ? "確定" : "作成中"; }

    /** 原価区分ごとの合計 (税込)。 */
    public BigDecimal amountOf(String costCategory) {
        return Dec.sum(lines.stream().filter(l -> Objects.equals(l.costCategory, costCategory)).toList(), l -> l.amount);
    }
}
