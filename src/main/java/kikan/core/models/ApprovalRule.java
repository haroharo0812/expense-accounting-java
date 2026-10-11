package kikan.core.models;

import java.math.BigDecimal;

public class ApprovalRule {
    public int ruleId;

    /** 承認ルートの系統 (EXPENSE / RINGI / PURCHASE など)。 */
    public String ruleGroup = "EXPENSE";

    public String ruleName = "";
    public BigDecimal minAmount = BigDecimal.ZERO;
    public BigDecimal maxAmount = BigDecimal.ZERO;
    public int stepNo;
    public String stepName = "";
    public String approverType = Codes.ApproverDeptManager;
    public String approverRole;
    public Integer approverUserId;
    public boolean isActive = true;
}
