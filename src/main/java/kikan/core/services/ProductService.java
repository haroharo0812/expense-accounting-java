package kikan.core.services;

import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.data.Conv;
import kikan.core.models.Codes;
import kikan.core.models.Product;
import kikan.core.models.ProductComponent;
import kikan.core.models.ProductCostBreakdown;
import kikan.core.models.ProductSupplier;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;

/**
 * 商品マスタの管理 (物販)。
 *
 * 1 つの商品に複数の仕入先を登録でき、明細ごとにどこから引くかを選べる。
 * セット品・加工品は構成品を登録し、原価は子の原価を積み上げて求める
 * (子がさらにセット品でも辿る。循環参照は検出して止める)。
 *
 * 金額は本システム共通の扱いに合わせてすべて税込で保持する。
 */
public final class ProductService {
    /** 構成の入れ子をたどる深さの上限。これを超えたら循環しているとみなす。 */
    private static final int MaxDepth = 10;

    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    public ProductService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String Select = """

            SELECT ProductCode, ProductName, ProductKana, ProductType, CategoryName, Spec, UnitName,
                   StandardPrice, StandardCost, ProcessingCost, TaxCode, PurchaseTaxCode,
                   SalesAccountCode, PurchaseAccountCode, Remarks, DisplayOrder, IsActive, RowVer
            FROM dbo.m_product""";

    private static Product map(Row r) throws SQLException {
        var x = new Product();
        x.productCode = r.getString("ProductCode");
        x.productName = r.getString("ProductName");
        x.productKana = r.getStringOrNull("ProductKana");
        x.productType = r.getString("ProductType");
        x.categoryName = r.getStringOrNull("CategoryName");
        x.spec = r.getStringOrNull("Spec");
        x.unitName = r.getStringOrNull("UnitName");
        x.standardPrice = r.getDecimal("StandardPrice");
        x.standardCost = r.getDecimal("StandardCost");
        x.processingCost = r.getDecimal("ProcessingCost");
        x.taxCode = r.getString("TaxCode");
        x.purchaseTaxCode = r.getString("PurchaseTaxCode");
        x.salesAccountCode = r.getString("SalesAccountCode");
        x.purchaseAccountCode = r.getString("PurchaseAccountCode");
        x.remarks = r.getStringOrNull("Remarks");
        x.displayOrder = r.getInt("DisplayOrder");
        x.isActive = r.getBool("IsActive");
        x.rowVer = r.getBytes("RowVer");
        return x;
    }

    private static ProductSupplier mapSupplier(Row r) throws SQLException {
        var x = new ProductSupplier();
        x.productSupplierId = r.getInt("ProductSupplierId");
        x.productCode = r.getString("ProductCode");
        x.partnerCode = r.getString("PartnerCode");
        x.partnerName = r.getStringOrNull("PartnerName");
        x.supplierItemNo = r.getStringOrNull("SupplierItemNo");
        x.purchasePrice = r.getDecimal("PurchasePrice");
        x.minOrderQty = r.getDecimal("MinOrderQty");
        x.leadTimeDays = r.getInt("LeadTimeDays");
        x.priority = r.getInt("Priority");
        x.isPrimary = r.getBool("IsPrimary");
        x.remarks = r.getStringOrNull("Remarks");
        x.isActive = r.getBool("IsActive");
        return x;
    }

    private static ProductComponent mapComponent(Row r) throws SQLException {
        var x = new ProductComponent();
        x.componentId = r.getInt("ComponentId");
        x.parentProductCode = r.getString("ParentProductCode");
        x.lineNo = r.getInt("LineNo");
        x.childProductCode = r.getString("ChildProductCode");
        x.childProductName = r.getStringOrNull("ChildProductName");
        x.childUnitName = r.getStringOrNull("ChildUnitName");
        x.quantity = r.getDecimal("Quantity");
        x.remarks = r.getStringOrNull("Remarks");
        return x;
    }

    public List<Product> listProducts(boolean activeOnly) {
        return db.query(Select + """

                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                ORDER BY DisplayOrder, ProductCode;""", ProductService::map, p("@ActiveOnly", activeOnly));
    }

    public List<Product> listProducts() {
        return listProducts(true);
    }

    /** コード・名称・カナ・型番の部分一致で探す (コード入力の候補用)。 */
    public List<Product> searchProducts(String keyword, boolean activeOnly) {
        return db.query(Select + """

                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                  AND (@Key IS NULL OR ProductCode LIKE @Key OR ProductName LIKE @Key
                       OR ProductKana LIKE @Key OR Spec LIKE @Key)
                ORDER BY DisplayOrder, ProductCode;""",
                ProductService::map, p("@ActiveOnly", activeOnly),
                p("@Key", keyword == null || keyword.isBlank() ? null : "%" + keyword.strip() + "%"));
    }

    public List<Product> searchProducts(String keyword) {
        return searchProducts(keyword, true);
    }

    public Product get(String productCode, boolean withDetails) {
        var p = db.queryFirst(Select + " WHERE ProductCode = @C;", ProductService::map, p("@C", productCode));
        if (p == null) return null;
        if (withDetails) {
            p.suppliers = listSuppliers(productCode);
            p.components = listComponents(productCode);
        }
        return p;
    }

    public Product get(String productCode) {
        return get(productCode, true);
    }

    public List<ProductSupplier> listSuppliers(String productCode) {
        return db.query("""

                SELECT s.ProductSupplierId, s.ProductCode, s.PartnerCode, p.PartnerName, s.SupplierItemNo,
                       s.PurchasePrice, s.MinOrderQty, s.LeadTimeDays, s.Priority, s.IsPrimary, s.Remarks, s.IsActive
                FROM dbo.m_product_supplier s
                INNER JOIN dbo.m_partner p ON p.PartnerCode = s.PartnerCode
                WHERE s.ProductCode = @C
                ORDER BY s.IsPrimary DESC, s.Priority, s.PurchasePrice;""", ProductService::mapSupplier, p("@C", productCode));
    }

    public List<ProductComponent> listComponents(String parentCode) {
        return db.query("""

                SELECT c.ComponentId, c.ParentProductCode, c.[LineNo], c.ChildProductCode,
                       p.ProductName AS ChildProductName, p.UnitName AS ChildUnitName, c.Quantity, c.Remarks
                FROM dbo.m_product_component c
                INNER JOIN dbo.m_product p ON p.ProductCode = c.ChildProductCode
                WHERE c.ParentProductCode = @C
                ORDER BY c.[LineNo];""", ProductService::mapComponent, p("@C", parentCode));
    }

    /** この商品を構成品として使っている親商品 (削除の可否判断に使う)。 */
    public List<String> listParents(String childCode) {
        return db.query("""

                SELECT DISTINCT ParentProductCode FROM dbo.m_product_component WHERE ChildProductCode = @C;""",
                r -> r.getString(0), p("@C", childCode));
    }

    /*================================================================
     * 原価計算
     *==============================================================*/

    /**
     * 商品の原価を計算する。
     * 単品は登録された標準原価、セット品・加工品は構成品の積み上げ + 加工費。
     */
    public ProductCostBreakdown calculateCost(String productCode) {
        var products = new TreeMap<String, Product>(String.CASE_INSENSITIVE_ORDER);
        for (var p : listProducts(false)) {
            if (products.containsKey(p.productCode)) throw new IllegalArgumentException("同じキーが既にあります: " + p.productCode);
            products.put(p.productCode, p);
        }

        var list = db.query("""

                SELECT c.ComponentId, c.ParentProductCode, c.[LineNo], c.ChildProductCode,
                       p.ProductName AS ChildProductName, p.UnitName AS ChildUnitName, c.Quantity, c.Remarks
                FROM dbo.m_product_component c
                INNER JOIN dbo.m_product p ON p.ProductCode = c.ChildProductCode
                ORDER BY c.ParentProductCode, c.[LineNo];""", ProductService::mapComponent);
        var components = new TreeMap<String, List<ProductComponent>>(String.CASE_INSENSITIVE_ORDER);
        for (var c : list) components.computeIfAbsent(c.parentProductCode, k -> new ArrayList<>()).add(c);

        return rollup(productCode, products, components, 0);
    }

    private static ProductCostBreakdown rollup(
            String code,
            Map<String, Product> products,
            Map<String, List<ProductComponent>> components,
            int depth) {
        var product = products.get(code);
        if (product == null)
            throw new BusinessException("商品 '" + code + "' が見つかりません。");

        if (depth > MaxDepth)
            throw new BusinessException("商品 '" + code + "' の構成が循環しています。構成品を見直してください。");

        var result = new ProductCostBreakdown();
        result.productCode = product.productCode;
        result.productName = product.productName;
        result.productType = product.productType;
        result.processingCost = product.processingCost;
        result.ownCost = product.standardCost;

        if (!product.isComposite()) return result;

        var children = components.get(code);
        if (children == null || children.isEmpty()) {
            // 構成品が未登録のセット品は、登録済みの標準原価をそのまま使う
            result.componentCost = product.standardCost;
            return result;
        }

        for (var c : children) {
            var child = rollup(c.childProductCode, products, components, depth + 1);
            var line = new ProductComponent();
            line.componentId = c.componentId;
            line.parentProductCode = c.parentProductCode;
            line.lineNo = c.lineNo;
            line.childProductCode = c.childProductCode;
            line.childProductName = c.childProductName;
            line.childUnitName = c.childUnitName;
            line.quantity = c.quantity;
            line.remarks = c.remarks;
            line.unitCost = child.totalCost();
            result.components.add(line);
            result.componentCost = result.componentCost.add(line.amount());
        }

        return result;
    }

    /**
     * セット品・加工品の標準原価を、構成品の積み上げ結果で更新する。
     * 構成を直したあとに呼ぶ。戻り値は更新した商品の数。
     */
    public int refreshCompositeCosts(User actor) {
        var updated = 0;
        for (var p : listProducts(false).stream().filter(Product::isComposite).toList()) {
            var cost = calculateCost(p.productCode).totalCost();
            if (cost.compareTo(p.standardCost) == 0) continue;

            db.execute("""

                    UPDATE dbo.m_product SET StandardCost = @Cost, UpdatedAt = SYSDATETIME() WHERE ProductCode = @C;""",
                    p("@C", p.productCode), p("@Cost", cost));
            updated++;
        }

        if (updated > 0)
            audit.log(actor, "PRODUCT_COST_REFRESHED", "PRODUCT", null, updated + " 件の原価を再計算");

        return updated;
    }

    /*================================================================
     * 入力チェック
     *==============================================================*/

    public List<ValidationIssue> validate(Product p, boolean isNew) {
        var issues = new ArrayList<ValidationIssue>();

        if (p.productCode == null || p.productCode.isBlank())
            issues.add(new ValidationIssue(true, "商品コード", "商品コードを入力してください。"));
        else if (isNew && get(p.productCode, false) != null)
            issues.add(new ValidationIssue(true, "商品コード", "商品コード '" + p.productCode + "' は既に登録されています。"));

        if (p.productName == null || p.productName.isBlank())
            issues.add(new ValidationIssue(true, "商品名", "商品名を入力してください。"));

        if (p.standardPrice.signum() < 0 || p.standardCost.signum() < 0 || p.processingCost.signum() < 0)
            issues.add(new ValidationIssue(true, "金額", "金額に負の値は入力できません。"));

        if (!p.isComposite() && p.processingCost.signum() > 0)
            issues.add(new ValidationIssue(false, "加工費", "単品に加工費を入れても原価には反映されません。"));

        if (p.isComposite() && p.components.isEmpty())
            issues.add(new ValidationIssue(false, "構成",
                    p.typeName() + "ですが構成品が登録されていません。原価は標準原価の入力値をそのまま使います。"));

        for (var c : p.components) {
            if (c.childProductCode != null && c.childProductCode.equalsIgnoreCase(p.productCode))
                issues.add(new ValidationIssue(true, "構成", "自分自身を構成品にはできません。"));
            if (c.quantity.signum() <= 0)
                issues.add(new ValidationIssue(true, "構成", "構成品の数量は 0 より大きい値にしてください。"));
        }

        for (var d : duplicatedKeys(p.components.stream().map(c -> c.childProductCode).toList()))
            issues.add(new ValidationIssue(false, "構成", "構成品 '" + d + "' が重複しています。数量にまとめられます。"));

        var primaries = p.suppliers.stream().filter(s -> s.isPrimary).count();
        if (primaries > 1)
            issues.add(new ValidationIssue(true, "仕入先", "既定の仕入先は 1 件だけ指定してください。"));
        if (!p.suppliers.isEmpty() && primaries == 0)
            issues.add(new ValidationIssue(false, "仕入先", "既定の仕入先が指定されていません。優先順位の高いものを使います。"));

        for (var s : p.suppliers) {
            if (s.partnerCode == null || s.partnerCode.isBlank())
                issues.add(new ValidationIssue(true, "仕入先", "仕入先を選択してください。"));
            if (s.purchasePrice.signum() < 0)
                issues.add(new ValidationIssue(true, "仕入先", "仕入単価に負の値は入力できません。"));
            if (s.minOrderQty.signum() <= 0)
                issues.add(new ValidationIssue(true, "仕入先", "最低発注数量は 0 より大きい値にしてください。"));
        }

        for (var d : duplicatedKeys(p.suppliers.stream().map(s -> s.partnerCode).toList()))
            issues.add(new ValidationIssue(true, "仕入先", "仕入先 '" + d + "' が重複しています。"));

        if (p.standardPrice.signum() > 0 && p.standardCost.compareTo(p.standardPrice) > 0)
            issues.add(new ValidationIssue(false, "粗利", "標準原価が標準売価を上回っています (逆ざや)。"));

        return issues;
    }

    /** 大文字小文字を区別せずにまとめて、2 件以上あるキー (最初に出た綴りで、出た順)。 */
    private static List<String> duplicatedKeys(List<String> keys) {
        var groups = new LinkedHashMap<String, List<String>>();
        var canon = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (var k : keys) {
            var key = k == null ? "" : k;
            var first = canon.computeIfAbsent(key, x -> x);
            groups.computeIfAbsent(first, x -> new ArrayList<>()).add(key);
        }
        return groups.entrySet().stream().filter(e -> e.getValue().size() > 1).map(Map.Entry::getKey)
                .collect(Collectors.toList());
    }

    /*================================================================
     * 登録・更新・削除
     *==============================================================*/

    public void save(User actor, Product p, boolean isNew) {
        requirePermission(actor);

        var errors = validate(p, isNew).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()));

        db.inTransaction((DbTx tx) -> {
            var ps = new Database.Param[] {
                p("@Code", p.productCode), p("@Name", p.productName), p("@Kana", p.productKana),
                p("@Type", p.productType), p("@Cat", p.categoryName), p("@Spec", p.spec),
                p("@Unit", p.unitName), p("@Price", p.standardPrice), p("@Cost", p.standardCost),
                p("@Proc", p.processingCost), p("@Tax", p.taxCode), p("@PTax", p.purchaseTaxCode),
                p("@SAcc", p.salesAccountCode), p("@PAcc", p.purchaseAccountCode),
                p("@Remarks", p.remarks), p("@Order", p.displayOrder), p("@Active", p.isActive),
            };

            if (isNew) {
                Database.execute(tx, """

                        INSERT INTO dbo.m_product
                         (ProductCode, ProductName, ProductKana, ProductType, CategoryName, Spec, UnitName,
                          StandardPrice, StandardCost, ProcessingCost, TaxCode, PurchaseTaxCode,
                          SalesAccountCode, PurchaseAccountCode, Remarks, DisplayOrder, IsActive)
                        VALUES (@Code, @Name, @Kana, @Type, @Cat, @Spec, @Unit, @Price, @Cost, @Proc,
                                @Tax, @PTax, @SAcc, @PAcc, @Remarks, @Order, @Active);""", ps);
            } else {
                var cur = Database.queryFirst(tx,
                        "SELECT RowVer FROM dbo.m_product WITH (UPDLOCK) WHERE ProductCode = @C;",
                        r -> r.getBytes(0), p("@C", p.productCode));
                if (cur == null) throw new BusinessException("対象の商品が見つかりません。");

                if (p.rowVer != null && !Arrays.equals(cur, p.rowVer))
                    throw new BusinessException("他の利用者がこの商品を更新しました。画面を再表示してからやり直してください。");

                Database.execute(tx, """

                        UPDATE dbo.m_product
                        SET ProductName = @Name, ProductKana = @Kana, ProductType = @Type, CategoryName = @Cat,
                            Spec = @Spec, UnitName = @Unit, StandardPrice = @Price, StandardCost = @Cost,
                            ProcessingCost = @Proc, TaxCode = @Tax, PurchaseTaxCode = @PTax,
                            SalesAccountCode = @SAcc, PurchaseAccountCode = @PAcc, Remarks = @Remarks,
                            DisplayOrder = @Order, IsActive = @Active, UpdatedAt = SYSDATETIME()
                        WHERE ProductCode = @Code;""", ps);

                Database.execute(tx,
                        "DELETE FROM dbo.m_product_supplier WHERE ProductCode = @C;", p("@C", p.productCode));
                Database.execute(tx,
                        "DELETE FROM dbo.m_product_component WHERE ParentProductCode = @C;", p("@C", p.productCode));
            }

            for (var s : p.suppliers) {
                Database.execute(tx, """

                        INSERT INTO dbo.m_product_supplier
                         (ProductCode, PartnerCode, SupplierItemNo, PurchasePrice, MinOrderQty, LeadTimeDays,
                          Priority, IsPrimary, Remarks, IsActive)
                        VALUES (@Code, @Partner, @ItemNo, @Price, @MinQty, @Lead, @Prio, @Primary, @Remarks, @Active);""",
                        p("@Code", p.productCode), p("@Partner", s.partnerCode), p("@ItemNo", s.supplierItemNo),
                        p("@Price", s.purchasePrice), p("@MinQty", s.minOrderQty), p("@Lead", s.leadTimeDays),
                        p("@Prio", s.priority), p("@Primary", s.isPrimary), p("@Remarks", s.remarks),
                        p("@Active", s.isActive));
            }

            var no = 1;
            for (var c : p.components) {
                Database.execute(tx, """

                        INSERT INTO dbo.m_product_component (ParentProductCode, [LineNo], ChildProductCode, Quantity, Remarks)
                        VALUES (@Parent, @No, @Child, @Qty, @Remarks);""",
                        p("@Parent", p.productCode), p("@No", no++), p("@Child", c.childProductCode),
                        p("@Qty", c.quantity), p("@Remarks", c.remarks));
            }

            AuditService.log(tx, actor, isNew ? "PRODUCT_CREATED" : "PRODUCT_UPDATED",
                    "PRODUCT", p.productCode, p.productName + " (" + p.typeName() + ")");
        });
    }

    /**
     * 商品を削除する。取引で使われている商品は削除せず、無効にするよう促す。
     */
    public void delete(User actor, String productCode) {
        requirePermission(actor);

        db.inTransaction((DbTx tx) -> {
            var used = Conv.toInt(Database.scalar(tx, """

                    SELECT (SELECT COUNT(*) FROM dbo.t_sales_quotation_line WHERE ProductCode = @C)
                         + (SELECT COUNT(*) FROM dbo.t_purchase_order_line WHERE ProductCode = @C)
                         + (SELECT COUNT(*) FROM dbo.t_invoice_line WHERE ProductCode = @C);""", p("@C", productCode)));

            if (used > 0)
                throw new BusinessException(
                        "この商品は取引 " + used + " 件で使われているため削除できません。使わない場合は「無効」にしてください。");

            var parents = Database.query(tx,
                    "SELECT DISTINCT ParentProductCode FROM dbo.m_product_component WHERE ChildProductCode = @C;",
                    r -> r.getString(0), p("@C", productCode));

            if (!parents.isEmpty())
                throw new BusinessException(
                        "この商品は " + String.join(", ", parents) + " の構成品として使われています。先に構成から外してください。");

            try {
                Database.execute(tx, "DELETE FROM dbo.m_product WHERE ProductCode = @C;", p("@C", productCode));
            } catch (kikan.core.data.DbException ex) {
                // C# 版の不具合を修正: 製造ロット・在庫・店舗在庫・生産計画などで使われている商品は外部キーで消せず、
                // C# 版は SQL のエラー (547) をそのまま出していた。業務のメッセージにして、無効にするよう促す。
                if (ex.getNumber() != 547) throw ex;
                throw new BusinessException(
                        "この商品は製造ロット・在庫・計画などの記録で使われているため削除できません。使わない場合は「無効」にしてください。");
            }
            AuditService.log(tx, actor, "PRODUCT_DELETED", "PRODUCT", productCode, null);
        });
    }

    /** 新規登録用に、システム設定の既定値を入れた商品を作る。 */
    public Product createNew() {
        var x = new Product();
        x.productType = Codes.ProductSingle;
        x.taxCode = master.getConfig(Codes.CfgProductSalesTax, "T10S");
        x.purchaseTaxCode = master.getConfig(Codes.CfgProductPurchaseTax, "T10");
        x.salesAccountCode = master.getConfig(Codes.CfgAccSales, "4120");
        x.purchaseAccountCode = master.getConfig(Codes.CfgAccCogs, "5120");
        x.unitName = "個";
        return x;
    }

    private static void requirePermission(User actor) {
        if (!actor.isAccountingStaff() && !Codes.RoleManager.equals(actor.roleCode))
            throw new BusinessException("商品マスタを更新できるのは、部門長・経理・システム管理者だけです。");
    }
}
