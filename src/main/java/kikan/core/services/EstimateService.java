package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.CompositeLine;
import kikan.core.models.CompositePrice;
import kikan.core.models.CostItem;
import kikan.core.models.Estimate;
import kikan.core.models.EstimateFilter;
import kikan.core.models.EstimateLine;
import kikan.core.models.ProjectBudgetLine;
import kikan.core.models.SalesQuotation;
import kikan.core.models.SalesQuotationLine;
import kikan.core.models.UnitPrice;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static kikan.core.data.Database.p;

/**
 * 建設業の積算。
 *
 *   内訳書 (大科目 / 中科目 / 細目)
 *     細目 = 数量 × 単価。単価は単価マスタか複合単価 (歩掛) から引く
 *     直接工事費 ─ 共通仮設費 ─ 現場管理費 ─ 一般管理費等 ─ 工事価格
 *
 * 確定した積算は、販売見積 (受注のための提出) と
 * 工事実行予算 (受注後の原価の目標) の両方へ渡せる。
 */
public final class EstimateService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    public EstimateService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /** 諸経費率の既定値 (C# のタプル (CommonTemp, SiteMgmt, General))。 */
    public record Rates(BigDecimal commonTemp, BigDecimal siteMgmt, BigDecimal general) { }

    /*================================================================
     * 積算科目・単価・歩掛
     *==============================================================*/

    public List<CostItem> listCostItems() {
        return db.query("""
                SELECT CostItemCode, CostItemName, ParentCode, ItemLevel, CostType, UnitName,
                       AccountCode, DisplayOrder, IsActive
                FROM dbo.m_cost_item WHERE IsActive = 1 ORDER BY DisplayOrder, CostItemCode;""",
                r -> {
                    var c = new CostItem();
                    c.costItemCode = r.getString("CostItemCode");
                    c.costItemName = r.getString("CostItemName");
                    c.parentCode = r.getStringOrNull("ParentCode");
                    c.itemLevel = r.getByte("ItemLevel");
                    c.costType = r.getString("CostType");
                    c.unitName = r.getStringOrNull("UnitName");
                    c.accountCode = r.getStringOrNull("AccountCode");
                    c.displayOrder = r.getInt("DisplayOrder");
                    c.isActive = r.getBool("IsActive");
                    return c;
                });
    }

    public List<UnitPrice> listUnitPrices() {
        return listUnitPrices(null, null);
    }

    public List<UnitPrice> listUnitPrices(String keyword) {
        return listUnitPrices(keyword, null);
    }

    public List<UnitPrice> listUnitPrices(String keyword, String costType) {
        return db.query("""
                SELECT UnitPriceId, PriceCode, PriceName, Spec, CostType, UnitName, UnitPrice,
                       AreaCode, EffectiveFrom, EffectiveTo, SourceName, IsActive
                FROM dbo.m_unit_price
                WHERE IsActive = 1
                  AND (@Kw IS NULL OR PriceName LIKE @Kw OR PriceCode LIKE @Kw OR Spec LIKE @Kw)
                  AND (@Type IS NULL OR CostType = @Type)
                ORDER BY CostType, PriceName;""",
                r -> {
                    var u = new UnitPrice();
                    u.unitPriceId = r.getInt("UnitPriceId");
                    u.priceCode = r.getString("PriceCode");
                    u.priceName = r.getString("PriceName");
                    u.spec = r.getStringOrNull("Spec");
                    u.costType = r.getString("CostType");
                    u.unitName = r.getString("UnitName");
                    u.price = r.getDecimal("UnitPrice");
                    u.areaCode = r.getString("AreaCode");
                    u.effectiveFrom = r.getDate("EffectiveFrom");
                    u.effectiveTo = r.getDateOrNull("EffectiveTo");
                    u.sourceName = r.getStringOrNull("SourceName");
                    u.isActive = r.getBool("IsActive");
                    return u;
                },
                p("@Kw", keyword == null || keyword.isBlank() ? null : "%" + keyword + "%"),
                p("@Type", costType == null || costType.isBlank() ? null : costType));
    }

    public int saveUnitPrice(User actor, UnitPrice p) {
        if (p.priceCode == null || p.priceCode.isBlank() || p.priceName == null || p.priceName.isBlank())
            throw new BusinessException("単価コードと名称を入力してください。");
        if (p.price.signum() < 0) throw new BusinessException("単価は 0 以上で入力してください。");

        var args = new Database.Param[] {
            p("@Id", p.unitPriceId), p("@Code", p.priceCode), p("@Name", p.priceName),
            p("@Spec", p.spec), p("@Type", p.costType), p("@Unit", p.unitName),
            p("@Price", p.price), p("@Area", p.areaCode), p("@From", p.effectiveFrom),
            p("@To", p.effectiveTo), p("@Source", p.sourceName), p("@Active", p.isActive),
        };

        if (p.unitPriceId > 0) {
            db.execute("""
                    UPDATE dbo.m_unit_price
                    SET PriceCode = @Code, PriceName = @Name, Spec = @Spec, CostType = @Type, UnitName = @Unit,
                        UnitPrice = @Price, AreaCode = @Area, EffectiveFrom = @From, EffectiveTo = @To,
                        SourceName = @Source, IsActive = @Active
                    WHERE UnitPriceId = @Id;""", args);
        } else {
            p.unitPriceId = Conv.toInt(db.scalar("""
                    INSERT INTO dbo.m_unit_price
                     (PriceCode, PriceName, Spec, CostType, UnitName, UnitPrice, AreaCode, EffectiveFrom, EffectiveTo, SourceName, IsActive)
                    OUTPUT INSERTED.UnitPriceId
                    VALUES (@Code, @Name, @Spec, @Type, @Unit, @Price, @Area, @From, @To, @Source, @Active);""", args));
        }

        audit.log(actor, "UNIT_PRICE_SAVE", "UNIT_PRICE", String.valueOf(p.unitPriceId),
                p.priceName + " " + Fmt.n0(p.price) + "円/" + p.unitName);
        return p.unitPriceId;
    }

    public List<CompositePrice> listComposites() {
        return listComposites(false);
    }

    public List<CompositePrice> listComposites(boolean withLines) {
        var list = db.query("""
                SELECT CompositeId, CompositeCode, CompositeName, Spec, UnitName,
                       MaterialCost, LaborCost, MachineCost, OtherCost, TotalCost,
                       EffectiveFrom, Remarks, IsActive
                FROM dbo.m_composite_price WHERE IsActive = 1 ORDER BY CompositeCode;""",
                r -> {
                    var c = new CompositePrice();
                    c.compositeId = r.getInt("CompositeId");
                    c.compositeCode = r.getString("CompositeCode");
                    c.compositeName = r.getString("CompositeName");
                    c.spec = r.getStringOrNull("Spec");
                    c.unitName = r.getString("UnitName");
                    c.materialCost = r.getDecimal("MaterialCost");
                    c.laborCost = r.getDecimal("LaborCost");
                    c.machineCost = r.getDecimal("MachineCost");
                    c.otherCost = r.getDecimal("OtherCost");
                    c.totalCost = r.getDecimal("TotalCost");
                    c.effectiveFrom = r.getDate("EffectiveFrom");
                    c.remarks = r.getStringOrNull("Remarks");
                    c.isActive = r.getBool("IsActive");
                    return c;
                });

        if (!withLines || list.isEmpty()) return list;

        var lines = db.query("""
                SELECT CompositeLineId, CompositeId, [LineNo], PriceCode, ItemName, CostType,
                       UnitName, Quantity, UnitPrice, Amount
                FROM dbo.m_composite_line ORDER BY CompositeId, [LineNo];""",
                r -> {
                    var l = new CompositeLine();
                    l.compositeLineId = r.getInt("CompositeLineId");
                    l.compositeId = r.getInt("CompositeId");
                    l.lineNo = r.getInt("LineNo");
                    l.priceCode = r.getStringOrNull("PriceCode");
                    l.itemName = r.getString("ItemName");
                    l.costType = r.getString("CostType");
                    l.unitName = r.getStringOrNull("UnitName");
                    l.quantity = r.getDecimal("Quantity");
                    l.unitPrice = r.getDecimal("UnitPrice");
                    l.amount = r.getDecimal("Amount");
                    return l;
                });

        for (var c : list)
            c.lines = new ArrayList<>(lines.stream().filter(l -> l.compositeId == c.compositeId).toList());

        return list;
    }

    /**
     * 複合単価を保存する。明細の金額と合計は、単価マスタの最新値で組み立て直す。
     */
    public int saveComposite(User actor, CompositePrice c) {
        if (c.compositeCode == null || c.compositeCode.isBlank() || c.compositeName == null || c.compositeName.isBlank())
            throw new BusinessException("複合単価のコードと名称を入力してください。");
        if (c.lines.isEmpty())
            throw new BusinessException("内訳を 1 行以上入力してください。");

        // 単価マスタを参照している行は、最新の単価で置き換える
        var prices = new TreeMap<String, UnitPrice>(String.CASE_INSENSITIVE_ORDER);
        for (var p : listUnitPrices()) {
            if (prices.containsKey(p.priceCode)) throw new IllegalArgumentException("同じキーの項目が既に追加されています: " + p.priceCode);
            prices.put(p.priceCode, p);
        }
        for (var l : c.lines) {
            if (l.priceCode != null && !l.priceCode.isBlank() && prices.containsKey(l.priceCode)) {
                var p = prices.get(l.priceCode);
                l.unitPrice = p.price;
                l.costType = p.costType;
                if (l.unitName == null || l.unitName.isBlank()) l.unitName = p.unitName;
            }
        }
        c.recalculate();

        return db.inTransaction(tx -> {
            if (c.compositeId > 0) {
                Database.execute(tx, """
                        UPDATE dbo.m_composite_price
                        SET CompositeCode = @Code, CompositeName = @Name, Spec = @Spec, UnitName = @Unit,
                            MaterialCost = @Mat, LaborCost = @Lab, MachineCost = @Mac, OtherCost = @Oth,
                            TotalCost = @Total, Remarks = @Remarks, IsActive = @Active
                        WHERE CompositeId = @Id;""",
                        p("@Id", c.compositeId), p("@Code", c.compositeCode), p("@Name", c.compositeName),
                        p("@Spec", c.spec), p("@Unit", c.unitName),
                        p("@Mat", c.materialCost), p("@Lab", c.laborCost), p("@Mac", c.machineCost),
                        p("@Oth", c.otherCost), p("@Total", c.totalCost),
                        p("@Remarks", c.remarks), p("@Active", c.isActive));

                Database.execute(tx, "DELETE FROM dbo.m_composite_line WHERE CompositeId = @Id;",
                        p("@Id", c.compositeId));
            } else {
                c.compositeId = Conv.toInt(Database.scalar(tx, """
                        INSERT INTO dbo.m_composite_price
                         (CompositeCode, CompositeName, Spec, UnitName, MaterialCost, LaborCost, MachineCost,
                          OtherCost, TotalCost, EffectiveFrom, Remarks, IsActive)
                        OUTPUT INSERTED.CompositeId
                        VALUES (@Code, @Name, @Spec, @Unit, @Mat, @Lab, @Mac, @Oth, @Total, @From, @Remarks, @Active);""",
                        p("@Code", c.compositeCode), p("@Name", c.compositeName), p("@Spec", c.spec),
                        p("@Unit", c.unitName), p("@Mat", c.materialCost), p("@Lab", c.laborCost),
                        p("@Mac", c.machineCost), p("@Oth", c.otherCost), p("@Total", c.totalCost),
                        p("@From", c.effectiveFrom), p("@Remarks", c.remarks), p("@Active", c.isActive)));
            }

            var no = 0;
            for (var l : c.lines) {
                no++;
                Database.execute(tx, """
                        INSERT INTO dbo.m_composite_line
                         (CompositeId, [LineNo], PriceCode, ItemName, CostType, UnitName, Quantity, UnitPrice, Amount)
                        VALUES (@Id, @No, @Price, @Name, @Type, @Unit, @Qty, @Up, @Amount);""",
                        p("@Id", c.compositeId), p("@No", no), p("@Price", l.priceCode),
                        p("@Name", l.itemName), p("@Type", l.costType), p("@Unit", l.unitName),
                        p("@Qty", l.quantity), p("@Up", l.unitPrice), p("@Amount", l.amount));
            }

            AuditService.log(tx, actor, "COMPOSITE_SAVE", "COMPOSITE", String.valueOf(c.compositeId),
                    c.compositeName + " " + Fmt.n0(c.totalCost) + "円/" + c.unitName);
            return c.compositeId;
        });
    }

    /*================================================================
     * 積算書
     *==============================================================*/

    private static final String EstimateSelect = """

            SELECT e.EstimateId, e.EstimateNo, e.ProjectId, p.ProjectCode, p.ProjectName,
                   e.PartnerCode, pt.PartnerName, e.DeptCode, d.DeptName, e.Title,
                   e.ConstTypeCode, ct.ConstTypeName, e.SiteAddress, e.EstimateDate, e.Status,
                   e.MaterialCost, e.LaborCost, e.SubconCost, e.MachineCost, e.OtherCost, e.DirectCost,
                   e.CommonTempRate, e.CommonTempCost, e.SiteMgmtRate, e.SiteMgmtCost,
                   e.GeneralAdminRate, e.GeneralAdminCost,
                   e.NetAmount, e.TaxCode, e.TaxAmount, e.TotalAmount, e.QuotedAmount,
                   e.SalesQuotationId, e.ProjectBudgetId, e.Remarks,
                   e.CreatedAt, e.CreatedByUserId, e.UpdatedAt, e.UpdatedByUserId, e.RowVer
            FROM dbo.t_estimate e
            LEFT JOIN dbo.m_project p ON p.ProjectId = e.ProjectId
            LEFT JOIN dbo.m_partner pt ON pt.PartnerCode = e.PartnerCode
            LEFT JOIN dbo.m_department d ON d.DeptCode = e.DeptCode
            LEFT JOIN dbo.m_construction_type ct ON ct.ConstTypeCode = e.ConstTypeCode""";

    private static Estimate mapEstimate(Row r) throws SQLException {
        var e = new Estimate();
        e.estimateId = r.getInt("EstimateId");
        e.estimateNo = r.getString("EstimateNo");
        e.projectId = r.getIntOrNull("ProjectId");
        e.projectCode = r.getStringOrNull("ProjectCode");
        e.projectName = r.getStringOrNull("ProjectName");
        e.partnerCode = r.getStringOrNull("PartnerCode");
        e.partnerName = r.getStringOrNull("PartnerName");
        e.deptCode = r.getString("DeptCode");
        e.deptName = r.getStringOrNull("DeptName");
        e.title = r.getString("Title");
        e.constTypeCode = r.getStringOrNull("ConstTypeCode");
        e.constTypeName = r.getStringOrNull("ConstTypeName");
        e.siteAddress = r.getStringOrNull("SiteAddress");
        e.estimateDate = r.getDate("EstimateDate");
        e.status = r.getString("Status");
        e.materialCost = r.getDecimal("MaterialCost");
        e.laborCost = r.getDecimal("LaborCost");
        e.subconCost = r.getDecimal("SubconCost");
        e.machineCost = r.getDecimal("MachineCost");
        e.otherCost = r.getDecimal("OtherCost");
        e.directCost = r.getDecimal("DirectCost");
        e.commonTempRate = r.getDecimal("CommonTempRate");
        e.commonTempCost = r.getDecimal("CommonTempCost");
        e.siteMgmtRate = r.getDecimal("SiteMgmtRate");
        e.siteMgmtCost = r.getDecimal("SiteMgmtCost");
        e.generalAdminRate = r.getDecimal("GeneralAdminRate");
        e.generalAdminCost = r.getDecimal("GeneralAdminCost");
        e.netAmount = r.getDecimal("NetAmount");
        e.taxCode = r.getStringOrNull("TaxCode");
        e.taxAmount = r.getDecimal("TaxAmount");
        e.totalAmount = r.getDecimal("TotalAmount");
        e.quotedAmount = r.getDecimal("QuotedAmount");
        e.salesQuotationId = r.getIntOrNull("SalesQuotationId");
        e.projectBudgetId = r.getIntOrNull("ProjectBudgetId");
        e.remarks = r.getStringOrNull("Remarks");
        e.createdAt = r.getDateTime("CreatedAt");
        e.createdByUserId = r.getInt("CreatedByUserId");
        e.updatedAt = r.getDateTime("UpdatedAt");
        e.updatedByUserId = r.getInt("UpdatedByUserId");
        e.rowVer = r.getBytes("RowVer");
        return e;
    }

    public List<Estimate> search(EstimateFilter f) {
        return db.query(EstimateSelect + """

                WHERE (@From IS NULL OR e.EstimateDate >= @From)
                  AND (@To IS NULL OR e.EstimateDate <= @To)
                  AND (@Status IS NULL OR e.Status = @Status)
                  AND (@ProjectId IS NULL OR e.ProjectId = @ProjectId)
                  AND (@Kw IS NULL OR e.Title LIKE @Kw OR e.EstimateNo LIKE @Kw)
                ORDER BY e.EstimateId DESC;""", EstimateService::mapEstimate,
                p("@From", f.from), p("@To", f.to),
                p("@Status", f.status == null || f.status.isBlank() ? null : f.status),
                p("@ProjectId", f.projectId),
                p("@Kw", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword + "%"));
    }

    public Estimate get(int id) {
        var e = db.queryFirst(EstimateSelect + " WHERE e.EstimateId = @Id;", EstimateService::mapEstimate, p("@Id", id));
        if (e == null) return null;
        e.lines = listLines(id);
        return e;
    }

    public List<EstimateLine> listLines(int estimateId) {
        return db.query("""
                SELECT EstimateLineId, EstimateId, [LineNo], ItemLevel, CostItemCode, CompositeCode, PriceCode,
                       ItemName, Spec, CostType, UnitName, Quantity, UnitPrice, Amount, Remarks
                FROM dbo.t_estimate_line WHERE EstimateId = @Id ORDER BY [LineNo];""",
                r -> {
                    var l = new EstimateLine();
                    l.estimateLineId = r.getInt("EstimateLineId");
                    l.estimateId = r.getInt("EstimateId");
                    l.lineNo = r.getInt("LineNo");
                    l.itemLevel = r.getByte("ItemLevel");
                    l.costItemCode = r.getStringOrNull("CostItemCode");
                    l.compositeCode = r.getStringOrNull("CompositeCode");
                    l.priceCode = r.getStringOrNull("PriceCode");
                    l.itemName = r.getString("ItemName");
                    l.spec = r.getStringOrNull("Spec");
                    l.costType = r.getString("CostType");
                    l.unitName = r.getStringOrNull("UnitName");
                    l.quantity = r.getDecimal("Quantity");
                    l.unitPrice = r.getDecimal("UnitPrice");
                    l.amount = r.getDecimal("Amount");
                    l.remarks = r.getStringOrNull("Remarks");
                    return l;
                }, p("@Id", estimateId));
    }

    /** 諸経費率の既定値をシステム設定から読む。 */
    public Rates defaultRates() {
        return new Rates(read("ESTIMATE_COMMON_TEMP_RATE", new BigDecimal("6.5")),
                read("ESTIMATE_SITE_MGMT_RATE", new BigDecimal("12.0")),
                read("ESTIMATE_GENERAL_RATE", new BigDecimal("8.0")));
    }

    private BigDecimal read(String key, BigDecimal fallback) {
        try {
            return new BigDecimal(master.getConfig(key, fallback.toPlainString()).strip());
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private BigDecimal taxRateOf(String taxCode) {
        if (taxCode == null || taxCode.isBlank()) return new BigDecimal("0.10");
        return master.listTaxClasses(false).stream()
                .filter(t -> taxCode.equals(t.taxCode))
                .map(t -> t.taxRate)
                .findFirst().orElse(new BigDecimal("0.10"));
    }

    public int save(User actor, Estimate e) {
        if (e.title == null || e.title.isBlank()) throw new BusinessException("件名を入力してください。");
        if (e.deptCode == null || e.deptCode.isBlank()) throw new BusinessException("部門を選んでください。");
        if (e.estimateId > 0 && !e.isEditable())
            throw new BusinessException("確定した積算は変更できません。取消してから作り直してください。");

        for (var l : e.lines.stream().filter(EstimateLine::isDetail).toList()) {
            if (l.quantity.signum() < 0) throw new BusinessException(l.itemName + " : 数量は 0 以上で入力してください。");
            if (l.unitPrice.signum() < 0) throw new BusinessException(l.itemName + " : 単価は 0 以上で入力してください。");
        }

        e.recalculate(taxRateOf(e.taxCode));

        return db.inTransaction(tx -> {
            if (e.estimateId > 0) {
                Database.execute(tx, """
                        UPDATE dbo.t_estimate
                        SET ProjectId = @ProjectId, PartnerCode = @Partner, DeptCode = @Dept, Title = @Title,
                            ConstTypeCode = @Type, SiteAddress = @Site, EstimateDate = @Date,
                            MaterialCost = @Mat, LaborCost = @Lab, SubconCost = @Sub, MachineCost = @Mac, OtherCost = @Oth,
                            DirectCost = @Direct, CommonTempRate = @CtR, CommonTempCost = @CtC,
                            SiteMgmtRate = @SmR, SiteMgmtCost = @SmC, GeneralAdminRate = @GaR, GeneralAdminCost = @GaC,
                            NetAmount = @Net, TaxCode = @Tax, TaxAmount = @TaxAmt, TotalAmount = @Total,
                            QuotedAmount = @Quoted, Remarks = @Remarks,
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE EstimateId = @Id;""", estimateParams(e, actor));

                Database.execute(tx, "DELETE FROM dbo.t_estimate_line WHERE EstimateId = @Id;",
                        p("@Id", e.estimateId));
            } else {
                var no = NumberGenerator.nextEstimateNo(tx, e.estimateDate);
                e.estimateNo = no;

                var ps = new ArrayList<>(Arrays.asList(estimateParams(e, actor)));
                ps.add(p("@No", no));
                ps.add(p("@Status", Codes.EstDraft));

                e.estimateId = Conv.toInt(Database.scalar(tx, """
                        INSERT INTO dbo.t_estimate
                         (EstimateNo, ProjectId, PartnerCode, DeptCode, Title, ConstTypeCode, SiteAddress, EstimateDate, Status,
                          MaterialCost, LaborCost, SubconCost, MachineCost, OtherCost, DirectCost,
                          CommonTempRate, CommonTempCost, SiteMgmtRate, SiteMgmtCost, GeneralAdminRate, GeneralAdminCost,
                          NetAmount, TaxCode, TaxAmount, TotalAmount, QuotedAmount, Remarks, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.EstimateId
                        VALUES (@No, @ProjectId, @Partner, @Dept, @Title, @Type, @Site, @Date, @Status,
                                @Mat, @Lab, @Sub, @Mac, @Oth, @Direct, @CtR, @CtC, @SmR, @SmC, @GaR, @GaC,
                                @Net, @Tax, @TaxAmt, @Total, @Quoted, @Remarks, @User, @User);""",
                        ps.toArray(new Database.Param[0])));
            }

            var lineNo = 0;
            for (var l : e.lines) {
                lineNo++;
                Database.execute(tx, """
                        INSERT INTO dbo.t_estimate_line
                         (EstimateId, [LineNo], ItemLevel, CostItemCode, CompositeCode, PriceCode, ItemName, Spec,
                          CostType, UnitName, Quantity, UnitPrice, Amount, Remarks)
                        VALUES (@Id, @No, @Level, @Item, @Comp, @Price, @Name, @Spec, @Type, @Unit, @Qty, @Up, @Amount, @Remarks);""",
                        p("@Id", e.estimateId), p("@No", lineNo), p("@Level", l.itemLevel),
                        p("@Item", l.costItemCode), p("@Comp", l.compositeCode), p("@Price", l.priceCode),
                        p("@Name", l.itemName), p("@Spec", l.spec), p("@Type", l.costType),
                        p("@Unit", l.unitName), p("@Qty", l.quantity), p("@Up", l.unitPrice),
                        p("@Amount", l.amount), p("@Remarks", l.remarks));
            }

            AuditService.log(tx, actor, "ESTIMATE_SAVED", "ESTIMATE", String.valueOf(e.estimateId),
                    e.estimateNo + " " + e.title + " 工事価格 " + Fmt.n0(e.netAmount));
            return e.estimateId;
        });
    }

    private static Database.Param[] estimateParams(Estimate e, User actor) {
        return new Database.Param[] {
            p("@Id", e.estimateId),
            p("@ProjectId", e.projectId),
            p("@Partner", e.partnerCode == null || e.partnerCode.isBlank() ? null : e.partnerCode),
            p("@Dept", e.deptCode),
            p("@Title", e.title),
            p("@Type", e.constTypeCode == null || e.constTypeCode.isBlank() ? null : e.constTypeCode),
            p("@Site", e.siteAddress),
            p("@Date", e.estimateDate),
            p("@Mat", e.materialCost), p("@Lab", e.laborCost), p("@Sub", e.subconCost),
            p("@Mac", e.machineCost), p("@Oth", e.otherCost), p("@Direct", e.directCost),
            p("@CtR", e.commonTempRate), p("@CtC", e.commonTempCost),
            p("@SmR", e.siteMgmtRate), p("@SmC", e.siteMgmtCost),
            p("@GaR", e.generalAdminRate), p("@GaC", e.generalAdminCost),
            p("@Net", e.netAmount), p("@Tax", e.taxCode), p("@TaxAmt", e.taxAmount),
            p("@Total", e.totalAmount), p("@Quoted", e.quotedAmount),
            p("@Remarks", e.remarks), p("@User", actor.userId),
        };
    }

    public void fix(User actor, int id) {
        var e = get(id);
        if (e == null) throw new BusinessException("積算が見つかりません。");
        if (!Codes.EstDraft.equals(e.status)) throw new BusinessException("作成中の積算だけ確定できます。");
        if (e.lines.stream().noneMatch(EstimateLine::isDetail))
            throw new BusinessException("細目が 1 行もありません。");
        if (e.directCost.signum() <= 0)
            throw new BusinessException("直接工事費が 0 です。数量と単価を入れてください。");

        db.execute("UPDATE dbo.t_estimate SET Status = @Status, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User WHERE EstimateId = @Id;",
                p("@Id", id), p("@Status", Codes.EstFixed), p("@User", actor.userId));
        audit.log(actor, "ESTIMATE_FIXED", "ESTIMATE", String.valueOf(id), e.estimateNo + " を確定");
    }

    public void cancel(User actor, int id, String reason) {
        db.execute("""
                UPDATE dbo.t_estimate SET Status = @Status, Remarks = ISNULL(Remarks + CHAR(13) + CHAR(10), N'') + @Reason,
                    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User WHERE EstimateId = @Id;""",
                p("@Id", id), p("@Status", Codes.EstCanceled), p("@Reason", "[取消] " + reason), p("@User", actor.userId));
        audit.log(actor, "ESTIMATE_CANCELED", "ESTIMATE", String.valueOf(id), reason);
    }

    public void delete(User actor, int id) {
        var e = get(id);
        if (e == null) throw new BusinessException("積算が見つかりません。");
        if (!Codes.EstDraft.equals(e.status)) throw new BusinessException("作成中の積算だけ削除できます。");
        db.execute("DELETE FROM dbo.t_estimate WHERE EstimateId = @Id;", p("@Id", id));
        audit.log(actor, "ESTIMATE_DELETED", "ESTIMATE", String.valueOf(id), e.estimateNo);
    }

    /*================================================================
     * 複合単価の展開
     *==============================================================*/

    /**
     * 複合単価を細目 1 行に展開する。
     * 単価は歩掛から求めた 1 単位あたりの原価をそのまま使う。
     */
    public EstimateLine expandComposite(CompositePrice c, BigDecimal quantity) {
        var l = new EstimateLine();
        l.itemLevel = 3;
        l.compositeCode = c.compositeCode;
        l.itemName = c.compositeName;
        l.spec = c.spec;
        l.costType = dominantCostType(c);
        l.unitName = c.unitName;
        l.quantity = quantity;
        l.unitPrice = c.totalCost;
        l.amount = Dec.roundHalfUp(quantity.multiply(c.totalCost), 0);
        l.remarks = "複合単価から展開";
        return l;
    }

    /** 複合単価のうち、いちばん大きい原価区分を代表にする。 */
    private static String dominantCostType(CompositePrice c) {
        record Pair(String type, BigDecimal cost) { }
        var pairs = List.of(
                new Pair(Codes.CostMaterial, c.materialCost),
                new Pair(Codes.CostLabor, c.laborCost),
                new Pair(Codes.CostMachine, c.machineCost),
                new Pair(Codes.CostExpense, c.otherCost));
        return pairs.stream().sorted(Comparator.comparing(Pair::cost).reversed()).findFirst().orElseThrow().type();
    }

    /*================================================================
     * 見積・実行予算への連携
     *==============================================================*/

    /**
     * 積算から販売見積を組み立てる (提出用)。
     * 明細は大科目ごとに 1 行へまとめる。細目をそのまま出すと
     * 原価の内訳が相手に見えてしまうため。
     */
    public SalesQuotation buildSalesQuote(int estimateId) {
        var e = get(estimateId);
        if (e == null) throw new BusinessException("積算が見つかりません。");
        if (!Codes.EstFixed.equals(e.status)) throw new BusinessException("確定した積算だけ見積へ出せます。");

        var quote = new SalesQuotation();
        quote.partnerCode = e.partnerCode == null ? "" : e.partnerCode;
        quote.deptCode = e.deptCode;
        quote.title = e.title;
        quote.quoteDate = LocalDate.now();
        quote.expiryDate = LocalDate.now().plusDays(30);
        quote.deliveryPlace = e.siteAddress;
        quote.status = Codes.SqDraft;
        quote.remarks = "積算 " + e.estimateNo + " から作成";

        // 値引きがあれば、その比率を各行に配る
        var ratio = e.totalAmount.signum() == 0 ? BigDecimal.ONE : Dec.div(e.submitAmount(), e.totalAmount);
        var taxRate = taxRateOf(e.taxCode);
        var no = 0;

        for (var head : e.lines.stream().filter(l -> l.itemLevel == 1)
                .sorted(Comparator.comparingInt(l -> l.lineNo)).toList()) {
            if (head.amount.signum() <= 0) continue;
            no++;

            // 直接工事費に対する諸経費を按分して、提出金額に見合う額にする
            var share = e.directCost.signum() == 0 ? BigDecimal.ZERO : Dec.div(head.amount, e.directCost);
            var withOverhead = head.amount.add(
                    Dec.roundHalfUp(e.commonTempCost.add(e.siteMgmtCost).add(e.generalAdminCost).multiply(share), 0));
            var net = Dec.roundHalfUp(withOverhead.multiply(ratio), 0);
            var gross = Dec.roundHalfUp(net.multiply(BigDecimal.ONE.add(taxRate)), 0);

            var line = new SalesQuotationLine();
            line.lineNo = no;
            line.itemName = head.itemName;
            line.spec = head.spec;
            line.quantity = BigDecimal.ONE;
            line.unitName = "式";
            line.unitPrice = gross;
            line.amount = gross;
            line.costUnitPrice = head.amount;
            line.costAmount = head.amount;
            line.taxCode = e.taxCode == null ? "T10" : e.taxCode;
            quote.lines.add(line);
        }

        return quote;
    }

    /**
     * 積算から工事実行予算の明細を組み立てる (受注後の原価の目標)。
     * 原価区分ごとにまとめる。
     */
    public List<ProjectBudgetLine> buildBudgetLines(int estimateId) {
        var e = get(estimateId);
        if (e == null) throw new BusinessException("積算が見つかりません。");
        if (!Codes.EstFixed.equals(e.status)) throw new BusinessException("確定した積算だけ実行予算へ出せます。");

        var items = new TreeMap<String, CostItem>(String.CASE_INSENSITIVE_ORDER);
        for (var i : listCostItems()) {
            if (items.containsKey(i.costItemCode)) throw new IllegalArgumentException("同じキーの項目が既に追加されています: " + i.costItemCode);
            items.put(i.costItemCode, i);
        }
        var lines = new ArrayList<ProjectBudgetLine>();
        var no = 0;

        Map<String, List<EstimateLine>> groups = new LinkedHashMap<>();
        for (var l : e.lines) {
            if (!l.isDetail() || l.amount.signum() == 0) continue;
            groups.computeIfAbsent(l.costType, k -> new ArrayList<>()).add(l);
        }

        for (var g : groups.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            no++;
            var accountCode = g.getValue().stream()
                    .map(l -> l.costItemCode == null ? null : items.get(l.costItemCode) == null ? null : items.get(l.costItemCode).accountCode)
                    .filter(a -> a != null && !a.isBlank())
                    .findFirst().orElse("5110");

            var amount = Dec.sum(g.getValue(), l -> l.amount);
            var line = new ProjectBudgetLine();
            line.lineNo = no;
            line.costCategory = g.getKey();
            line.itemName = Codes.costTypeName(g.getKey());
            line.quantity = BigDecimal.ONE;
            line.unitName = "式";
            line.unitPrice = amount;
            line.amount = amount;
            line.remarks = "積算 " + e.estimateNo + " から (" + accountCode + ")";
            lines.add(line);
        }

        // 諸経費は経費としてまとめて 1 行にする
        var overhead = e.commonTempCost.add(e.siteMgmtCost).add(e.generalAdminCost);
        if (overhead.signum() > 0) {
            var line = new ProjectBudgetLine();
            line.lineNo = no + 1;
            line.costCategory = Codes.CostExpense;
            line.itemName = "現場経費・一般管理費";
            line.quantity = BigDecimal.ONE;
            line.unitName = "式";
            line.unitPrice = overhead;
            line.amount = overhead;
            line.remarks = "積算 " + e.estimateNo + " の諸経費";
            lines.add(line);
        }

        return lines;
    }

    /** 積算に、連携した先を書き戻す。 */
    public void linkSalesQuote(User actor, int estimateId, int salesQuotationId) {
        db.execute("UPDATE dbo.t_estimate SET SalesQuotationId = @Q WHERE EstimateId = @Id;",
                p("@Id", estimateId), p("@Q", salesQuotationId));
        audit.log(actor, "ESTIMATE_LINKED", "ESTIMATE", String.valueOf(estimateId),
                "販売見積 " + salesQuotationId + " へ連携");
    }

    public void linkProjectBudget(User actor, int estimateId, int projectBudgetId) {
        db.execute("UPDATE dbo.t_estimate SET ProjectBudgetId = @B WHERE EstimateId = @Id;",
                p("@Id", estimateId), p("@B", projectBudgetId));
        audit.log(actor, "ESTIMATE_LINKED", "ESTIMATE", String.valueOf(estimateId),
                "実行予算 " + projectBudgetId + " へ連携");
    }
}
