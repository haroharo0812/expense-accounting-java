package kikan.core.services;

import kikan.TestDb;
import kikan.core.Dec;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.Codes;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.OpeningBalance;
import kikan.core.models.TaxCodes;
import kikan.core.models.TrialBalanceRow;
import kikan.core.models.User;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 月次締め → 決算確定 (損益振替 + 次年度期首残高) と、税務申告の保存・確定・解除をテスト用 DB で確かめる。
 *
 * 本番の複製には 2026 年度の仕訳があり、損益振替も済んでいるので、ここでは何も無い 2030 年度を作り、
 * 期首残高と仕訳を入れてから 1 年分の締めと決算確定を通しで行う。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ClosingServiceTest {
    private static final int FY = 2030;

    /**
     * テスト用 DB の作り直し直後は、SQL Server が並行して他の班の複製も作っていて応答が遅いことがある。
     * 最初に簡単な問い合わせが通るまで待ってから始める。
     */
    @org.junit.jupiter.api.BeforeAll
    static void warmUp() throws InterruptedException {
        for (var i = 0; i < 10; i++) {
            try {
                db().scalar("SELECT COUNT(*) FROM dbo.m_fiscal_period;");
                return;
            } catch (kikan.core.data.DbException ex) {
                Thread.sleep(5000);
            }
        }
    }

    private static Database db() {
        return TestDb.database();
    }

    private static MasterService master() {
        var db = db();
        return new MasterService(db, new AuditService(db));
    }

    private static ReportService report() {
        return new ReportService(db(), master());
    }

    private static ClosingService closing() {
        var db = db();
        return new ClosingService(db, new AuditService(db), master(), report());
    }

    private static TaxReturnService tax() {
        var db = db();
        return new TaxReturnService(db, new AuditService(db), master(), report());
    }

    private static User user(String loginId) {
        return master().listUsers(false).stream().filter(u -> u.loginId.equals(loginId)).findFirst().orElseThrow();
    }

    private static BigDecimal d(long v) {
        return BigDecimal.valueOf(v);
    }

    private static void assertAmount(long expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    private static JournalLine line(char drCr, String acc, String dept, long amount, String desc) {
        var l = new JournalLine();
        l.drCr = drCr;
        l.accountCode = acc;
        l.deptCode = dept;
        l.amount = d(amount);
        l.description = desc;
        return l;
    }

    /** 転記済みの仕訳を作る。 */
    private static int postJournal(User actor, LocalDate date, String desc, JournalLine... lines) {
        var j = new Journal();
        j.journalDate = date;
        j.description = desc;
        j.status = Codes.JnlPosted;
        j.lines.addAll(List.of(lines));
        return db().inTransaction((java.util.function.Function<kikan.core.data.DbTx, Integer>) tx -> JournalService.createInternal(tx, actor, j));
    }

    @Test
    @Order(1)
    void 会計年度を作ると12か月と決算整理期間ができる() {
        try {
            closing().createFiscalYear(user("keiri"), FY, LocalDate.of(FY, 4, 1));
        } catch (kikan.core.data.DbException ex) {
            // 混み合っていてタイムアウトしたときは 1 回だけやり直す (トランザクションなので途中までは残らない)
            closing().createFiscalYear(user("keiri"), FY, LocalDate.of(FY, 4, 1));
        }

        var year = master().getFiscalYear(FY);
        assertNotNull(year);
        assertEquals(LocalDate.of(FY + 1, 3, 31), year.endDate);
        var periods = master().listPeriods(FY);
        assertEquals(13, periods.size());
        assertEquals(LocalDate.of(FY, 4, 30), periods.get(0).endDate);
        assertEquals(LocalDate.of(FY + 1, 2, 28), periods.get(10).endDate);   // 2031 年 2 月は 28 日
        assertEquals(LocalDate.of(FY + 1, 3, 31), periods.get(12).startDate);
        assertEquals(13, periods.get(12).periodNo);

        // 2 回目はなにもしない
        closing().createFiscalYear(user("keiri"), FY, LocalDate.of(FY, 4, 1));
        assertEquals(13, master().listPeriods(FY).size());
    }

    @Test
    @Order(2)
    void 期首残高は貸借が一致しないと登録できない() {
        var cash = new OpeningBalance();
        cash.accountCode = "1110";
        cash.debitAmount = d(1_000_000);
        var re = new OpeningBalance();
        re.accountCode = "3310";
        re.creditAmount = d(999_999);

        var ex = assertThrows(BusinessException.class, () -> closing().saveOpeningBalances(user("keiri"), FY, List.of(cash, re)));
        assertEquals("期首残高の貸借が一致していません (借方 1,000,000 円 / 貸方 999,999 円)。", ex.getMessage());

        re.creditAmount = d(1_000_000);
        re.deptCode = "";
        closing().saveOpeningBalances(user("keiri"), FY, List.of(cash, re));

        var saved = closing().getOpeningBalances(FY);
        assertEquals(2, saved.size());
        assertEquals("1110", saved.get(0).accountCode);
        assertEquals("現金", saved.get(0).accountName);
        assertEquals(Codes.DeptCommon, saved.get(1).deptCode);   // 空は全社共通にする
    }

    @Test
    @Order(3)
    void 仕訳を入れると試算表と損益計算書に反映される() {
        var keiri = user("keiri");
        postJournal(keiri, LocalDate.of(FY, 5, 10), "売上 (現金)",
                line(Codes.Debit, "1110", Codes.DeptCommon, 500_000, "入金"),
                line(Codes.Credit, "4120", "D100", 500_000, "売上"));
        postJournal(keiri, LocalDate.of(FY, 6, 15), "消耗品の購入",
                line(Codes.Debit, "6250", "D100", 200_000, "消耗品"),
                line(Codes.Credit, "1110", Codes.DeptCommon, 200_000, "支払"));

        var tb = report().getTrialBalance(FY, 1, 13);
        assertAmount(Dec.sum(tb, TrialBalanceRow::totalDebit).longValue(), Dec.sum(tb, TrialBalanceRow::totalCredit));
        var cash = tb.stream().filter(r -> r.accountCode.equals("1110")).findFirst().orElseThrow();
        assertAmount(1_000_000, cash.openingDebit);
        assertAmount(500_000, cash.periodDebit);
        assertAmount(200_000, cash.periodCredit);
        assertAmount(1_300_000, cash.balanceDebit());

        // 6 月だけの試算表 : 5 月の仕訳は期首側に入る
        var june = report().getTrialBalance(FY, 3, 3);
        var cashJune = june.stream().filter(r -> r.accountCode.equals("1110")).findFirst().orElseThrow();
        assertAmount(1_500_000, cashJune.openingDebit);
        assertAmount(200_000, cashJune.periodCredit);

        assertAmount(300_000, report().getNetIncome(FY, 13));
        var pl = report().getProfitAndLoss(FY, 13);
        assertAmount(500_000, pl.stream().filter(r -> r.label.equals("売上総利益")).findFirst().orElseThrow().amount);
        assertAmount(300_000, pl.stream().filter(r -> r.label.equals("営業利益")).findFirst().orElseThrow().amount);
        assertAmount(300_000, pl.get(pl.size() - 1).amount);

        var bs = report().getBalanceSheet(FY, 13);
        assertAmount(1_300_000, bs.stream().filter(r -> r.label.equals("資産合計")).findFirst().orElseThrow().amount);
        assertAmount(1_300_000, bs.stream().filter(r -> r.label.equals("負債・純資産合計")).findFirst().orElseThrow().amount);

        // 部門で絞ると、期首残高 (全社共通) は入らない
        assertAmount(300_000, report().getNetIncome(FY, 13, "D100"));

        // 総勘定元帳 : 前期繰越 → 5/10 入金 → 6/15 支払
        var ledger = report().getLedger(FY, "1110", 1, 12);
        assertEquals(3, ledger.size());
        assertEquals("前期繰越", ledger.get(0).description);
        assertAmount(1_000_000, ledger.get(0).debitAmount);
        assertEquals("売上高", ledger.get(1).counterAccount);
        assertAmount(1_500_000, ledger.get(1).runningBalance);
        assertEquals("消耗品費", ledger.get(2).counterAccount);
        assertAmount(1_300_000, ledger.get(2).displayBalance);

        // 貸方科目の元帳は符号を反転して表示する
        var sales = report().getLedger(FY, "4120", 1, 12);
        assertAmount(-500_000, sales.get(1).runningBalance);
        assertAmount(500_000, sales.get(1).displayBalance);

        var ex = assertThrows(BusinessException.class, () -> report().getLedger(FY, "XXXX", 1, 12));
        assertEquals("勘定科目 'XXXX' が見つかりません。", ex.getMessage());

        var byDept = report().getSubLedgerByDept(FY, 1, 13, "4120");
        assertEquals(1, byDept.size());
        assertEquals("D100", byDept.get(0).keyCode);
    }

    @Test
    @Order(4)
    void 前の月が開いていると月次締めできない() {
        var checks = closing().checkMonthlyClosing(FY, 3);
        var blocking = checks.stream().filter(c -> c.isBlocking).toList();
        assertEquals(1, blocking.size());
        assertEquals("前月以前の締め", blocking.get(0).title);
        assertEquals("先に第1・2期間を締めてください。", blocking.get(0).detail);
        assertEquals("要対応", blocking.get(0).level());

        var last = checks.get(checks.size() - 1);
        assertEquals("貸借一致", last.title);
        assertEquals("確認", last.level());

        var ex = assertThrows(BusinessException.class, () -> closing().closeMonthly(user("keiri"), FY, 3));
        assertEquals("月次締めができません。\n\n・前月以前の締め : 先に第1・2期間を締めてください。", ex.getMessage());

        assertEquals("会計期間", closing().checkMonthlyClosing(FY, 14).get(0).title);
    }

    @Test
    @Order(5)
    void 経理担当者以外は締められない() {
        var ex = assertThrows(BusinessException.class, () -> closing().closeMonthly(user("yamada"), FY, 1));
        assertEquals("締め処理を実行する権限がありません。経理担当者に依頼してください。", ex.getMessage());
    }

    @Test
    @Order(6)
    void 月次締めは順に締めて新しい期間から解除する() {
        var keiri = user("keiri");
        for (var p = 1; p <= 12; p++) closing().closeMonthly(keiri, FY, p);

        var periods = master().listPeriods(FY);
        for (var p : periods) {
            if (p.periodNo <= 12) {
                assertTrue(p.isClosed(), "第" + p.periodNo + "期間");
                assertNotNull(p.closedAt);
                assertEquals(keiri.userId, p.closedByUserId);
            } else {
                assertFalse(p.isClosed());   // 決算整理期間は開いたまま
            }
        }

        // 締めた期間には仕訳を入れられない
        assertThrows(BusinessException.class, () -> postJournal(keiri, LocalDate.of(FY, 7, 1), "締め後",
                line(Codes.Debit, "6250", "D100", 1_000, ""), line(Codes.Credit, "1110", Codes.DeptCommon, 1_000, "")));

        // 再度締めようとすると「既に締め済み」
        assertTrue(closing().checkMonthlyClosing(FY, 5).stream().anyMatch(c -> c.isBlocking && c.detail.endsWith("は既に締め済みです。")));

        var ex = assertThrows(BusinessException.class, () -> closing().reopenMonthly(keiri, FY, 10, "訂正"));
        assertEquals("第11・12期間が締め済みです。新しい期間から順に解除してください。", ex.getMessage());

        ex = assertThrows(BusinessException.class, () -> closing().reopenMonthly(keiri, FY, 12, "  "));
        assertEquals("締め解除の理由を入力してください。", ex.getMessage());

        closing().reopenMonthly(keiri, FY, 12, "テストで解除");
        assertFalse(master().getPeriod(FY, 12).isClosed());
        var log = Conv.asString(db().scalar(
                "SELECT TOP 1 Detail FROM dbo.t_audit_log WHERE EventType = N'PERIOD_REOPENED' AND TargetId = @T ORDER BY LogId DESC;",
                p("@T", FY + "-12")));
        assertEquals("テストで解除", log);

        closing().closeMonthly(keiri, FY, 12);
        assertTrue(master().getPeriod(FY, 12).isClosed());
    }

    @Test
    @Order(7)
    void 決算前チェックは当期純利益と次年度の作成を案内する() {
        var checks = closing().checkYearClosing(FY);
        assertEquals(List.of(), checks.stream().filter(c -> c.isBlocking).map(c -> c.title + ":" + c.detail).toList());
        assertEquals(2, checks.size());
        assertEquals("当期純利益", checks.get(0).title);
        assertEquals("300,000 円 (利益) を繰越利益剰余金へ振り替えます。", checks.get(0).detail);
        assertEquals("次年度", checks.get(1).title);
        assertEquals((FY + 1) + "年度は未作成です。決算確定時に自動作成します。", checks.get(1).detail);

        var ex = assertThrows(BusinessException.class, () -> closing().closeFiscalYear(user("yamada"), FY));
        assertEquals("締め処理を実行する権限がありません。経理担当者に依頼してください。", ex.getMessage());
    }

    private record LineKey(char drCr, String acc, BigDecimal amount, String desc) { }

    @Test
    @Order(8)
    void 決算確定で損益振替と次年度の期首残高ができる() {
        var keiri = user("keiri");
        var result = closing().closeFiscalYear(keiri, FY);
        assertEquals(FY + 1, result.nextFiscalYear());

        /*--- 1. 損益振替仕訳 ---*/
        var j = db().queryFirst("SELECT JournalType, Status, FiscalYear, PeriodNo, JournalDate, Description, TotalDebit, TotalCredit, SourceType, SourceId "
                        + "FROM dbo.t_journal WHERE JournalId = @Id;",
                r -> new Object[] {r.getString(0), r.getString(1), r.getInt(2), r.getInt(3), r.getDate(4), r.getString(5),
                        r.getDecimal(6), r.getDecimal(7), r.getString(8), r.getInt(9)},
                p("@Id", result.transferJournalId()));
        assertEquals(Codes.JnlTransfer, j[0]);
        assertEquals(Codes.JnlPosted, j[1]);
        assertEquals(FY, j[2]);
        assertEquals(13, j[3]);
        assertEquals(LocalDate.of(FY + 1, 3, 31), j[4]);
        assertEquals(FY + "年度 損益振替", j[5]);
        assertAmount(1_000_000, (BigDecimal) j[6]);
        assertAmount(1_000_000, (BigDecimal) j[7]);
        assertEquals("CLOSING", j[8]);
        assertEquals(FY, j[9]);

        var lines = db().query("SELECT DrCr, AccountCode, Amount, Description, DeptCode FROM dbo.t_journal_line WHERE JournalId = @Id ORDER BY [LineNo];",
                r -> new LineKey(r.getChar(0), r.getString(1), r.getDecimal(2), r.getString(3) + "/" + r.getString(4)),
                p("@Id", result.transferJournalId()));
        assertEquals(List.of(
                "D:4120:500000:売上高 損益振替/*",
                "C:6250:200000:消耗品費 損益振替/*",
                "C:9990:500000:収益 → 損益/*",
                "D:9990:200000:費用 → 損益/*",
                "D:9990:300000:当期純利益 振替/*",
                "C:3310:300000:当期純利益 繰越利益剰余金へ/*"),
                lines.stream().map(l -> l.drCr() + ":" + l.acc() + ":" + l.amount().stripTrailingZeros().toPlainString() + ":" + l.desc()).toList());

        /*--- 2. 次年度と期首残高 ---*/
        var next = master().getFiscalYear(FY + 1);
        assertNotNull(next);
        assertEquals(LocalDate.of(FY + 1, 4, 1), next.startDate);
        assertEquals(13, master().listPeriods(FY + 1).size());

        var ob = closing().getOpeningBalances(FY + 1);
        assertEquals(List.of("1110:*:1300000:0", "3310:*:0:1300000"),
                ob.stream().map(o -> o.accountCode + ":" + o.deptCode + ":" + o.debitAmount.stripTrailingZeros().toPlainString()
                        + ":" + o.creditAmount.stripTrailingZeros().toPlainString()).toList());

        /*--- 3. 年度・期間のクローズと現在の会計年度 ---*/
        assertTrue(master().getFiscalYear(FY).isClosed());
        assertTrue(master().listPeriods(FY).stream().allMatch(pp -> pp.isClosed()));
        assertEquals(String.valueOf(FY + 1), master().loadConfig().get(Codes.CfgCurrentFiscalYear));
        var audit = Conv.asString(db().scalar(
                "SELECT TOP 1 Detail FROM dbo.t_audit_log WHERE EventType = N'YEAR_CLOSED' AND TargetId = @T ORDER BY LogId DESC;",
                p("@T", String.valueOf(FY))));
        assertEquals("当期純利益 300,000円 / 繰越 2件 / 振替仕訳ID " + result.transferJournalId(), audit);

        /*--- 帳票 : 損益振替は損益計算書・貸借対照表から除外され、試算表は含める指定で反映される ---*/
        assertAmount(300_000, report().getNetIncome(FY, 13));
        var withTransfer = report().getTrialBalance(FY, 1, 13, null, true);
        var sales = withTransfer.stream().filter(r -> r.accountCode.equals("4120")).findFirst().orElseThrow();
        assertAmount(0, sales.rawBalance());
        var retained = withTransfer.stream().filter(r -> r.accountCode.equals("3310")).findFirst().orElseThrow();
        assertAmount(-1_300_000, retained.rawBalance());

        // 次年度の貸借対照表は期首残高から作られる
        var bsNext = report().getBalanceSheet(FY + 1, 1);
        assertAmount(1_300_000, bsNext.stream().filter(r -> r.label.equals("資産合計")).findFirst().orElseThrow().amount);
        assertAmount(1_300_000, bsNext.stream().filter(r -> r.label.equals("負債・純資産合計")).findFirst().orElseThrow().amount);
    }

    @Test
    @Order(9)
    void 決算確定は二度できず締め解除もできない() {
        var keiri = user("keiri");
        var checks = closing().checkYearClosing(FY).stream().filter(c -> c.isBlocking).map(c -> c.title).toList();
        assertEquals(List.of("会計年度", "損益振替"), checks);

        var ex = assertThrows(BusinessException.class, () -> closing().closeFiscalYear(keiri, FY));
        assertTrue(ex.getMessage().startsWith("決算確定ができません。\n\n・会計年度 : " + FY + "年度は既に決算確定済みです。"));

        ex = assertThrows(BusinessException.class, () -> closing().reopenMonthly(keiri, FY, 12, "訂正"));
        assertEquals(FY + "年度は決算確定済みのため、締め解除できません。", ex.getMessage());

        assertTrue(closing().checkMonthlyClosing(FY, 1).stream().anyMatch(c -> c.title.equals("会計年度")));

        var opening = new OpeningBalance();
        opening.accountCode = "1110";
        ex = assertThrows(BusinessException.class, () -> closing().saveOpeningBalances(keiri, FY, List.of(opening)));
        assertEquals(FY + "年度は決算確定済みのため変更できません。", ex.getMessage());

        // 無い年度
        var next = closing().checkYearClosing(FY + 50);
        assertEquals((FY + 50) + "年度が存在しません。", next.get(0).detail);
    }

    /*================================================================
     * 税務申告の保存・確定・解除
     *==============================================================*/

    @Test
    @Order(10)
    void 消費税申告書を試算保存して確定し解除できる() {
        var keiri = user("keiri");
        var calc = tax().calculateConsumptionTax(2026);
        assertEquals(TaxCodes.MethodGeneral, calc.method);

        var ex = assertThrows(BusinessException.class, () -> tax().saveConsumptionTaxReturn(user("yamada"), calc, false, null));
        assertEquals("税務申告を操作する権限がありません。経理担当者に依頼してください。", ex.getMessage());

        var id = tax().saveConsumptionTaxReturn(keiri, calc, false, "試算メモ");
        var saved = tax().getReturn(2026, TaxCodes.ReturnConsumption);
        assertEquals(id, saved.taxReturnId);
        assertEquals(TaxCodes.ReturnDraft, saved.status);
        assertEquals("試算メモ", saved.remarks);
        assertEquals(calc.lines.size(), saved.lines.size());
        assertAmount(calc.totalTaxDue.longValue(), saved.totalTax);
        assertEquals(calc.lines.get(0).itemName, saved.lines.get(0).itemName);
        assertEquals(1, saved.lines.get(0).lineNo);

        // 確定 (同じ申告を上書き)
        var id2 = tax().saveConsumptionTaxReturn(keiri, calc, true, null);
        assertEquals(id, id2);
        saved = tax().getReturn(2026, TaxCodes.ReturnConsumption);
        assertTrue(saved.isFixed());
        assertNotNull(saved.fixedAt);
        assertEquals(keiri.userName, saved.fixedByName);

        ex = assertThrows(BusinessException.class, () -> tax().saveConsumptionTaxReturn(keiri, calc, false, null));
        assertEquals("確定済みの申告書です。作り直す場合は先に確定を解除してください。", ex.getMessage());

        ex = assertThrows(BusinessException.class, () -> tax().unfixReturn(keiri, 2026, TaxCodes.ReturnConsumption, " "));
        assertEquals("確定を解除する理由を入力してください。", ex.getMessage());

        tax().unfixReturn(keiri, 2026, TaxCodes.ReturnConsumption, " 金額の訂正 ");
        saved = tax().getReturn(2026, TaxCodes.ReturnConsumption);
        assertFalse(saved.isFixed());
        assertNull(saved.fixedAt);
        assertTrue(saved.remarks.endsWith("確定解除 : 金額の訂正"), saved.remarks);

        ex = assertThrows(BusinessException.class, () -> tax().unfixReturn(keiri, 2026, TaxCodes.ReturnConsumption, "再度"));
        assertEquals("確定済みの申告書が見つかりません。", ex.getMessage());

        assertTrue(tax().listReturns(2026).stream().anyMatch(r -> r.taxReturnId == id));
    }

    @Test
    @Order(11)
    void 法人税の加算減算を保存すると所得金額と税額に反映される() {
        var keiri = user("keiri");
        var before = tax().calculateCorporateTax(2026);
        var items = tax().listAdjustItems();
        var add = items.stream().filter(i -> TaxCodes.AdjustAdd.equals(i.adjustType)).findFirst().orElseThrow();
        var sub = items.stream().filter(i -> TaxCodes.AdjustSubtract.equals(i.adjustType)).findFirst().orElseThrow();

        tax().saveAdjustments(keiri, 2026, List.of(
                new TaxReturnService.AdjustValue(add.adjustItemCode, d(1_000_000)),
                new TaxReturnService.AdjustValue(sub.adjustItemCode, d(250_000))));

        var adj = tax().getAdjustments(2026);
        assertAmount(1_000_000, adj.get(add.adjustItemCode.toLowerCase()));   // 大文字小文字を区別しない
        var after = tax().calculateCorporateTax(2026);
        assertAmount(1_000_000, after.totalAdditions);
        assertAmount(250_000, after.totalSubtractions);
        assertAmount(before.netIncome.longValue() + 750_000, after.taxableIncome);

        // 中小法人 : 800 万円以下 15%、超える部分 23.2%、地方法人税 10.3%
        var rounded = after.taxableIncome.longValue() / 1000 * 1000;
        assertAmount(rounded, after.roundedIncome);
        var low = Math.min(rounded, 8_000_000L);
        var lowTax = low * 15 / 100;
        var highTax = new BigDecimal(rounded - low).multiply(new BigDecimal("23.2")).divide(d(100)).longValue();
        assertAmount((lowTax + highTax) / 100 * 100, after.corporateTax);
        assertAmount(new BigDecimal(after.corporateTax.longValue()).multiply(new BigDecimal("10.3")).divide(d(100)).longValue() / 100 * 100,
                after.localCorporateTax);

        // 0 を保存すると行が消える
        tax().saveAdjustments(keiri, 2026, List.of(new TaxReturnService.AdjustValue(sub.adjustItemCode, BigDecimal.ZERO)));
        assertFalse(tax().getAdjustments(2026).containsKey(sub.adjustItemCode));

        var id = tax().saveCorporateTaxReturn(keiri, tax().calculateCorporateTax(2026), true, null);
        var saved = tax().getReturn(2026, TaxCodes.ReturnCorporate);
        assertEquals(id, saved.taxReturnId);
        assertTrue(saved.isFixed());
        assertEquals("SCHEDULE4", saved.lines.get(0).category);
        assertEquals("TAX", saved.lines.get(saved.lines.size() - 1).category);
    }
}

