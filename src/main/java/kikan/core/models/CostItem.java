package kikan.core.models;

/*====================================================================
 * 積算
 *==================================================================*/

/** 積算科目 (内訳書の階層)。 */
public final class CostItem {
    public String costItemCode = "";
    public String costItemName = "";
    public String parentCode;
    public int itemLevel = 1;
    public String costType = Codes.CostMaterial;
    public String unitName;
    public String accountCode;
    public int displayOrder;
    public boolean isActive = true;

    public String costTypeName() { return Codes.costTypeName(costType); }
    public String indented() { return "　".repeat(Math.max(0, itemLevel - 1)) + costItemName; }
}
