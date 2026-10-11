package kikan.core.models;

import java.math.BigDecimal;

/** 実行予算の明細。 */
public final class ProjectBudgetLine {
    public int budgetLineId;
    public int budgetId;
    public int lineNo;
    public String costCategory = Codes.CostMaterial;
    public String itemName = "";
    public String spec;
    public BigDecimal quantity = BigDecimal.ONE;
    public String unitName;
    public BigDecimal unitPrice = BigDecimal.ZERO;
    public BigDecimal amount = BigDecimal.ZERO;
    public String remarks;

    public String costCategoryName() { return Codes.costCategoryName(costCategory); }
}
