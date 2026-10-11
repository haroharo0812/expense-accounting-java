package kikan.core.models;

/** 法人税 別表四の項目マスタ。 */
public class TaxAdjustItem {
    public String adjustItemCode = "";
    public String itemName = "";
    public String adjustType = TaxCodes.AdjustAdd;
    public String disposition = TaxCodes.DispositionReserve;
    public String description;
    public String sourceAccount;
    public String sourceAccountName;
    public boolean isBuiltIn;
    public int displayOrder;
    public boolean isActive = true;

    public String adjustTypeName() {
        return TaxCodes.AdjustAdd.equals(adjustType) ? "加算" : "減算";
    }
    public String dispositionName() {
        return TaxCodes.dispositionName(disposition);
    }

    @Override
    public String toString() {
        return adjustTypeName() + " " + itemName;
    }
}
