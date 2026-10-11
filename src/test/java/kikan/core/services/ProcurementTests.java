package kikan.core.services;

import kikan.core.data.AppSettings;
import kikan.core.models.Codes;
import kikan.core.models.Partner;
import kikan.core.models.PurchaseOrder;
import kikan.core.models.PurchaseOrderLine;
import kikan.core.models.Quotation;
import kikan.core.models.QuotationLine;
import kikan.core.models.User;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/** C# の ProcurementTests.cs (支払条件・見積・発注のモデル、Entra 設定) を移したもの。 */
class ProcurementTests {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    @Nested
    class PaymentTermsTests {
        private static Partner withTerms(int closing, int offset, int payDay) {
            var p = new Partner();
            p.partnerCode = "P0001";
            p.partnerName = "テスト取引先";
            p.closingDay = closing;
            p.paymentMonthOffset = offset;
            p.paymentDay = payDay;
            return p;
        }

        @Test
        void 支払条件が未設定なら翌月末になる() {
            var p = new Partner();
            p.partnerCode = "P0001";
            assertFalse(p.hasPaymentTerms());
            assertEquals(LocalDate.of(2026, 10, 31), p.calculateDueDate(LocalDate.of(2026, 9, 12)));
        }

        @Test
        void 末日締め翌月末払いは翌月末になる() {
            var p = withTerms(31, 1, 31);
            assertEquals(LocalDate.of(2026, 10, 31), p.calculateDueDate(LocalDate.of(2026, 9, 12)));
            assertEquals(LocalDate.of(2026, 10, 31), p.calculateDueDate(LocalDate.of(2026, 9, 30)));
        }

        @Test
        void 末日締め翌々月25日払いは2ヶ月後の25日になる() {
            var p = withTerms(31, 2, 25);
            assertEquals(LocalDate.of(2026, 11, 25), p.calculateDueDate(LocalDate.of(2026, 9, 12)));
        }

        @Test
        void 締日を過ぎた取引は翌月締めになる() {
            var p = withTerms(20, 1, 20);

            // 20日までは当月締め → 翌月20日払い
            assertEquals(LocalDate.of(2026, 10, 20), p.calculateDueDate(LocalDate.of(2026, 9, 20)));

            // 21日は翌月締め → 翌々月20日払い
            assertEquals(LocalDate.of(2026, 11, 20), p.calculateDueDate(LocalDate.of(2026, 9, 21)));
        }

        @Test
        void 支払日が月末を超える場合はその月の末日に丸める() {
            var p = withTerms(31, 1, 31);
            assertEquals(LocalDate.of(2026, 2, 28), p.calculateDueDate(LocalDate.of(2026, 1, 15)));
        }

        @Test
        void 締日が月末より大きくても当月締めとして扱う() {
            var p = withTerms(31, 1, 31);
            // 2月28日は2月の末日なので当月締め
            assertEquals(LocalDate.of(2026, 3, 31), p.calculateDueDate(LocalDate.of(2026, 2, 28)));
        }

        @Test
        void 支払条件の表示文言を組み立てる() {
            assertEquals("末日締 1ヶ月後末日払", withTerms(31, 1, 31).paymentTermsText());
            assertEquals("20日締 1ヶ月後20日払", withTerms(20, 1, 20).paymentTermsText());
            assertEquals("", new Partner().paymentTermsText());
        }
    }

    @Nested
    class QuotationModelTests {
        private static Quotation status(String s) {
            var q = new Quotation();
            q.status = s;
            return q;
        }

        private static Quotation valid(LocalDate v) {
            var q = new Quotation();
            q.validUntil = v;
            return q;
        }

        @Test
        void 下書きと入手済みのみ編集できる() {
            assertTrue(status(Codes.QuoDraft).isEditable());
            assertTrue(status(Codes.QuoReceived).isEditable());
            assertFalse(status(Codes.QuoAdopted).isEditable());
            assertFalse(status(Codes.QuoRejected).isEditable());
        }

        @Test
        void 有効期限は当日までは期限内とする() {
            assertFalse(valid(LocalDate.now()).isExpired());
            assertTrue(valid(LocalDate.now().plusDays(-1)).isExpired());
            assertFalse(valid(null).isExpired());
        }

        @Test
        void 期限切れは表示文言でわかる() {
            var expired = valid(LocalDate.of(2020, 1, 31));
            assertTrue(expired.validUntilText().contains("期限切れ"));

            var ok = valid(LocalDate.now().plusDays(10));
            assertFalse(ok.validUntilText().contains("期限切れ"));

            assertEquals("", new Quotation().validUntilText());
        }

        @Test
        void 数量は整数なら小数点を表示しない() {
            var a = new QuotationLine();
            a.quantity = d("2");
            a.unitName = "個";
            assertEquals("2個", a.quantityText());

            var b = new QuotationLine();
            b.quantity = d("1.5");
            b.unitName = "式";
            assertEquals("1.50式", b.quantityText());
        }

        @Test
        void 状態の表示名を返す() {
            assertEquals("下書き", Codes.quotationStatusName(Codes.QuoDraft));
            assertEquals("入手済", Codes.quotationStatusName(Codes.QuoReceived));
            assertEquals("採用", Codes.quotationStatusName(Codes.QuoAdopted));
            assertEquals("不採用", Codes.quotationStatusName(Codes.QuoRejected));
        }
    }

    @Nested
    class PurchaseOrderModelTests {
        private static PurchaseOrder status(String s) {
            var o = new PurchaseOrder();
            o.status = s;
            return o;
        }

        @Test
        void 未発注のみ編集でき発注済みのみ検収できる() {
            assertTrue(status(Codes.PoDraft).isEditable());
            assertFalse(status(Codes.PoOrdered).isEditable());
            assertFalse(status(Codes.PoReceived).isEditable());

            assertFalse(status(Codes.PoDraft).canReceive());
            assertTrue(status(Codes.PoOrdered).canReceive());
            assertFalse(status(Codes.PoReceived).canReceive());
        }

        @Test
        void 費用計上額は税抜額に控除対象外消費税を加えた額になる() {
            var line = new PurchaseOrderLine();
            line.netAmount = d("8000");
            line.deductibleTax = d("640");
            line.nonDeductibleTax = d("160");
            assertEquals(0, d("8160").compareTo(line.expenseCharge()));

            var order = new PurchaseOrder();
            order.netAmount = d("8000");
            order.nonDeductibleTax = d("160");
            assertEquals(0, d("8160").compareTo(order.expenseCharge()));
        }

        @Test
        void 状態の表示名を返す() {
            assertEquals("未発注", Codes.orderStatusName(Codes.PoDraft));
            assertEquals("発注済", Codes.orderStatusName(Codes.PoOrdered));
            assertEquals("検収済", Codes.orderStatusName(Codes.PoReceived));
            assertEquals("取消", Codes.orderStatusName(Codes.PoCanceled));
        }
    }

    @Nested
    class EntraSettingsTests {
        private static AppSettings.EntraSettings entra(boolean enabled, String tenant, String client) {
            var s = new AppSettings.EntraSettings();
            s.enabled = enabled;
            s.tenantId = tenant;
            s.clientId = client;
            return s;
        }

        @Test
        void 無効なら設定済みとみなさない() {
            var s = entra(false, "t", "c");
            assertFalse(s.isConfigured());
            assertEquals("Entra ID サインインは無効です。", s.describe());
        }

        @Test
        void テナントIDとクライアントIDが揃って初めて有効になる() {
            assertNotNull(entra(true, "", "c").describe());
            assertNotNull(entra(true, "t", "").describe());

            var ok = entra(true, "t", "c");
            assertTrue(ok.isConfigured());
            assertNull(ok.describe());
        }

        @Test
        void 既定ではパスワード認証も併用できる() {
            assertTrue(new AppSettings.EntraSettings().allowPasswordLogin);
            assertTrue(new AppSettings.EntraSettings().autoLinkByEmail);
            assertArrayEquals(new String[] {"User.Read"}, new AppSettings.EntraSettings().scopes);
        }

        @Test
        void 紐づけの復元先が両方そろって初めて有効になる() {
            var none = new AppSettings.EntraSettings();
            assertFalse(none.hasLinkTarget());

            var loginOnly = new AppSettings.EntraSettings();
            loginOnly.linkLoginId = "admin";
            assertFalse(loginOnly.hasLinkTarget());   // 相手が分からないので復元しない

            var byUpn = new AppSettings.EntraSettings();
            byUpn.linkLoginId = "admin";
            byUpn.linkUserPrincipalName = "a@example.com";
            assertTrue(byUpn.hasLinkTarget());

            var byObjectId = new AppSettings.EntraSettings();
            byObjectId.linkLoginId = "admin";
            byObjectId.linkObjectId = "0000-1111";
            assertTrue(byObjectId.hasLinkTarget());
        }

        @Test
        void 紐づけが必要な失敗はそれと分かる() {
            var plain = LoginResult.fail("ログインIDまたはパスワードが正しくありません。");
            assertFalse(plain.success);
            assertFalse(plain.needsLink);

            var link = LoginResult.linkRequired("対応する利用者が登録されていません。");
            assertFalse(link.success);
            assertTrue(link.needsLink);
        }

        @Test
        void 未設定ならEntraサービスはサインインを受け付けない() {
            var service = new EntraAuthService(new AppSettings());
            assertFalse(service.isConfigured());

            // 設定が未完了でも、パスワード認証は使える状態にしておく
            assertTrue(service.allowPasswordLogin());
        }

        @Test
        void 利用者モデルは紐づけの有無を返す() {
            assertFalse(new User().hasEntraLink());
            var blank = new User();
            blank.entraObjectId = "  ";
            assertFalse(blank.hasEntraLink());
            var linked = new User();
            linked.entraObjectId = "00000000-0000-0000-0000-000000000001";
            assertTrue(linked.hasEntraLink());
        }
    }
}
