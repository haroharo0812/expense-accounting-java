package kikan.core.services;

import kikan.TestDb;
import kikan.core.Dec;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.Codes;
import kikan.core.models.ProductionPlan;
import kikan.core.models.ProductionPlanLine;
import kikan.core.models.SalesPlan;
import kikan.core.models.SalesPlanLine;
import kikan.core.models.Store;
import kikan.core.models.SubcontractLine;
import kikan.core.models.SubcontractOrder;
import kikan.core.models.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G5b の業務の流れを、テスト用 DB (本番の複製) で通しで確かめる。
 *
 * 生産計画 → 確定 → 所要量計算 → 製造ロット、設備負荷 (山積み)、外注加工 (作成 → 発注 → 支給 → 受入 / 取消)、
 * 店舗 (登録 → 出荷 → 移動 → 売上 → 返品 → 棚卸)、販売計画 (作成 → 確定 → 正味所要量 → 生産計画へ展開)、
 * 消化率 (動きの表から別に数えた値と一致すること)。
 *
 * 期待値はサービスを通さず、表を直接読んで C# と同じ式で別に計算したものと比べる。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class G5bWorkflowTest {

    private static Database db;
    private static AuditService audit;
    private static ProductionService production;
    private static SpaService spa;
    private static User admin;

    @BeforeAll
    static void setUp() {
        db = TestDb.database();
        audit = new AuditService(db);
        var master = new MasterService(db, audit);
        var product = new ProductService(db, audit, master);
        var inventory = new InventoryService(db, audit);
        production = new ProductionService(db, audit, master, product, inventory);
        spa = new SpaService(db, audit);
        admin = master.listUsers(false).stream().filter(u -> u.loginId.equals("admin")).findFirst().orElseThrow();
    }

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static void assertDec(BigDecimal expected, BigDecimal actual, String what) {
        assertNotNull(actual, what);
        assertEquals(0, expected.compareTo(actual), what + " : 期待 " + expected + " / 実際 " + actual);
    }

    private static BigDecimal dec(String sql, Database.Param... prms) {
        return Dec.nz(Conv.toDecimalOrNull(db.scalar(sql, prms)));
    }

    /** 2 週間以上先の月曜日 (最終工程を月曜に置くと、前の工程が土日を飛び越すことを確かめられる)。 */
    private static LocalDate dueMonday() {
        return LocalDate.now().plusDays(14).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
    }

    private static int planId;

    /*================================================================
     * 生産計画 → 所要量計算
     *==============================================================*/

    @Test
    @Order(1)
    void 生産計画を作って確定し_所要量計算の結果がCと同じ式で出る() {
        var due = dueMonday();
        var plan = new ProductionPlan();
        plan.title = "G5b テスト計画";
        plan.deptCode = admin.deptCode;
        plan.planFrom = LocalDate.now();
        plan.planTo = LocalDate.now().plusDays(60);
        for (var x : new String[][] {{"B1010", "5"}, {"C1010", "40"}}) {
            var l = new ProductionPlanLine();
            l.productCode = x[0];
            l.dueDate = due;
            l.planQty = d(x[1]);
            plan.lines.add(l);
        }

        // 期間の外の完成希望日は保存できない
        var bad = new ProductionPlan();
        bad.title = "x";
        bad.deptCode = admin.deptCode;
        bad.planFrom = LocalDate.now();
        bad.planTo = LocalDate.now().plusDays(5);
        var bl = new ProductionPlanLine();
        bl.productCode = "B1010";
        bl.dueDate = LocalDate.now().plusDays(30);
        bl.planQty = d("1");
        bad.lines.add(bl);
        var ex = assertThrows(BusinessException.class, () -> production.savePlan(admin, bad));
        assertTrue(ex.getMessage().contains("完成希望日が計画期間の外です"));

        planId = production.savePlan(admin, plan);
        var saved = production.getPlan(planId);
        assertTrue(saved.planNo.startsWith("MPS-"), saved.planNo);
        assertEquals(Codes.PlanDraft, saved.status);
        assertEquals(2, saved.lines.size());

        // 作成中は所要量計算にかけられない
        assertThrows(BusinessException.class, () -> production.runMrp(admin, planId));

        production.fixPlan(admin, planId);
        assertEquals(Codes.PlanFixed, production.getPlan(planId).status);

        /*--- 期待値 : 表を直接読んで C# と同じ式で計算する ---*/
        // 総所要 (部品表を展開) : B1010 5 → A1010/A2020/A2030 各 5、C1010 40 → A2020 80
        var gross = new LinkedHashMap<String, BigDecimal>();
        gross.put("B1010", d("5"));
        gross.put("C1010", d("40"));
        gross.put("A1010", d("5"));
        gross.put("A2020", d("85"));
        gross.put("A2030", d("5"));
        var levels = Map.of("B1010", 0, "C1010", 0, "A1010", 1, "A2020", 1, "A2030", 1);

        var run = production.runMrp(admin, planId);
        assertEquals(Codes.MrpDone, run.status);
        assertEquals(5, run.results.size());
        assertEquals(5, run.productCount);

        var expectedOrder = new ArrayList<>(List.of("B1010", "C1010", "A1010", "A2020", "A2030"));
        assertEquals(expectedOrder, run.results.stream().map(r -> r.productCode).toList());

        int shortage = 0;
        for (var r : run.results) {
            var code = r.productCode;
            var onHand = dec("SELECT SUM(Quantity) FROM dbo.t_inventory WHERE ProductCode = @C;", p("@C", code));
            var sched = dec("""
                    SELECT SUM(l.Quantity) FROM dbo.t_purchase_order_line l
                    INNER JOIN dbo.t_purchase_order o ON o.PurchaseOrderId = l.PurchaseOrderId
                    WHERE o.Status = N'ORDERED' AND l.ProductCode = @C;""", p("@C", code))
                    .add(dec("SELECT SUM(PlannedQty - CompletedQty) FROM dbo.t_lot WHERE ProductCode = @C "
                            + "AND Status IN (N'PLANNED', N'RELEASED', N'WIP', N'SEMI');", p("@C", code)));
            var safety = dec("SELECT SafetyStock FROM dbo.m_product WHERE ProductCode = @C;", p("@C", code));
            var lot = dec("SELECT LotSize FROM dbo.m_product WHERE ProductCode = @C;", p("@C", code));
            var lead = Conv.toInt(db.scalar("SELECT LeadTimeDays FROM dbo.m_product WHERE ProductCode = @C;", p("@C", code)));
            var source = Conv.asString(db.scalar("SELECT SourceType FROM dbo.m_product WHERE ProductCode = @C;", p("@C", code)));

            var g = gross.get(code);
            var net = Dec.max(BigDecimal.ZERO, g.subtract(onHand.add(sched)).add(safety));
            var order = net.signum() <= 0 ? BigDecimal.ZERO
                    : lot.compareTo(BigDecimal.ONE) <= 0 ? net
                    : Dec.ceiling(Dec.div(net, lot)).multiply(lot);
            if (net.signum() > 0) shortage++;

            assertEquals((int) levels.get(code), r.bomLevel, code + " 階層");
            assertEquals(due, r.dueDate, code + " 必要日");
            assertDec(g, r.grossQty, code + " 総所要");
            assertDec(onHand, r.onHandQty, code + " 在庫");
            assertDec(sched, r.scheduledQty, code + " 入荷予定");
            assertDec(safety, r.safetyQty, code + " 安全在庫");
            assertDec(net, r.netQty, code + " 正味所要");
            assertDec(order, r.orderQty, code + " 手配数量");
            assertEquals(source, r.sourceType, code + " 手配区分");
            assertEquals(lead, r.leadTimeDays);
            assertEquals(due.plusDays(-lead), r.startDate, code + " 着手日");
        }
        assertEquals(shortage, run.shortageCount);

        // 手配が要るものだけ
        assertEquals(shortage, production.listMrpResults(run.mrpRunId, true).size());

        /*--- 製造ロットを起こす (自社製造の分だけ) ---*/
        var makeTargets = run.results.stream()
                .filter(r -> Codes.SourceMake.equals(r.sourceType) && r.netQty.signum() > 0 && r.orderQty.signum() > 0).toList();
        if (makeTargets.isEmpty()) {
            assertThrows(BusinessException.class, () -> production.releaseMakeOrders(admin, run.mrpRunId, admin.deptCode));
        } else {
            var made = production.releaseMakeOrders(admin, run.mrpRunId, admin.deptCode);
            assertEquals(makeTargets.size(), made);
            for (var t : makeTargets) {
                var lotQty = dec("SELECT PlannedQty FROM dbo.t_lot WHERE MrpResultId = @Id AND Status = N'PLANNED';",
                        p("@Id", t.mrpResultId));
                assertDec(t.orderQty, lotQty, t.productCode + " ロットの計画数");
            }
            assertTrue(production.listMrpResults(run.mrpRunId).stream()
                    .filter(r -> Codes.SourceMake.equals(r.sourceType) && r.netQty.signum() > 0)
                    .allMatch(r -> r.isReleased && r.lotId != null));
            // 2 回目は手配するものが無い
            assertThrows(BusinessException.class, () -> production.releaseMakeOrders(admin, run.mrpRunId, admin.deptCode));
        }

        // 実行履歴
        assertTrue(production.listMrpRuns(planId).stream().anyMatch(r -> r.mrpRunId == run.mrpRunId));
    }

    /*================================================================
     * 設備負荷
     *==============================================================*/

    @Test
    @Order(2)
    void 設備負荷は工順を稼働日でさかのぼって積み_能力を超えた日に印が付く() {
        var due = dueMonday();
        var n = production.calculateLoad(admin, planId);

        // C1010 40 個 : 組立 (月) 0.5h×40=20h、溶接 (前の金) 0.8h×40=32h、切断 (前の木) 0.5h×40=20h
        // B1010 / 部品は工順に作業区が無いので積まない
        assertEquals(3, n);

        var summary = production.getLoadSummary(planId);
        var byCode = new LinkedHashMap<String, kikan.core.models.WorkcenterLoadSummary>();
        for (var s : summary) byCode.put(s.workcenterCode, s);
        assertEquals(3, byCode.size());

        var friday = due.plusDays(-3);
        var thursday = due.plusDays(-4);
        check(byCode.get("WC-ASSY"), due, "20", "14.4");
        check(byCode.get("WC-WELD"), friday, "32", "19.2");
        check(byCode.get("WC-CUT"), thursday, "20", "13.6");

        for (var s : summary) {
            assertEquals(1, s.overloadDays);
            for (var day : s.days) {
                assertNotEquals(DayOfWeek.SATURDAY, day.loadDate.getDayOfWeek());
                assertNotEquals(DayOfWeek.SUNDAY, day.loadDate.getDayOfWeek());
            }
        }

        // 計算し直すと前の結果は消えて同じ行数になる
        assertEquals(3, production.calculateLoad(admin, planId));
        assertEquals(3, Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.t_workcenter_load WHERE PlanId = @Id;", p("@Id", planId))));
    }

    private static void check(kikan.core.models.WorkcenterLoadSummary s, LocalDate day, String load, String capacity) {
        assertNotNull(s);
        assertEquals(1, s.days.size());
        var dd = s.days.get(0);
        assertEquals(day, dd.loadDate, s.workcenterCode + " の日付");
        assertDec(d(load), dd.loadHours, s.workcenterCode + " の負荷");
        assertDec(d(capacity), dd.capacityHours, s.workcenterCode + " の能力");
        // 負荷率 = 負荷 × 100 ÷ 能力 (小数 4 桁、偶数丸め)
        assertDec(Dec.round(Dec.div(d(load).multiply(Dec.HUNDRED), d(capacity)), 4), dd.loadRate, s.workcenterCode + " の負荷率");
        assertTrue(dd.isOverload);
    }

    /*================================================================
     * 外注加工
     *==============================================================*/

    @Test
    @Order(3)
    void 外注加工は作成_発注_支給_受入で在庫と状態が動く() {
        var materialBefore = dec("SELECT Quantity FROM dbo.t_inventory WHERE ProductCode = N'A2020' AND StockState = N'MATERIAL';");
        var finishedBefore = dec("SELECT Quantity FROM dbo.t_inventory WHERE ProductCode = N'C1010' AND StockState = N'FINISHED';");
        var materialCost = dec("SELECT UnitCost FROM dbo.t_inventory WHERE ProductCode = N'A2020' AND StockState = N'MATERIAL';");

        var s = new SubcontractOrder();
        s.partnerCode = "P0010";
        s.deptCode = admin.deptCode;
        s.productCode = "C1010";
        s.orderQty = d("3");
        s.orderDate = LocalDate.now();
        s.dueDate = LocalDate.now().plusDays(10);
        s.supplyType = Codes.SupplyPaid;
        s.processingFee = d("30000");
        var line = new SubcontractLine();
        line.productCode = "A2020";
        line.supplyQty = d("2");
        line.unitPrice = d("7000.5");
        s.lines.add(line);

        // 納期が委託日より前なら保存できない
        var bad = new SubcontractOrder();
        bad.partnerCode = "P0010";
        bad.productCode = "C1010";
        bad.orderQty = d("1");
        bad.orderDate = LocalDate.now();
        bad.dueDate = LocalDate.now().plusDays(-1);
        assertThrows(BusinessException.class, () -> production.saveSubcontract(admin, bad));

        var id = production.saveSubcontract(admin, s);
        var saved = production.getSubcontract(id);
        assertTrue(saved.subcontractNo.startsWith("SBC-"), saved.subcontractNo);
        assertEquals(Codes.SbcDraft, saved.status);
        // 金額 = 数量 × 単価 を四捨五入 (2 × 7000.5 = 14001)、有償支給なら支給額 = 明細の合計
        assertDec(d("14001"), saved.lines.get(0).amount, "支給明細の金額");
        assertDec(d("14001"), saved.supplyAmount, "支給額");

        production.placeSubcontract(admin, id);
        assertEquals(Codes.SbcOrdered, production.getSubcontract(id).status);
        assertThrows(BusinessException.class, () -> production.placeSubcontract(admin, id));

        production.supply(admin, id, LocalDate.now());
        var supplied = production.getSubcontract(id);
        assertEquals(Codes.SbcSupplied, supplied.status);
        assertEquals(LocalDate.now(), supplied.lines.get(0).suppliedDate);
        assertDec(materialBefore.subtract(d("2")),
                dec("SELECT Quantity FROM dbo.t_inventory WHERE ProductCode = N'A2020' AND StockState = N'MATERIAL';"), "材料の在庫");

        // 受入数 + 不良数 が委託数を超えるとはねる
        assertThrows(BusinessException.class, () -> production.receiveSubcontract(admin, id, LocalDate.now(), d("3"), d("1"), null));

        production.receiveSubcontract(admin, id, LocalDate.now(), d("3"), d("0"), "全数良品");
        var received = production.getSubcontract(id);
        assertEquals(Codes.SbcReceived, received.status);
        assertDec(d("3"), received.receivedQty, "受入数");
        assertTrue(received.remarks.contains("全数良品"));
        // 工程を指定しない委託は製品として受け入れる
        assertDec(finishedBefore.add(d("3")),
                dec("SELECT Quantity FROM dbo.t_inventory WHERE ProductCode = N'C1010' AND StockState = N'FINISHED';"), "製品の在庫");
        // 受入の単価 = (加工賃 + 支給材料) ÷ 良品数 (小数 4 桁、四捨五入)
        var unit = dec("""
                SELECT TOP 1 UnitCost FROM dbo.t_inventory_move
                WHERE SourceType = N'SUBCONTRACT' AND SourceId = @Id AND ProductCode = N'C1010' ORDER BY MoveId DESC;""",
                p("@Id", id));
        assertDec(Dec.roundHalfUp(Dec.div(d("30000").add(d("14001")), d("3")), 4), unit, "受入の単価");
        assertNotNull(materialCost);

        /*--- 取消 ---*/
        var c = new SubcontractOrder();
        c.partnerCode = "P0010";
        c.deptCode = admin.deptCode;
        c.productCode = "C1010";
        c.orderQty = d("1");
        c.supplyType = Codes.SupplyNone;
        var cid = production.saveSubcontract(admin, c);
        production.cancelSubcontract(admin, cid, "数量の見直し");
        var canceled = production.getSubcontract(cid);
        assertEquals(Codes.SbcCanceled, canceled.status);
        assertTrue(canceled.remarks.contains("[取消] 数量の見直し"));

        var filter = new kikan.core.models.SubcontractFilter();
        filter.status = Codes.SbcCanceled;
        assertTrue(production.searchSubcontracts(filter).stream().anyMatch(x -> x.subcontractId == cid));
    }

    /*================================================================
     * 店舗・店舗在庫
     *==============================================================*/

    private static BigDecimal storeQty(String store, String product) {
        return dec("SELECT Quantity FROM dbo.t_store_stock WHERE StoreCode = @S AND ProductCode = @P;", p("@S", store), p("@P", product));
    }

    @Test
    @Order(4)
    void 店舗の出荷_移動_売上_返品_棚卸で本部と店舗の在庫が動く() {
        /*--- 店舗の登録 ---*/
        var st = new Store();
        st.storeCode = "G5B01";
        st.storeName = "G5b テスト店";
        st.storeType = Codes.StoreTypes.get(0).value();
        st.deptCode = admin.deptCode;
        st.floorSpace = d("120.5");
        st.openDate = LocalDate.now().plusDays(-10);
        spa.saveStore(admin, st, true);
        assertThrows(BusinessException.class, () -> spa.saveStore(admin, st, true));   // 同じコードは 2 度登録できない
        assertEquals("G5b テスト店", spa.getStore("G5B01").storeName);

        var whBefore = dec("SELECT Quantity FROM dbo.t_inventory WHERE ProductCode = N'A1010' AND StockState = N'FINISHED';");
        var whCost = dec("SELECT UnitCost FROM dbo.t_inventory WHERE ProductCode = N'A1010' AND StockState = N'FINISHED';");
        var s1Before = storeQty("G5B01", "A1010");
        var s2Before = storeQty("S002", "A1010");

        /*--- 出荷 ---*/
        var unit = spa.shipToStore(admin, "G5B01", "A1010", d("6"), LocalDate.now());
        assertDec(whCost, unit, "出荷の単価");
        assertDec(whBefore.subtract(d("6")),
                dec("SELECT Quantity FROM dbo.t_inventory WHERE ProductCode = N'A1010' AND StockState = N'FINISHED';"), "本部の在庫");
        assertDec(s1Before.add(d("6")), storeQty("G5B01", "A1010"), "店舗の在庫");
        assertThrows(BusinessException.class, () -> spa.shipToStore(admin, "G5B01", "A1010", d("99999"), LocalDate.now()));

        /*--- 移動 ---*/
        spa.transferBetweenStores(admin, "G5B01", "S002", "A1010", d("2"), LocalDate.now());
        assertDec(s1Before.add(d("4")), storeQty("G5B01", "A1010"), "移動元");
        assertDec(s2Before.add(d("2")), storeQty("S002", "A1010"), "移動先");
        assertThrows(BusinessException.class, () -> spa.transferBetweenStores(admin, "G5B01", "g5b01", "A1010", d("1"), LocalDate.now()));

        /*--- 売上 ---*/
        var profit = spa.registerSale(admin, "G5B01", "A1010", d("1"), d("80000"), LocalDate.now());
        var stockCost = dec("SELECT UnitCost FROM dbo.t_store_stock WHERE StoreCode = N'G5B01' AND ProductCode = N'A1010';");
        assertDec(d("80000").subtract(Dec.roundHalfUp(stockCost, 2)), profit, "粗利");
        assertDec(s1Before.add(d("3")), storeQty("G5B01", "A1010"), "売上後");

        /*--- 返品 ---*/
        var whAfterShip = dec("SELECT Quantity FROM dbo.t_inventory WHERE ProductCode = N'A1010' AND StockState = N'FINISHED';");
        spa.returnToWarehouse(admin, "G5B01", "A1010", d("1"), LocalDate.now());
        assertDec(s1Before.add(d("2")), storeQty("G5B01", "A1010"), "返品後");
        assertDec(whAfterShip.add(d("1")),
                dec("SELECT Quantity FROM dbo.t_inventory WHERE ProductCode = N'A1010' AND StockState = N'FINISHED';"), "返品で本部が増える");

        /*--- 棚卸 ---*/
        var diff = spa.adjustStoreStock(admin, "G5B01", "A1010", s1Before.add(d("1")), LocalDate.now(), "数え直し");
        assertDec(d("-1"), diff, "棚卸の差");
        assertThrows(BusinessException.class,
                () -> spa.adjustStoreStock(admin, "G5B01", "A1010", s1Before.add(d("1")), LocalDate.now(), "同じ"));

        // 投入数 = 出荷 6 − 移動 2 − 返品 1 = 3 (棚卸は投入数に触らない)、販売数 = 1
        var k = spa.listStoreStock("G5B01", "A1010").get(0);
        assertDec(d("3"), k.receivedQty, "投入数");
        assertDec(d("1"), k.soldQty, "販売数");
        assertDec(d("80000"), k.salesAmount, "売上");

        // 動きの一覧に 5 種類とも出る
        var moves = spa.listMoves(LocalDate.now().plusDays(-1), LocalDate.now(), "G5B01");
        var types = moves.stream().map(m -> m.moveType).distinct().sorted().toList();
        assertEquals(List.of(Codes.SMoveAdjust, Codes.SMoveReturn, Codes.SMoveSale, Codes.SMoveShip, Codes.SMoveTransfer), types);

        // 動きのある店舗は削除できない
        assertThrows(BusinessException.class, () -> spa.deleteStore(admin, "G5B01"));
    }

    /*================================================================
     * 販売計画 → 生産計画
     *==============================================================*/

    @Test
    @Order(5)
    void 販売計画を確定して生産計画へ展開すると_正味所要量の行だけ生産計画になる() {
        var month = kikan.core.Fmt.d(LocalDate.now(), "yyyy-MM");
        var plan = new SalesPlan();
        plan.title = "G5b 販売計画";
        var a = new SalesPlanLine();
        a.storeCode = "S001";
        a.productCode = "B1010";
        a.targetMonth = month;
        a.planQty = d("7");
        a.planPrice = d("118800");
        var b = new SalesPlanLine();
        b.storeCode = null;    // 全店
        b.productCode = "B1010";
        b.targetMonth = month;
        b.planQty = d("3");
        b.planPrice = d("118800");
        var c = new SalesPlanLine();
        c.storeCode = "S002";
        c.productCode = "A1020";   // 本部に在庫がある商品 (まかなえる)
        c.targetMonth = month;
        c.planQty = d("1");
        c.planPrice = d("440000");
        plan.lines.addAll(List.of(a, b, c));

        // 対象月の形が違うと保存できない
        var bad = new SalesPlan();
        bad.title = "x";
        var bl = new SalesPlanLine();
        bl.productCode = "B1010";
        bl.targetMonth = "2026/10";
        bl.planQty = d("1");
        bad.lines.add(bl);
        assertThrows(BusinessException.class, () -> spa.savePlan(admin, bad));

        var id = spa.savePlan(admin, plan);
        var saved = spa.getPlan(id);
        assertTrue(saved.planNo.startsWith("SPL-"), saved.planNo);
        assertDec(d("831600"), saved.lines.get(0).planAmount, "計画金額 = 数量 × 売価");
        assertThrows(BusinessException.class, () -> spa.releaseToProduction(admin, id, admin.deptCode));   // 確定前は展開できない

        spa.fixPlan(admin, id);

        /*--- 正味所要量 : 表を直接読んで C# と同じ式で計算する ---*/
        var net = spa.calculateNet(id);
        assertEquals(2, net.size());   // 商品 × 月でまとめる (B1010 は店舗をまたいで 1 行)
        var useSafety = "1".equals(Conv.asString(db.scalar("SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = N'SPA_PLAN_USE_SAFETY';")));
        for (var n : net) {
            var stock = dec("SELECT SUM(Quantity) FROM dbo.t_inventory WHERE ProductCode = @P;", p("@P", n.productCode))
                    .add(dec("SELECT SUM(Quantity) FROM dbo.t_store_stock WHERE ProductCode = @P;", p("@P", n.productCode)));
            var safety = useSafety ? dec("SELECT SafetyStock FROM dbo.m_product WHERE ProductCode = @P;", p("@P", n.productCode)) : BigDecimal.ZERO;
            var lot = dec("SELECT LotSize FROM dbo.m_product WHERE ProductCode = @P;", p("@P", n.productCode));
            var planQty = n.productCode.equals("B1010") ? d("10") : d("1");
            var raw = planQty.subtract(Dec.min(stock, planQty)).add(safety);
            var expected = raw.signum() <= 0 ? BigDecimal.ZERO : SpaService.roundUpToLot(raw, lot);
            assertDec(planQty, n.planQty, n.productCode + " 計画数");
            assertDec(raw, n.rawNetQty, n.productCode + " 正味 (切り上げ前)");
            assertDec(expected, n.netQty, n.productCode + " 作る数");
        }

        var result = spa.releaseToProduction(admin, id, admin.deptCode);
        var make = net.stream().filter(n -> !n.isCovered()).toList();
        assertEquals(make.size(), result.createdLineCount());
        assertTrue(result.productionPlanNo.startsWith("MPS-"));

        var released = spa.getPlan(id);
        assertTrue(released.isReleased());
        assertEquals(result.productionPlanId, released.productionPlanId);
        assertThrows(BusinessException.class, () -> spa.releaseToProduction(admin, id, admin.deptCode));   // 2 度目は展開できない

        var mps = production.getPlan(result.productionPlanId);
        assertEquals(Codes.PlanDraft, mps.status);
        assertEquals(Codes.BucketMonth, mps.bucket);
        assertEquals(make.size(), mps.lines.size());
        var endOfMonth = LocalDate.now().withDayOfMonth(LocalDate.now().lengthOfMonth());
        for (var l : mps.lines) {
            assertEquals(Codes.DemandSalesPlan, l.demandType);
            assertEquals(endOfMonth.isAfter(released.planTo) ? released.planTo : endOfMonth, l.dueDate);
            var n = make.stream().filter(x -> x.productCode.equals(l.productCode)).findFirst().orElseThrow();
            assertDec(n.netQty, l.planQty, l.productCode + " 生産計画の数量");
        }

        // 販売計画の代表行 (商品 × 月で行番号の最も小さい行) に展開数が入る
        var first = released.lines.stream().filter(l -> l.productCode.equals("B1010")).findFirst().orElseThrow();
        var b1010 = make.stream().filter(x -> x.productCode.equals("B1010")).findFirst().orElse(null);
        if (b1010 != null) assertDec(b1010.netQty, first.releasedQty, "展開数");

        // 展開済みの計画は削除できない
        assertThrows(BusinessException.class, () -> spa.deletePlan(admin, id));
    }

    /*================================================================
     * 消化率
     *==============================================================*/

    private record MoveRow(LocalDate date, String type, String from, String to, String product,
                           BigDecimal qty, BigDecimal amount, BigDecimal sale) { }

    @Test
    @Order(6)
    void 消化率の数字は_動きの表から別に数えた値と一致する() {
        var from = LocalDate.now().withDayOfMonth(1);
        var to = from.plusMonths(1).plusDays(-1);

        var result = spa.sellThrough(from, to);

        /*--- 期待値 : 動きの表を全部読んで、C# と同じ決まりで数える ---*/
        var moves = db.query("SELECT MoveDate, MoveType, FromStoreCode, ToStoreCode, ProductCode, Quantity, Amount, SaleAmount FROM dbo.t_store_move;",
                r -> new MoveRow(r.getDate(0), r.getString(1), r.getStringOrNull(2), r.getStringOrNull(3), r.getString(4),
                        r.getDecimal(5), r.getDecimal(6), r.getDecimalOrNull(7)));

        var byStore = new LinkedHashMap<String, BigDecimal[]>();
        var byProduct = new LinkedHashMap<String, BigDecimal[]>();
        for (var m : moves) {
            if (m.date().isAfter(to)) continue;
            var storeKey = m.to() != null ? m.to() : m.from();
            for (var pair : List.of(Map.entry(byStore, storeKey == null ? "" : storeKey), Map.entry(byProduct, m.product()))) {
                var a = pair.getKey().computeIfAbsent(pair.getValue(),
                        k -> new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
                // 投入数・販売数は期末までの累計
                if (m.type().equals(Codes.SMoveShip) || m.type().equals(Codes.SMoveTransfer)) a[0] = a[0].add(m.qty());
                if (m.type().equals(Codes.SMoveSale)) a[1] = a[1].add(m.qty());
                // 売上・原価は期間のぶんだけ
                if (m.type().equals(Codes.SMoveSale) && !m.date().isBefore(from)) {
                    a[2] = a[2].add(Dec.nz(m.sale()));
                    a[3] = a[3].add(m.amount());
                }
            }
        }

        assertEquals(byStore.size(), result.byStore.size());
        assertEquals(byProduct.size(), result.byProduct.size());
        for (var r : result.byStore) compare("店舗 " + r.key, byStore.get(r.key), r);
        for (var r : result.byProduct) compare("商品 " + r.key, byProduct.get(r.key), r);

        // 在庫金額は店舗在庫の残高そのもの
        for (var r : result.byStore) {
            assertDec(dec("SELECT SUM(Amount) FROM dbo.t_store_stock WHERE StoreCode = @S;", p("@S", r.key)), r.stockAmount, r.key + " 在庫金額");
        }

        // 今日の店舗売上 (前の手順で 80,000 円) が期間に入っている
        var g5b = result.byStore.stream().filter(r -> r.key.equals("G5B01")).findFirst().orElseThrow();
        assertDec(d("80000"), g5b.salesAmount, "G5B01 の売上");
        // 店舗の行は「移動先 (無ければ移動元)」で分ける。G5B01 → S002 の移動は S002 の投入になる
        assertDec(d("6"), g5b.receivedQty, "G5B01 の投入数 (出荷 6)");
        assertDec(d("16.7"), g5b.sellThroughRate(), "G5B01 の消化率 (1 ÷ 6)");

        // 店舗で絞ると、その店の動きだけ
        var only = spa.sellThrough(from, to, "G5B01");
        assertTrue(only.byStore.stream().allMatch(r -> r.key.equals("G5B01") || r.key.equals("S002")));
    }

    private static void compare(String what, BigDecimal[] expected, kikan.core.models.SellThroughRow actual) {
        assertNotNull(expected, what + " が別の数え方に無い");
        assertDec(expected[0], actual.receivedQty, what + " 投入数");
        assertDec(expected[1], actual.soldQty, what + " 販売数");
        assertDec(expected[2], actual.salesAmount, what + " 売上");
        assertDec(expected[3], actual.costAmount, what + " 原価");
    }

    /*================================================================
     * 製造原価 → 商品原価
     *==============================================================*/

    @Test
    @Order(7)
    void 完成ロットの原価を商品原価へ引き継ぐと_履歴が残る() {
        var list = spa.listCostCandidates(Codes.CostMethodLatest);
        for (var c : list) assertNotEquals(0, c.diffFor(Codes.CostMethodLatest).signum());
        if (list.isEmpty()) {
            assertThrows(BusinessException.class, () -> spa.applyCost(admin, "C1010", Codes.CostMethodLatest));
            return;
        }

        var c = list.get(0);
        var applied = spa.applyCost(admin, c.productCode, Codes.CostMethodLatest, "G5b テスト");
        assertDec(c.latestUnitCost, applied.afterCost, "引き継ぎ後");
        assertDec(c.latestUnitCost, dec("SELECT StandardCost FROM dbo.m_product WHERE ProductCode = @P;", p("@P", c.productCode)), "標準原価");
        assertTrue(spa.listCostHistory().stream().anyMatch(h -> h.costId == applied.costId));
        // 同じ原価になったので、もう候補に出ない
        assertTrue(spa.listCostCandidates(Codes.CostMethodLatest).stream().noneMatch(x -> x.productCode.equals(c.productCode)));
    }

    /*================================================================
     * C# 版との突き合わせ用の書き出し
     *==============================================================*/

    private static String n(BigDecimal v) {
        if (v == null) return "null";
        var s = v.stripTrailingZeros();
        return s.signum() == 0 ? "0" : s.toPlainString();
    }

    private static String s(Object v) {
        return v == null ? "" : v.toString();
    }

    private static String b(boolean v) {
        return v ? "True" : "False";
    }

    /**
     * 上の手順で作ったデータを読む結果 (消化率・正味所要量・山積み・所要量計算・原価の候補・外注加工・店舗在庫) を
     * target/g5b-java-dump.txt に書き出す。同じ DB を C# 版の Core で読んだ結果 (scratchpad の csdump) と突き合わせる。
     */
    @Test
    @Order(99)
    void 読み出し結果を書き出す_C版との突き合わせ用() throws Exception {
        var sb = new StringBuilder();
        var from = LocalDate.now().withDayOfMonth(1);
        var to = from.plusMonths(1).plusDays(-1);
        for (var store : new String[] {null, "G5B01"}) {
            var r = spa.sellThrough(from, to, store);
            sb.append("ST ").append(store == null ? "-" : store).append(" warn=").append(n(r.warnPercent))
                    .append(" sales=").append(n(r.totalSales())).append(" profit=").append(n(r.totalProfit()))
                    .append(" margin=").append(n(r.totalMarginRate())).append(" st=").append(n(r.totalSellThrough())).append("\n");
            for (var x : r.byStore) sb.append("  S ").append(row(x)).append("\n");
            for (var x : r.byProduct) sb.append("  P ").append(row(x)).append("\n");
            sb.append("  slow ").append(String.join(",", r.slowProducts().stream().map(x -> x.key).toList())).append("\n");
        }
        for (var p : spa.listPlans()) {
            sb.append("SP ").append(p.planNo).append(" ").append(p.status).append(" ").append(s(p.productionPlanNo)).append("\n");
            for (var x : spa.calculateNet(p.planId))
                sb.append("  N ").append(String.join("|", x.productCode, s(x.productName), x.targetMonth, n(x.planQty), n(x.warehouseQty),
                        n(x.storeQty), n(x.safetyStock), n(x.lotSize), n(x.rawNetQty), n(x.netQty), x.reason())).append("\n");
        }
        for (var p : production.listPlans()) {
            sb.append("PP ").append(p.planNo).append(" ").append(p.status).append(" ").append(p.periodText()).append("\n");
            for (var x : production.getLoadSummary(p.planId)) {
                sb.append("  L ").append(String.join("|", x.workcenterCode, x.workcenterName, x.kindName(), n(x.totalCapacity),
                        n(x.totalLoad), n(x.averageRate()), String.valueOf(x.overloadDays))).append("\n");
                for (var dd : x.days)
                    sb.append("    D ").append(String.join("|", dd.loadDate.toString(), n(dd.capacityHours), n(dd.loadHours),
                            n(dd.loadRate), b(dd.isOverload))).append("\n");
            }
        }
        for (var run : production.listMrpRuns()) {
            sb.append("MR ").append(run.runNo).append(" ").append(s(run.planNo)).append(" ").append(run.status).append(" ")
                    .append(run.productCount).append(" ").append(run.shortageCount).append("\n");
            for (var m : production.listMrpResults(run.mrpRunId))
                sb.append("  M ").append(String.join("|", m.productCode, String.valueOf(m.bomLevel), m.dueDate.toString(), n(m.grossQty),
                        n(m.onHandQty), n(m.scheduledQty), n(m.safetyQty), n(m.netQty), n(m.orderQty), m.sourceType,
                        s(m.startDate), s(m.partnerName), b(m.isReleased))).append("\n");
        }
        for (var c : spa.listCostCandidates(Codes.CostMethodLatest))
            sb.append("C ").append(String.join("|", c.productCode, n(c.standardCost), String.valueOf(c.lotCount), n(c.completedQty),
                    n(c.averageUnitCost), n(c.latestUnitCost), s(c.latestLotNo))).append("\n");
        for (var x : production.searchSubcontracts(new kikan.core.models.SubcontractFilter()))
            sb.append("SB ").append(String.join("|", x.subcontractNo, x.status, n(x.orderQty), n(x.receivedQty), n(x.supplyAmount),
                    b(x.isOverdue()))).append("\n");
        for (var k : spa.listStoreStock())
            sb.append("K ").append(String.join("|", k.storeCode, k.productCode, n(k.quantity), n(k.unitCost), n(k.amount),
                    n(k.receivedQty), n(k.soldQty), n(k.salesAmount), n(k.costAmount))).append("\n");

        var path = java.nio.file.Path.of("target", "g5b-java-dump.txt");
        java.nio.file.Files.createDirectories(path.getParent());
        java.nio.file.Files.writeString(path, sb.toString().replace("\n", "\r\n"), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(sb.length() > 0);
    }

    private static String row(kikan.core.models.SellThroughRow x) {
        return String.join("|", x.key, x.label, s(x.subLabel), n(x.receivedQty), n(x.soldQty), n(x.salesAmount),
                n(x.costAmount), n(x.stockAmount), n(x.sellThroughRate()), n(x.grossMarginRate()));
    }
}
