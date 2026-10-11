package kikan.core.models;

/** 配賦基準。共通費をどの規則で工事へ配るか。 */
public final class AllocationRule {
    public String ruleCode = "";
    public String ruleName = "";
    public String sourceAccount = "";
    public String sourceAccountName;
    public String targetAccount = "";
    public String targetAccountName;
    public String basisType = Codes.BasisCost;
    public String targetStatus;
    public String description;
    public int displayOrder = 100;
    public boolean isActive = true;

    public String basisName() { return Codes.basisTypeName(basisType); }

    @Override
    public String toString() { return ruleCode + " " + ruleName; }
}
