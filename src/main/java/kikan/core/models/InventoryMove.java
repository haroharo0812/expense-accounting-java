package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 入出庫の履歴。 */
public final class InventoryMove {
    public int moveId;
    public LocalDate moveDate = LocalDate.now();
    public String productCode = "";
    public String productName;
    public String stockState = Codes.StockMaterial;
    public String moveType = Codes.MoveIn;

    /** 符号付きの数量。出庫は負。 */
    public BigDecimal quantity = BigDecimal.ZERO;

    public BigDecimal unitCost = BigDecimal.ZERO;
    public BigDecimal amount = BigDecimal.ZERO;
    public BigDecimal balanceQty = BigDecimal.ZERO;
    public String sourceType;
    public Integer sourceId;
    public String description;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public String createdByName;

    public String stockStateName() { return Codes.stockStateName(stockState); }
    public String moveTypeName() { return Codes.moveTypeName(moveType); }
}
