package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;

/** 販売計画 (ヘッダ)。 */
public final class SalesPlan {
    public int planId;
    public String planNo = "";
    public String title = "";
    public LocalDate planFrom = LocalDate.now().withDayOfMonth(1);
    public LocalDate planTo = LocalDate.now().withDayOfMonth(1).plusMonths(3).minusDays(1);
    public String status = Codes.PlanDraft;
    public LocalDateTime fixedAt;
    public String fixedByName;
    public Integer productionPlanId;
    public String productionPlanNo;
    public LocalDateTime releasedAt;
    public String remarks;
    public LocalDateTime createdAt;
    public String createdByName;

    public List<SalesPlanLine> lines = new ArrayList<>();

    public String statusName() { return Codes.planStatusName(status); }
    public boolean isEditable() { return Codes.PlanDraft.equals(status); }

    /** 生産計画へ展開済みか。 */
    public boolean isReleased() { return productionPlanId != null && productionPlanId > 0; }

    public BigDecimal totalQty() { return Dec.sum(lines, l -> l.planQty); }
    public BigDecimal totalAmount() { return Dec.sum(lines, l -> l.planAmount); }

    @Override
    public String toString() { return planNo + " " + title; }
}
