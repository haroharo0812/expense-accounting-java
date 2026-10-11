package kikan.core.services;

import kikan.TestDb;
import kikan.core.Dec;
import kikan.core.data.Database;
import kikan.core.models.Codes;
import kikan.core.models.MrpResult;
import kikan.core.models.ProductionPlan;
import kikan.core.models.ProductionPlanLine;
import kikan.core.models.SubcontractFilter;
import kikan.core.models.SubcontractOrder;
import kikan.core.models.Workcenter;
import kikan.core.models.WorkcenterLoad;
import kikan.core.models.WorkcenterLoadSummary;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/** C# の IndustryTests.cs のうち、生産管理 (生産計画・所要量計算・外注加工・設備負荷) の部分を移したもの。 */
class ProductionTests {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static void assertDec(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    /*====================================================================
     * 生産管理
     *==================================================================*/

    @Nested
    class ProductionModelTests {

        @Test
        void 作業区の能力は稼働率と並列数を反映する() {
            var wc = new Workcenter();
            wc.dailyHours = d("8");
            wc.parallelCount = 2;
            wc.efficiency = d("85");
            assertDec("13.6", wc.dailyCapacity());

            var single = new Workcenter();
            single.dailyHours = d("8");
            single.parallelCount = 1;
            single.efficiency = d("100");
            assertDec("8", single.dailyCapacity());
        }

        @Test
        void 委託の作業区は区分が分かる() {
            var sub = new Workcenter();
            sub.isSubcontract = true;
            var own = new Workcenter();
            own.isSubcontract = false;
            assertEquals("委託", sub.kindName());
            assertEquals("自社", own.kindName());
        }

        @Test
        void 生産計画の明細は手配済みの残りを持つ() {
            var line = new ProductionPlanLine();
            line.planQty = d("100");
            line.releasedQty = d("40");
            assertDec("60", line.remainingQty());
            assertFalse(line.isFullyReleased());

            line.releasedQty = d("100");
            assertDec("0", line.remainingQty());
            assertTrue(line.isFullyReleased());

            // 手配が計画を超えてもマイナスにはしない
            line.releasedQty = d("120");
            assertDec("0", line.remainingQty());
        }

        private static ProductionPlan plan(String status) {
            var p = new ProductionPlan();
            p.status = status;
            return p;
        }

        @Test
        void 確定した計画だけ所要量計算にかけられる() {
            assertFalse(plan(Codes.PlanDraft).canRunMrp());
            assertTrue(plan(Codes.PlanFixed).canRunMrp());
            assertFalse(plan(Codes.PlanClosed).canRunMrp());
        }

        private static MrpResult mrp(String net, LocalDate start) {
            var r = new MrpResult();
            r.netQty = d(net);
            r.startDate = start;
            return r;
        }

        @Test
        void 所要量の結果は着手日が過ぎていれば間に合わない() {
            var late = mrp("10", LocalDate.now().plusDays(-1));
            var ok = mrp("10", LocalDate.now().plusDays(5));
            var enough = mrp("0", LocalDate.now().plusDays(-10));

            assertTrue(late.isLate());
            assertFalse(ok.isLate());
            assertFalse(enough.isLate());   // 手配が要らないものは対象外
        }

        private static SubcontractOrder sub(String status, String supply) {
            var s = new SubcontractOrder();
            s.status = status;
            s.supplyType = supply;
            return s;
        }

        @Test
        void 外注加工は状態で操作できることが決まる() {
            var draft = sub(Codes.SbcDraft, Codes.SupplyFree);
            assertTrue(draft.isEditable());
            assertFalse(draft.canSupply());
            assertFalse(draft.canReceive());

            var ordered = sub(Codes.SbcOrdered, Codes.SupplyFree);
            assertFalse(ordered.isEditable());
            assertTrue(ordered.canSupply());
            assertTrue(ordered.canReceive());

            // 支給なしのものは支給できない
            var noSupply = sub(Codes.SbcOrdered, Codes.SupplyNone);
            assertFalse(noSupply.canSupply());
            assertTrue(noSupply.canReceive());
        }

        @Test
        void 有償支給の買戻し額は支給額と加工賃の合計() {
            var paid = new SubcontractOrder();
            paid.supplyType = Codes.SupplyPaid;
            paid.supplyAmount = d("500000");
            paid.processingFee = d("176000");
            assertDec("676000", paid.buybackAmount());

            var free = new SubcontractOrder();
            free.supplyType = Codes.SupplyFree;
            free.supplyAmount = d("0");
            free.processingFee = d("176000");
            assertDec("176000", free.buybackAmount());
        }

        @Test
        void 外注加工の残数と良品率が求まる() {
            var s = new SubcontractOrder();
            s.orderQty = d("100");
            s.receivedQty = d("90");
            s.defectQty = d("5");

            assertDec("5", s.remainingQty());
            assertDec("90", s.goodRate());
        }

        private static WorkcenterLoad load(String cap, String hours) {
            var l = new WorkcenterLoad();
            l.capacityHours = d(cap);
            l.loadHours = d(hours);
            return l;
        }

        @Test
        void 作業区の負荷は能力との差で空きと不足が出る() {
            var free = load("13.6", "8");
            assertDec("5.6", free.freeHours());
            assertDec("0", free.shortHours());

            var over = load("13.6", "20");
            assertDec("0", over.freeHours());
            assertDec("6.4", over.shortHours());
        }

        @Test
        void 能力が0の日は負荷率を割り算しない() {
            var summary = new WorkcenterLoadSummary();
            summary.totalCapacity = d("0");
            summary.totalLoad = d("20");
            assertDec("0", summary.averageRate());
        }
    }

    /*====================================================================
     * 実データベースに対する検証 (テスト用 DB = 本番の複製で行う)
     *==================================================================*/

    @Nested
    class IndustryIntegrationTests {

        private static ProductionService production() {
            Database db = TestDb.database();
            var audit = new AuditService(db);
            var master = new MasterService(db, audit);
            var product = new ProductService(db, audit, master);
            var inventory = new InventoryService(db, audit);
            return new ProductionService(db, audit, master, product, inventory);
        }

        @Test
        void 所要量計算の正味所要は在庫と入荷予定を引いた残り() {
            var production = production();

            var run = production.listMrpRuns().stream().filter(r -> Codes.MrpDone.equals(r.status)).findFirst().orElse(null);
            Assumptions.assumeTrue(run != null, "所要量計算の結果が無いためスキップします。");

            for (var r : production.listMrpResults(run.mrpRunId)) {
                // 同じ品目が複数の期日に出る場合、在庫は先に使われた分だけ減る。
                // ここでは「正味所要が総所要を超えない」ことだけを確かめる。
                assertTrue(r.netQty.compareTo(r.grossQty.add(r.safetyQty)) <= 0,
                        r.productCode + " の正味所要 " + r.netQty + " が総所要 " + r.grossQty + " を超えています。");
                assertTrue(r.netQty.signum() >= 0);

                // 手配数量はロットサイズで丸めるため、正味所要以上になる
                if (r.netQty.signum() > 0) assertTrue(r.orderQty.compareTo(r.netQty) >= 0);
            }
        }

        @Test
        void 設備負荷は能力を超えた日に印が付く() {
            var production = production();

            var plan = production.listPlans().stream().findFirst().orElse(null);
            Assumptions.assumeTrue(plan != null, "生産計画が無いためスキップします。");

            var summary = production.getLoadSummary(plan.planId);
            Assumptions.assumeTrue(!summary.isEmpty(), "山積みの結果が無いためスキップします。");

            for (var s : summary) {
                for (var dd : s.days) {
                    assertEquals(dd.loadHours.compareTo(dd.capacityHours) > 0, dd.isOverload);

                    // 稼働日には能力がある (土日は 0)
                    if (dd.loadDate.getDayOfWeek() != DayOfWeek.SATURDAY && dd.loadDate.getDayOfWeek() != DayOfWeek.SUNDAY)
                        assertTrue(dd.capacityHours.signum() > 0,
                                s.workcenterName + " の " + dd.loadDate + " に能力が入っていません。");
                }

                assertEquals(s.days.stream().filter(x -> x.isOverload).count(), s.overloadDays);
                assertDec(Dec.sum(s.days, x -> x.loadHours).toPlainString(), s.totalLoad);
            }
        }

        @Test
        void 山積みは土日には積まれない() {
            var production = production();

            var plan = production.listPlans().stream().findFirst().orElse(null);
            Assumptions.assumeTrue(plan != null, "生産計画が無いためスキップします。");

            var weekend = production.getLoadSummary(plan.planId).stream()
                    .flatMap(s -> s.days.stream())
                    .filter(x -> x.loadDate.getDayOfWeek() == DayOfWeek.SATURDAY || x.loadDate.getDayOfWeek() == DayOfWeek.SUNDAY)
                    .filter(x -> x.loadHours.signum() > 0)
                    .toList();

            assertTrue(weekend.isEmpty(),
                    "土日に負荷が積まれています : " + String.join(", ", weekend.stream().map(x -> x.loadDate.toString()).toList()));
        }

        @Test
        void 外注加工の支給明細は数量と単価から金額が決まる() {
            var production = production();

            var list = production.searchSubcontracts(new SubcontractFilter());
            Assumptions.assumeTrue(!list.isEmpty(), "外注加工のデータが無いためスキップします。");

            for (var head : list) {
                var s = production.getSubcontract(head.subcontractId);
                for (var l : s.lines)
                    assertDec(Dec.roundHalfUp(l.supplyQty.multiply(l.unitPrice), 0).toPlainString(), l.amount);

                // 有償支給なら支給額が明細の合計と一致する
                if (Codes.SupplyPaid.equals(s.supplyType))
                    assertDec(Dec.sum(s.lines, l -> l.amount).toPlainString(), s.supplyAmount);
            }
        }
    }
}
