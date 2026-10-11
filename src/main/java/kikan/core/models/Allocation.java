package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 配賦の実行結果。 */
public final class Allocation {
    public int allocationId;
    public String ruleCode = "";
    public String ruleName;
    public String periodYm = "";
    public BigDecimal sourceAmount = BigDecimal.ZERO;
    public int projectCount;
    public Integer journalId;
    public String journalNo;
    public String status = Codes.AllocDraft;
    public LocalDateTime createdAt;
    public int createdByUserId;

    public List<AllocationLine> lines = new ArrayList<>();

    public boolean isPosted() { return Codes.AllocPosted.equals(status); }

    public String statusName() {
        if (Codes.AllocPosted.equals(status)) return "計上済";
        if (Codes.AllocCanceled.equals(status)) return "取消";
        return "未計上";
    }

    public String periodText() {
        return periodYm.length() == 6
            ? periodYm.substring(0, 4) + "年" + periodYm.substring(4) + "月"
            : periodYm;
    }
}
