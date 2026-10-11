package kikan.core.services;

import kikan.core.data.Conv;
import kikan.core.models.Codes;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.data.Database.p;
import static kikan.core.services.G1bTestData.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 経費精算の起票 → 転記 → 債務 → 支払データ → 全銀データ → 支払確定 を、テスト用 DB で通しで確かめる。
 * 全銀データは target/zengin-java/ に残す (C# 版の出力とバイト比較するため。tools 側の手順は報告に記載)。
 */
class PaymentServiceTest {

    static final Path OutDir = Path.of("target", "zengin-java");

    private static void assertAmount(long expected, BigDecimal actual) {
        assertEquals(0, BigDecimal.valueOf(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    @Test
    void 起票から支払確定と全銀データまで通しで動く() throws Exception {
        var card = copyApprovedRequest(Codes.PayCard, BigDecimal.ZERO, null);
        var reimb = copyApprovedRequest(Codes.PayReimburse, BigDecimal.ZERO, "yamada");

        // 起票して転記
        var r = expenseJournal().journalizeMany(keiri(), List.of(card, reimb), LocalDate.of(2026, 9, 25));
        assertEquals(List.of(), r.errors());
        var posted = journal().postMany(keiri(), r.journalIds());
        assertEquals(2, posted.posted().size());

        // 債務
        var cardPayable = requestPayableId(card);
        var reimbPayable = requestPayableId(reimb);
        var open = payment().listOpenPayables(LocalDate.of(2026, 10, 31));
        assertTrue(open.stream().anyMatch(x -> x.payableId == cardPayable));
        assertTrue(open.stream().anyMatch(x -> x.payableId == reimbPayable));
        var p1 = payment().getPayable(cardPayable);
        assertEquals("カードサービス株式会社", p1.payeeName);
        assertEquals(LocalDate.of(2026, 10, 31), p1.dueDate);
        assertNotNull(p1.sourceNo);
        assertEquals("2120", p1.accountCode);
        assertEquals("未払金", p1.accountName);

        // 支払データ (同じ債務を 2 回指定しても 1 行)
        var payDate = LocalDate.of(2026, 10, 30);
        var pid = payment().createPayment(keiri(), payDate, "1120", List.of(cardPayable, reimbPayable, cardPayable), "G1b テスト支払");
        var pm = payment().getPayment(pid);
        assertEquals(Codes.PaymentDraft, pm.status);
        assertEquals(2, pm.details.size());
        assertAmount(169400, pm.totalAmount);
        assertEquals("普通預金", pm.payFromAccountName);
        assertTrue(pm.paymentNo.startsWith("PMT-202610-"), pm.paymentNo);

        // 作成中の支払データに入っている債務は、別の支払データに入れられない
        var ex = assertThrows(BusinessException.class, () -> payment().createPayment(keiri(), payDate, "1120", List.of(cardPayable)));
        assertTrue(ex.getMessage().endsWith(" は作成中の別の支払データに含まれています。"), ex.getMessage());

        // 全銀データ
        Files.createDirectories(OutDir);
        var config = master().loadConfig();
        var z = payment().exportZengin(keiri(), pid, OutDir.toAbsolutePath().toString(), config);
        assertEquals(2, z.count());
        assertAmount(169400, z.total());
        assertEquals(List.of(), z.warnings());
        var bytes = Files.readAllBytes(Path.of(z.filePath()));
        assertEquals(5 * 122, bytes.length);   // (120 バイト + CRLF) × (ヘッダ + データ 2 + トレーラ + エンド)
        var fileName = Path.of(z.filePath()).getFileName().toString();
        assertTrue(fileName.matches("FB_" + pm.paymentNo + "_\\d{14}\\.txt"), fileName);
        assertEquals(fileName, payment().getPayment(pid).fbFileName);

        // 期待値 : 設定と口座マスタから組み立てた全銀データと同じバイト列
        var h = new ZenginHeader();
        h.requestorCode = config.get("FB_REQUESTOR_CODE");
        h.requestorName = config.get("FB_REQUESTOR_NAME");
        h.transferDate = payDate;
        h.bankCode = config.get("FB_BANK_CODE");
        h.bankName = config.get("FB_BANK_NAME");
        h.branchCode = config.get("FB_BRANCH_CODE");
        h.branchName = config.get("FB_BRANCH_NAME");
        h.accountType = config.get("FB_ACCOUNT_TYPE");
        h.accountNo = config.get("FB_ACCOUNT_NO");
        var cardNo = payment().getPayable(cardPayable).payableNo;
        var reimbNo = payment().getPayable(reimbPayable).payableNo;
        var rec1 = rec("0001", "009", "1", "5555555", "ｶ)ｶｰﾄﾞｻｰﾋﾞｽ", 84700, "P0070", cardNo.replace("PAY-", "").replace("-", ""));
        var rec2 = rec("0005", "123", "1", "2000002", "ﾔﾏﾀﾞ ｲﾁﾛｳ", 84700, "EMP0000002", reimbNo.replace("PAY-", "").replace("-", ""));
        var expected = ZenginWriter.build(h, List.of(rec1, rec2)).getBytes(ZenginWriter.shiftJis());
        assertArrayEquals(expected, bytes);

        var text = new String(bytes, ZenginWriter.shiftJis());
        var lines = text.split("\r\n");
        assertEquals("1210" + "0000000000", lines[0].substring(0, 14));
        assertEquals("1030", lines[0].substring(54, 58));   // 取組日 MMdd
        assertTrue(lines[1].startsWith("20001"));
        assertEquals("8000002000000169400", lines[3].substring(0, 19));
        assertTrue(lines[4].startsWith("9"));

        Files.writeString(OutDir.resolve("payment-id.txt"), pid + "\r\n" + z.filePath() + "\r\n");

        // 支払確定 : 支払仕訳 (借) 未払金 (取引先ごと) / (貸) 普通預金 を作って転記し、債務を消し込む
        var jid = payment().confirmPayment(keiri(), pid);
        var j = journal().get(jid);
        assertEquals(Codes.JnlPosted, j.status);
        assertEquals(Codes.JnlPayment, j.journalType);
        assertEquals("PAYMENT", j.sourceType);
        assertEquals(payDate, j.journalDate);
        assertEquals("支払 " + pm.paymentNo, j.description);
        assertEquals(3, j.lines.size());
        assertEquals("P0070", j.lines.get(0).partnerCode);
        assertAmount(84700, j.lines.get(0).amount);
        assertNull(j.lines.get(1).partnerCode);
        assertEquals(Codes.Credit, j.lines.get(2).drCr);
        assertEquals("1120", j.lines.get(2).accountCode);
        assertAmount(169400, j.lines.get(2).amount);

        assertEquals(Codes.PayablePaid, payment().getPayable(cardPayable).status);
        assertEquals(Codes.PayablePaid, payment().getPayable(reimbPayable).status);
        assertEquals(Codes.ReqPaid, requestStatus(card));
        assertEquals(Codes.ReqPaid, requestStatus(reimb));
        var confirmed = payment().getPayment(pid);
        assertEquals(Codes.PaymentConfirmed, confirmed.status);
        assertEquals(j.journalNo, confirmed.journalNo);

        assertEquals("この支払データは「CONFIRMED」のため確定できません。",
                assertThrows(BusinessException.class, () -> payment().confirmPayment(keiri(), pid)).getMessage());
        assertEquals("確定済みの支払データは削除できません。仕訳の取消で対応してください。",
                assertThrows(BusinessException.class, () -> payment().deletePayment(keiri(), pid)).getMessage());
        assertTrue(payment().listPayments(payDate, payDate).stream().anyMatch(x -> x.paymentId == pid));

        // 支払済みの申請は起票を取消できない
        var un = assertThrows(BusinessException.class, () -> expenseJournal().unjournalize(keiri(), card, "x"));
        assertEquals("ステータスが「支払済」のため取消できません。支払済みの場合は支払を先に取消してください。", un.getMessage());
    }

    private static ZenginRecord rec(String bank, String branch, String type, String no, String kana, long amount, String c1, String c2) {
        var r = new ZenginRecord();
        r.bankCode = bank;
        r.bankName = "";
        r.branchCode = branch;
        r.branchName = "";
        r.accountType = type;
        r.accountNo = no;
        r.payeeName = kana;
        r.amount = BigDecimal.valueOf(amount);
        r.customerCode1 = c1;
        r.customerCode2 = c2;
        return r;
    }

    @Test
    void 口座が未登録の債務は全銀データから除外される() {
        var reqId = copyApprovedRequest(Codes.PayReimburse, BigDecimal.ZERO, "yamada");
        expenseJournal().journalize(keiri(), reqId);
        var payableId = requestPayableId(reqId);
        var pid = payment().createPayment(keiri(), LocalDate.of(2026, 10, 30), "1120", List.of(payableId));

        // 申請者の口座を消す (テスト用 DB)
        var yamada = user("yamada").userId;
        db().execute("UPDATE dbo.m_user SET BankAccountNo = NULL WHERE UserId = @Id;", p("@Id", yamada));
        try {
            var ex = assertThrows(BusinessException.class,
                    () -> payment().exportZengin(keiri(), pid, OutDir.toAbsolutePath().toString(), master().loadConfig()));
            assertEquals("振込可能な明細がありません。振込先口座の登録状況を確認してください。", ex.getMessage());
        } finally {
            db().execute("UPDATE dbo.m_user SET BankAccountNo = N'2000002' WHERE UserId = @Id;", p("@Id", yamada));
        }

        // 未確定の支払データは削除でき、債務は再び支払対象にできる
        payment().deletePayment(keiri(), pid);
        assertNull(payment().getPayment(pid));
        var again = payment().createPayment(keiri(), LocalDate.of(2026, 10, 30), "1120", List.of(payableId));
        assertTrue(again > 0);
        payment().deletePayment(keiri(), again);
    }

    @Test
    void 支払データ作成の検証() {
        assertEquals("支払対象を1件以上選択してください。",
                assertThrows(BusinessException.class, () -> payment().createPayment(keiri(), LocalDate.now(), "1120", List.of())).getMessage());
        assertEquals("債務ID 99999999 が見つかりません。",
                assertThrows(BusinessException.class, () -> payment().createPayment(keiri(), LocalDate.now(), "1120", List.of(99999999))).getMessage());
        assertEquals("支払処理を行う権限がありません。経理担当者に依頼してください。",
                assertThrows(BusinessException.class, () -> payment().createPayment(user("yamada"), LocalDate.now(), "1120", List.of(1))).getMessage());

        // 支払済の債務
        var paid = Conv.toIntOrNull(db().scalar("SELECT TOP 1 PayableId FROM dbo.t_payable WHERE Status = N'PAID';"));
        if (paid != null) {
            var ex = assertThrows(BusinessException.class, () -> payment().createPayment(keiri(), LocalDate.now(), "1120", List.of(paid)));
            assertTrue(ex.getMessage().endsWith(" は既に「支払済」です。"), ex.getMessage());
        }
    }

    @Test
    void 債務の一覧を状態と期日で絞り込める() {
        var all = payment().listPayables();
        var paid = payment().listPayables(Codes.PayablePaid, null);
        assertTrue(all.size() >= paid.size());
        assertTrue(paid.stream().allMatch(x -> Codes.PayablePaid.equals(x.status)));
        var due = LocalDate.of(2026, 9, 30);
        assertTrue(payment().listPayables(null, due).stream().allMatch(x -> !x.dueDate.isAfter(due)));
        assertTrue(payment().listPayables(null, null, Codes.PayeePartner).stream().allMatch(x -> Codes.PayeePartner.equals(x.payeeType)));
        assertTrue(payment().listOpenPayables().stream()
                .allMatch(x -> Codes.PayableOpen.equals(x.status) || Codes.PayablePartial.equals(x.status)));
    }
}
