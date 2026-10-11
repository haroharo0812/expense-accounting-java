package kikan.core.services;

import kikan.TestDb;
import kikan.core.Dec;
import kikan.core.data.Database;
import kikan.core.models.AcceptanceFilter;
import kikan.core.models.Codes;
import kikan.core.models.CompositeLine;
import kikan.core.models.CompositePrice;
import kikan.core.models.Engineer;
import kikan.core.models.Estimate;
import kikan.core.models.EstimateFilter;
import kikan.core.models.EstimateLine;
import kikan.core.models.Keishin;
import kikan.core.models.KeishinBreakdown;
import kikan.core.models.KeishinScoreRule;
import kikan.core.models.KeishinWork;
import kikan.core.models.OrderAcceptance;
import kikan.core.models.User;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * C# の IndustryTests.cs のうち、積算・経営事項審査・発注書と請書の部分を移したもの
 * (生産管理の部分は製造の担当)。
 */
class IndustryTests {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static void assertDec(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    private static void assertDec(BigDecimal expected, BigDecimal actual) {
        assertEquals(0, expected.compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    /*====================================================================
     * 積算 (計算だけの検証)
     *==================================================================*/

    @Nested
    class EstimateCalculationTests {
        private Estimate build(String commonTemp, String siteMgmt, String general) {
            var e = new Estimate();
            e.commonTempRate = d(commonTemp);
            e.siteMgmtRate = d(siteMgmt);
            e.generalAdminRate = d(general);

            e.lines.add(line(1, 1, "A 機器", null, "0", "0"));
            e.lines.add(line(2, 3, "エアコン", Codes.CostMaterial, "10", "300000"));
            e.lines.add(line(3, 1, "B 労務", null, "0", "0"));
            e.lines.add(line(4, 3, "設備工", Codes.CostLabor, "20", "27500"));
            return e;
        }

        private EstimateLine line(int no, int level, String name, String costType, String qty, String price) {
            var l = new EstimateLine();
            l.lineNo = no;
            l.itemLevel = level;
            l.itemName = name;
            if (costType != null) l.costType = costType;
            l.quantity = d(qty);
            l.unitPrice = d(price);
            return l;
        }

        @Test
        void 直接工事費は細目の合計になる() {
            var e = build("0", "0", "0");
            e.recalculate(d("0.10"));

            assertDec("3000000", e.materialCost);
            assertDec("550000", e.laborCost);
            assertDec("3550000", e.directCost);
        }

        @Test
        void 大科目には配下の細目の合計が入る() {
            var e = build("0", "0", "0");
            e.recalculate(d("0.10"));

            assertDec("3000000", e.lines.stream().filter(l -> l.itemName.equals("A 機器")).findFirst().orElseThrow().amount);
            assertDec("550000", e.lines.stream().filter(l -> l.itemName.equals("B 労務")).findFirst().orElseThrow().amount);
        }

        @Test
        void 諸経費は積み上げの順に率をかける() {
            var e = build("10", "20", "10");
            e.recalculate(d("0.10"));

            // 直接工事費 3,550,000
            assertDec("3550000", e.directCost);

            // 共通仮設費 = 直接工事費 × 10%
            assertDec("355000", e.commonTempCost);
            assertDec("3905000", e.netConstructionCost());

            // 現場管理費 = 純工事費 × 20%
            assertDec("781000", e.siteMgmtCost);
            assertDec("4686000", e.constructionCost());

            // 一般管理費等 = 工事原価 × 10%
            assertDec("468600", e.generalAdminCost);
            assertDec("5154600", e.netAmount);
        }

        @Test
        void 消費税と税込金額が計算される() {
            var e = build("0", "0", "0");
            e.recalculate(d("0.10"));

            assertDec("3550000", e.netAmount);
            assertDec("355000", e.taxAmount);
            assertDec("3905000", e.totalAmount);
        }

        @Test
        void 提出金額を入れると値引額が出る() {
            var e = build("0", "0", "0");
            e.quotedAmount = d("3500000");
            e.recalculate(d("0.10"));

            assertDec("3905000", e.totalAmount);
            assertDec("3500000", e.submitAmount());
            assertDec("405000", e.discount());
        }

        @Test
        void 提出金額が0なら値引きなしとして扱う() {
            var e = build("0", "0", "0");
            e.recalculate(d("0.10"));

            assertDec("0", e.discount());
            assertDec(e.totalAmount, e.submitAmount());
        }

        @Test
        void 予定粗利は工事価格から工事原価を引いた額() {
            var e = build("10", "20", "10");
            e.recalculate(d("0.10"));

            assertDec(e.netAmount.subtract(e.constructionCost()), e.grossProfit());
            assertDec("468600", e.grossProfit());   // 一般管理費等がそのまま粗利になる
        }

        @Test
        void 明細が空でも計算は落ちない() {
            var e = new Estimate();
            e.commonTempRate = d("10");
            e.siteMgmtRate = d("20");
            e.generalAdminRate = d("10");
            e.recalculate(d("0.10"));

            assertDec("0", e.directCost);
            assertDec("0", e.netAmount);
            assertDec("0", e.grossMarginRate());
        }

        @Test
        void 複合単価は内訳から1単位の原価を積み上げる() {
            var c = new CompositePrice();
            c.unitName = "台";
            c.lines.add(cline("機器", Codes.CostMaterial, "1", "285000"));
            c.lines.add(cline("設備工", Codes.CostLabor, "0.8", "27500"));
            c.lines.add(cline("高所作業車", Codes.CostMachine, "0.2", "22000"));

            c.recalculate();

            assertDec("285000", c.materialCost);
            assertDec("22000", c.laborCost);
            assertDec("4400", c.machineCost);
            assertDec("311400", c.totalCost);
        }

        private CompositeLine cline(String name, String type, String qty, String price) {
            var l = new CompositeLine();
            l.itemName = name;
            l.costType = type;
            l.quantity = d(qty);
            l.unitPrice = d(price);
            return l;
        }
    }

    /*====================================================================
     * 経営事項審査
     *==================================================================*/

    @Nested
    class KeishinCalculationTests {
        private KeishinScoreRule rule(String lower, String upper, String slope, String intercept) {
            var r = new KeishinScoreRule();
            r.lowerBound = d(lower);
            r.upperBound = upper == null ? null : d(upper);
            r.slope = d(slope);
            r.intercept = d(intercept);
            return r;
        }

        @Test
        void 区分に当てはまる式だけが使われる() {
            var low = rule("0", "1000", "0.1", "400");
            var high = rule("1000", null, "0.02", "480");

            assertTrue(low.contains(d("0")));
            assertTrue(low.contains(d("999")));
            assertFalse(low.contains(d("1000")));

            assertFalse(high.contains(d("999")));
            assertTrue(high.contains(d("1000")));
            assertTrue(high.contains(d("999999")));
        }

        @Test
        void 評点は上限と下限で頭打ちになる() {
            var r = rule("0", null, "1", "0");
            r.minScore = d("400");
            r.maxScore = d("2000");

            assertDec("400", r.apply(d("10")));       // 下限
            assertDec("1000", r.apply(d("1000")));    // 範囲内
            assertDec("2000", r.apply(d("9999")));    // 上限
        }

        @Test
        void 評点は四捨五入される() {
            var r = rule("0", null, "0", "616.5");
            assertDec("617", r.apply(d("0")));
        }

        @Test
        void 仮置きの換算表は印で見分けられる() {
            var a = new KeishinScoreRule();
            a.description = "【仮置き】完成工事高";
            var b = new KeishinScoreRule();
            b.description = "令和7年告示";
            assertTrue(a.isProvisional());
            assertFalse(b.isProvisional());
            assertFalse(new KeishinScoreRule().isProvisional());
        }

        private Engineer hired(LocalDate hire, boolean retired) {
            var e = new Engineer();
            e.hireDate = hire;
            e.isRetired = retired;
            return e;
        }

        @Test
        void 在籍6か月を超えた技術者だけが評価の対象になる() {
            var baseDate = LocalDate.of(2027, 3, 31);

            var veteran = hired(LocalDate.of(2020, 4, 1), false);
            var recent = hired(LocalDate.of(2026, 12, 1), false);   // 4 か月
            var justOver = hired(LocalDate.of(2026, 9, 30), false); // ちょうど 6 か月
            var retired = hired(LocalDate.of(2015, 4, 1), true);

            assertTrue(veteran.isEligibleAt(baseDate));
            assertFalse(recent.isEligibleAt(baseDate));
            assertTrue(justOver.isEligibleAt(baseDate));
            assertFalse(retired.isEligibleAt(baseDate));
        }

        @Test
        void 年齢は審査基準日で数える() {
            var e = new Engineer();
            e.birthDate = LocalDate.of(1990, 4, 1);

            assertEquals(36, e.ageAt(LocalDate.of(2027, 3, 31)));   // 誕生日前
            assertEquals(37, e.ageAt(LocalDate.of(2027, 4, 1)));    // 誕生日当日
            assertNull(new Engineer().ageAt(LocalDate.now()));
        }

        @Test
        void 若年技術者は35歳未満で判定する() {
            var baseDate = LocalDate.of(2027, 3, 31);

            var young = new Engineer();
            young.birthDate = LocalDate.of(1995, 1, 1);
            var old = new Engineer();
            old.birthDate = LocalDate.of(1980, 1, 1);
            assertTrue(young.isYoungAt(baseDate));
            assertFalse(old.isYoungAt(baseDate));
        }

        @Test
        void 技術者は最大2業種まで評価対象にできる() {
            var two = new Engineer();
            two.constTypeCode1 = "09";
            two.constTypeCode2 = "08";
            var one = new Engineer();
            one.constTypeCode1 = "09";
            var none = new Engineer();

            assertEquals(2, two.constTypes().size());
            assertEquals(1, one.constTypes().size());
            assertTrue(none.constTypes().isEmpty());
        }

        @Test
        void 完成工事高は元請と下請を合算する() {
            var w = new KeishinWork();
            w.primePublicAmount = d("180000000");
            w.primePrivateAmount = d("420000000");
            w.subAmount = d("95000000");

            assertDec("600000000", w.primeAmount());
            assertDec("695000000", w.totalAmount());
        }

        @Test
        void 総合評定値の重みは合計1になる() {
            assertDec("1.00", Dec.sum(Arrays.asList(KeishinBreakdown.Weights), KeishinBreakdown.Weight::weight));
        }

        @Test
        void 平均に使う年度は指定した年数だけ遡る() {
            var k2 = new Keishin();
            k2.fiscalYear = 2026;
            k2.averageYears = 2;
            var k3 = new Keishin();
            k3.fiscalYear = 2026;
            k3.averageYears = 3;

            assertEquals(List.of(2026, 2025), k2.averageTargetYears());
            assertEquals(List.of(2026, 2025, 2024), k3.averageTargetYears());
            assertEquals(List.of(2026, 2025, 2024), k2.targetYears());   // 工事経歴書は常に 3 年
        }
    }

    /*====================================================================
     * 発注書と請書
     *==================================================================*/

    @Nested
    class AcceptanceTests {
        private OrderAcceptance acc(String status, LocalDate due) {
            var a = new OrderAcceptance();
            a.status = status;
            a.dueDate = due;
            return a;
        }

        @Test
        void 返送期限を過ぎた未受領は督促の対象になる() {
            var overdue = acc(Codes.AccWaiting, LocalDate.now().minusDays(3));
            var inTime = acc(Codes.AccWaiting, LocalDate.now().plusDays(3));
            var received = acc(Codes.AccReceived, LocalDate.now().minusDays(3));

            assertTrue(overdue.isOverdue());
            assertEquals(3, overdue.overdueDays());
            assertFalse(inTime.isOverdue());
            assertFalse(received.isOverdue());
        }

        @Test
        void 請書の金額が発注額と違えば印が付く() {
            var gap = acc(Codes.AccReceived, null);
            gap.orderAmount = d("100000");
            gap.amountDiff = d("22000");
            var same = acc(Codes.AccReceived, null);
            same.orderAmount = d("100000");
            same.amountDiff = d("0");
            var waiting = acc(Codes.AccWaiting, null);
            waiting.amountDiff = d("22000");

            assertTrue(gap.hasAmountGap());
            assertFalse(same.hasAmountGap());
            assertFalse(waiting.hasAmountGap());
        }

        @Test
        void 期限の表示は超過日数を含む() {
            var overdue = acc(Codes.AccWaiting, LocalDate.now().minusDays(5));
            assertTrue(overdue.dueText().contains("5日超過"));

            var inTime = acc(Codes.AccWaiting, LocalDate.of(2026, 9, 30));
            if (LocalDate.now().isAfter(LocalDate.of(2026, 9, 30))) {
                // C# のテストは 2026/09/30 より前に書かれた。期限を過ぎた今は超過日数が付く
                assertTrue(inTime.dueText().startsWith("2026/09/30"));
            } else {
                assertEquals("2026/09/30", inTime.dueText());
            }

            assertEquals("", new OrderAcceptance().dueText());
        }
    }

    /*====================================================================
     * 実データベースに対する検証 (読むだけなので本番 DB を使う)
     *==================================================================*/

    @Nested
    class IndustryIntegrationTests {
        private Database db() {
            var db = TestDb.production();
            Assumptions.assumeTrue(db.testConnection() == null, "SQL Server に接続できないためスキップします。");
            return db;
        }

        private MasterService master(Database db) {
            return new MasterService(db, new AuditService(db));
        }

        @Test
        void 建設業の許可業種は29業種ある() {
            var db = db();
            var keishin = new KeishinService(db, new AuditService(db), master(db));

            assertEquals(29, keishin.listConstructionTypes().size());
        }

        @Test
        void 確定した積算の金額は計算し直しても変わらない() {
            var db = db();
            var estimate = new EstimateService(db, new AuditService(db), master(db));

            var list = estimate.search(new EstimateFilter());
            Assumptions.assumeFalse(list.isEmpty(), "積算のデータが無いためスキップします。");

            for (var head : list) {
                var e = estimate.get(head.estimateId);
                var direct = e.directCost;
                var net = e.netAmount;
                var total = e.totalAmount;

                e.recalculate(d("0.10"));

                assertDec(direct, e.directCost);
                assertDec(net, e.netAmount);
                assertDec(total, e.totalAmount);
            }
        }

        @Test
        void 積算の直接工事費は原価区分の内訳と一致する() {
            var db = db();
            var estimate = new EstimateService(db, new AuditService(db), master(db));

            var list = estimate.search(new EstimateFilter());
            Assumptions.assumeFalse(list.isEmpty(), "積算のデータが無いためスキップします。");

            for (var e : list) {
                assertDec(e.materialCost.add(e.laborCost).add(e.subconCost).add(e.machineCost).add(e.otherCost), e.directCost);
            }
        }

        @Test
        void 経審の総合評定値は重みをかけた合計になる() {
            var db = db();
            var keishin = new KeishinService(db, new AuditService(db), master(db));

            var list = keishin.listKeishin().stream().filter(k -> k.scoreP.signum() > 0).toList();
            Assumptions.assumeFalse(list.isEmpty(), "試算済みの経審が無いためスキップします。");

            for (var k : list) {
                var expected = Dec.roundHalfUp(
                        d("0.25").multiply(k.scoreX1).add(d("0.15").multiply(k.scoreX2)).add(d("0.20").multiply(k.scoreY))
                                .add(d("0.25").multiply(k.scoreZ)).add(d("0.15").multiply(k.scoreW)), 0);

                assertDec(expected, k.scoreP);
            }
        }

        @Test
        void 経審の技術職員は業種ごとに点数が積まれる() {
            var db = db();
            var keishin = new KeishinService(db, new AuditService(db), master(db));

            var head = keishin.listKeishin().stream().findFirst().orElse(null);
            Assumptions.assumeTrue(head != null, "経審のデータが無いためスキップします。");

            var k = keishin.get(head.keishinId);
            Assumptions.assumeFalse(k.engineers.isEmpty(), "技術職員の集計が無いためスキップします。");

            for (var e : k.engineers)
                assertDec(e.unitPoint.multiply(BigDecimal.valueOf(e.personCount)), e.totalPoint);

            assertDec(Dec.sum(k.engineers, e -> e.totalPoint), k.engineerPoints);
        }

        @Test
        void 請書の受領記録は発注と1対1になる() {
            var db = db();
            var acceptance = new OrderAcceptanceService(db, new AuditService(db), master(db));

            var list = acceptance.search(new AcceptanceFilter());
            Assumptions.assumeFalse(list.isEmpty(), "請書のデータが無いためスキップします。");

            var orderIds = list.stream().map(a -> a.purchaseOrderId).toList();
            assertEquals(orderIds.size(), new HashSet<>(orderIds).size());

            // まだ発注書を出していない発注には、請書の記録が無い
            var pending = acceptance.listOrdersWithoutAcceptance().stream()
                    .map(OrderAcceptanceService.PendingOrder::orderId).collect(Collectors.toSet());
            assertTrue(orderIds.stream().noneMatch(pending::contains));
        }

        @Test
        void 発注書の印刷用HTMLに必要な項目が入る() {
            var db = db();
            var acceptance = new OrderAcceptanceService(db, new AuditService(db), master(db));

            var a = acceptance.search(new AcceptanceFilter()).stream().findFirst().orElse(null);
            Assumptions.assumeTrue(a != null, "請書のデータが無いためスキップします。");

            var html = acceptance.buildOrderSheetHtml(a.purchaseOrderId);

            assertTrue(html.contains("注文書"));
            assertTrue(html.contains("注文請書"));
            assertTrue(html.contains(a.orderNo));
            assertTrue(html.contains("合計金額"));
            assertTrue(html.contains("<!DOCTYPE html>"));
        }
    }
}
