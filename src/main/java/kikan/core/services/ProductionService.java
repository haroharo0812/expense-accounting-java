package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.MrpResult;
import kikan.core.models.MrpRun;
import kikan.core.models.ProductionPlan;
import kikan.core.models.ProductionPlanLine;
import kikan.core.models.SubcontractFilter;
import kikan.core.models.SubcontractLine;
import kikan.core.models.SubcontractOrder;
import kikan.core.models.User;
import kikan.core.models.Workcenter;
import kikan.core.models.WorkcenterLoad;
import kikan.core.models.WorkcenterLoadSummary;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static kikan.core.data.Database.p;

/**
 * 工場型の生産管理。自社工場と委託 (外注加工) の両方を扱う。
 *
 * <pre>
 *   生産計画 (MPS) ─→ 所要量計算 (MRP) ─┬─→ 製造ロット   (自社)
 *                                        ├─→ 発注         (購買)
 *                                        └─→ 外注加工     (委託)
 *
 *   生産計画 ─→ 工順の展開 ─→ 作業区ごとの負荷 (山積み)
 * </pre>
 */
public final class ProductionService {

    private final Database db;
    private final AuditService audit;
    private final MasterService master;
    private final ProductService product;
    private final InventoryService inventory;

    public ProductionService(Database db, AuditService audit, MasterService master,
                             ProductService product, InventoryService inventory) {
        this.db = db;
        this.audit = audit;
        this.master = master;
        this.product = product;
        this.inventory = inventory;
    }

    /*================================================================
     * 作業区
     *==============================================================*/

    public List<Workcenter> listWorkcenters() {
        return listWorkcenters(true);
    }

    public List<Workcenter> listWorkcenters(boolean activeOnly) {
        return db.query("""

SELECT w.WorkcenterCode, w.WorkcenterName, w.DeptCode, d.DeptName, w.IsSubcontract,
       w.PartnerCode, p.PartnerName, w.DailyHours, w.ParallelCount, w.Efficiency,
       w.HourlyRate, w.Description, w.DisplayOrder, w.IsActive
FROM dbo.m_workcenter w
LEFT JOIN dbo.m_department d ON d.DeptCode = w.DeptCode
LEFT JOIN dbo.m_partner p ON p.PartnerCode = w.PartnerCode
WHERE (@ActiveOnly = 0 OR w.IsActive = 1)
ORDER BY w.DisplayOrder, w.WorkcenterCode;""",
                r -> {
                    var w = new Workcenter();
                    w.workcenterCode = r.getString("WorkcenterCode");
                    w.workcenterName = r.getString("WorkcenterName");
                    w.deptCode = r.getStringOrNull("DeptCode");
                    w.deptName = r.getStringOrNull("DeptName");
                    w.isSubcontract = r.getBool("IsSubcontract");
                    w.partnerCode = r.getStringOrNull("PartnerCode");
                    w.partnerName = r.getStringOrNull("PartnerName");
                    w.dailyHours = r.getDecimal("DailyHours");
                    w.parallelCount = r.getInt("ParallelCount");
                    w.efficiency = r.getDecimal("Efficiency");
                    w.hourlyRate = r.getDecimal("HourlyRate");
                    w.description = r.getStringOrNull("Description");
                    w.displayOrder = r.getInt("DisplayOrder");
                    w.isActive = r.getBool("IsActive");
                    return w;
                }, p("@ActiveOnly", activeOnly));
    }

    public void saveWorkcenter(User actor, Workcenter w) {
        if (isBlank(w.workcenterCode) || isBlank(w.workcenterName))
            throw new BusinessException("作業区のコードと名称を入力してください。");
        if (w.isSubcontract && isBlank(w.partnerCode))
            throw new BusinessException("委託の作業区には委託先を指定してください。");
        if (w.dailyHours.signum() <= 0 || w.dailyHours.compareTo(BigDecimal.valueOf(24)) > 0)
            throw new BusinessException("1 日の稼働時間は 0 より大きく 24 以下で入力してください。");

        db.execute("""

MERGE dbo.m_workcenter WITH (HOLDLOCK) AS t
USING (SELECT @Code AS WorkcenterCode) AS s ON t.WorkcenterCode = s.WorkcenterCode
WHEN MATCHED THEN UPDATE SET
    WorkcenterName = @Name, DeptCode = @Dept, IsSubcontract = @Sub, PartnerCode = @Partner,
    DailyHours = @Hours, ParallelCount = @Par, Efficiency = @Eff, HourlyRate = @Rate,
    Description = @Desc, DisplayOrder = @Order, IsActive = @Active
WHEN NOT MATCHED THEN INSERT
    (WorkcenterCode, WorkcenterName, DeptCode, IsSubcontract, PartnerCode, DailyHours,
     ParallelCount, Efficiency, HourlyRate, Description, DisplayOrder, IsActive)
    VALUES (@Code, @Name, @Dept, @Sub, @Partner, @Hours, @Par, @Eff, @Rate, @Desc, @Order, @Active);""",
                p("@Code", w.workcenterCode), p("@Name", w.workcenterName),
                p("@Dept", isBlank(w.deptCode) ? null : w.deptCode),
                p("@Sub", w.isSubcontract),
                p("@Partner", isBlank(w.partnerCode) ? null : w.partnerCode),
                p("@Hours", w.dailyHours), p("@Par", w.parallelCount), p("@Eff", w.efficiency),
                p("@Rate", w.hourlyRate), p("@Desc", w.description),
                p("@Order", w.displayOrder), p("@Active", w.isActive));

        audit.log(actor, "WORKCENTER_SAVE", "WORKCENTER", w.workcenterCode,
                w.workcenterName + " (" + w.kindName() + ") 能力 " + Fmt.n1(w.dailyCapacity()) + "h/日");
    }

    /*================================================================
     * 生産計画
     *==============================================================*/

    private static final String PlanSelect = """

SELECT p.PlanId, p.PlanNo, p.Title, p.DeptCode, d.DeptName, p.PlanFrom, p.PlanTo,
       p.Bucket, p.Status, p.FixedAt, p.FixedByUserId, p.Remarks,
       p.CreatedAt, p.CreatedByUserId, p.UpdatedAt, p.UpdatedByUserId, p.RowVer
FROM dbo.t_production_plan p
LEFT JOIN dbo.m_department d ON d.DeptCode = p.DeptCode""";

    private static ProductionPlan mapPlan(Row r) throws SQLException {
        var p = new ProductionPlan();
        p.planId = r.getInt("PlanId");
        p.planNo = r.getString("PlanNo");
        p.title = r.getString("Title");
        p.deptCode = r.getString("DeptCode");
        p.deptName = r.getStringOrNull("DeptName");
        p.planFrom = r.getDate("PlanFrom");
        p.planTo = r.getDate("PlanTo");
        p.bucket = r.getString("Bucket");
        p.status = r.getString("Status");
        p.fixedAt = r.getDateTimeOrNull("FixedAt");
        p.fixedByUserId = r.getIntOrNull("FixedByUserId");
        p.remarks = r.getStringOrNull("Remarks");
        p.createdAt = r.getDateTime("CreatedAt");
        p.createdByUserId = r.getInt("CreatedByUserId");
        p.updatedAt = r.getDateTime("UpdatedAt");
        p.updatedByUserId = r.getInt("UpdatedByUserId");
        p.rowVer = r.getBytes("RowVer");
        return p;
    }

    public List<ProductionPlan> listPlans() {
        return listPlans(null);
    }

    public List<ProductionPlan> listPlans(String status) {
        return db.query(PlanSelect + """

WHERE (@Status IS NULL OR p.Status = @Status)
ORDER BY p.PlanFrom DESC, p.PlanId DESC;""", ProductionService::mapPlan,
                p("@Status", isBlank(status) ? null : status));
    }

    public ProductionPlan getPlan(int planId) {
        var p = db.queryFirst(PlanSelect + " WHERE p.PlanId = @Id;", ProductionService::mapPlan, p("@Id", planId));
        if (p == null) return null;
        p.lines = listPlanLines(planId);
        return p;
    }

    public List<ProductionPlanLine> listPlanLines(int planId) {
        return db.query("""

SELECT l.PlanLineId, l.PlanId, l.[LineNo], l.ProductCode, pr.ProductName, pr.UnitName,
       l.DueDate, l.PlanQty, l.DemandType, l.SalesQuotationId, l.ReleasedQty, l.Remarks
FROM dbo.t_production_plan_line l
LEFT JOIN dbo.m_product pr ON pr.ProductCode = l.ProductCode
WHERE l.PlanId = @Id ORDER BY l.[LineNo];""",
                r -> {
                    var l = new ProductionPlanLine();
                    l.planLineId = r.getInt("PlanLineId");
                    l.planId = r.getInt("PlanId");
                    l.lineNo = r.getInt("LineNo");
                    l.productCode = r.getString("ProductCode");
                    l.productName = r.getStringOrNull("ProductName");
                    l.unitName = r.getStringOrNull("UnitName");
                    l.dueDate = r.getDate("DueDate");
                    l.planQty = r.getDecimal("PlanQty");
                    l.demandType = r.getString("DemandType");
                    l.salesQuotationId = r.getIntOrNull("SalesQuotationId");
                    l.releasedQty = r.getDecimal("ReleasedQty");
                    l.remarks = r.getStringOrNull("Remarks");
                    return l;
                }, p("@Id", planId));
    }

    public int savePlan(User actor, ProductionPlan p) {
        if (isBlank(p.title)) throw new BusinessException("計画の名称を入力してください。");
        if (isBlank(p.deptCode)) throw new BusinessException("部門を選んでください。");
        if (p.planTo.isBefore(p.planFrom)) throw new BusinessException("計画期間の終了日は開始日以降にしてください。");
        if (p.planId > 0 && !p.isEditable()) throw new BusinessException("確定した計画は変更できません。");

        for (var l : p.lines) {
            var name = l.productName != null ? l.productName : l.productCode;
            if (l.planQty.signum() <= 0) throw new BusinessException(name + " : 数量は 1 以上で入力してください。");
            if (l.dueDate.isBefore(p.planFrom) || l.dueDate.isAfter(p.planTo))
                throw new BusinessException(name + " : 完成希望日が計画期間の外です。");
        }

        return db.inTransaction(tx -> {
            if (p.planId > 0) {
                Database.execute(tx, """

UPDATE dbo.t_production_plan
SET Title = @Title, DeptCode = @Dept, PlanFrom = @From, PlanTo = @To, Bucket = @Bucket,
    Remarks = @Remarks, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
WHERE PlanId = @Id;""",
                        p("@Id", p.planId), p("@Title", p.title), p("@Dept", p.deptCode),
                        p("@From", p.planFrom), p("@To", p.planTo), p("@Bucket", p.bucket),
                        p("@Remarks", p.remarks), p("@User", actor.userId));

                Database.execute(tx, "DELETE FROM dbo.t_production_plan_line WHERE PlanId = @Id;",
                        p("@Id", p.planId));
            } else {
                p.planNo = NumberGenerator.nextProductionPlanNo(tx, p.planFrom);
                p.planId = kikan.core.data.Conv.toInt(Database.scalar(tx, """

INSERT INTO dbo.t_production_plan
 (PlanNo, Title, DeptCode, PlanFrom, PlanTo, Bucket, Status, Remarks, CreatedByUserId, UpdatedByUserId)
OUTPUT INSERTED.PlanId
VALUES (@No, @Title, @Dept, @From, @To, @Bucket, @Status, @Remarks, @User, @User);""",
                        p("@No", p.planNo), p("@Title", p.title), p("@Dept", p.deptCode),
                        p("@From", p.planFrom), p("@To", p.planTo), p("@Bucket", p.bucket),
                        p("@Status", Codes.PlanDraft), p("@Remarks", p.remarks), p("@User", actor.userId)));
            }

            var no = 0;
            for (var l : p.lines) {
                no++;
                Database.execute(tx, """

INSERT INTO dbo.t_production_plan_line
 (PlanId, [LineNo], ProductCode, DueDate, PlanQty, DemandType, SalesQuotationId, ReleasedQty, Remarks)
VALUES (@Id, @No, @Product, @Due, @Qty, @Type, @Quote, @Released, @Remarks);""",
                        p("@Id", p.planId), p("@No", no), p("@Product", l.productCode),
                        p("@Due", l.dueDate), p("@Qty", l.planQty), p("@Type", l.demandType),
                        p("@Quote", l.salesQuotationId), p("@Released", l.releasedQty), p("@Remarks", l.remarks));
            }

            AuditService.log(tx, actor, "PLAN_SAVED", "PRODUCTION_PLAN", String.valueOf(p.planId),
                    p.planNo + " " + p.title + " 明細 " + p.lines.size() + " 件");
            return p.planId;
        });
    }

    public void fixPlan(User actor, int planId) {
        var p = getPlan(planId);
        if (p == null) throw new BusinessException("生産計画が見つかりません。");
        if (!Codes.PlanDraft.equals(p.status)) throw new BusinessException("作成中の計画だけ確定できます。");
        if (p.lines.isEmpty()) throw new BusinessException("明細が 1 行もありません。");

        db.execute("""

UPDATE dbo.t_production_plan
SET Status = @Status, FixedAt = SYSDATETIME(), FixedByUserId = @User,
    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
WHERE PlanId = @Id;""",
                p("@Id", planId), p("@Status", Codes.PlanFixed), p("@User", actor.userId));

        audit.log(actor, "PLAN_FIXED", "PRODUCTION_PLAN", String.valueOf(planId), p.planNo);
    }

    public void deletePlan(User actor, int planId) {
        var p = getPlan(planId);
        if (p == null) throw new BusinessException("生産計画が見つかりません。");
        if (!Codes.PlanDraft.equals(p.status)) throw new BusinessException("作成中の計画だけ削除できます。");
        db.execute("DELETE FROM dbo.t_production_plan WHERE PlanId = @Id;", p("@Id", planId));
        audit.log(actor, "PLAN_DELETED", "PRODUCTION_PLAN", String.valueOf(planId), p.planNo);
    }

    /*================================================================
     * 所要量計算 (MRP)
     *==============================================================*/

    /** 部品表を展開したときの 1 行。 */
    private record BomNode(String productCode, int level, BigDecimal qty, LocalDate dueDate) { }

    /** 部品表の子 1 行 (C# のタプル (Child, Qty, LossRate))。 */
    private record BomChild(String child, BigDecimal qty, BigDecimal lossRate) { }

    /** 品目 × 期日 (C# の GroupBy のキー)。 */
    private record ProductDay(String productCode, LocalDate dueDate) { }

    private record Grouped(String productCode, LocalDate dueDate, int level, BigDecimal qty) { }

    public MrpRun runMrp(User actor, int planId) {
        return runMrp(actor, planId, null, null);
    }

    public MrpRun runMrp(User actor, int planId, Integer jobId) {
        return runMrp(actor, planId, jobId, null);
    }

    /**
     * 所要量計算を実行する。
     *
     *   1. 生産計画の各行を、部品表に沿って下位の品目へ展開する
     *   2. 品目ごとに、総所要量から在庫と入荷予定を引いて正味所要量を出す
     *   3. ロットサイズで丸め、リードタイムだけ前倒しして着手日を決める
     *   4. 品目の手配区分に応じて、製造 / 購買 / 外注へ振り分ける
     *
     * productFilter を渡すと、その品目だけを処理する。
     * 分散処理では品目をいくつかに分けて、シャードごとに呼ぶ。
     */
    public MrpRun runMrp(User actor, int planId, Integer jobId, Collection<String> productFilter) {
        var plan = getPlan(planId);
        if (plan == null) throw new BusinessException("生産計画が見つかりません。");
        if (!plan.canRunMrp()) throw new BusinessException("確定した生産計画だけ所要量計算にかけられます。");

        long started = System.nanoTime();

        int runId = db.inTransaction(tx -> {
            var no = NumberGenerator.nextMrpRunNo(tx, LocalDate.now());
            return kikan.core.data.Conv.toInt(Database.scalar(tx, """

INSERT INTO dbo.t_mrp_run (PlanId, RunNo, RunByUserId, JobId, Status)
OUTPUT INSERTED.MrpRunId
VALUES (@Plan, @No, @User, @Job, @Status);""",
                    p("@Plan", planId), p("@No", no), p("@User", actor.userId),
                    p("@Job", jobId), p("@Status", Codes.MrpRunning)));
        });

        try {
            Set<String> filter = null;
            if (productFilter != null) {
                filter = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                filter.addAll(productFilter);
            }

            /*--- 1. 部品表の展開 ---*/
            var bom = loadBom();
            var demands = new ArrayList<BomNode>();

            for (var line : plan.lines) {
                var remaining = line.remainingQty();
                if (remaining.signum() <= 0) continue;
                explode(bom, line.productCode, remaining, line.dueDate, 0, demands);
            }

            /*--- 2. 品目 × 期日ごとに総所要量をまとめる ---*/
            var products = loadProductPlanning();
            var groups = new LinkedHashMap<ProductDay, List<BomNode>>();
            for (var d : demands) {
                if (filter != null && !filter.contains(d.productCode())) continue;
                groups.computeIfAbsent(new ProductDay(d.productCode(), d.dueDate()), k -> new ArrayList<>()).add(d);
            }
            var grouped = new ArrayList<Grouped>();
            for (var e : groups.entrySet()) {
                var code = e.getKey().productCode();
                int level = demands.stream().filter(d -> d.productCode().equals(code)).mapToInt(BomNode::level).max().orElse(0);
                grouped.add(new Grouped(code, e.getKey().dueDate(), level, Dec.sum(e.getValue(), BomNode::qty)));
            }
            grouped.sort(Comparator.comparingInt(Grouped::level)
                    .thenComparing(Grouped::productCode)
                    .thenComparing(Grouped::dueDate));

            var onHand = loadOnHand();
            var scheduled = loadScheduled();
            var used = new TreeMap<String, BigDecimal>(String.CASE_INSENSITIVE_ORDER);
            var shortage = 0;

            var results = new ArrayList<MrpResult>();

            for (var g : grouped) {
                var info = products.get(g.productCode());
                var stock = Dec.nz(onHand.get(g.productCode()));
                var incoming = Dec.nz(scheduled.get(g.productCode()));
                var already = Dec.nz(used.get(g.productCode()));

                var available = stock.add(incoming).subtract(already);
                var safety = info != null ? info.safetyStock() : BigDecimal.ZERO;
                var net = g.qty().subtract(available).add(safety);
                if (net.signum() < 0) net = BigDecimal.ZERO;

                var lotSize = info != null ? info.lotSize() : BigDecimal.ONE;
                BigDecimal orderQty = net.signum() <= 0 ? BigDecimal.ZERO
                        : lotSize.compareTo(BigDecimal.ONE) <= 0 ? net
                        : Dec.ceiling(Dec.div(net, lotSize)).multiply(lotSize);

                used.put(g.productCode(), already.add(Dec.min(g.qty(), Dec.max(BigDecimal.ZERO, available))));

                var lead = info != null ? info.leadTimeDays() : 0;
                var source = info != null ? info.sourceType() : Codes.SourceBuy;

                if (net.signum() > 0) shortage++;

                var r = new MrpResult();
                r.mrpRunId = runId;
                r.productCode = g.productCode();
                r.bomLevel = g.level();
                r.dueDate = g.dueDate();
                r.grossQty = g.qty();
                r.onHandQty = stock;
                r.scheduledQty = incoming;
                r.safetyQty = safety;
                r.netQty = net;
                r.orderQty = orderQty;
                r.sourceType = source;
                r.leadTimeDays = lead;
                r.startDate = g.dueDate().plusDays(-lead);
                r.partnerCode = info != null ? info.partnerCode() : null;
                results.add(r);
            }

            /*--- 3. 保存 ---*/
            db.inTransaction(tx -> {
                for (var r : results) {
                    Database.execute(tx, """

INSERT INTO dbo.t_mrp_result
 (MrpRunId, ProductCode, BomLevel, DueDate, GrossQty, OnHandQty, ScheduledQty, SafetyQty,
  NetQty, OrderQty, SourceType, LeadTimeDays, StartDate, PartnerCode)
VALUES (@Run, @Product, @Level, @Due, @Gross, @OnHand, @Sched, @Safety,
        @Net, @Order, @Source, @Lead, @Start, @Partner);""",
                            p("@Run", runId), p("@Product", r.productCode), p("@Level", r.bomLevel),
                            p("@Due", r.dueDate), p("@Gross", r.grossQty), p("@OnHand", r.onHandQty),
                            p("@Sched", r.scheduledQty), p("@Safety", r.safetyQty), p("@Net", r.netQty),
                            p("@Order", r.orderQty), p("@Source", r.sourceType), p("@Lead", r.leadTimeDays),
                            p("@Start", r.startDate), p("@Partner", r.partnerCode));
                }
            });

            long elapsedMs = (System.nanoTime() - started) / 1_000_000L;

            db.execute("""

UPDATE dbo.t_mrp_run
SET Status = @Status, ProductCount = @Count, ShortageCount = @Short, ElapsedMs = @Ms
WHERE MrpRunId = @Id;""",
                    p("@Id", runId), p("@Status", Codes.MrpDone),
                    p("@Count", (int) results.stream().map(r -> r.productCode).distinct().count()),
                    p("@Short", shortage), p("@Ms", (int) elapsedMs));

            audit.log(actor, "MRP_RUN", "MRP", String.valueOf(runId),
                    plan.planNo + " 品目 " + results.size() + " 行 / 手配要 " + shortage + " 件 / " + elapsedMs + " ミリ秒");

            return getMrpRun(runId);
        } catch (RuntimeException ex) {
            var msg = ex.getMessage() == null ? ex.toString() : ex.getMessage();
            db.execute("UPDATE dbo.t_mrp_run SET Status = @Status, ErrorMessage = @Msg WHERE MrpRunId = @Id;",
                    p("@Id", runId), p("@Status", Codes.MrpFailed),
                    p("@Msg", msg.length() > 1000 ? msg.substring(0, 1000) : msg));
            throw ex;
        }
    }

    /** 部品表を展開して、下位の品目の所要量を積む。 */
    private void explode(Map<String, List<BomChild>> bom, String productCode, BigDecimal qty,
                         LocalDate dueDate, int level, List<BomNode> into) {
        if (level > 10) return;   // 部品表が輪になっている場合の歯止め

        into.add(new BomNode(productCode, level, qty, dueDate));

        var children = bom.get(productCode);
        if (children == null) return;

        for (var c : children) {
            var need = qty.multiply(c.qty()).multiply(BigDecimal.ONE.add(Dec.div(c.lossRate(), 100)));
            explode(bom, c.child(), need, dueDate, level + 1, into);
        }
    }

    private Map<String, List<BomChild>> loadBom() {
        var dict = new TreeMap<String, List<BomChild>>(String.CASE_INSENSITIVE_ORDER);

        record Edge(String parent, BomChild child) { }
        for (var e : db.query("""

SELECT ParentProductCode, ChildProductCode, Quantity, LossRate
FROM dbo.m_product_component ORDER BY ParentProductCode, [LineNo];""",
                r -> new Edge(r.getString("ParentProductCode"),
                        new BomChild(r.getString("ChildProductCode"), r.getDecimal("Quantity"), r.getDecimal("LossRate"))))) {
            dict.computeIfAbsent(e.parent(), k -> new ArrayList<>()).add(e.child());
        }
        return dict;
    }

    private record ProductPlanning(String sourceType, int leadTimeDays, BigDecimal safetyStock,
                                   BigDecimal lotSize, String partnerCode) { }

    private Map<String, ProductPlanning> loadProductPlanning() {
        var dict = new TreeMap<String, ProductPlanning>(String.CASE_INSENSITIVE_ORDER);
        record Entry(String code, ProductPlanning info) { }
        for (var e : db.query("""

SELECT p.ProductCode, p.SourceType, p.LeadTimeDays, p.SafetyStock, p.LotSize,
       (SELECT TOP 1 s.PartnerCode FROM dbo.m_product_supplier s
        WHERE s.ProductCode = p.ProductCode AND s.IsActive = 1
        ORDER BY s.IsPrimary DESC, s.Priority) AS PartnerCode
FROM dbo.m_product p WHERE p.IsActive = 1;""",
                r -> new Entry(r.getString("ProductCode"), new ProductPlanning(
                        r.getString("SourceType"),
                        r.getInt("LeadTimeDays"),
                        r.getDecimal("SafetyStock"),
                        r.getDecimal("LotSize"),
                        r.getStringOrNull("PartnerCode"))))) {
            if (dict.containsKey(e.code())) throw new IllegalArgumentException("同じキーが既にあります: " + e.code());
            dict.put(e.code(), e.info());
        }
        return dict;
    }

    private record CodeQty(String code, BigDecimal qty) { }

    private Map<String, BigDecimal> loadOnHand() {
        var dict = new TreeMap<String, BigDecimal>(String.CASE_INSENSITIVE_ORDER);
        for (var x : db.query("""

SELECT ProductCode, SUM(Quantity) AS Qty FROM dbo.t_inventory GROUP BY ProductCode;""",
                r -> new CodeQty(r.getString("ProductCode"), r.getDecimal("Qty")))) {
            dict.put(x.code(), x.qty());
        }
        return dict;
    }

    /** 入荷・完成の予定 (発注済みで未検収、製造中のロット)。 */
    private Map<String, BigDecimal> loadScheduled() {
        var dict = new TreeMap<String, BigDecimal>(String.CASE_INSENSITIVE_ORDER);

        for (var x : db.query("""

SELECT l.ProductCode, SUM(l.Quantity) AS Qty
FROM dbo.t_purchase_order_line l
INNER JOIN dbo.t_purchase_order o ON o.PurchaseOrderId = l.PurchaseOrderId
WHERE o.Status = N'ORDERED' AND l.ProductCode IS NOT NULL
GROUP BY l.ProductCode;""",
                r -> new CodeQty(r.getString("ProductCode"), r.getDecimal("Qty")))) {
            dict.put(x.code(), Dec.nz(dict.get(x.code())).add(x.qty()));
        }

        for (var x : db.query("""

SELECT ProductCode, SUM(PlannedQty - CompletedQty) AS Qty
FROM dbo.t_lot WHERE Status IN (N'PLANNED', N'RELEASED', N'WIP', N'SEMI')
GROUP BY ProductCode;""",
                r -> new CodeQty(r.getString("ProductCode"), r.getDecimal("Qty")))) {
            dict.put(x.code(), Dec.nz(dict.get(x.code())).add(x.qty()));
        }

        return dict;
    }

    public List<MrpRun> listMrpRuns() {
        return listMrpRuns(null);
    }

    public List<MrpRun> listMrpRuns(Integer planId) {
        return db.query("""

SELECT r.MrpRunId, r.PlanId, p.PlanNo, r.RunNo, r.RunAt, r.RunByUserId, u.UserName,
       r.JobId, r.Status, r.ProductCount, r.ShortageCount, r.ElapsedMs, r.ErrorMessage
FROM dbo.t_mrp_run r
INNER JOIN dbo.t_production_plan p ON p.PlanId = r.PlanId
LEFT JOIN dbo.m_user u ON u.UserId = r.RunByUserId
WHERE (@Plan IS NULL OR r.PlanId = @Plan)
ORDER BY r.MrpRunId DESC;""",
                r -> {
                    var m = new MrpRun();
                    m.mrpRunId = r.getInt("MrpRunId");
                    m.planId = r.getInt("PlanId");
                    m.planNo = r.getStringOrNull("PlanNo");
                    m.runNo = r.getString("RunNo");
                    m.runAt = r.getDateTime("RunAt");
                    m.runByUserId = r.getInt("RunByUserId");
                    m.runByName = r.getStringOrNull("UserName");
                    m.jobId = r.getIntOrNull("JobId");
                    m.status = r.getString("Status");
                    m.productCount = r.getInt("ProductCount");
                    m.shortageCount = r.getInt("ShortageCount");
                    m.elapsedMs = r.getInt("ElapsedMs");
                    m.errorMessage = r.getStringOrNull("ErrorMessage");
                    return m;
                }, p("@Plan", planId));
    }

    public MrpRun getMrpRun(int runId) {
        var run = listMrpRuns().stream().filter(r -> r.mrpRunId == runId).findFirst().orElse(null);
        if (run == null) return null;
        run.results = listMrpResults(runId);
        return run;
    }

    public List<MrpResult> listMrpResults(int runId) {
        return listMrpResults(runId, false);
    }

    public List<MrpResult> listMrpResults(int runId, boolean shortageOnly) {
        return db.query("""

SELECT r.MrpResultId, r.MrpRunId, r.ProductCode, p.ProductName, p.UnitName, r.BomLevel,
       r.DueDate, r.GrossQty, r.OnHandQty, r.ScheduledQty, r.SafetyQty, r.NetQty, r.OrderQty,
       r.SourceType, r.LeadTimeDays, r.StartDate, r.PartnerCode, pt.PartnerName,
       r.IsReleased, r.LotId, r.PurchaseOrderId, r.SubcontractId, r.Remarks
FROM dbo.t_mrp_result r
LEFT JOIN dbo.m_product p ON p.ProductCode = r.ProductCode
LEFT JOIN dbo.m_partner pt ON pt.PartnerCode = r.PartnerCode
WHERE r.MrpRunId = @Id AND (@ShortageOnly = 0 OR r.NetQty > 0)
ORDER BY r.BomLevel, r.ProductCode, r.DueDate;""",
                r -> {
                    var m = new MrpResult();
                    m.mrpResultId = r.getInt("MrpResultId");
                    m.mrpRunId = r.getInt("MrpRunId");
                    m.productCode = r.getString("ProductCode");
                    m.productName = r.getStringOrNull("ProductName");
                    m.unitName = r.getStringOrNull("UnitName");
                    m.bomLevel = r.getInt("BomLevel");
                    m.dueDate = r.getDate("DueDate");
                    m.grossQty = r.getDecimal("GrossQty");
                    m.onHandQty = r.getDecimal("OnHandQty");
                    m.scheduledQty = r.getDecimal("ScheduledQty");
                    m.safetyQty = r.getDecimal("SafetyQty");
                    m.netQty = r.getDecimal("NetQty");
                    m.orderQty = r.getDecimal("OrderQty");
                    m.sourceType = r.getString("SourceType");
                    m.leadTimeDays = r.getInt("LeadTimeDays");
                    m.startDate = r.getDateOrNull("StartDate");
                    m.partnerCode = r.getStringOrNull("PartnerCode");
                    m.partnerName = r.getStringOrNull("PartnerName");
                    m.isReleased = r.getBool("IsReleased");
                    m.lotId = r.getIntOrNull("LotId");
                    m.purchaseOrderId = r.getIntOrNull("PurchaseOrderId");
                    m.subcontractId = r.getIntOrNull("SubcontractId");
                    m.remarks = r.getStringOrNull("Remarks");
                    return m;
                }, p("@Id", runId), p("@ShortageOnly", shortageOnly));
    }

    /**
     * 所要量計算の結果から、自社製造の分だけ製造ロットを起こす。
     * 購買と外注は、それぞれの画面から手配する。
     */
    public int releaseMakeOrders(User actor, int runId, String deptCode) {
        var targets = listMrpResults(runId, true).stream()
                .filter(r -> Codes.SourceMake.equals(r.sourceType) && !r.isReleased && r.orderQty.signum() > 0)
                .toList();

        if (targets.isEmpty()) throw new BusinessException("製造の手配が必要な品目がありません。");

        return db.inTransaction(tx -> {
            var made = 0;
            for (var r : targets) {
                var date = r.startDate != null ? r.startDate : LocalDate.now();
                var lotNo = NumberGenerator.nextLotNo(tx, date);

                var lotId = kikan.core.data.Conv.toInt(Database.scalar(tx, """

INSERT INTO dbo.t_lot
 (LotNo, ProductCode, DeptCode, PlannedQty, PlanDate, Status, MrpResultId, Remarks,
  CreatedByUserId, UpdatedByUserId)
OUTPUT INSERTED.LotId
VALUES (@No, @Product, @Dept, @Qty, @Date, @Status, @Mrp, @Remarks, @User, @User);""",
                        p("@No", lotNo), p("@Product", r.productCode), p("@Dept", deptCode),
                        p("@Qty", r.orderQty), p("@Date", date),
                        p("@Status", Codes.LotPlanned), p("@Mrp", r.mrpResultId),
                        p("@Remarks", "所要量計算 " + runId + " から自動作成 (完成希望 " + Fmt.d(r.dueDate, "yyyy/MM/dd") + ")"),
                        p("@User", actor.userId)));

                Database.execute(tx,
                        "UPDATE dbo.t_mrp_result SET IsReleased = 1, LotId = @Lot WHERE MrpResultId = @Id;",
                        p("@Id", r.mrpResultId), p("@Lot", lotId));
                made++;
            }

            AuditService.log(tx, actor, "MRP_RELEASED", "MRP", String.valueOf(runId),
                    "製造ロットを " + made + " 件作成");
            return made;
        });
    }

    /*================================================================
     * 外注加工 (委託生産)
     *==============================================================*/

    private static final String SubSelect = """

SELECT s.SubcontractId, s.SubcontractNo, s.PartnerCode, p.PartnerName,
       s.WorkcenterCode, w.WorkcenterName, s.DeptCode, d.DeptName,
       s.ProductCode, pr.ProductName, s.ProcessCode, pc.ProcessName,
       s.LotId, l.LotNo, s.OrderQty, s.ReceivedQty, s.DefectQty,
       s.OrderDate, s.DueDate, s.ReceivedDate, s.SupplyType, s.ProcessingFee, s.SupplyAmount,
       s.Status, s.PurchaseOrderId, o.OrderNo, s.Remarks,
       s.CreatedAt, s.CreatedByUserId, s.UpdatedAt, s.UpdatedByUserId, s.RowVer
FROM dbo.t_subcontract_order s
LEFT JOIN dbo.m_partner p ON p.PartnerCode = s.PartnerCode
LEFT JOIN dbo.m_workcenter w ON w.WorkcenterCode = s.WorkcenterCode
LEFT JOIN dbo.m_department d ON d.DeptCode = s.DeptCode
LEFT JOIN dbo.m_product pr ON pr.ProductCode = s.ProductCode
LEFT JOIN dbo.m_process pc ON pc.ProcessCode = s.ProcessCode
LEFT JOIN dbo.t_lot l ON l.LotId = s.LotId
LEFT JOIN dbo.t_purchase_order o ON o.PurchaseOrderId = s.PurchaseOrderId""";

    private static SubcontractOrder mapSub(Row r) throws SQLException {
        var s = new SubcontractOrder();
        s.subcontractId = r.getInt("SubcontractId");
        s.subcontractNo = r.getString("SubcontractNo");
        s.partnerCode = r.getString("PartnerCode");
        s.partnerName = r.getStringOrNull("PartnerName");
        s.workcenterCode = r.getStringOrNull("WorkcenterCode");
        s.workcenterName = r.getStringOrNull("WorkcenterName");
        s.deptCode = r.getString("DeptCode");
        s.deptName = r.getStringOrNull("DeptName");
        s.productCode = r.getString("ProductCode");
        s.productName = r.getStringOrNull("ProductName");
        s.processCode = r.getStringOrNull("ProcessCode");
        s.processName = r.getStringOrNull("ProcessName");
        s.lotId = r.getIntOrNull("LotId");
        s.lotNo = r.getStringOrNull("LotNo");
        s.orderQty = r.getDecimal("OrderQty");
        s.receivedQty = r.getDecimal("ReceivedQty");
        s.defectQty = r.getDecimal("DefectQty");
        s.orderDate = r.getDate("OrderDate");
        s.dueDate = r.getDateOrNull("DueDate");
        s.receivedDate = r.getDateOrNull("ReceivedDate");
        s.supplyType = r.getString("SupplyType");
        s.processingFee = r.getDecimal("ProcessingFee");
        s.supplyAmount = r.getDecimal("SupplyAmount");
        s.status = r.getString("Status");
        s.purchaseOrderId = r.getIntOrNull("PurchaseOrderId");
        s.purchaseOrderNo = r.getStringOrNull("OrderNo");
        s.remarks = r.getStringOrNull("Remarks");
        s.createdAt = r.getDateTime("CreatedAt");
        s.createdByUserId = r.getInt("CreatedByUserId");
        s.updatedAt = r.getDateTime("UpdatedAt");
        s.updatedByUserId = r.getInt("UpdatedByUserId");
        s.rowVer = r.getBytes("RowVer");
        return s;
    }

    public List<SubcontractOrder> searchSubcontracts(SubcontractFilter f) {
        return db.query(SubSelect + """

WHERE (@Status IS NULL OR s.Status = @Status)
  AND (@Partner IS NULL OR s.PartnerCode = @Partner)
  AND (@From IS NULL OR s.OrderDate >= @From)
  AND (@To IS NULL OR s.OrderDate <= @To)
  AND (@OverdueOnly = 0 OR (s.Status IN (@Ordered, @Supplied) AND s.DueDate < CAST(GETDATE() AS DATE)))
ORDER BY s.SubcontractId DESC;""", ProductionService::mapSub,
                p("@Status", isBlank(f.status) ? null : f.status),
                p("@Partner", isBlank(f.partnerCode) ? null : f.partnerCode),
                p("@From", f.from), p("@To", f.to), p("@OverdueOnly", f.overdueOnly),
                p("@Ordered", Codes.SbcOrdered), p("@Supplied", Codes.SbcSupplied));
    }

    public SubcontractOrder getSubcontract(int id) {
        var s = db.queryFirst(SubSelect + " WHERE s.SubcontractId = @Id;", ProductionService::mapSub, p("@Id", id));
        if (s == null) return null;
        s.lines = db.query("""

SELECT l.SubcontractLineId, l.SubcontractId, l.[LineNo], l.ProductCode, p.ProductName, p.UnitName,
       l.SupplyQty, l.UnitPrice, l.Amount, l.SuppliedDate, l.InventoryMoveId, l.Remarks
FROM dbo.t_subcontract_line l
LEFT JOIN dbo.m_product p ON p.ProductCode = l.ProductCode
WHERE l.SubcontractId = @Id ORDER BY l.[LineNo];""",
                r -> {
                    var l = new SubcontractLine();
                    l.subcontractLineId = r.getInt("SubcontractLineId");
                    l.subcontractId = r.getInt("SubcontractId");
                    l.lineNo = r.getInt("LineNo");
                    l.productCode = r.getString("ProductCode");
                    l.productName = r.getStringOrNull("ProductName");
                    l.unitName = r.getStringOrNull("UnitName");
                    l.supplyQty = r.getDecimal("SupplyQty");
                    l.unitPrice = r.getDecimal("UnitPrice");
                    l.amount = r.getDecimal("Amount");
                    l.suppliedDate = r.getDateOrNull("SuppliedDate");
                    l.inventoryMoveId = r.getIntOrNull("InventoryMoveId");
                    l.remarks = r.getStringOrNull("Remarks");
                    return l;
                }, p("@Id", id));
        return s;
    }

    public int saveSubcontract(User actor, SubcontractOrder s) {
        if (isBlank(s.partnerCode)) throw new BusinessException("委託先を選んでください。");
        if (isBlank(s.productCode)) throw new BusinessException("加工する品目を選んでください。");
        if (s.orderQty.signum() <= 0) throw new BusinessException("委託数量は 1 以上で入力してください。");
        if (s.dueDate != null && s.dueDate.isBefore(s.orderDate))
            throw new BusinessException("納期は委託日以降の日付にしてください。");
        if (s.subcontractId > 0 && !s.isEditable())
            throw new BusinessException("発注済みの外注加工は変更できません。");

        for (var l : s.lines)
            l.amount = Dec.roundHalfUp(l.supplyQty.multiply(l.unitPrice), 0);

        s.supplyAmount = Codes.SupplyPaid.equals(s.supplyType) ? Dec.sum(s.lines, l -> l.amount) : BigDecimal.ZERO;

        return db.inTransaction(tx -> {
            var args = new ArrayList<Database.Param>(List.of(
                    p("@Id", s.subcontractId), p("@Partner", s.partnerCode),
                    p("@Wc", isBlank(s.workcenterCode) ? null : s.workcenterCode),
                    p("@Dept", s.deptCode), p("@Product", s.productCode),
                    p("@Process", isBlank(s.processCode) ? null : s.processCode),
                    p("@Lot", s.lotId), p("@Qty", s.orderQty),
                    p("@OrderDate", s.orderDate), p("@Due", s.dueDate),
                    p("@Supply", s.supplyType), p("@Fee", s.processingFee), p("@SupplyAmt", s.supplyAmount),
                    p("@Remarks", s.remarks), p("@User", actor.userId)));

            if (s.subcontractId > 0) {
                Database.execute(tx, """

UPDATE dbo.t_subcontract_order
SET PartnerCode = @Partner, WorkcenterCode = @Wc, DeptCode = @Dept, ProductCode = @Product,
    ProcessCode = @Process, LotId = @Lot, OrderQty = @Qty, OrderDate = @OrderDate, DueDate = @Due,
    SupplyType = @Supply, ProcessingFee = @Fee, SupplyAmount = @SupplyAmt, Remarks = @Remarks,
    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
WHERE SubcontractId = @Id;""", args.toArray(new Database.Param[0]));

                Database.execute(tx, "DELETE FROM dbo.t_subcontract_line WHERE SubcontractId = @Id;",
                        p("@Id", s.subcontractId));
            } else {
                s.subcontractNo = NumberGenerator.nextSubcontractNo(tx, s.orderDate);
                args.add(p("@No", s.subcontractNo));
                args.add(p("@Status", Codes.SbcDraft));
                s.subcontractId = kikan.core.data.Conv.toInt(Database.scalar(tx, """

INSERT INTO dbo.t_subcontract_order
 (SubcontractNo, PartnerCode, WorkcenterCode, DeptCode, ProductCode, ProcessCode, LotId,
  OrderQty, OrderDate, DueDate, SupplyType, ProcessingFee, SupplyAmount, Status, Remarks,
  CreatedByUserId, UpdatedByUserId)
OUTPUT INSERTED.SubcontractId
VALUES (@No, @Partner, @Wc, @Dept, @Product, @Process, @Lot, @Qty, @OrderDate, @Due,
        @Supply, @Fee, @SupplyAmt, @Status, @Remarks, @User, @User);""",
                        args.toArray(new Database.Param[0])));
            }

            var no = 0;
            for (var l : s.lines) {
                no++;
                Database.execute(tx, """

INSERT INTO dbo.t_subcontract_line
 (SubcontractId, [LineNo], ProductCode, SupplyQty, UnitPrice, Amount, Remarks)
VALUES (@Id, @No, @Product, @Qty, @Price, @Amount, @Remarks);""",
                        p("@Id", s.subcontractId), p("@No", no), p("@Product", l.productCode),
                        p("@Qty", l.supplyQty), p("@Price", l.unitPrice), p("@Amount", l.amount),
                        p("@Remarks", l.remarks));
            }

            AuditService.log(tx, actor, "SUBCONTRACT_SAVED", "SUBCONTRACT", String.valueOf(s.subcontractId),
                    s.subcontractNo + " " + (s.partnerName == null ? "" : s.partnerName) + " " + Fmt.n0(s.orderQty)
                            + " (" + Codes.supplyTypeName(s.supplyType) + ")");
            return s.subcontractId;
        });
    }

    public void placeSubcontract(User actor, int id) {
        var s = getSubcontract(id);
        if (s == null) throw new BusinessException("外注加工が見つかりません。");
        if (!Codes.SbcDraft.equals(s.status)) throw new BusinessException("作成中のものだけ発注できます。");
        if (!Codes.SupplyNone.equals(s.supplyType) && s.lines.isEmpty())
            throw new BusinessException("支給する材料を 1 行以上入れてください。支給しない場合は「支給なし」を選んでください。");

        db.execute("""

UPDATE dbo.t_subcontract_order SET Status = @Status, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
WHERE SubcontractId = @Id;""",
                p("@Id", id), p("@Status", Codes.SbcOrdered), p("@User", actor.userId));

        audit.log(actor, "SUBCONTRACT_ORDERED", "SUBCONTRACT", String.valueOf(id), s.subcontractNo);
    }

    /**
     * 材料を支給する。在庫を減らし、支給済みにする。
     * 有償支給でも無償支給でも、自社の在庫からは出ていく。
     */
    public void supply(User actor, int id, LocalDate suppliedDate) {
        var s = getSubcontract(id);
        if (s == null) throw new BusinessException("外注加工が見つかりません。");
        if (!s.canSupply()) throw new BusinessException("発注済みで、支給のあるものだけ支給できます。");

        for (var l : s.lines) {
            if (l.suppliedDate != null) continue;
            // 在庫の増減と移動平均の計算は在庫サービスに任せる。
            // ここで直接テーブルを触ると、単価の計算が二重になってしまう。
            inventory.issue(actor, l.productCode, Codes.StockMaterial, l.supplyQty,
                    suppliedDate, "SUBCONTRACT", s.subcontractId,
                    "外注支給 " + s.subcontractNo + " (" + nn(s.partnerName) + ")");

            db.execute("UPDATE dbo.t_subcontract_line SET SuppliedDate = @Date WHERE SubcontractLineId = @Id;",
                    p("@Id", l.subcontractLineId), p("@Date", suppliedDate));
        }

        db.execute("""

UPDATE dbo.t_subcontract_order SET Status = @Status, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
WHERE SubcontractId = @Id;""",
                p("@Id", id), p("@Status", Codes.SbcSupplied), p("@User", actor.userId));

        audit.log(actor, "SUBCONTRACT_SUPPLIED", "SUBCONTRACT", String.valueOf(id),
                s.subcontractNo + " 材料を支給 (" + Codes.supplyTypeName(s.supplyType) + ")");
    }

    /**
     * 加工品を受け入れる。在庫を増やし、加工賃の発注を作る。
     * 有償支給の場合は、支給額も含めた額で買い戻す。
     */
    public void receiveSubcontract(User actor, int id, LocalDate receivedDate,
                                   BigDecimal goodQty, BigDecimal defectQty, String note) {
        var s = getSubcontract(id);
        if (s == null) throw new BusinessException("外注加工が見つかりません。");
        if (!s.canReceive()) throw new BusinessException("発注済みまたは支給済みのものだけ受け入れられます。");
        if (goodQty.signum() < 0 || defectQty.signum() < 0) throw new BusinessException("数量は 0 以上で入力してください。");
        if (goodQty.add(defectQty).compareTo(s.orderQty) > 0)
            throw new BusinessException("受入数と不良数の合計が委託数量 " + Fmt.n0(s.orderQty) + " を超えています。");
        if (receivedDate.isBefore(s.orderDate))
            throw new BusinessException("受入日は委託日以降の日付にしてください。");

        if (goodQty.signum() > 0) {
            // 加工後の 1 個あたりの原価 = (支給した材料 + 加工賃) ÷ 良品数
            var materialCost = Dec.sum(s.lines, l -> l.amount);
            var unitCost = Dec.roundHalfUp(Dec.div(s.processingFee.add(materialCost), goodQty), 4);

            // 工程を委託した場合は半製品、完成品を委託した場合は製品として受け入れる
            var state = isBlank(s.processCode) ? Codes.StockFinished : Codes.StockSemi;

            inventory.receive(actor, s.productCode, state, goodQty, unitCost,
                    receivedDate, "SUBCONTRACT", s.subcontractId,
                    "外注受入 " + s.subcontractNo + " (" + nn(s.partnerName) + ")");
        }

        db.execute("""

UPDATE dbo.t_subcontract_order
SET ReceivedQty = ReceivedQty + @Good, DefectQty = DefectQty + @Defect,
    ReceivedDate = @Date, Status = @Status, Remarks = ISNULL(Remarks + CHAR(13) + CHAR(10), N'') + @Note,
    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
WHERE SubcontractId = @Id;""",
                p("@Id", id), p("@Good", goodQty), p("@Defect", defectQty),
                p("@Date", receivedDate), p("@Status", Codes.SbcReceived),
                p("@Note", isBlank(note) ? "" : "[受入 " + Fmt.d(receivedDate, "MM/dd") + "] " + note),
                p("@User", actor.userId));

        audit.log(actor, "SUBCONTRACT_RECEIVED", "SUBCONTRACT", String.valueOf(id),
                s.subcontractNo + " 受入 " + Fmt.n0(goodQty) + " / 不良 " + Fmt.n0(defectQty));
    }

    public void cancelSubcontract(User actor, int id, String reason) {
        db.execute("""

UPDATE dbo.t_subcontract_order
SET Status = @Status, Remarks = ISNULL(Remarks + CHAR(13) + CHAR(10), N'') + @Reason,
    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
WHERE SubcontractId = @Id;""",
                p("@Id", id), p("@Status", Codes.SbcCanceled),
                p("@Reason", "[取消] " + nn(reason)), p("@User", actor.userId));
        audit.log(actor, "SUBCONTRACT_CANCELED", "SUBCONTRACT", String.valueOf(id), reason);
    }

    /*================================================================
     * 設備負荷 (山積み)
     *==============================================================*/

    private record RouteStep(String product, int lineNo, BigDecimal hours, BigDecimal setup, String workcenter) { }

    private record WcDay(String wc, LocalDate day) { }

    /**
     * 生産計画を工順に展開し、作業区ごと・日ごとの必要時間を積む。
     *
     * 必要時間 = 段取時間 + 標準時間 × 数量。
     * 完成希望日から逆算して、工程を 1 日ずつさかのぼって割り当てる。
     * 能力を超えた日は「山崩し」が必要な日として印を付ける。
     */
    public int calculateLoad(User actor, int planId) {
        var plan = getPlan(planId);
        if (plan == null) throw new BusinessException("生産計画が見つかりません。");
        var workcenters = new TreeMap<String, Workcenter>(String.CASE_INSENSITIVE_ORDER);
        for (var w : listWorkcenters()) {
            if (workcenters.containsKey(w.workcenterCode)) throw new IllegalArgumentException("同じキーが既にあります: " + w.workcenterCode);
            workcenters.put(w.workcenterCode, w);
        }

        var routes = db.query("""

SELECT pp.ProductCode, pp.[LineNo], pp.ProcessCode, pp.StandardHours, pp.SetupHours,
       pp.WorkcenterCode, pp.IsSubcontract
FROM dbo.m_product_process pp
WHERE pp.WorkcenterCode IS NOT NULL
ORDER BY pp.ProductCode, pp.[LineNo];""",
                r -> new RouteStep(r.getString("ProductCode"),
                        r.getInt("LineNo"),
                        r.getDecimal("StandardHours"),
                        r.getDecimal("SetupHours"),
                        r.getString("WorkcenterCode")));

        var byProduct = new TreeMap<String, List<RouteStep>>(String.CASE_INSENSITIVE_ORDER);
        var groupedRoutes = new LinkedHashMap<String, List<RouteStep>>();
        for (var r : routes) groupedRoutes.computeIfAbsent(r.product(), k -> new ArrayList<>()).add(r);
        for (var e : groupedRoutes.entrySet()) {
            var list = new ArrayList<>(e.getValue());
            list.sort(Comparator.comparingInt(RouteStep::lineNo));
            if (byProduct.containsKey(e.getKey())) throw new IllegalArgumentException("同じキーが既にあります: " + e.getKey());
            byProduct.put(e.getKey(), list);
        }

        // 部品表も展開して、下位の品目の工程も積む
        var bom = loadBom();
        var demands = new ArrayList<BomNode>();
        for (var line : plan.lines)
            explode(bom, line.productCode, line.planQty, line.dueDate, 0, demands);

        var load = new LinkedHashMap<WcDay, BigDecimal>();

        for (var d : demands) {
            var route = byProduct.get(d.productCode());
            if (route == null) continue;

            // 最終工程を完成希望日に置き、前の工程を 1 稼働日ずつ前へ。
            // 土日に積むと必ず能力超過になってしまうため、稼働日だけを使う。
            var day = previousWorkday(d.dueDate(), true);

            for (int i = route.size() - 1; i >= 0; i--) {
                var step = route.get(i);
                var hours = step.setup().add(step.hours().multiply(d.qty()));
                if (hours.signum() <= 0) continue;

                var key = new WcDay(step.workcenter(), day);
                load.put(key, Dec.nz(load.get(key)).add(hours));
                day = previousWorkday(day.plusDays(-1), true);
            }
        }

        return db.inTransaction(tx -> {
            Database.execute(tx, "DELETE FROM dbo.t_workcenter_load WHERE PlanId = @Id;",
                    p("@Id", planId));

            var n = 0;
            var ordered = new ArrayList<>(load.entrySet());
            ordered.sort(Comparator.comparing((Map.Entry<WcDay, BigDecimal> x) -> x.getKey().wc())
                    .thenComparing(x -> x.getKey().day()));
            for (var e : ordered) {
                var wcCode = e.getKey().wc();
                var day = e.getKey().day();
                var hours = e.getValue();
                var wc = workcenters.get(wcCode);
                if (wc == null) continue;

                var capacity = isWorkday(day) ? wc.dailyCapacity() : BigDecimal.ZERO;
                var rate = capacity.signum() == 0 ? (hours.signum() > 0 ? new BigDecimal("999") : BigDecimal.ZERO)
                        : Dec.round(Dec.div(hours.multiply(Dec.HUNDRED), capacity), 4);

                Database.execute(tx, """

INSERT INTO dbo.t_workcenter_load
 (PlanId, WorkcenterCode, LoadDate, CapacityHours, LoadHours, LoadRate, IsOverload)
VALUES (@Plan, @Wc, @Date, @Cap, @Load, @Rate, @Over);""",
                        p("@Plan", planId), p("@Wc", wcCode), p("@Date", day),
                        p("@Cap", capacity), p("@Load", Dec.round(hours, 2)),
                        p("@Rate", rate), p("@Over", hours.compareTo(capacity) > 0));
                n++;
            }

            AuditService.log(tx, actor, "LOAD_CALCULATED", "PRODUCTION_PLAN", String.valueOf(planId),
                    plan.planNo + " 山積み " + n + " 行");
            return n;
        });
    }

    /** 土日は稼働しないものとする。祝日カレンダーは持っていない。 */
    private static boolean isWorkday(LocalDate d) {
        return d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY;
    }

    /** その日を含めて、直前の稼働日までさかのぼる。 */
    private static LocalDate previousWorkday(LocalDate date, boolean includeSelf) {
        var d = includeSelf ? date : date.plusDays(-1);
        var guard = 0;
        while (!isWorkday(d) && guard++ < 14) d = d.plusDays(-1);
        return d;
    }

    private record LoadRow(WorkcenterLoad load, boolean isSub) { }

    public List<WorkcenterLoadSummary> getLoadSummary(int planId) {
        var rows = db.query("""

SELECT l.LoadId, l.PlanId, l.WorkcenterCode, w.WorkcenterName, w.IsSubcontract,
       l.LoadDate, l.CapacityHours, l.LoadHours, l.LoadRate, l.IsOverload
FROM dbo.t_workcenter_load l
INNER JOIN dbo.m_workcenter w ON w.WorkcenterCode = l.WorkcenterCode
WHERE l.PlanId = @Id
ORDER BY w.DisplayOrder, l.LoadDate;""",
                r -> {
                    var l = new WorkcenterLoad();
                    l.loadId = r.getInt("LoadId");
                    l.planId = r.getInt("PlanId");
                    l.workcenterCode = r.getString("WorkcenterCode");
                    l.workcenterName = r.getStringOrNull("WorkcenterName");
                    l.loadDate = r.getDate("LoadDate");
                    l.capacityHours = r.getDecimal("CapacityHours");
                    l.loadHours = r.getDecimal("LoadHours");
                    l.loadRate = r.getDecimal("LoadRate");
                    l.isOverload = r.getBool("IsOverload");
                    return new LoadRow(l, r.getBool("IsSubcontract"));
                }, p("@Id", planId));

        var groups = new LinkedHashMap<String, List<LoadRow>>();
        for (var x : rows) groups.computeIfAbsent(x.load().workcenterCode, k -> new ArrayList<>()).add(x);

        var list = new ArrayList<WorkcenterLoadSummary>();
        for (var e : groups.entrySet()) {
            var g = e.getValue();
            var s = new WorkcenterLoadSummary();
            s.workcenterCode = e.getKey();
            s.workcenterName = g.get(0).load().workcenterName != null ? g.get(0).load().workcenterName : e.getKey();
            s.isSubcontract = g.get(0).isSub();
            s.totalCapacity = Dec.sum(g, x -> x.load().capacityHours);
            s.totalLoad = Dec.sum(g, x -> x.load().loadHours);
            s.overloadDays = (int) g.stream().filter(x -> x.load().isOverload).count();
            var days = new ArrayList<WorkcenterLoad>();
            for (var x : g) days.add(x.load());
            days.sort(Comparator.comparing(l -> l.loadDate));
            s.days = days;
            list.add(s);
        }
        return list;
    }

    /*----------------------------------------------------------------*/

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** C# の補間文字列で null が空になるのと同じにする。 */
    private static String nn(String s) {
        return s == null ? "" : s;
    }
}
