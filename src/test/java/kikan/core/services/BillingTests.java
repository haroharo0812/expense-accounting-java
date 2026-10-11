package kikan.core.services;

import kikan.core.models.Codes;
import kikan.core.models.Invoice;
import kikan.core.models.InvoiceLine;
import kikan.core.models.Receipt;
import kikan.core.models.ReceiptDetail;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/** C# の BillingTests.cs (請求・入金のモデル) を移したもの。 */
class BillingTests {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static void assertDec(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    @Nested
    class InvoiceModelTests {
        private static Invoice issued(String amount, String received, String status) {
            var i = new Invoice();
            i.invoiceNo = "INV-202609-0001";
            i.amount = d(amount);
            i.receivedAmount = d(received);
            i.status = status;
            i.dueDate = LocalDate.now().plusDays(10);
            return i;
        }

        private static Invoice status(String s) {
            var i = new Invoice();
            i.status = s;
            return i;
        }

        @Test
        void 未発行のみ編集できる() {
            assertTrue(status(Codes.InvDraft).isEditable());
            assertFalse(status(Codes.InvIssued).isEditable());
            assertFalse(status(Codes.InvPartial).isEditable());
            assertFalse(status(Codes.InvPaid).isEditable());
        }

        @Test
        void 消込の対象になるのは発行済と一部入金のみ() {
            assertFalse(status(Codes.InvDraft).isOpen());
            assertTrue(status(Codes.InvIssued).isOpen());
            assertTrue(status(Codes.InvPartial).isOpen());
            assertFalse(status(Codes.InvPaid).isOpen());
            assertFalse(status(Codes.InvCanceled).isOpen());
        }

        @Test
        void 残額は請求額から入金済額を引いた額になる() {
            assertDec("520000", issued("1320000", "800000", Codes.InvPartial).outstandingAmount());
            assertDec("0", issued("451000", "451000", Codes.InvPaid).outstandingAmount());
        }

        @Test
        void 期日超過は未入金のものだけを対象にする() {
            var overdue = issued("100000", "0", Codes.InvIssued);
            overdue.dueDate = LocalDate.now().plusDays(-1);
            assertTrue(overdue.isOverdue());

            // 期日当日はまだ超過ではない
            var today = issued("100000", "0", Codes.InvIssued);
            today.dueDate = LocalDate.now();
            assertFalse(today.isOverdue());

            // 入金済みなら期日を過ぎていても超過にしない
            var paid = issued("100000", "100000", Codes.InvPaid);
            paid.dueDate = LocalDate.now().plusDays(-30);
            assertFalse(paid.isOverdue());
        }

        @Test
        void 請求対象期間は両方そろったときだけ表示する() {
            var inv = new Invoice();
            inv.periodFrom = LocalDate.of(2026, 8, 1);
            inv.periodTo = LocalDate.of(2026, 8, 31);
            assertEquals("2026/08/01 〜 2026/08/31", inv.periodText());

            var half = new Invoice();
            half.periodFrom = LocalDate.of(2026, 8, 1);
            assertEquals("", half.periodText());
            assertEquals("", new Invoice().periodText());
        }

        @Test
        void 状態の表示名を返す() {
            assertEquals("未発行", Codes.invoiceStatusName(Codes.InvDraft));
            assertEquals("発行済", Codes.invoiceStatusName(Codes.InvIssued));
            assertEquals("一部入金", Codes.invoiceStatusName(Codes.InvPartial));
            assertEquals("入金済", Codes.invoiceStatusName(Codes.InvPaid));
            assertEquals("取消", Codes.invoiceStatusName(Codes.InvCanceled));
        }

        @Test
        void 数量は整数なら小数点を表示しない() {
            var a = new InvoiceLine();
            a.quantity = d("12");
            a.unitName = "枚";
            assertEquals("12枚", a.quantityText());

            var b = new InvoiceLine();
            b.quantity = d("0.5");
            b.unitName = "式";
            assertEquals("0.50式", b.quantityText());
        }
    }

    @Nested
    class ReceiptModelTests {
        private static Receipt withApplied(String amount, String fee, String... applied) {
            var r = new Receipt();
            r.amount = d(amount);
            r.feeAmount = d(fee);
            var no = 1;
            for (var a : applied) {
                var det = new ReceiptDetail();
                det.invoiceId = no++;
                det.appliedAmount = d(a);
                r.details.add(det);
            }
            return r;
        }

        private static Receipt status(String s) {
            var r = new Receipt();
            r.status = s;
            return r;
        }

        @Test
        void 消し込める上限は入金額と手数料の合計になる() {
            // 先方が手数料 660 円を差し引いて 450,340 円を振り込んだ場合、消込は 451,000 円
            var r = withApplied("450340", "660", "451000");
            assertDec("451000", r.availableAmount());
            assertDec("451000", r.appliedTotal());
            assertDec("0", r.suspenseAmount());
        }

        @Test
        void 充当しきれない分は過入金になる() {
            var r = withApplied("500000", "0", "451000");
            assertDec("49000", r.suspenseAmount());
        }

        @Test
        void 一部入金では過入金にならない() {
            var r = withApplied("800000", "0", "800000");
            assertDec("0", r.suspenseAmount());
        }

        @Test
        void 複数の請求書に充当できる() {
            var r = withApplied("1000000", "0", "451000", "231000", "318000");
            assertDec("1000000", r.appliedTotal());
            assertDec("0", r.suspenseAmount());
        }

        @Test
        void 未確定のみ編集できる() {
            assertTrue(status(Codes.RcpDraft).isEditable());
            assertFalse(status(Codes.RcpConfirmed).isEditable());
            assertFalse(status(Codes.RcpCanceled).isEditable());
        }

        @Test
        void 消込明細は充当後の残額を返す() {
            var det = new ReceiptDetail();
            det.invoiceAmount = d("1320000");
            det.alreadyReceived = d("0");
            det.appliedAmount = d("800000");
            assertDec("520000", det.remainingAmount());
        }

        @Test
        void 状態の表示名を返す() {
            assertEquals("未確定", Codes.receiptStatusName(Codes.RcpDraft));
            assertEquals("確定", Codes.receiptStatusName(Codes.RcpConfirmed));
            assertEquals("取消", Codes.receiptStatusName(Codes.RcpCanceled));
        }
    }
}
