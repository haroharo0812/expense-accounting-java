package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.ProductCostApply;
import kikan.core.models.ProductCostCandidate;
import kikan.core.models.SalesPlan;
import kikan.core.models.SalesPlanLine;
import kikan.core.models.SalesPlanNetLine;
import kikan.core.models.SalesPlanReleaseResult;
import kikan.core.models.SellThroughResult;
import kikan.core.models.SellThroughRow;
import kikan.core.models.Store;
import kikan.core.models.StoreMove;
import kikan.core.models.StoreStock;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import static kikan.core.data.Database.p;

/**
 * 製造小売 (SPA)。作ったものを自分の店で売る形を扱う。
 *
 * <pre>
 *   販売計画 ─→ 正味所要量 ─→ 生産計画 ─→ (所要量計算) ─→ 製造ロット
 *                                                            │
 *                                          完成したロットの単価
 *                                                            ↓
 *                          本部在庫 ─ 出荷 → 店舗在庫 ─ 店頭売上 → 粗利・消化率
 * </pre>
 *
 * 本部 (倉庫) の在庫は既存の t_inventory、店舗の在庫は t_store_stock。
 * 出荷は「本部から出庫して、店舗へ入れる」1 つの操作として扱う。
 * 出庫だけ通って入庫で落ちると在庫が消えるため、必ず同じトランザクションで行う。
 */
public final class SpaService {

    private final Database db;
    private final AuditService audit;

    public SpaService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /*================================================================
     * 設定
     *==============================================================*/

    private String config(String key, String fallback) {
        var v = db.queryFirst("SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = @Key;",
                r -> r.getString(0), p("@Key", key));
        return v != null && !v.isEmpty() ? v : fallback;
    }

    /** 消化率がこれを下回ると注意を出す (%)。 */
    public BigDecimal warnPercent() {
        try {
            return new BigDecimal(config(Codes.CfgSpaSellThroughWarn, "60").strip().replace(",", ""));
        } catch (NumberFormatException ex) {
            return new BigDecimal("60");
        }
    }

    /** 製造原価を商品原価へ引き継ぐ既定の方法。 */
    public String costMethod() {
        var v = config(Codes.CfgSpaCostMethod, Codes.CostMethodLatest).toUpperCase(Locale.ROOT);
        return v.equals(Codes.CostMethodAverage) ? Codes.CostMethodAverage : Codes.CostMethodLatest;
    }

    /** 生産計画へ展開するとき、安全在庫を上乗せするか。 */
    public boolean useSafetyStock() {
        return config(Codes.CfgSpaPlanUseSafety, "1").equals("1");
    }

    /*================================================================
     * 店舗
     *==============================================================*/

    private static final String StoreSelect = """

SELECT s.StoreCode, s.StoreName, s.StoreKana, s.StoreType, s.DeptCode, d.DeptName,
       s.AreaName, s.FloorSpace, s.OpenDate, s.CloseDate, s.Remarks, s.DisplayOrder, s.IsActive
FROM dbo.m_store s
LEFT JOIN dbo.m_department d ON d.DeptCode = s.DeptCode""";

    private static Store mapStore(Row r) throws SQLException {
        var s = new Store();
        s.storeCode = r.getString("StoreCode");
        s.storeName = r.getString("StoreName");
        s.storeKana = r.getStringOrNull("StoreKana");
        s.storeType = r.getString("StoreType");
        s.deptCode = r.getStringOrNull("DeptCode");
        s.deptName = r.getStringOrNull("DeptName");
        s.areaName = r.getStringOrNull("AreaName");
        s.floorSpace = r.getDecimalOrNull("FloorSpace");
        s.openDate = r.getDateOrNull("OpenDate");
        s.closeDate = r.getDateOrNull("CloseDate");
        s.remarks = r.getStringOrNull("Remarks");
        s.displayOrder = r.getInt("DisplayOrder");
        s.isActive = r.getBool("IsActive");
        return s;
    }

    public List<Store> listStores() {
        return listStores(true);
    }

    public List<Store> listStores(boolean activeOnly) {
        return db.query(StoreSelect + """

WHERE (@ActiveOnly = 0 OR s.IsActive = 1)
ORDER BY s.DisplayOrder, s.StoreCode;""", SpaService::mapStore, p("@ActiveOnly", activeOnly));
    }

    public Store getStore(String storeCode) {
        return db.queryFirst(StoreSelect + """

WHERE s.StoreCode = @Code;""", SpaService::mapStore, p("@Code", storeCode));
    }

    public void saveStore(User actor, Store s, boolean isNew) {
        if (isBlank(s.storeCode)) throw new BusinessException("店舗コードを入力してください。");
        if (isBlank(s.storeName)) throw new BusinessException("店舗名を入力してください。");
        if (s.storeCode.length() > 20) throw new BusinessException("店舗コードは 20 文字以内で入力してください。");
        if (s.closeDate != null && s.openDate != null && s.closeDate.isBefore(s.openDate))
            throw new BusinessException("閉店日は開店日以降にしてください。");
        if (s.floorSpace != null && s.floorSpace.signum() < 0) throw new BusinessException("売場面積に負の値は入力できません。");

        if (isNew && getStore(s.storeCode) != null)
            throw new BusinessException("店舗コード '" + s.storeCode + "' は既に登録されています。");

        db.execute("""

MERGE dbo.m_store WITH (HOLDLOCK) AS t
USING (SELECT @Code AS StoreCode) AS s ON t.StoreCode = s.StoreCode
WHEN MATCHED THEN UPDATE SET
    StoreName = @Name, StoreKana = @Kana, StoreType = @Type, DeptCode = @Dept,
    AreaName = @Area, FloorSpace = @Floor, OpenDate = @Open, CloseDate = @Close,
    Remarks = @Remarks, DisplayOrder = @Order, IsActive = @Active, UpdatedAt = SYSDATETIME()
WHEN NOT MATCHED THEN INSERT
    (StoreCode, StoreName, StoreKana, StoreType, DeptCode, AreaName, FloorSpace,
     OpenDate, CloseDate, Remarks, DisplayOrder, IsActive)
    VALUES (@Code, @Name, @Kana, @Type, @Dept, @Area, @Floor,
            @Open, @Close, @Remarks, @Order, @Active);""",
                p("@Code", s.storeCode.strip()), p("@Name", s.storeName.strip()), p("@Kana", s.storeKana),
                p("@Type", s.storeType), p("@Dept", isBlank(s.deptCode) ? null : s.deptCode),
                p("@Area", s.areaName), p("@Floor", s.floorSpace),
                p("@Open", s.openDate), p("@Close", s.closeDate),
                p("@Remarks", s.remarks), p("@Order", s.displayOrder), p("@Active", s.isActive));

        audit.log(actor, isNew ? "STORE_CREATED" : "STORE_UPDATED", "STORE",
                s.storeCode, s.storeName + " (" + s.storeTypeName() + ")");
    }

    public void deleteStore(User actor, String storeCode) {
        var used = Conv.toInt(db.scalar("""

SELECT (SELECT COUNT(*) FROM dbo.t_store_stock WHERE StoreCode = @Code)
     + (SELECT COUNT(*) FROM dbo.t_store_move WHERE FromStoreCode = @Code OR ToStoreCode = @Code)
     + (SELECT COUNT(*) FROM dbo.t_sales_plan_line WHERE StoreCode = @Code);""",
                p("@Code", storeCode)));

        // 在庫や動きが付いた店舗を消すと、過去の売上がどの店のものか分からなくなる。
        // 使わなくなった店舗は「閉店日を入れて無効にする」で残す。
        if (used > 0)
            throw new BusinessException(
                    "この店舗には在庫・動き・計画が " + Fmt.n0(used) + " 件あるため削除できません。閉店日を入れて無効にしてください。");

        db.execute("DELETE FROM dbo.m_store WHERE StoreCode = @Code;", p("@Code", storeCode));
        audit.log(actor, "STORE_DELETED", "STORE", storeCode, null);
    }

    /*================================================================
     * 店舗在庫
     *==============================================================*/

    private static StoreStock mapStock(Row r) throws SQLException {
        var k = new StoreStock();
        k.storeCode = r.getString("StoreCode");
        k.storeName = r.getStringOrNull("StoreName");
        k.productCode = r.getString("ProductCode");
        k.productName = r.getStringOrNull("ProductName");
        k.categoryName = r.getStringOrNull("CategoryName");
        k.quantity = r.getDecimal("Quantity");
        k.unitCost = r.getDecimal("UnitCost");
        k.amount = r.getDecimal("Amount");
        k.receivedQty = r.getDecimal("ReceivedQty");
        k.soldQty = r.getDecimal("SoldQty");
        k.salesAmount = r.getDecimal("SalesAmount");
        k.costAmount = r.getDecimal("CostAmount");
        k.firstReceivedAt = r.getDateOrNull("FirstReceivedAt");
        k.lastSoldAt = r.getDateOrNull("LastSoldAt");
        return k;
    }

    public List<StoreStock> listStoreStock() {
        return listStoreStock(null, null, false);
    }

    public List<StoreStock> listStoreStock(String storeCode) {
        return listStoreStock(storeCode, null, false);
    }

    public List<StoreStock> listStoreStock(String storeCode, String productCode) {
        return listStoreStock(storeCode, productCode, false);
    }

    /** 店舗在庫の一覧。店舗・商品で絞れる。 */
    public List<StoreStock> listStoreStock(String storeCode, String productCode, boolean hideZero) {
        return db.query("""

SELECT k.StoreCode, s.StoreName, k.ProductCode, p.ProductName, p.CategoryName,
       k.Quantity, k.UnitCost, k.Amount, k.ReceivedQty, k.SoldQty,
       k.SalesAmount, k.CostAmount, k.FirstReceivedAt, k.LastSoldAt
FROM dbo.t_store_stock k
INNER JOIN dbo.m_store s ON s.StoreCode = k.StoreCode
INNER JOIN dbo.m_product p ON p.ProductCode = k.ProductCode
WHERE (@Store IS NULL OR k.StoreCode = @Store)
  AND (@Product IS NULL OR k.ProductCode LIKE '%' + @Product + '%' OR p.ProductName LIKE '%' + @Product + '%')
  AND (@HideZero = 0 OR k.Quantity <> 0)
ORDER BY s.DisplayOrder, k.StoreCode, k.ProductCode;""", SpaService::mapStock,
                p("@Store", storeCode), p("@Product", productCode), p("@HideZero", hideZero));
    }

    private static StoreMove mapMove(Row r) throws SQLException {
        var m = new StoreMove();
        m.moveId = r.getInt("MoveId");
        m.moveDate = r.getDate("MoveDate");
        m.moveType = r.getString("MoveType");
        m.fromStoreCode = r.getStringOrNull("FromStoreCode");
        m.fromStoreName = r.getStringOrNull("FromStoreName");
        m.toStoreCode = r.getStringOrNull("ToStoreCode");
        m.toStoreName = r.getStringOrNull("ToStoreName");
        m.productCode = r.getString("ProductCode");
        m.productName = r.getStringOrNull("ProductName");
        m.quantity = r.getDecimal("Quantity");
        m.unitCost = r.getDecimal("UnitCost");
        m.amount = r.getDecimal("Amount");
        m.salePrice = r.getDecimalOrNull("SalePrice");
        m.saleAmount = r.getDecimalOrNull("SaleAmount");
        m.sourceType = r.getStringOrNull("SourceType");
        m.sourceId = r.getIntOrNull("SourceId");
        m.description = r.getStringOrNull("Description");
        m.createdAt = r.getDateTime("CreatedAt");
        m.createdByName = r.getStringOrNull("CreatedByName");
        return m;
    }

    public List<StoreMove> listMoves(LocalDate from, LocalDate to) {
        return listMoves(from, to, null, null, 500);
    }

    public List<StoreMove> listMoves(LocalDate from, LocalDate to, String storeCode) {
        return listMoves(from, to, storeCode, null, 500);
    }

    public List<StoreMove> listMoves(LocalDate from, LocalDate to, String storeCode, String moveType) {
        return listMoves(from, to, storeCode, moveType, 500);
    }

    public List<StoreMove> listMoves(LocalDate from, LocalDate to, String storeCode, String moveType, int max) {
        return db.query("""

SELECT TOP (@Max) m.MoveId, m.MoveDate, m.MoveType,
       m.FromStoreCode, sf.StoreName AS FromStoreName,
       m.ToStoreCode,   st.StoreName AS ToStoreName,
       m.ProductCode, p.ProductName, m.Quantity, m.UnitCost, m.Amount,
       m.SalePrice, m.SaleAmount, m.SourceType, m.SourceId, m.Description,
       m.CreatedAt, u.UserName AS CreatedByName
FROM dbo.t_store_move m
LEFT JOIN dbo.m_store sf ON sf.StoreCode = m.FromStoreCode
LEFT JOIN dbo.m_store st ON st.StoreCode = m.ToStoreCode
LEFT JOIN dbo.m_product p ON p.ProductCode = m.ProductCode
LEFT JOIN dbo.m_user u ON u.UserId = m.CreatedByUserId
WHERE m.MoveDate BETWEEN @From AND @To
  AND (@Store IS NULL OR m.FromStoreCode = @Store OR m.ToStoreCode = @Store)
  AND (@Type IS NULL OR m.MoveType = @Type)
ORDER BY m.MoveDate DESC, m.MoveId DESC;""", SpaService::mapMove,
                p("@From", from), p("@To", to), p("@Store", storeCode),
                p("@Type", moveType), p("@Max", max));
    }

    /*================================================================
     * 出荷・移動・売上
     *==============================================================*/

    public BigDecimal shipToStore(User actor, String storeCode, String productCode,
                                  BigDecimal quantity, LocalDate moveDate) {
        return shipToStore(actor, storeCode, productCode, quantity, moveDate, Codes.StockFinished, null);
    }

    public BigDecimal shipToStore(User actor, String storeCode, String productCode,
                                  BigDecimal quantity, LocalDate moveDate, String stockState) {
        return shipToStore(actor, storeCode, productCode, quantity, moveDate, stockState, null);
    }

    /**
     * 本部 (倉庫) から店舗へ出荷する。
     * 本部の在庫を出庫し、その単価のまま店舗在庫へ入れる。
     * 出荷した数は消化率の分母 (ReceivedQty) に積む。
     */
    public BigDecimal shipToStore(User actor, String storeCode, String productCode,
                                  BigDecimal quantity, LocalDate moveDate, String stockState,
                                  String description) {
        if (quantity.signum() <= 0) throw new BusinessException("出荷数は 0 より大きい値にしてください。");
        var store = getStore(storeCode);
        if (store == null) throw new BusinessException("店舗が見つかりません。");
        if (!store.isActive) throw new BusinessException(store.storeName + " は無効になっています。");
        if (store.isClosedOn(moveDate))
            throw new BusinessException(store.storeName + " は " + Fmt.d(store.closeDate, "yyyy-MM-dd") + " に閉店しています。");

        return db.inTransaction(tx -> {
            // 本部から出す。足りなければここで止まる (店舗在庫は増えない)
            var unitCost = InventoryService.issueInternal(tx, actor, productCode, stockState,
                    quantity, moveDate, "STORE_SHIP", null,
                    description != null ? description : store.storeName + " へ出荷");

            var amount = Dec.roundHalfUp(quantity.multiply(unitCost), 2);

            addStoreStock(tx, storeCode, productCode, quantity, amount,
                    quantity, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    moveDate, null);

            insertMove(tx, actor, moveDate, Codes.SMoveShip, null, storeCode,
                    productCode, quantity, unitCost, amount, null, null,
                    description != null ? description : "本部 → " + store.storeName);

            AuditService.log(tx, actor, "STORE_SHIPPED", "STORE_STOCK",
                    storeCode + "/" + productCode, Fmt.n0(quantity) + " @ " + Fmt.n2(unitCost));
            return unitCost;
        });
    }

    public void transferBetweenStores(User actor, String fromStoreCode, String toStoreCode,
                                      String productCode, BigDecimal quantity, LocalDate moveDate) {
        transferBetweenStores(actor, fromStoreCode, toStoreCode, productCode, quantity, moveDate, null);
    }

    /** 店舗から店舗へ移す。売れている店へ在庫を寄せるための操作。 */
    public void transferBetweenStores(User actor, String fromStoreCode, String toStoreCode,
                                      String productCode, BigDecimal quantity, LocalDate moveDate, String description) {
        if (quantity.signum() <= 0) throw new BusinessException("移動数は 0 より大きい値にしてください。");
        if (fromStoreCode != null && fromStoreCode.equalsIgnoreCase(toStoreCode))
            throw new BusinessException("同じ店舗へは移動できません。");

        var from = getStore(fromStoreCode);
        if (from == null) throw new BusinessException("移動元の店舗が見つかりません。");
        var to = getStore(toStoreCode);
        if (to == null) throw new BusinessException("移動先の店舗が見つかりません。");
        if (to.isClosedOn(moveDate))
            throw new BusinessException(to.storeName + " は " + Fmt.d(to.closeDate, "yyyy-MM-dd") + " に閉店しています。");

        db.inTransaction(tx -> {
            var stock = loadStoreStock(tx, fromStoreCode, productCode);
            if (stock.quantity.compareTo(quantity) < 0)
                throw new BusinessException(
                        from.storeName + " の在庫が足りません。在庫 " + Fmt.n0(stock.quantity) + " / 移動 " + Fmt.n0(quantity));

            var amount = Dec.roundHalfUp(quantity.multiply(stock.unitCost), 2);

            // 移動元は減らすだけ。投入数 (ReceivedQty) も一緒に減らさないと、
            // 移した店の消化率が「入れていないのに売れた」形で 100% を超える
            addStoreStock(tx, fromStoreCode, productCode, quantity.negate(), amount.negate(),
                    quantity.negate(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    null, null);

            addStoreStock(tx, toStoreCode, productCode, quantity, amount,
                    quantity, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    moveDate, null);

            insertMove(tx, actor, moveDate, Codes.SMoveTransfer, fromStoreCode, toStoreCode,
                    productCode, quantity, stock.unitCost, amount, null, null,
                    description != null ? description : from.storeName + " → " + to.storeName);

            AuditService.log(tx, actor, "STORE_TRANSFERRED", "STORE_STOCK",
                    fromStoreCode + "→" + toStoreCode + "/" + productCode, Fmt.n0(quantity));
        });
    }

    public void returnToWarehouse(User actor, String storeCode, String productCode,
                                  BigDecimal quantity, LocalDate moveDate) {
        returnToWarehouse(actor, storeCode, productCode, quantity, moveDate, Codes.StockFinished, null);
    }

    public void returnToWarehouse(User actor, String storeCode, String productCode,
                                  BigDecimal quantity, LocalDate moveDate, String stockState) {
        returnToWarehouse(actor, storeCode, productCode, quantity, moveDate, stockState, null);
    }

    /** 店舗から本部へ戻す (返品)。 */
    public void returnToWarehouse(User actor, String storeCode, String productCode,
                                  BigDecimal quantity, LocalDate moveDate, String stockState,
                                  String description) {
        if (quantity.signum() <= 0) throw new BusinessException("返品数は 0 より大きい値にしてください。");
        var store = getStore(storeCode);
        if (store == null) throw new BusinessException("店舗が見つかりません。");

        db.inTransaction(tx -> {
            var stock = loadStoreStock(tx, storeCode, productCode);
            if (stock.quantity.compareTo(quantity) < 0)
                throw new BusinessException(
                        store.storeName + " の在庫が足りません。在庫 " + Fmt.n0(stock.quantity) + " / 返品 " + Fmt.n0(quantity));

            var amount = Dec.roundHalfUp(quantity.multiply(stock.unitCost), 2);

            addStoreStock(tx, storeCode, productCode, quantity.negate(), amount.negate(),
                    quantity.negate(), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    null, null);

            InventoryService.receiveInternal(tx, actor, productCode, stockState,
                    quantity, stock.unitCost, moveDate, "STORE_RETURN", null,
                    description != null ? description : store.storeName + " から返品");

            insertMove(tx, actor, moveDate, Codes.SMoveReturn, storeCode, null,
                    productCode, quantity, stock.unitCost, amount, null, null,
                    description != null ? description : store.storeName + " → 本部");

            AuditService.log(tx, actor, "STORE_RETURNED", "STORE_STOCK",
                    storeCode + "/" + productCode, Fmt.n0(quantity));
        });
    }

    public BigDecimal registerSale(User actor, String storeCode, String productCode,
                                   BigDecimal quantity, BigDecimal salePrice, LocalDate moveDate) {
        return registerSale(actor, storeCode, productCode, quantity, salePrice, moveDate, null);
    }

    /**
     * 店頭で売れたぶんを登録する。
     * 売価は値引きすることがあるので、商品マスタの標準売価ではなく実際の値を受け取る。
     */
    public BigDecimal registerSale(User actor, String storeCode, String productCode,
                                   BigDecimal quantity, BigDecimal salePrice, LocalDate moveDate, String description) {
        if (quantity.signum() <= 0) throw new BusinessException("販売数は 0 より大きい値にしてください。");
        if (salePrice.signum() < 0) throw new BusinessException("売価に負の値は入力できません。");

        var store = getStore(storeCode);
        if (store == null) throw new BusinessException("店舗が見つかりません。");

        return db.inTransaction(tx -> {
            var stock = loadStoreStock(tx, storeCode, productCode);
            if (stock.quantity.compareTo(quantity) < 0)
                throw new BusinessException(
                        store.storeName + " の在庫が足りません。在庫 " + Fmt.n0(stock.quantity) + " / 販売 " + Fmt.n0(quantity));

            var cost = Dec.roundHalfUp(quantity.multiply(stock.unitCost), 2);
            var sales = Dec.roundHalfUp(quantity.multiply(salePrice), 2);

            addStoreStock(tx, storeCode, productCode, quantity.negate(), cost.negate(),
                    BigDecimal.ZERO, quantity, sales, cost,
                    null, moveDate);

            insertMove(tx, actor, moveDate, Codes.SMoveSale, storeCode, null,
                    productCode, quantity, stock.unitCost, cost, salePrice, sales,
                    description != null ? description : store.storeName + " 店頭売上");

            AuditService.log(tx, actor, "STORE_SOLD", "STORE_STOCK",
                    storeCode + "/" + productCode, Fmt.n0(quantity) + " × " + Fmt.n0(salePrice) + " = " + Fmt.n0(sales));

            return sales.subtract(cost);   // 粗利
        });
    }

    /** 棚卸で店舗の数量を合わせる。 */
    public BigDecimal adjustStoreStock(User actor, String storeCode, String productCode,
                                       BigDecimal actualQuantity, LocalDate moveDate, String reason) {
        if (actualQuantity.signum() < 0) throw new BusinessException("実地数量に負の値は入力できません。");
        if (isBlank(reason)) throw new BusinessException("棚卸調整の理由を入力してください。");

        return db.inTransaction(tx -> {
            var stock = loadStoreStock(tx, storeCode, productCode);
            var diff = actualQuantity.subtract(stock.quantity);
            if (diff.signum() == 0) throw new BusinessException("帳簿数量と一致しているため、調整は不要です。");

            var amount = Dec.roundHalfUp(diff.multiply(stock.unitCost), 2);

            // 棚卸の差は投入数には触らない。
            // 数え間違いや紛失を「店に入れた数」に混ぜると、消化率の意味が変わる
            addStoreStock(tx, storeCode, productCode, diff, amount,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    null, null);

            insertMove(tx, actor, moveDate, Codes.SMoveAdjust, storeCode, null,
                    productCode, diff, stock.unitCost, amount, null, null, reason.strip());

            AuditService.log(tx, actor, "STORE_ADJUSTED", "STORE_STOCK",
                    storeCode + "/" + productCode,
                    Fmt.n0(stock.quantity) + " → " + Fmt.n0(actualQuantity) + " (" + reason.strip() + ")");
            return diff;
        });
    }

    /*----------------------------------------------------------------
     * 店舗在庫の読み書き (トランザクション内)
     *--------------------------------------------------------------*/

    private static StoreStock loadStoreStock(DbTx tx, String storeCode, String productCode) {
        var row = Database.queryFirst(tx, """

SELECT Quantity, UnitCost, Amount FROM dbo.t_store_stock WITH (UPDLOCK, HOLDLOCK)
WHERE StoreCode = @Store AND ProductCode = @Product;""",
                r -> {
                    var k = new StoreStock();
                    k.storeCode = storeCode;
                    k.productCode = productCode;
                    k.quantity = r.getDecimal(0);
                    k.unitCost = r.getDecimal(1);
                    k.amount = r.getDecimal(2);
                    return k;
                }, p("@Store", storeCode), p("@Product", productCode));

        if (row != null) return row;
        var empty = new StoreStock();
        empty.storeCode = storeCode;
        empty.productCode = productCode;
        return empty;
    }

    /**
     * 店舗在庫に差分を足す。単価は金額 ÷ 数量で持ち直す (移動平均)。
     * 数量が 0 になったときは、直前の単価を残す。次に入ってくるまでの目安になる。
     */
    private static void addStoreStock(DbTx tx, String storeCode, String productCode,
                                      BigDecimal qtyDelta, BigDecimal amountDelta,
                                      BigDecimal receivedDelta, BigDecimal soldDelta,
                                      BigDecimal salesDelta, BigDecimal costDelta,
                                      LocalDate receivedAt, LocalDate soldAt) {
        var current = loadStoreStock(tx, storeCode, productCode);

        var newQty = current.quantity.add(qtyDelta);
        var newAmount = current.amount.add(amountDelta);
        if (newQty.signum() == 0) newAmount = BigDecimal.ZERO;

        var newUnitCost = newQty.signum() > 0
                ? Dec.roundHalfUp(Dec.div(newAmount, newQty), 4)
                : current.unitCost;

        Database.execute(tx, """

MERGE dbo.t_store_stock WITH (HOLDLOCK) AS t
USING (SELECT @Store AS StoreCode, @Product AS ProductCode) AS s
    ON t.StoreCode = s.StoreCode AND t.ProductCode = s.ProductCode
WHEN MATCHED THEN UPDATE SET
    Quantity = @Qty, UnitCost = @Cost, Amount = @Amount,
    ReceivedQty = t.ReceivedQty + @Recv, SoldQty = t.SoldQty + @Sold,
    SalesAmount = t.SalesAmount + @Sales, CostAmount = t.CostAmount + @CostAmt,
    FirstReceivedAt = COALESCE(t.FirstReceivedAt, @RecvAt),
    LastSoldAt = COALESCE(@SoldAt, t.LastSoldAt),
    UpdatedAt = SYSDATETIME()
WHEN NOT MATCHED THEN INSERT
    (StoreCode, ProductCode, Quantity, UnitCost, Amount,
     ReceivedQty, SoldQty, SalesAmount, CostAmount, FirstReceivedAt, LastSoldAt)
    VALUES (@Store, @Product, @Qty, @Cost, @Amount,
            @Recv, @Sold, @Sales, @CostAmt, @RecvAt, @SoldAt);""",
                p("@Store", storeCode), p("@Product", productCode),
                p("@Qty", newQty), p("@Cost", newUnitCost), p("@Amount", newAmount),
                p("@Recv", receivedDelta), p("@Sold", soldDelta),
                p("@Sales", salesDelta), p("@CostAmt", costDelta),
                p("@RecvAt", receivedAt), p("@SoldAt", soldAt));
    }

    private static void insertMove(DbTx tx, User actor,
                                   LocalDate moveDate, String moveType, String fromStore, String toStore,
                                   String productCode, BigDecimal quantity, BigDecimal unitCost, BigDecimal amount,
                                   BigDecimal salePrice, BigDecimal saleAmount, String description) {
        Database.execute(tx, """

INSERT INTO dbo.t_store_move
 (MoveDate, MoveType, FromStoreCode, ToStoreCode, ProductCode, Quantity, UnitCost, Amount,
  SalePrice, SaleAmount, Description, CreatedByUserId)
VALUES (@Date, @Type, @From, @To, @Product, @Qty, @Cost, @Amount,
        @Price, @Sale, @Desc, @User);""",
                p("@Date", moveDate), p("@Type", moveType), p("@From", fromStore), p("@To", toStore),
                p("@Product", productCode), p("@Qty", quantity), p("@Cost", unitCost), p("@Amount", amount),
                p("@Price", salePrice), p("@Sale", saleAmount), p("@Desc", description),
                p("@User", actor.userId));
    }

    /*================================================================
     * 販売計画
     *==============================================================*/

    private static final String PlanSelect = """

SELECT p.PlanId, p.PlanNo, p.Title, p.PlanFrom, p.PlanTo, p.Status,
       p.FixedAt, uf.UserName AS FixedByName, p.ProductionPlanId, pp.PlanNo AS ProductionPlanNo,
       p.ReleasedAt, p.Remarks, p.CreatedAt, uc.UserName AS CreatedByName
FROM dbo.t_sales_plan p
LEFT JOIN dbo.m_user uf ON uf.UserId = p.FixedByUserId
LEFT JOIN dbo.m_user uc ON uc.UserId = p.CreatedByUserId
LEFT JOIN dbo.t_production_plan pp ON pp.PlanId = p.ProductionPlanId""";

    private static SalesPlan mapPlan(Row r) throws SQLException {
        var p = new SalesPlan();
        p.planId = r.getInt("PlanId");
        p.planNo = r.getString("PlanNo");
        p.title = r.getString("Title");
        p.planFrom = r.getDate("PlanFrom");
        p.planTo = r.getDate("PlanTo");
        p.status = r.getString("Status");
        p.fixedAt = r.getDateTimeOrNull("FixedAt");
        p.fixedByName = r.getStringOrNull("FixedByName");
        p.productionPlanId = r.getIntOrNull("ProductionPlanId");
        p.productionPlanNo = r.getStringOrNull("ProductionPlanNo");
        p.releasedAt = r.getDateTimeOrNull("ReleasedAt");
        p.remarks = r.getStringOrNull("Remarks");
        p.createdAt = r.getDateTime("CreatedAt");
        p.createdByName = r.getStringOrNull("CreatedByName");
        return p;
    }

    public List<SalesPlan> listPlans() {
        return listPlans(null);
    }

    public List<SalesPlan> listPlans(String status) {
        return db.query(PlanSelect + """

WHERE (@Status IS NULL OR p.Status = @Status)
ORDER BY p.PlanFrom DESC, p.PlanId DESC;""", SpaService::mapPlan, p("@Status", status));
    }

    public SalesPlan getPlan(int planId) {
        var plan = db.queryFirst(PlanSelect + " WHERE p.PlanId = @Id;", SpaService::mapPlan, p("@Id", planId));
        if (plan != null) plan.lines = listPlanLines(planId);
        return plan;
    }

    public List<SalesPlanLine> listPlanLines(int planId) {
        return db.query("""

SELECT l.PlanLineId, l.PlanId, l.[LineNo], l.StoreCode, s.StoreName,
       l.ProductCode, p.ProductName, l.TargetMonth, l.PlanQty, l.PlanPrice, l.PlanAmount,
       l.ReleasedQty, l.Remarks
FROM dbo.t_sales_plan_line l
LEFT JOIN dbo.m_store s ON s.StoreCode = l.StoreCode
LEFT JOIN dbo.m_product p ON p.ProductCode = l.ProductCode
WHERE l.PlanId = @Id
ORDER BY l.[LineNo];""",
                r -> {
                    var l = new SalesPlanLine();
                    l.planLineId = r.getInt("PlanLineId");
                    l.planId = r.getInt("PlanId");
                    l.lineNo = r.getInt("LineNo");
                    l.storeCode = r.getStringOrNull("StoreCode");
                    l.storeName = r.getStringOrNull("StoreName");
                    l.productCode = r.getString("ProductCode");
                    l.productName = r.getStringOrNull("ProductName");
                    l.targetMonth = r.getString("TargetMonth");
                    l.planQty = r.getDecimal("PlanQty");
                    l.planPrice = r.getDecimal("PlanPrice");
                    l.planAmount = r.getDecimal("PlanAmount");
                    l.releasedQty = r.getDecimal("ReleasedQty");
                    l.remarks = r.getStringOrNull("Remarks");
                    return l;
                }, p("@Id", planId));
    }

    public int savePlan(User actor, SalesPlan p) {
        if (isBlank(p.title)) throw new BusinessException("計画の名称を入力してください。");
        if (p.planTo.isBefore(p.planFrom)) throw new BusinessException("計画期間の終了日は開始日以降にしてください。");
        if (p.planId > 0 && !p.isEditable()) throw new BusinessException("確定した計画は変更できません。");

        for (var l : p.lines) {
            var name = l.productName != null ? l.productName : l.productCode;
            if (isBlank(l.productCode))
                throw new BusinessException("商品を選んでいない行があります。");
            if (l.planQty.signum() <= 0)
                throw new BusinessException(name + " : 計画数は 1 以上で入力してください。");
            if (!isValidMonth(l.targetMonth))
                throw new BusinessException(name + " : 対象月は yyyy-MM の形で入力してください。");

            // 計画期間の外の月を入れると、生産計画へ展開したときに
            // 期間外の完成希望日になって生産計画側の検証で落ちる
            var due = l.dueDate();
            if (due.isBefore(p.planFrom.withDayOfMonth(1)) || due.isAfter(p.planTo))
                throw new BusinessException(
                        name + " : 対象月 " + l.targetMonth + " が計画期間の外です。");
        }

        return db.inTransaction(tx -> {
            if (p.planId > 0) {
                Database.execute(tx, """

UPDATE dbo.t_sales_plan
SET Title = @Title, PlanFrom = @From, PlanTo = @To, Remarks = @Remarks, UpdatedAt = SYSDATETIME()
WHERE PlanId = @Id;""",
                        p("@Id", p.planId), p("@Title", p.title.strip()),
                        p("@From", p.planFrom), p("@To", p.planTo), p("@Remarks", p.remarks));

                Database.execute(tx,
                        "DELETE FROM dbo.t_sales_plan_line WHERE PlanId = @Id;", p("@Id", p.planId));
            } else {
                p.planNo = NumberGenerator.nextByPrefix(tx, "SPL", p.planFrom);
                p.planId = Conv.toInt(Database.scalar(tx, """

INSERT INTO dbo.t_sales_plan (PlanNo, Title, PlanFrom, PlanTo, Status, Remarks, CreatedByUserId)
OUTPUT INSERTED.PlanId
VALUES (@No, @Title, @From, @To, @Status, @Remarks, @User);""",
                        p("@No", p.planNo), p("@Title", p.title.strip()),
                        p("@From", p.planFrom), p("@To", p.planTo),
                        p("@Status", Codes.PlanDraft), p("@Remarks", p.remarks), p("@User", actor.userId)));
            }

            var no = 0;
            for (var l : p.lines) {
                no++;
                var amount = l.planAmount.signum() != 0
                        ? l.planAmount
                        : Dec.roundHalfUp(l.planQty.multiply(l.planPrice), 2);

                Database.execute(tx, """

INSERT INTO dbo.t_sales_plan_line
 (PlanId, [LineNo], StoreCode, ProductCode, TargetMonth, PlanQty, PlanPrice, PlanAmount, Remarks)
VALUES (@Id, @No, @Store, @Product, @Month, @Qty, @Price, @Amount, @Remarks);""",
                        p("@Id", p.planId), p("@No", no),
                        p("@Store", isBlank(l.storeCode) ? null : l.storeCode),
                        p("@Product", l.productCode), p("@Month", l.targetMonth),
                        p("@Qty", l.planQty), p("@Price", l.planPrice), p("@Amount", amount),
                        p("@Remarks", l.remarks));
            }

            AuditService.log(tx, actor, "SALES_PLAN_SAVED", "SALES_PLAN",
                    String.valueOf(p.planId), p.planNo + " " + p.title + " 明細 " + p.lines.size() + " 件");
            return p.planId;
        });
    }

    private static final DateTimeFormatter MONTH_FIRST = DateTimeFormatter.ofPattern("u-M-d");

    /** "yyyy-MM" + "-01" を日付にする (C# の DateTime.TryParse)。読めなければ null。 */
    private static LocalDate parseMonthFirst(String month) {
        if (month == null) return null;
        try {
            return LocalDate.parse((month + "-01").strip(), MONTH_FIRST);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private static boolean isValidMonth(String month) {
        return month != null && month.length() == 7 && month.charAt(4) == '-'
                && parseMonthFirst(month) != null;
    }

    public void fixPlan(User actor, int planId) {
        var p = getPlan(planId);
        if (p == null) throw new BusinessException("販売計画が見つかりません。");
        if (!Codes.PlanDraft.equals(p.status)) throw new BusinessException("作成中の計画だけ確定できます。");
        if (p.lines.isEmpty()) throw new BusinessException("明細が 1 行もありません。");

        db.execute("""

UPDATE dbo.t_sales_plan
SET Status = @Status, FixedAt = SYSDATETIME(), FixedByUserId = @User, UpdatedAt = SYSDATETIME()
WHERE PlanId = @Id;""",
                p("@Id", planId), p("@Status", Codes.PlanFixed), p("@User", actor.userId));

        audit.log(actor, "SALES_PLAN_FIXED", "SALES_PLAN", String.valueOf(planId), p.planNo);
    }

    public void deletePlan(User actor, int planId) {
        var p = getPlan(planId);
        if (p == null) throw new BusinessException("販売計画が見つかりません。");
        if (!Codes.PlanDraft.equals(p.status)) throw new BusinessException("作成中の計画だけ削除できます。");
        if (p.isReleased()) throw new BusinessException("生産計画へ展開済みの計画は削除できません。");

        db.execute("DELETE FROM dbo.t_sales_plan WHERE PlanId = @Id;", p("@Id", planId));
        audit.log(actor, "SALES_PLAN_DELETED", "SALES_PLAN", String.valueOf(planId), p.planNo);
    }

    /*================================================================
     * 販売計画 → 生産計画
     *==============================================================*/

    private record ProductMonth(String productCode, String targetMonth) { }

    private record StockInfo(String code, String name, BigDecimal safety, BigDecimal lot,
                             BigDecimal warehouse, BigDecimal store) { }

    /**
     * 正味所要量を計算する (保存はしない)。画面で内訳を見せるために使う。
     *
     *   正味 = 販売計画 − 本部在庫 − 店舗在庫 + 安全在庫
     *
     * マイナスになったものは作らない。
     * ロットの単位があるときは、その倍数へ切り上げる。
     */
    public List<SalesPlanNetLine> calculateNet(int planId) {
        var lines = listPlanLines(planId);
        var useSafety = useSafetyStock();

        // 商品ごと・月ごとにまとめる。
        // 店舗別に計画していても、作るのは 1 か所なので合算して考える
        var groupMap = new LinkedHashMap<ProductMonth, List<SalesPlanLine>>();
        for (var l : lines) groupMap.computeIfAbsent(new ProductMonth(l.productCode, l.targetMonth), k -> new ArrayList<>()).add(l);
        var grouped = new ArrayList<>(groupMap.entrySet());
        grouped.sort(Comparator.comparing((Map.Entry<ProductMonth, List<SalesPlanLine>> g) -> g.getKey().targetMonth())
                .thenComparing(g -> g.getKey().productCode()));

        if (grouped.isEmpty()) return new ArrayList<>();

        var stockByProduct = new TreeMap<String, StockInfo>(String.CASE_INSENSITIVE_ORDER);
        for (var x : db.query("""

SELECT p.ProductCode, p.ProductName, p.SafetyStock, p.LotSize,
       ISNULL(w.Qty, 0) AS WarehouseQty, ISNULL(s.Qty, 0) AS StoreQty
FROM dbo.m_product p
LEFT JOIN (SELECT ProductCode, SUM(Quantity) AS Qty FROM dbo.t_inventory GROUP BY ProductCode) w
       ON w.ProductCode = p.ProductCode
LEFT JOIN (SELECT ProductCode, SUM(Quantity) AS Qty FROM dbo.t_store_stock GROUP BY ProductCode) s
       ON s.ProductCode = p.ProductCode;""",
                r -> new StockInfo(r.getString("ProductCode"),
                        r.getString("ProductName"),
                        r.getDecimal("SafetyStock"),
                        r.getDecimal("LotSize"),
                        r.getDecimal("WarehouseQty"),
                        r.getDecimal("StoreQty")))) {
            if (stockByProduct.containsKey(x.code())) throw new IllegalArgumentException("同じキーが既にあります: " + x.code());
            stockByProduct.put(x.code(), x);
        }

        /* 在庫は 1 つしか無いのに、月が 2 つあると同じ在庫で 2 回引いてしまう。
           前の月で使ったぶんを覚えておいて、残りだけを次の月に回す。 */
        var remaining = new TreeMap<String, BigDecimal>(String.CASE_INSENSITIVE_ORDER);

        /* 安全在庫は「常に持っておきたい量」なので、期間の最初の月に 1 度だけ足す。
           毎月足すと、3 か月の計画で安全在庫を 3 回作ることになる。 */
        var safetyDone = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);

        var result = new ArrayList<SalesPlanNetLine>();
        for (var g : grouped) {
            var code = g.getKey().productCode();
            var month = g.getKey().targetMonth();
            var info = stockByProduct.get(code);
            // C# の TryGetValue に失敗したときは既定値 (名前 null・数量 0) になる
            if (info == null) info = new StockInfo(null, null, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);

            var stock = remaining.get(code);
            if (stock == null) {
                stock = info.warehouse().add(info.store());
                remaining.put(code, stock);
            }

            var planQty = Dec.sum(g.getValue(), l -> l.planQty);
            var safety = useSafety && safetyDone.add(code) ? info.safety() : BigDecimal.ZERO;

            var used = Dec.min(stock, planQty);
            remaining.put(code, stock.subtract(used));

            var raw = planQty.subtract(used).add(safety);
            var net = raw.signum() <= 0 ? BigDecimal.ZERO : roundUpToLot(raw, info.lot());

            var n = new SalesPlanNetLine();
            n.productCode = code;
            n.productName = info.name() != null ? info.name() : g.getValue().get(0).productName;
            n.targetMonth = month;
            n.planQty = planQty;
            n.warehouseQty = info.warehouse();
            n.storeQty = info.store();
            n.safetyStock = safety;
            n.lotSize = info.lot();
            n.rawNetQty = raw;
            n.netQty = net;
            result.add(n);
        }

        return result;
    }

    /** ロットの単位へ切り上げる。単位が 0 以下なら切り上げない。 */
    public static BigDecimal roundUpToLot(BigDecimal quantity, BigDecimal lotSize) {
        if (lotSize.signum() <= 0) return quantity;
        var lots = Dec.ceiling(Dec.div(quantity, lotSize));
        return lots.multiply(lotSize);
    }

    /**
     * 確定した販売計画を生産計画へ展開する。
     * 作らなくてよい行 (在庫でまかなえる) は飛ばす。
     */
    public SalesPlanReleaseResult releaseToProduction(User actor, int planId, String deptCode) {
        var plan = getPlan(planId);
        if (plan == null) throw new BusinessException("販売計画が見つかりません。");
        if (!Codes.PlanFixed.equals(plan.status))
            throw new BusinessException("確定した販売計画だけ生産計画へ展開できます。");
        if (plan.isReleased())
            throw new BusinessException("この計画は既に生産計画 " + (plan.productionPlanNo == null ? "" : plan.productionPlanNo) + " へ展開済みです。");
        if (isBlank(deptCode))
            throw new BusinessException("生産計画を作る部門を選んでください。");

        var net = calculateNet(planId);
        var targets = net.stream().filter(n -> !n.isCovered()).toList();
        if (targets.isEmpty())
            throw new BusinessException("いまの在庫ですべてまかなえるため、作る必要がありません。");

        // 展開した明細から販売計画の行を辿れるよう、商品と月の組で代表行を持っておく
        var lineByKey = new LinkedHashMap<ProductMonth, Integer>();
        var byKey = new LinkedHashMap<ProductMonth, List<SalesPlanLine>>();
        for (var l : plan.lines) byKey.computeIfAbsent(new ProductMonth(l.productCode, l.targetMonth), k -> new ArrayList<>()).add(l);
        for (var e : byKey.entrySet()) {
            var first = e.getValue().stream().sorted(Comparator.comparingInt(l -> l.lineNo)).findFirst().orElseThrow();
            lineByKey.put(e.getKey(), first.planLineId);
        }

        return db.inTransaction(tx -> {
            var planNo = NumberGenerator.nextByPrefix(tx, "MPS", plan.planFrom);

            var productionPlanId = Conv.toInt(Database.scalar(tx, """

INSERT INTO dbo.t_production_plan
 (PlanNo, Title, DeptCode, PlanFrom, PlanTo, Bucket, Status, Remarks, CreatedByUserId, UpdatedByUserId)
OUTPUT INSERTED.PlanId
VALUES (@No, @Title, @Dept, @From, @To, @Bucket, @Status, @Remarks, @User, @User);""",
                    p("@No", planNo), p("@Title", plan.title + " (販売計画 " + plan.planNo + " から)"),
                    p("@Dept", deptCode), p("@From", plan.planFrom), p("@To", plan.planTo),
                    p("@Bucket", Codes.BucketMonth), p("@Status", Codes.PlanDraft),
                    p("@Remarks", "販売計画 " + plan.planNo + " を展開 (在庫と安全在庫を差し引いた正味所要量)"),
                    p("@User", actor.userId)));

            var no = 0;
            for (var t : targets) {
                no++;
                var found = lineByKey.get(new ProductMonth(t.productCode, t.targetMonth));
                int salesPlanLineId = found == null ? 0 : found;

                var d = parseMonthFirst(t.targetMonth);
                var due = d != null ? YearMonth.of(d.getYear(), d.getMonthValue()).atEndOfMonth() : plan.planTo;
                if (due.isAfter(plan.planTo)) due = plan.planTo;

                Database.execute(tx, """

INSERT INTO dbo.t_production_plan_line
 (PlanId, [LineNo], ProductCode, DueDate, PlanQty, DemandType, ReleasedQty, SalesPlanLineId, Remarks)
VALUES (@Id, @No, @Product, @Due, @Qty, @Type, 0, @SalesLine, @Remarks);""",
                        p("@Id", productionPlanId), p("@No", no), p("@Product", t.productCode),
                        p("@Due", due), p("@Qty", t.netQty), p("@Type", Codes.DemandSalesPlan),
                        p("@SalesLine", salesPlanLineId > 0 ? salesPlanLineId : null),
                        p("@Remarks", t.reason()));

                if (salesPlanLineId > 0) {
                    Database.execute(tx, """

UPDATE dbo.t_sales_plan_line SET ReleasedQty = @Qty WHERE PlanLineId = @Id;""",
                            p("@Id", salesPlanLineId), p("@Qty", t.netQty));
                }
            }

            Database.execute(tx, """

UPDATE dbo.t_sales_plan
SET ProductionPlanId = @Pid, ReleasedAt = SYSDATETIME(), UpdatedAt = SYSDATETIME()
WHERE PlanId = @Id;""", p("@Id", planId), p("@Pid", productionPlanId));

            AuditService.log(tx, actor, "SALES_PLAN_RELEASED", "SALES_PLAN",
                    String.valueOf(planId), plan.planNo + " → 生産計画 " + planNo + " (" + targets.size() + " 行)");

            var res = new SalesPlanReleaseResult();
            res.productionPlanId = productionPlanId;
            res.productionPlanNo = planNo;
            res.lines = net;
            return res;
        });
    }

    /*================================================================
     * 製造原価 → 商品原価
     *==============================================================*/

    private record LatestLot(int id, String no, LocalDate finish, BigDecimal cost) { }

    /**
     * 完成したロットがあるのに、商品の標準原価が古いままのものを探す。
     * 差が 0 のものは出さない (押す意味が無い)。
     */
    public List<ProductCostCandidate> listCostCandidates(String method) {
        var rows = db.query("""

SELECT p.ProductCode, p.ProductName, p.StandardCost,
       COUNT(l.LotId)        AS LotCount,
       SUM(l.CompletedQty)   AS CompletedQty,
       SUM(l.TotalCost)      AS TotalCost
FROM dbo.m_product p
INNER JOIN dbo.t_lot l ON l.ProductCode = p.ProductCode
WHERE l.Status = @Finished AND l.CompletedQty > 0
GROUP BY p.ProductCode, p.ProductName, p.StandardCost
ORDER BY p.ProductCode;""",
                r -> {
                    var c = new ProductCostCandidate();
                    c.productCode = r.getString("ProductCode");
                    c.productName = r.getString("ProductName");
                    c.standardCost = r.getDecimal("StandardCost");
                    c.lotCount = r.getInt("LotCount");
                    c.completedQty = r.getDecimal("CompletedQty");
                    c.averageUnitCost = r.getDecimal("CompletedQty").signum() == 0
                            ? BigDecimal.ZERO
                            : Dec.roundHalfUp(Dec.div(r.getDecimal("TotalCost"), r.getDecimal("CompletedQty")), 4);
                    return c;
                }, p("@Finished", Codes.LotFinished));

        for (var c : rows) {
            var latest = db.queryFirst("""

SELECT TOP 1 LotId, LotNo, FinishDate, UnitCost
FROM dbo.t_lot
WHERE ProductCode = @Code AND Status = @Finished AND CompletedQty > 0
ORDER BY FinishDate DESC, LotId DESC;""",
                    r -> new LatestLot(r.getInt("LotId"),
                            r.getString("LotNo"),
                            r.getDateOrNull("FinishDate"),
                            r.getDecimal("UnitCost")),
                    p("@Code", c.productCode), p("@Finished", Codes.LotFinished));
            // C# では見つからないとき既定値のタプル (Id 0 / No null / 単価 0)
            if (latest == null) latest = new LatestLot(0, null, null, BigDecimal.ZERO);

            c.latestLotId = latest.id() == 0 ? null : latest.id();
            c.latestLotNo = latest.no();
            c.latestFinishDate = latest.finish();
            c.latestUnitCost = latest.cost();
        }

        return new ArrayList<>(rows.stream().filter(c -> c.diffFor(method).signum() != 0).toList());
    }

    public ProductCostApply applyCost(User actor, String productCode, String method) {
        return applyCost(actor, productCode, method, null);
    }

    /**
     * 製造ロットの原価を商品の標準原価へ引き継ぐ。
     * 上書き前の値を残すので、あとから「いつ、どのロットで変えたか」を追える。
     */
    public ProductCostApply applyCost(User actor, String productCode, String method, String remarks) {
        if (!(Codes.RoleAccounting.equals(actor.roleCode) || Codes.RoleAdmin.equals(actor.roleCode)))
            throw new BusinessException("原価の引き継ぎは経理またはシステム管理者が行います。");

        var candidate = listCostCandidates(method).stream()
                .filter(c -> c.productCode.equalsIgnoreCase(productCode))
                .findFirst().orElse(null);
        if (candidate == null) throw new BusinessException("引き継ぐ完成ロットがありません。");

        var after = candidate.newCostFor(method);

        return db.inTransaction(tx -> {
            Database.execute(tx, """

UPDATE dbo.m_product SET StandardCost = @Cost, UpdatedAt = SYSDATETIME() WHERE ProductCode = @Code;""",
                    p("@Code", productCode), p("@Cost", after));

            var id = Conv.toInt(Database.scalar(tx, """

INSERT INTO dbo.t_product_cost
 (ProductCode, LotId, LotNo, CompletedQty, LotUnitCost, BeforeCost, AfterCost, Method, Remarks, AppliedByUserId)
OUTPUT INSERTED.CostId
VALUES (@Code, @LotId, @LotNo, @Qty, @LotCost, @Before, @After, @Method, @Remarks, @User);""",
                    p("@Code", productCode), p("@LotId", candidate.latestLotId), p("@LotNo", candidate.latestLotNo),
                    p("@Qty", candidate.completedQty), p("@LotCost", candidate.latestUnitCost),
                    p("@Before", candidate.standardCost), p("@After", after),
                    p("@Method", method), p("@Remarks", remarks), p("@User", actor.userId)));

            AuditService.log(tx, actor, "PRODUCT_COST_APPLIED", "PRODUCT", productCode,
                    Fmt.n2(candidate.standardCost) + " → " + Fmt.n2(after) + " (" + Codes.costMethodName(method) + ")");

            var a = new ProductCostApply();
            a.costId = id;
            a.productCode = productCode;
            a.productName = candidate.productName;
            a.appliedAt = LocalDateTime.now();
            a.lotId = candidate.latestLotId;
            a.lotNo = candidate.latestLotNo;
            a.completedQty = candidate.completedQty;
            a.lotUnitCost = candidate.latestUnitCost;
            a.beforeCost = candidate.standardCost;
            a.afterCost = after;
            a.method = method;
            a.remarks = remarks;
            a.appliedByName = actor.userName;
            return a;
        });
    }

    public List<ProductCostApply> listCostHistory() {
        return listCostHistory(200);
    }

    public List<ProductCostApply> listCostHistory(int max) {
        return db.query("""

SELECT TOP (@Max) c.CostId, c.ProductCode, p.ProductName, c.AppliedAt, c.LotId, c.LotNo,
       c.CompletedQty, c.LotUnitCost, c.BeforeCost, c.AfterCost, c.Method, c.Remarks,
       u.UserName AS AppliedByName
FROM dbo.t_product_cost c
LEFT JOIN dbo.m_product p ON p.ProductCode = c.ProductCode
LEFT JOIN dbo.m_user u ON u.UserId = c.AppliedByUserId
ORDER BY c.AppliedAt DESC, c.CostId DESC;""",
                r -> {
                    var a = new ProductCostApply();
                    a.costId = r.getInt("CostId");
                    a.productCode = r.getString("ProductCode");
                    a.productName = r.getStringOrNull("ProductName");
                    a.appliedAt = r.getDateTime("AppliedAt");
                    a.lotId = r.getIntOrNull("LotId");
                    a.lotNo = r.getStringOrNull("LotNo");
                    a.completedQty = r.getDecimal("CompletedQty");
                    a.lotUnitCost = r.getDecimal("LotUnitCost");
                    a.beforeCost = r.getDecimal("BeforeCost");
                    a.afterCost = r.getDecimal("AfterCost");
                    a.method = r.getString("Method");
                    a.remarks = r.getStringOrNull("Remarks");
                    a.appliedByName = r.getStringOrNull("AppliedByName");
                    return a;
                }, p("@Max", max));
    }

    /*================================================================
     * 消化率・粗利
     *==============================================================*/

    public SellThroughResult sellThrough(LocalDate from, LocalDate to) {
        return sellThrough(from, to, null);
    }

    private record CodeAmount(String code, BigDecimal amount) { }

    /**
     * 期間の店舗売上から、店舗別と商品別のまとめを作る。
     *
     * 売上・原価・粗利は<b>期間のぶん</b>。
     * 投入数・販売数・消化率は<b>期末までの累計</b>で出す。
     *
     * ここを揃えて期間で切ると、先月入れて今月売れた商品が
     * 「投入 0 / 販売 229 / 消化率 4,580%」になる。
     * 店に入れた日と売れた日は同じ月とはかぎらないので、
     * 分母を期間で切った時点で消化率は意味を失う。
     * 累計で見れば 残り = 分母 − 分子 が実際の在庫と一致する。
     */
    public SellThroughResult sellThrough(LocalDate from, LocalDate to, String storeCode) {
        var result = new SellThroughResult();
        result.from = from;
        result.to = to;
        result.warnPercent = warnPercent();

        final String sql = """

SELECT {0} AS GroupKey, {1} AS GroupLabel, {2} AS SubLabel,
       /* 投入数・販売数は期末までの累計 (期間で切ると消化率が意味を失う) */
       SUM(CASE WHEN m.MoveType IN (@Ship, @Transfer) THEN m.Quantity ELSE 0 END) AS ReceivedQty,
       SUM(CASE WHEN m.MoveType = @Sale THEN m.Quantity ELSE 0 END) AS SoldQty,
       /* 売上・原価は期間のぶんだけ */
       SUM(CASE WHEN m.MoveType = @Sale AND m.MoveDate >= @From
                THEN ISNULL(m.SaleAmount, 0) ELSE 0 END) AS SalesAmount,
       SUM(CASE WHEN m.MoveType = @Sale AND m.MoveDate >= @From
                THEN m.Amount ELSE 0 END) AS CostAmount
FROM dbo.t_store_move m
LEFT JOIN dbo.m_store s ON s.StoreCode = COALESCE(m.ToStoreCode, m.FromStoreCode)
LEFT JOIN dbo.m_product p ON p.ProductCode = m.ProductCode
WHERE m.MoveDate <= @To
  AND (@Store IS NULL OR m.FromStoreCode = @Store OR m.ToStoreCode = @Store)
GROUP BY {0}, {1}, {2}
ORDER BY {1};""";

        result.byStore = loadSellThrough(sql, "COALESCE(m.ToStoreCode, m.FromStoreCode)", "s.StoreName", "s.AreaName",
                from, to, storeCode);
        result.byProduct = loadSellThrough(sql, "m.ProductCode", "p.ProductName", "p.CategoryName",
                from, to, storeCode);

        /* 在庫金額は動きの合計では出ない (期間の外で入ったぶんがある)。
           いまの残高をそのまま足す */
        for (var x : db.query("""

SELECT StoreCode, SUM(Amount) AS Amount FROM dbo.t_store_stock
WHERE (@Store IS NULL OR StoreCode = @Store)
GROUP BY StoreCode;""",
                r -> new CodeAmount(r.getString("StoreCode"), r.getDecimal("Amount")),
                p("@Store", storeCode))) {
            var row = result.byStore.stream().filter(s -> s.key.equals(x.code())).findFirst().orElse(null);
            if (row != null) row.stockAmount = x.amount();
        }

        for (var x : db.query("""

SELECT ProductCode, SUM(Amount) AS Amount FROM dbo.t_store_stock
WHERE (@Store IS NULL OR StoreCode = @Store)
GROUP BY ProductCode;""",
                r -> new CodeAmount(r.getString("ProductCode"), r.getDecimal("Amount")),
                p("@Store", storeCode))) {
            var row = result.byProduct.stream().filter(s -> s.key.equals(x.code())).findFirst().orElse(null);
            if (row != null) row.stockAmount = x.amount();
        }

        return result;
    }

    private List<SellThroughRow> loadSellThrough(String sql, String key, String label, String sub,
                                                 LocalDate from, LocalDate to, String storeCode) {
        // C# の string.Format(Sql, key, label, sub)
        var text = sql.replace("{0}", key).replace("{1}", label).replace("{2}", sub);
        return db.query(text,
                r -> {
                    var row = new SellThroughRow();
                    var k = r.getStringOrNull("GroupKey");
                    var l = r.getStringOrNull("GroupLabel");
                    row.key = k != null ? k : "";
                    row.label = l != null ? l : "";
                    row.subLabel = r.getStringOrNull("SubLabel");
                    row.receivedQty = r.getDecimal("ReceivedQty");
                    row.soldQty = r.getDecimal("SoldQty");
                    row.salesAmount = r.getDecimal("SalesAmount");
                    row.costAmount = r.getDecimal("CostAmount");
                    return row;
                },
                p("@From", from), p("@To", to), p("@Store", storeCode),
                p("@Ship", Codes.SMoveShip), p("@Transfer", Codes.SMoveTransfer), p("@Sale", Codes.SMoveSale));
    }

    /*----------------------------------------------------------------*/

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
