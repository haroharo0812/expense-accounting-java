package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;
import kikan.core.Fmt;

/** 基準生産計画。 */
public final class ProductionPlan {
    public int planId;
    public String planNo = "";
    public String title = "";
    public String deptCode = "";
    public String deptName;
    public LocalDate planFrom = LocalDate.now();
    public LocalDate planTo = LocalDate.now().plusDays(60);
    public String bucket = Codes.BucketWeek;
    public String status = Codes.PlanDraft;
    public LocalDateTime fixedAt;
    public Integer fixedByUserId;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<ProductionPlanLine> lines = new ArrayList<>();

    public String statusName() { return Codes.planStatusName(status); }
    public String bucketName() { return Codes.bucketName(bucket); }
    public boolean isEditable() { return Codes.PlanDraft.equals(status); }

    /** 所要量計算にかけられるか。 */
    public boolean canRunMrp() { return Codes.PlanFixed.equals(status); }

    public BigDecimal totalQty() { return Dec.sum(lines, l -> l.planQty); }
    public String periodText() { return Fmt.d(planFrom, "yyyy/MM/dd") + " 〜 " + Fmt.d(planTo, "yyyy/MM/dd"); }
}
