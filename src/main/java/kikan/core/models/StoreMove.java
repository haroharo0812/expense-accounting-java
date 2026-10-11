package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import kikan.core.Dec;
import kikan.core.Fmt;

/** 店舗在庫の動き 1 件。 */
public final class StoreMove {
    public int moveId;
    public LocalDate moveDate = LocalDate.now();
    public String moveType = Codes.SMoveShip;

    public String fromStoreCode;
    public String fromStoreName;
    public String toStoreCode;
    public String toStoreName;

    public String productCode = "";
    public String productName;
    public BigDecimal quantity = BigDecimal.ZERO;
    public BigDecimal unitCost = BigDecimal.ZERO;
    public BigDecimal amount = BigDecimal.ZERO;

    public BigDecimal salePrice;
    public BigDecimal saleAmount;

    public String sourceType;
    public Integer sourceId;
    public String description;
    public LocalDateTime createdAt;
    public String createdByName;

    public String moveTypeName() { return Codes.storeMoveTypeName(moveType); }

    /** 売上のときの粗利。それ以外は 0。 */
    public BigDecimal grossProfit() {
        return Codes.SMoveSale.equals(moveType) ? Dec.nz(saleAmount).subtract(amount) : BigDecimal.ZERO;
    }

    @Override
    public String toString() {
        return Fmt.d(moveDate, "yyyy-MM-dd") + " " + moveTypeName() + " "
            + (productName != null ? productName : productCode) + " " + Fmt.n0(quantity);
    }
}
