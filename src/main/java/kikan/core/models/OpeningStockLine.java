package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;
import kikan.core.Fmt;

/** 在庫の品目別明細 1 行。 */
public final class OpeningStockLine {
    public int lineId;
    public int openingId;
    public int lineNo;

    public String productCode = "";
    public String productName;
    public String stockState = Codes.StockFinished;
    public String storeCode;
    public String storeName;

    public BigDecimal quantity = BigDecimal.ZERO;
    public BigDecimal unitCost = BigDecimal.ZERO;
    public BigDecimal amount = BigDecimal.ZERO;

    public String accountCode = "";
    public String accountName;
    public String deptCode = "";
    public String deptName;
    public String remarks;

    public String stockStateName() { return Codes.stockStateName(stockState); }
    public String placeLabel() {
        return storeCode == null || storeCode.isBlank() ? "本部" : (storeName != null ? storeName : storeCode);
    }

    /** 数量 × 単価。入力した金額との食い違いを見つけるために使う。 */
    public BigDecimal calculatedAmount() { return Dec.round(quantity.multiply(unitCost), 2); }

    @Override
    public String toString() {
        return (productName != null ? productName : productCode) + " " + Fmt.n0(quantity) + " × " + Fmt.n2(unitCost);
    }
}
