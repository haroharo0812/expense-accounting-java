package kikan.core.models;

import java.math.BigDecimal;

/** 申告書の 1 行。 */
public class TaxReturnLine {
    public int taxReturnLineId;
    public int taxReturnId;
    public int lineNo;
    public String boxNo;
    public String itemName = "";
    public BigDecimal amount = BigDecimal.ZERO;
    public BigDecimal subAmount;
    public String category;
    public boolean isTotal;
    public String remarks;

    public TaxReturnLine() { }

    public TaxReturnLine(String boxNo, String itemName, BigDecimal amount,
        boolean isTotal, String category, String remarks) {
        this.boxNo = boxNo;
        this.itemName = itemName;
        this.amount = amount;
        this.isTotal = isTotal;
        this.category = category;
        this.remarks = remarks;
    }

    public TaxReturnLine(String boxNo, String itemName, BigDecimal amount) {
        this(boxNo, itemName, amount, false, null, null);
    }

    public TaxReturnLine(String boxNo, String itemName, BigDecimal amount, boolean isTotal) {
        this(boxNo, itemName, amount, isTotal, null, null);
    }

    public TaxReturnLine(String boxNo, String itemName, BigDecimal amount, boolean isTotal, String category) {
        this(boxNo, itemName, amount, isTotal, category, null);
    }
}
