package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.Codes;
import kikan.core.models.Feature;
import kikan.core.models.ProductCostApply;
import kikan.core.models.ProductCostCandidate;
import kikan.core.models.SalesPlanLine;
import kikan.core.models.SalesPlanNetLine;
import kikan.core.models.SalesPlanReleaseResult;
import kikan.core.models.SellThroughResult;
import kikan.core.models.SellThroughRow;
import kikan.core.models.Store;
import kikan.core.models.StoreMove;
import kikan.core.models.StoreStock;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/** C# の SpaTests.cs (製造小売の計算・業態の組み合わせ・データベース) を移したもの。 */
class SpaTests {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static void assertDec(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    /**
     * 製造小売 (SPA) の計算の検証。
     *
     * 消化率と正味所要量は、間違えても画面が壊れないぶん
     * 「それらしい数字」のまま誤った判断に使われる。
     * 意味のある値になっているかをここで押さえる。
     */
    @Nested
    class SpaCalculationTests {

        /*--- 消化率 ---*/

        @Test
        void 消化率は_売れた数を店に入れた数で割る() {
            var stock = new StoreStock();
            stock.receivedQty = d("200");
            stock.soldQty = d("130");

            assertDec("65.0", stock.sellThroughRate());
            assertDec("70", stock.remainQty());
        }

        @Test
        void 一度も入れていない商品の消化率は_ゼロ割りにせずゼロ() {
            // 0 ÷ 0 を計算させると落ちる。判断の材料が無いだけなので 0 を返す
            var stock = new StoreStock();
            stock.receivedQty = BigDecimal.ZERO;
            stock.soldQty = BigDecimal.ZERO;

            assertDec("0", stock.sellThroughRate());
        }

        @Test
        void 粗利は_売価の合計から原価の合計を引く() {
            var stock = new StoreStock();
            stock.salesAmount = d("480000");
            stock.costAmount = d("300000");

            assertDec("180000", stock.grossProfit());
            assertDec("37.5", stock.grossMarginRate());
        }

        @Test
        void 売上がゼロなら粗利率もゼロ() {
            var stock = new StoreStock();
            assertDec("0", stock.grossMarginRate());
        }

        @Test
        void 売上以外の動きの粗利は数えない() {
            // 本部から出荷しただけでは、まだ儲かっていない
            var ship = new StoreMove();
            ship.moveType = Codes.SMoveShip;
            ship.amount = d("100000");
            ship.saleAmount = null;
            var sale = new StoreMove();
            sale.moveType = Codes.SMoveSale;
            sale.amount = d("100000");
            sale.saleAmount = d("160000");

            assertDec("0", ship.grossProfit());
            assertDec("60000", sale.grossProfit());
        }

        /*--- ロットへの切り上げ ---*/

        @ParameterizedTest
        @CsvSource({
                "1, 10, 10",     // 1 個欲しくても、10 個単位でしか作れない
                "10, 10, 10",
                "11, 10, 20",
                "25, 12, 36",
        })
        void ロットの単位へ切り上げる(int quantity, int lotSize, int expected) {
            assertDec(String.valueOf(expected), SpaService.roundUpToLot(BigDecimal.valueOf(quantity), BigDecimal.valueOf(lotSize)));
        }

        @Test
        void ロットの単位が無いときは_そのままの数で作る() {
            assertDec("7", SpaService.roundUpToLot(d("7"), d("0")));
            assertDec("7", SpaService.roundUpToLot(d("7"), d("-1")));
        }

        /*--- 正味所要量の考え方 ---*/

        @Test
        void 在庫でまかなえる行は_作らない行として扱う() {
            var line = new SalesPlanNetLine();
            line.planQty = d("100");
            line.warehouseQty = d("80");
            line.storeQty = d("40");
            line.safetyStock = d("0");
            line.rawNetQty = d("-20");
            line.netQty = d("0");

            assertTrue(line.isCovered());
            assertEquals("在庫でまかなえる", line.reason());
        }

        @Test
        void 作る行の理由には_計画と在庫と安全在庫が出る() {
            var line = new SalesPlanNetLine();
            line.planQty = d("300");
            line.warehouseQty = d("50");
            line.storeQty = d("30");
            line.safetyStock = d("20");
            line.rawNetQty = d("240");
            line.netQty = d("240");

            assertFalse(line.isCovered());
            assertTrue(line.reason().contains("計画 300"));
            assertTrue(line.reason().contains("在庫 80"));
            assertTrue(line.reason().contains("安全在庫 20"));
        }

        @Test
        void 展開の結果は_作る行と飛ばす行を数える() {
            var result = new SalesPlanReleaseResult();
            for (var q : new String[] {"100", "0", "50"}) {
                var l = new SalesPlanNetLine();
                l.netQty = d(q);
                result.lines.add(l);
            }

            assertEquals(2, result.createdLineCount());
            assertEquals(1, result.skippedLineCount());
            assertDec("150", result.totalQty());
        }

        /*--- 販売計画の明細 ---*/

        private static SalesPlanLine month(String m) {
            var l = new SalesPlanLine();
            l.targetMonth = m;
            return l;
        }

        @Test
        void 対象月の完成希望日は_その月の末日になる() {
            assertEquals(LocalDate.of(2026, 2, 28), month("2026-02").dueDate());
            assertEquals(LocalDate.of(2028, 2, 29), month("2028-02").dueDate());
            assertEquals(LocalDate.of(2026, 12, 31), month("2026-12").dueDate());
        }

        @Test
        void 店舗を指定しない明細は_全店として扱う() {
            var all = new SalesPlanLine();
            all.storeCode = null;
            var one = new SalesPlanLine();
            one.storeCode = "S001";
            one.storeName = "本店";

            assertTrue(all.isAllStores());
            assertEquals("全店", all.storeLabel());
            assertFalse(one.isAllStores());
            assertEquals("本店", one.storeLabel());
        }

        /*--- 原価の引き継ぎ ---*/

        @Test
        void 引き継ぎ方法で_引き継ぎ後の原価が変わる() {
            var c = new ProductCostCandidate();
            c.standardCost = d("1000");
            c.latestUnitCost = d("1250");
            c.averageUnitCost = d("1120");

            assertDec("1250", c.newCostFor(Codes.CostMethodLatest));
            assertDec("1120", c.newCostFor(Codes.CostMethodAverage));
            assertDec("250", c.diffFor(Codes.CostMethodLatest));
            assertDec("120", c.diffFor(Codes.CostMethodAverage));
        }

        @Test
        void 引き継ぎの記録は_変化率を出す() {
            var applied = new ProductCostApply();
            applied.beforeCost = d("1000");
            applied.afterCost = d("1250");

            assertDec("250", applied.diff());
            assertDec("25.0", applied.diffRate());
        }

        @Test
        void 元の原価がゼロなら_変化率はゼロ() {
            // 新しく作った商品は標準原価が 0 のことがある。ゼロ割りにしない
            var applied = new ProductCostApply();
            applied.beforeCost = d("0");
            applied.afterCost = d("980");

            assertDec("0", applied.diffRate());
        }

        /*--- 消化率のまとめ ---*/

        private static SellThroughRow row(String label, String received, String sold) {
            var r = new SellThroughRow();
            r.label = label;
            r.receivedQty = d(received);
            r.soldQty = d(sold);
            return r;
        }

        @Test
        void 消化率が基準を下回る商品を_売れ残りとして拾う() {
            var result = new SellThroughResult();
            result.warnPercent = d("60");
            result.byProduct = new ArrayList<>(List.of(
                    row("よく売れた", "100", "90"),
                    row("売れ残り", "100", "30"),
                    row("ぎりぎり", "100", "60"),
                    row("未投入", "0", "0")));

            var slow = result.slowProducts();

            // 基準ちょうど (60%) は下回っていないので拾わない。
            // 1 つも入れていない商品は判断できないので拾わない
            assertEquals(1, slow.size());
            assertEquals("売れ残り", slow.get(0).label);
        }

        @Test
        void 消化率は_期間の外で入れたものも分母に数える() {
            /* 先月入れて今月売れた商品を、投入数だけ期間で切って数えると
               「投入 0 / 販売 229 / 消化率 4,580%」という数字が出る。
               実際に画面へ出て見つかった。分母は期末までの累計で数える。 */
            var r = row(null, "300", "229");

            assertDec("76.3", r.sellThroughRate());
            assertDec("71", r.remainQty());
            assertTrue(r.remainQty().signum() >= 0, "残りが負になるのは、分母と分子の期間が食い違っているとき");
        }

        @Test
        void 全体の消化率は_店舗の合計から出す() {
            var a = row("", "100", "80");
            a.salesAmount = d("800000");
            a.costAmount = d("500000");
            var b = row("", "100", "40");
            b.salesAmount = d("400000");
            b.costAmount = d("250000");
            var result = new SellThroughResult();
            result.byStore = new ArrayList<>(List.of(a, b));

            assertDec("200", result.totalReceived());
            assertDec("120", result.totalSold());
            assertDec("60.0", result.totalSellThrough());
            assertDec("1200000", result.totalSales());
            assertDec("450000", result.totalProfit());
            assertDec("37.5", result.totalMarginRate());
        }

        /*--- 店舗 ---*/

        @Test
        void 閉店日より後の日付は_閉店済みと判定する() {
            var store = new Store();
            store.closeDate = LocalDate.of(2026, 9, 30);

            assertFalse(store.isClosedOn(LocalDate.of(2026, 9, 30)));
            assertTrue(store.isClosedOn(LocalDate.of(2026, 10, 1)));
            var open = new Store();
            open.closeDate = null;
            assertFalse(open.isClosedOn(LocalDate.now()));
        }
    }

    /**
     * 業態の組み合わせで機能を出し分ける仕組みの検証。
     *
     * 製造小売の画面は、作る側と売る側の両方を使っている会社にだけ出す。
     * 片方だけの会社に出すと、押しても何も起きないメニューが並ぶ。
     */
    @Nested
    class BusinessTypeCombinationTests {
        private static Feature f(String businessType) {
            var f = new Feature();
            f.featureKey = "x";
            f.featureName = "x";
            f.categoryName = "x";
            f.defaultRoles = "ADMIN";
            f.businessType = businessType;
            return f;
        }

        @Test
        void 業態の指定が無い機能は_いつでも出す() {
            assertTrue(f(null).isEnabledFor(List.of(Codes.BizRetail)));
            assertTrue(f("").isEnabledFor(List.of()));
        }

        @Test
        void 業態を1つ指定した機能は_その業態を使っていれば出す() {
            var f = f(Codes.BizManufacturing);

            assertTrue(f.isEnabledFor(List.of(Codes.BizManufacturing, Codes.BizRetail)));
            assertFalse(f.isEnabledFor(List.of(Codes.BizRetail)));
        }

        @Test
        void プラスで連ねた機能は_すべての業態を使っているときだけ出す() {
            var spa = f(Codes.BizManufacturing + "+" + Codes.BizRetail);

            assertTrue(spa.isEnabledFor(List.of(Codes.BizManufacturing, Codes.BizRetail)));
            assertFalse(spa.isEnabledFor(List.of(Codes.BizManufacturing)));
            assertFalse(spa.isEnabledFor(List.of(Codes.BizRetail)));
            assertFalse(spa.isEnabledFor(List.of(Codes.BizConstruction)));
        }

        @Test
        void 連ねた業態の名前は_両方を並べて出す() {
            assertEquals("製造 + 物販", f(Codes.BizManufacturing + "+" + Codes.BizRetail).businessTypeName());
            assertEquals("共通", f(null).businessTypeName());
        }

        @Test
        void 大文字小文字は区別しない() {
            var spa = f(Codes.BizManufacturing + "+" + Codes.BizRetail);

            assertTrue(spa.isEnabledFor(List.of("manufacturing", "retail")));
        }
    }

    /** 実データベースに対する検証 (読むだけ。テスト用 DB = 本番の複製で行う)。 */
    @Nested
    class SpaDatabaseTests {
        private static Database db() {
            return TestDb.database();
        }

        private static SpaService service() {
            return new SpaService(db(), new AuditService(db()));
        }

        @Test
        void 製造小売の表が_すべて作られている() {
            Set<String> tables = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            tables.addAll(db().query("SELECT name FROM sys.tables;", r -> r.getString(0)));

            for (var t : new String[] {"m_store", "t_store_stock", "t_store_move",
                    "t_sales_plan", "t_sales_plan_line", "t_product_cost"}) {
                assertTrue(tables.contains(t), t + " がありません。db/10_spa_schema.sql を流してください。");
            }
        }

        record KeyType(String key, String type) { }

        @Test
        void 製造小売の機能は_両方の業態を求めている() {
            var rows = db().query("""

SELECT FeatureKey, BusinessType FROM dbo.m_feature WHERE FeatureKey LIKE N'spa.%';""",
                    r -> new KeyType(r.getString(0), r.isDBNull(1) ? null : r.getString(1)));

            assertEquals(3, rows.size());
            for (var row : rows) {
                assertEquals(Codes.BizManufacturing + "+" + Codes.BizRetail, row.type(),
                        row.key() + " の業態が " + row.type() + " になっています。");
            }
        }

        @Test
        void 業態の列は_連ねた指定が入る長さがある() {
            /* MANUFACTURING+RETAIL で 20 文字。
               もとの nvarchar(20) のままだと、ぎりぎり入るだけで
               業態を 3 つ連ねた機能を足した瞬間に切り捨てられる */
            var length = Conv.toInt(db().scalar("""

SELECT c.max_length / 2 FROM sys.columns c
WHERE c.object_id = OBJECT_ID('dbo.m_feature') AND c.name = N'BusinessType';"""));

            assertTrue(length >= 40, "m_feature.BusinessType が nvarchar(" + length + ") です。");
        }

        @Test
        void 設定の既定値が_読める() {
            var s = service();

            assertTrue(s.warnPercent().compareTo(BigDecimal.ZERO) >= 0 && s.warnPercent().compareTo(BigDecimal.valueOf(100)) <= 0);
            assertTrue(s.costMethod().equals(Codes.CostMethodLatest) || s.costMethod().equals(Codes.CostMethodAverage));
        }

        @Test
        void 店舗の一覧が_例外なく読める() {
            // 1 件も無くても落ちないこと (入れる前に画面を開くのが普通の順番)
            var stores = service().listStores(false);
            assertNotNull(stores);

            var stock = service().listStoreStock();
            assertNotNull(stock);
        }
    }
}
