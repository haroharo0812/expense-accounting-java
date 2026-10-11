package kikan.core.services;

import kikan.core.models.Codes;
import kikan.core.models.Invoice;
import kikan.core.models.Product;
import kikan.core.models.ProductComponent;
import kikan.core.models.ProductCostBreakdown;
import kikan.core.models.ProductSupplier;
import kikan.core.models.SalesProfitRow;
import kikan.core.models.SalesQuotation;
import kikan.core.models.SalesQuotationLine;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** C# の ProductTests.cs (商品・原価内訳・販売見積・粗利対比・請求の原価のモデル) を移したもの。 */
class ProductTests {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    /** decimal の比較 (桁数の違いは無視する。C# の Assert.Equal(decimal, decimal) と同じ)。 */
    private static void assertDec(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    @Nested
    class ProductModelTests {
        private static Product single(String price, String cost) {
            var p = new Product();
            p.productCode = "A1";
            p.productName = "単品";
            p.productType = Codes.ProductSingle;
            p.standardPrice = d(price);
            p.standardCost = d(cost);
            return p;
        }

        private static ProductSupplier supplier(String code, int priority, String price, boolean primary) {
            var s = new ProductSupplier();
            s.partnerCode = code;
            s.priority = priority;
            s.purchasePrice = d(price);
            s.isPrimary = primary;
            return s;
        }

        @Test
        void 標準の粗利と粗利率を求める() {
            var p = single("88000", "62000");

            assertDec("26000", p.standardMargin());
            assertDec("29.5", p.standardMarginRate());   // 26,000 / 88,000 = 29.54..%
        }

        @Test
        void 売価が0なら粗利率は0にする() {
            assertDec("0", single("0", "1000").standardMarginRate());
        }

        @Test
        void セット品と加工品は構成を持つ種別として扱う() {
            var a = new Product();
            a.productType = Codes.ProductSingle;
            var b = new Product();
            b.productType = Codes.ProductSet;
            var c = new Product();
            c.productType = Codes.ProductProcessed;
            assertFalse(a.isComposite());
            assertTrue(b.isComposite());
            assertTrue(c.isComposite());
        }

        @Test
        void 既定の仕入先は明示指定を優先し次に優先順位で決まる() {
            var p = single("100", "50");
            p.suppliers.addAll(List.of(
                    supplier("P1", 1, "60", false),
                    supplier("P2", 5, "50", true)));

            assertEquals("P2", p.primarySupplier().partnerCode);
        }

        @Test
        void 既定が未指定なら優先順位の高いものを使う() {
            var p = single("100", "50");
            p.suppliers.addAll(List.of(
                    supplier("P1", 9, "40", false),
                    supplier("P2", 2, "50", false)));

            assertEquals("P2", p.primarySupplier().partnerCode);
        }

        @Test
        void 無効な仕入先は既定の候補にしない() {
            var p = single("100", "50");
            var s = supplier("P1", 1, "0", true);
            s.isActive = false;
            p.suppliers.add(s);

            assertNull(p.primarySupplier());
        }

        @Test
        void 種別の表示名を返す() {
            assertEquals("単品", Codes.productTypeName(Codes.ProductSingle));
            assertEquals("セット品", Codes.productTypeName(Codes.ProductSet));
            assertEquals("加工品", Codes.productTypeName(Codes.ProductProcessed));
        }
    }

    @Nested
    class ProductCostBreakdownTests {
        @Test
        void 単品の原価は登録した標準原価をそのまま使う() {
            var b = new ProductCostBreakdown();
            b.productType = Codes.ProductSingle;
            b.ownCost = d("62000");
            b.componentCost = d("99999");   // 単品では使わない
            b.processingCost = d("5000");

            assertDec("62000", b.totalCost());
        }

        @Test
        void セット品の原価は構成品の合計に加工費を足す() {
            var b = new ProductCostBreakdown();
            b.productType = Codes.ProductSet;
            b.ownCost = d("1");              // セット品では使わない
            b.componentCost = d("74650");
            b.processingCost = d("6600");

            assertDec("81250", b.totalCost());
        }

        @Test
        void 構成品の金額は数量かける単位原価() {
            var c = new ProductComponent();
            c.quantity = d("2.5");
            c.unitCost = d("7700");
            assertDec("19250", c.amount());
        }
    }

    @Nested
    class SalesQuotationModelTests {
        private static SalesQuotationLine line(String net, String costNet) {
            var l = new SalesQuotationLine();
            l.itemName = "商品";
            l.quantity = BigDecimal.ONE;
            l.netAmount = d(net);
            l.costNetAmount = d(costNet);
            return l;
        }

        private static SalesQuotation withStatus(String status) {
            var q = new SalesQuotation();
            q.status = status;
            return q;
        }

        @Test
        void 明細の粗利は税抜どうしの差になる() {
            var l = line("100000", "70000");

            assertDec("30000", l.grossProfit());
            assertDec("30", l.marginRate());
        }

        @Test
        void 逆ざやの明細は粗利が負になる() {
            var l = line("50000", "60000");

            assertDec("-10000", l.grossProfit());
            assertDec("-20", l.marginRate());
        }

        @Test
        void 編集できるのは作成中と提出済だけ() {
            assertTrue(withStatus(Codes.SqDraft).isEditable());
            assertTrue(withStatus(Codes.SqSubmitted).isEditable());
            assertFalse(withStatus(Codes.SqAccepted).isEditable());
            assertFalse(withStatus(Codes.SqLost).isEditable());
            assertFalse(withStatus(Codes.SqCanceled).isEditable());
        }

        @Test
        void 期限切れの判定は結果が出ていない見積だけが対象() {
            var expired = withStatus(Codes.SqSubmitted);
            expired.expiryDate = LocalDate.now().plusDays(-1);
            var accepted = withStatus(Codes.SqAccepted);
            accepted.expiryDate = LocalDate.now().plusDays(-1);

            assertTrue(expired.isExpired());
            assertFalse(accepted.isExpired());   // 受注済みなら期限切れとは呼ばない
        }

        @Test
        void 発注は明細の仕入先ごとに分かれる() {
            var q = new SalesQuotation();
            for (var code : new String[] {"P0010", "P0020", "P0010", null}) {
                var l = new SalesQuotationLine();
                l.supplierPartnerCode = code;
                q.lines.add(l);
            }

            assertEquals(List.of("P0010", "P0020"), q.supplierCodes());
        }

        @Test
        void 見積全体の粗利率は税抜売上に対する割合() {
            var q = new SalesQuotation();
            q.netAmount = d("1966000");
            q.grossProfit = d("612272");
            assertDec("31.1", q.marginRate());
        }

        @Test
        void 状態の表示名を返す() {
            assertEquals("作成中", Codes.salesQuoteStatusName(Codes.SqDraft));
            assertEquals("提出済", Codes.salesQuoteStatusName(Codes.SqSubmitted));
            assertEquals("受注", Codes.salesQuoteStatusName(Codes.SqAccepted));
            assertEquals("失注", Codes.salesQuoteStatusName(Codes.SqLost));
        }
    }

    @Nested
    class SalesProfitRowTests {
        private static SalesProfitRow row(String planSales, String planCost,
                                          String actualSales, String actualCost, int invoices, int orders) {
            var r = new SalesProfitRow();
            r.planSalesNet = d(planSales);
            r.planCostNet = d(planCost);
            r.planGrossProfit = d(planSales).subtract(d(planCost));
            r.actualSalesNet = d(actualSales);
            r.actualCostNet = d(actualCost);
            r.actualGrossProfit = d(actualSales).subtract(d(actualCost));
            r.invoiceCount = invoices;
            r.orderCount = orders;
            return r;
        }

        @Test
        void 予定より原価が安く済めば差異はプラスになる() {
            var r = row("1966000", "1353728", "1966000", "1341728", 1, 2);

            assertDec("612272", r.planGrossProfit);
            assertDec("624272", r.actualGrossProfit);
            assertDec("12000", r.profitDifference());
            assertTrue(r.hasActual());
        }

        @Test
        void 請求も発注もなければ実績なしとして扱う() {
            var r = row("492000", "372182", "0", "0", 0, 0);

            assertFalse(r.hasActual());
            assertDec("0", r.actualMarginRate());
        }

        @Test
        void 粗利率は予定と実績のそれぞれで計算する() {
            var r = row("1000000", "700000", "1000000", "650000", 1, 1);

            assertDec("30", r.planMarginRate());
            assertDec("35", r.actualMarginRate());
        }
    }

    @Nested
    class InvoiceCostTests {
        @Test
        void 請求書は原価を持つと粗利率を出せる() {
            var inv = new Invoice();
            inv.netAmount = d("200000");
            inv.costAmount = d("154000");
            inv.costNetAmount = d("140000");
            inv.grossProfit = inv.netAmount.subtract(inv.costNetAmount);

            assertTrue(inv.hasCost());
            assertDec("60000", inv.grossProfit);
            assertDec("30", inv.marginRate());
        }

        @Test
        void 原価のない請求書は物販扱いにしない() {
            var inv = new Invoice();
            inv.netAmount = d("200000");

            assertFalse(inv.hasCost());
            assertDec("0", inv.marginRate());
        }
    }
}
