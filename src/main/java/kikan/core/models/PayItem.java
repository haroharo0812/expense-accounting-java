package kikan.core.models;

/*====================================================================
 * 給与
 *==================================================================*/

/** 支給控除項目。 */
public class PayItem {
    public String payItemCode = "";
    public String payItemName = "";
    public String itemType = Codes.PayEarning;
    public String calcType = Codes.PayFixed;

    /** 課税対象か。通勤手当のような非課税の支給は 0 にする。 */
    public boolean isTaxable = true;

    /** 社会保険の算定基礎に入れるか。 */
    public boolean isInsuranceBase = true;

    /** 割増賃金 (時間外手当) の基礎に入れるか。通勤手当・家族手当は法律上の除外項目。 */
    public boolean isOvertimeBase = true;

    public String accountCode;
    public int displayOrder = 100;
    public boolean isActive = true;

    public String itemTypeName() {
        return Codes.payItemTypeName(itemType);
    }
    public String calcTypeName() {
        return Codes.payCalcTypeName(calcType);
    }
    public boolean isEarning() {
        return Codes.PayEarning.equals(itemType);
    }

    @Override
    public String toString() {
        return payItemName;
    }
}
