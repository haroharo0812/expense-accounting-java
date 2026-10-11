package kikan.core.models;

import java.math.BigDecimal;

/** 法人税 別表四の 1 行。 */
public class Schedule4Row {
    public String boxNo;
    public String itemName = "";
    public String adjustItemCode;

    /** 加算 / 減算 / 小計・合計 (null)。 */
    public String adjustType;

    /** 留保 / 社外流出。 */
    public String disposition;

    public BigDecimal amount = BigDecimal.ZERO;

    /** 会計データから提示する参考値 (SourceAccount がある項目)。 */
    public BigDecimal suggestedAmount;

    public boolean isTotal;
    public boolean isEditable;
    public String remarks;

    public String dispositionName() {
        return disposition == null ? "" : TaxCodes.dispositionName(disposition);
    }
}
