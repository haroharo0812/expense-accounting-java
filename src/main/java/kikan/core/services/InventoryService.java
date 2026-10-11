package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.models.Codes;
import kikan.core.models.InventoryItem;
import kikan.core.models.InventoryMove;
import kikan.core.models.ManufacturingFilter;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.data.Database.p;

/**
 * 在庫。商品と状態 (材料 / 仕掛品 / 半製品 / 製品) の組で数量と評価額を持つ。
 *
 * 評価は移動平均。入庫のたびに
 * <pre>
 *   新単価 = (これまでの評価額 + 入庫額) ÷ (これまでの数量 + 入庫数量)
 * </pre>
 * を求め、出庫はその時点の単価で払い出す。
 *
 * 在庫を動かすと必ず入出庫の履歴を残すため、残高は履歴から再計算できる。
 */
public final class InventoryService {
    private final Database db;
    private final AuditService audit;

    public InventoryService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /** Summary の 1 行 (C# のタプル (StockState, Quantity, Amount))。 */
    public record StateSummary(String stockState, BigDecimal quantity, BigDecimal amount) { }

    /*================================================================
     * 参照
     *==============================================================*/

    public List<InventoryItem> listStock(ManufacturingFilter f) {
        return db.query("""

                SELECT i.ProductCode, p.ProductName, p.UnitName, i.StockState, i.Quantity, i.UnitCost,
                       i.Amount, i.UpdatedAt
                FROM dbo.t_inventory i
                INNER JOIN dbo.m_product p ON p.ProductCode = i.ProductCode
                WHERE (@State IS NULL OR i.StockState = @State)
                  AND (@Product IS NULL OR i.ProductCode = @Product)
                  AND (@Keyword IS NULL OR p.ProductName LIKE @Keyword OR i.ProductCode LIKE @Keyword)
                ORDER BY i.StockState, i.ProductCode;""",
                r -> {
                    var x = new InventoryItem();
                    x.productCode = r.getString("ProductCode");
                    x.productName = r.getStringOrNull("ProductName");
                    x.unitName = r.getStringOrNull("UnitName");
                    x.stockState = r.getString("StockState");
                    x.quantity = r.getDecimal("Quantity");
                    x.unitCost = r.getDecimal("UnitCost");
                    x.amount = r.getDecimal("Amount");
                    x.updatedAt = r.getDateTime("UpdatedAt");
                    return x;
                },
                p("@State", f.stockState), p("@Product", f.productCode),
                p("@Keyword", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword.strip() + "%"));
    }

    public InventoryItem getStock(String productCode, String stockState) {
        var f = new ManufacturingFilter();
        f.productCode = productCode;
        f.stockState = stockState;
        return listStock(f).stream().findFirst().orElse(null);
    }

    public List<InventoryMove> listMoves(ManufacturingFilter f) {
        return db.query("""

                SELECT m.MoveId, m.MoveDate, m.ProductCode, p.ProductName, m.StockState, m.MoveType,
                       m.Quantity, m.UnitCost, m.Amount, m.BalanceQty, m.SourceType, m.SourceId,
                       m.Description, m.CreatedAt, m.CreatedByUserId, u.UserName AS CreatedByName
                FROM dbo.t_inventory_move m
                INNER JOIN dbo.m_product p ON p.ProductCode = m.ProductCode
                INNER JOIN dbo.m_user u ON u.UserId = m.CreatedByUserId
                WHERE (@From IS NULL OR m.MoveDate >= @From)
                  AND (@To IS NULL OR m.MoveDate <= @To)
                  AND (@Product IS NULL OR m.ProductCode = @Product)
                  AND (@State IS NULL OR m.StockState = @State)
                ORDER BY m.MoveDate DESC, m.MoveId DESC;""",
                r -> {
                    var x = new InventoryMove();
                    x.moveId = r.getInt("MoveId");
                    x.moveDate = r.getDate("MoveDate");
                    x.productCode = r.getString("ProductCode");
                    x.productName = r.getStringOrNull("ProductName");
                    x.stockState = r.getString("StockState");
                    x.moveType = r.getString("MoveType");
                    x.quantity = r.getDecimal("Quantity");
                    x.unitCost = r.getDecimal("UnitCost");
                    x.amount = r.getDecimal("Amount");
                    x.balanceQty = r.getDecimal("BalanceQty");
                    x.sourceType = r.getStringOrNull("SourceType");
                    x.sourceId = r.getIntOrNull("SourceId");
                    x.description = r.getStringOrNull("Description");
                    x.createdAt = r.getDateTime("CreatedAt");
                    x.createdByUserId = r.getInt("CreatedByUserId");
                    x.createdByName = r.getStringOrNull("CreatedByName");
                    return x;
                },
                p("@From", f.from), p("@To", f.to),
                p("@Product", f.productCode), p("@State", f.stockState));
    }

    /*================================================================
     * 入出庫
     *==============================================================*/

    /** 入庫する (仕入・製造完成)。移動平均で単価を計算し直す。 */
    public void receive(User actor, String productCode, String stockState, BigDecimal quantity,
                        BigDecimal unitCost, LocalDate moveDate, String sourceType, Integer sourceId, String description) {
        if (quantity.signum() <= 0) throw new BusinessException("入庫数量は 0 より大きい値にしてください。");

        db.inTransaction((DbTx tx) -> {
            receiveInternal(tx, actor, productCode, stockState, quantity, unitCost,
                    moveDate, sourceType, sourceId, description);
        });
    }

    /** 出庫する (製造投入・売上)。在庫が足りなければ止める。 */
    public BigDecimal issue(User actor, String productCode, String stockState, BigDecimal quantity,
                            LocalDate moveDate, String sourceType, Integer sourceId, String description) {
        if (quantity.signum() <= 0) throw new BusinessException("出庫数量は 0 より大きい値にしてください。");

        return db.inTransaction((DbTx tx) -> {
            return issueInternal(tx, actor, productCode, stockState, quantity,
                    moveDate, sourceType, sourceId, description);
        });
    }

    /** 棚卸で数量を合わせる。差分だけを入出庫として記録する。 */
    public void adjust(User actor, String productCode, String stockState, BigDecimal actualQuantity,
                       LocalDate moveDate, String reason) {
        if (actualQuantity.signum() < 0) throw new BusinessException("実地数量に負の値は入力できません。");
        if (reason == null || reason.isBlank()) throw new BusinessException("棚卸調整の理由を入力してください。");

        db.inTransaction((DbTx tx) -> {
            var current = loadStock(tx, productCode, stockState);
            var diff = actualQuantity.subtract(current.quantity);

            if (diff.signum() == 0) throw new BusinessException("帳簿数量と一致しているため、調整は不要です。");

            var amount = Dec.roundHalfUp(diff.multiply(current.unitCost));
            var balance = actualQuantity;

            Database.execute(tx, """

                    UPDATE dbo.t_inventory
                    SET Quantity = @Qty, Amount = @Amount, UpdatedAt = SYSDATETIME()
                    WHERE ProductCode = @Code AND StockState = @State;""",
                    p("@Code", productCode), p("@State", stockState), p("@Qty", actualQuantity),
                    p("@Amount", Dec.roundHalfUp(actualQuantity.multiply(current.unitCost))));

            insertMove(tx, actor, moveDate, productCode, stockState, Codes.MoveAdjust,
                    diff, current.unitCost, amount, balance, "MANUAL", null, reason.strip());

            AuditService.log(tx, actor, "INVENTORY_ADJUSTED", "INVENTORY", productCode,
                    Codes.stockStateName(stockState) + " " + Fmt.n0(current.quantity) + " → " + Fmt.n0(actualQuantity)
                            + " (" + reason.strip() + ")");
        });
    }

    /*================================================================
     * トランザクション内から呼ぶ処理
     *==============================================================*/

    /** (C# では internal) 製造・生産のサービスから同じトランザクションで呼ぶ。 */
    public static void receiveInternal(DbTx tx, User actor,
                                       String productCode, String stockState, BigDecimal quantity, BigDecimal unitCost,
                                       LocalDate moveDate, String sourceType, Integer sourceId, String description) {
        var current = loadStock(tx, productCode, stockState);

        var amount = Dec.roundHalfUp(quantity.multiply(unitCost));
        var newQty = current.quantity.add(quantity);
        var newAmount = current.amount.add(amount);

        // 移動平均。数量が 0 になる場合は単価を持ち越す
        var newUnitCost = newQty.signum() > 0
                ? Dec.roundHalfUp(Dec.div(newAmount, newQty), 4)
                : current.unitCost;

        upsertStock(tx, productCode, stockState, newQty, newUnitCost, newAmount);

        insertMove(tx, actor, moveDate, productCode, stockState, Codes.MoveIn,
                quantity, unitCost, amount, newQty, sourceType, sourceId, description);
    }

    /** (C# では internal) 製造・生産のサービスから同じトランザクションで呼ぶ。戻り値は払い出した単価。 */
    public static BigDecimal issueInternal(DbTx tx, User actor,
                                           String productCode, String stockState, BigDecimal quantity,
                                           LocalDate moveDate, String sourceType, Integer sourceId, String description) {
        var current = loadStock(tx, productCode, stockState);

        if (current.quantity.compareTo(quantity) < 0) {
            throw new BusinessException(
                    "在庫が足りません。" + Codes.stockStateName(stockState) + " " + productCode + " : "
                            + "在庫 " + Fmt.n2(current.quantity) + " / 出庫 " + Fmt.n2(quantity));
        }

        var amount = Dec.roundHalfUp(quantity.multiply(current.unitCost));
        var newQty = current.quantity.subtract(quantity);
        var newAmount = current.amount.subtract(amount);
        if (newQty.signum() == 0) newAmount = BigDecimal.ZERO;

        upsertStock(tx, productCode, stockState, newQty, current.unitCost, newAmount);

        insertMove(tx, actor, moveDate, productCode, stockState, Codes.MoveOut,
                quantity.negate(), current.unitCost, amount.negate(), newQty, sourceType, sourceId, description);

        return current.unitCost;
    }

    private static InventoryItem loadStock(DbTx tx, String productCode, String stockState) {
        var item = Database.queryFirst(tx, """

                SELECT Quantity, UnitCost, Amount FROM dbo.t_inventory WITH (UPDLOCK)
                WHERE ProductCode = @Code AND StockState = @State;""",
                r -> {
                    var x = new InventoryItem();
                    x.productCode = productCode;
                    x.stockState = stockState;
                    x.quantity = r.getDecimal(0);
                    x.unitCost = r.getDecimal(1);
                    x.amount = r.getDecimal(2);
                    return x;
                },
                p("@Code", productCode), p("@State", stockState));
        if (item != null) return item;
        var x = new InventoryItem();
        x.productCode = productCode;
        x.stockState = stockState;
        return x;
    }

    private static void upsertStock(DbTx tx, String productCode, String stockState,
                                    BigDecimal quantity, BigDecimal unitCost, BigDecimal amount) {
        Database.execute(tx, """

                MERGE dbo.t_inventory WITH (HOLDLOCK) AS t
                USING (SELECT @Code AS ProductCode, @State AS StockState) AS s
                    ON t.ProductCode = s.ProductCode AND t.StockState = s.StockState
                WHEN MATCHED THEN
                    UPDATE SET Quantity = @Qty, UnitCost = @Unit, Amount = @Amount, UpdatedAt = SYSDATETIME()
                WHEN NOT MATCHED THEN
                    INSERT (ProductCode, StockState, Quantity, UnitCost, Amount)
                    VALUES (@Code, @State, @Qty, @Unit, @Amount);""",
                p("@Code", productCode), p("@State", stockState), p("@Qty", quantity),
                p("@Unit", unitCost), p("@Amount", amount));
    }

    private static void insertMove(DbTx tx, User actor,
                                   LocalDate moveDate, String productCode, String stockState, String moveType,
                                   BigDecimal quantity, BigDecimal unitCost, BigDecimal amount, BigDecimal balance,
                                   String sourceType, Integer sourceId, String description) {
        Database.execute(tx, """

                INSERT INTO dbo.t_inventory_move
                 (MoveDate, ProductCode, StockState, MoveType, Quantity, UnitCost, Amount, BalanceQty,
                  SourceType, SourceId, Description, CreatedByUserId)
                VALUES (@Date, @Code, @State, @Type, @Qty, @Unit, @Amount, @Balance, @SrcType, @SrcId, @Desc, @User);""",
                p("@Date", moveDate), p("@Code", productCode), p("@State", stockState),
                p("@Type", moveType), p("@Qty", quantity), p("@Unit", unitCost), p("@Amount", amount),
                p("@Balance", balance), p("@SrcType", sourceType), p("@SrcId", sourceId),
                p("@Desc", description), p("@User", actor.userId));
    }

    /** 在庫の評価額の合計 (状態ごと)。 */
    public List<StateSummary> summary() {
        return db.query("""

                SELECT StockState, SUM(Quantity) AS Quantity, SUM(Amount) AS Amount
                FROM dbo.t_inventory
                GROUP BY StockState
                ORDER BY CASE StockState WHEN N'MATERIAL' THEN 1 WHEN N'WIP' THEN 2
                                         WHEN N'SEMI' THEN 3 ELSE 4 END;""",
                r -> new StateSummary(r.getString(0), r.getDecimal(1), r.getDecimal(2)));
    }
}
