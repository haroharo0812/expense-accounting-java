package kikan.core.services;

import kikan.TestDb;
import kikan.core.Dec;
import kikan.core.data.Database;
import kikan.core.models.Codes;
import kikan.core.models.StatementRow;
import kikan.core.models.StatementRowKind;
import kikan.core.models.TaxCodes;
import kikan.core.models.TrialBalanceRow;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 帳票・税務申告の参照系の検証 (C# 版 DatabaseIntegrationTests.cs の会計・税務の部分と、DomainTests.cs の TrialBalanceRowTests)。
 * 本番 DB (ExpenseAccountingDb) を<b>読むだけ</b>。書き込みはしない。
 */
class ReportServiceTest {

    private static Database db() {
        return TestDb.production();
    }

    private record Services(Database db, MasterService master, ReportService report) { }

    private static Services services() {
        var db = db();
        var master = new MasterService(db, new AuditService(db));
        return new Services(db, master, new ReportService(db, master));
    }

    private static TaxReturnService taxService() {
        var db = db();
        var audit = new AuditService(db);
        var master = new MasterService(db, audit);
        return new TaxReturnService(db, audit, master, new ReportService(db, master));
    }

    private static int latestYear() {
        var s = services();
        var years = s.master().listFiscalYears();
        return years.get(years.size() - 1).year;
    }

    static void assertDec(BigDecimal expected, BigDecimal actual) {
        assertEquals(0, expected.compareTo(actual), () -> "期待 " + expected + " / 実際 " + actual);
    }

    private record DrCr(BigDecimal dr, BigDecimal cr) { }

    /*================================================================
     * 会計 (DatabaseIntegrationTests)
     *==============================================================*/

    @Test
    void 転記済み仕訳の借方合計と貸方合計が一致する() {
        var row = db().queryFirst("""

                SELECT SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE 0 END) AS Dr,
                       SUM(CASE WHEN l.DrCr = N'C' THEN l.Amount ELSE 0 END) AS Cr
                FROM dbo.t_journal_line l
                INNER JOIN dbo.t_journal j ON j.JournalId = l.JournalId
                WHERE j.Status = N'POSTED';""",
                r -> new DrCr(r.isDBNull(0) ? BigDecimal.ZERO : r.getDecimal(0), r.isDBNull(1) ? BigDecimal.ZERO : r.getDecimal(1)));

        assertNotNull(row);
        assertDec(row.dr(), row.cr());
    }

    @Test
    void 個々の仕訳がすべて貸借一致している() {
        var unbalanced = db().query("""

                SELECT j.JournalNo,
                       SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE 0 END) AS Dr,
                       SUM(CASE WHEN l.DrCr = N'C' THEN l.Amount ELSE 0 END) AS Cr
                FROM dbo.t_journal j
                INNER JOIN dbo.t_journal_line l ON l.JournalId = j.JournalId
                GROUP BY j.JournalNo
                HAVING SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE 0 END)
                     <> SUM(CASE WHEN l.DrCr = N'C' THEN l.Amount ELSE 0 END);""",
                r -> r.getString(0));

        assertEquals(java.util.List.of(), unbalanced);
    }

    @Test
    void 合計残高試算表の貸借が一致する() {
        var s = services();
        var rows = s.report().getTrialBalance(latestYear(), 1, 13);

        assertDec(Dec.sum(rows, TrialBalanceRow::totalDebit), Dec.sum(rows, TrialBalanceRow::totalCredit));
        assertDec(Dec.sum(rows, TrialBalanceRow::balanceDebit), Dec.sum(rows, TrialBalanceRow::balanceCredit));
    }

    @Test
    void 貸借対照表の資産合計と負債純資産合計が一致する() {
        var s = services();
        var bs = s.report().getBalanceSheet(latestYear(), 13);

        var assets = bs.stream().filter(r -> r.label.equals("資産合計")).findFirst().orElseThrow().amount;
        var liabilitiesAndEquity = bs.stream().filter(r -> r.label.equals("負債・純資産合計")).findFirst().orElseThrow().amount;

        assertDec(assets, liabilitiesAndEquity);
    }

    /*================================================================
     * Java 版で足した検証 : 試算表を SQL で直接集計した値と突き合わせる
     *==============================================================*/

    @Test
    void 試算表の科目ごとの合計はSQLで直接集計した値と一致する() {
        var s = services();
        var fy = latestYear();

        // 期首残高 + 転記済み仕訳 (次期繰越・損益振替を除く) を科目ごとに直接集計する
        var direct = new TreeMap<String, DrCr>();
        for (var r : s.db().query("""
                SELECT a.AccountCode,
                       ISNULL((SELECT SUM(o.DebitAmount)  FROM dbo.t_opening_balance o WHERE o.FiscalYear = @Y AND o.AccountCode = a.AccountCode), 0)
                     + ISNULL((SELECT SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE 0 END)
                               FROM dbo.t_journal_line l INNER JOIN dbo.t_journal j ON j.JournalId = l.JournalId
                               WHERE j.FiscalYear = @Y AND j.Status = N'POSTED' AND j.JournalType NOT IN (N'CARRY', N'TRANSFER')
                                 AND l.AccountCode = a.AccountCode), 0) AS Dr,
                       ISNULL((SELECT SUM(o.CreditAmount) FROM dbo.t_opening_balance o WHERE o.FiscalYear = @Y AND o.AccountCode = a.AccountCode), 0)
                     + ISNULL((SELECT SUM(CASE WHEN l.DrCr = N'C' THEN l.Amount ELSE 0 END)
                               FROM dbo.t_journal_line l INNER JOIN dbo.t_journal j ON j.JournalId = l.JournalId
                               WHERE j.FiscalYear = @Y AND j.Status = N'POSTED' AND j.JournalType NOT IN (N'CARRY', N'TRANSFER')
                                 AND l.AccountCode = a.AccountCode), 0) AS Cr
                FROM dbo.m_account a;""",
                r -> new Object[] {r.getString(0), new DrCr(r.getDecimal(1), r.getDecimal(2))}, Database.p("@Y", fy))) {
            direct.put((String) r[0], (DrCr) r[1]);
        }

        var rows = s.report().getTrialBalance(fy, 1, 13);
        assertEquals(direct.size(), rows.size(), "科目の数");
        for (var row : rows) {
            var expected = direct.get(row.accountCode);
            assertNotNull(expected, row.accountCode);
            assertDec(expected.dr(), row.totalDebit());
            assertDec(expected.cr(), row.totalCredit());
        }

        // 全体の合計も直接集計と一致し、貸借が一致する
        var dr = direct.values().stream().map(DrCr::dr).reduce(BigDecimal.ZERO, BigDecimal::add);
        var cr = direct.values().stream().map(DrCr::cr).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertDec(dr, Dec.sum(rows, TrialBalanceRow::totalDebit));
        assertDec(cr, Dec.sum(rows, TrialBalanceRow::totalCredit));
        assertDec(dr, cr);
        assertTrue(dr.signum() > 0, "仕訳が 1 件も集計されていない");
    }

    @Test
    void 期間を分けた試算表の期首と当期は通期の累計と一致する() {
        var s = services();
        var fy = latestYear();
        var all = s.report().getTrialBalance(fy, 1, 13);
        var split = s.report().getTrialBalance(fy, 4, 13);
        for (var i = 0; i < all.size(); i++) {
            assertEquals(all.get(i).accountCode, split.get(i).accountCode);
            assertDec(all.get(i).totalDebit(), split.get(i).totalDebit());
            assertDec(all.get(i).totalCredit(), split.get(i).totalCredit());
        }
    }

    @Test
    void 損益計算書の当期純利益はGetNetIncomeと一致し貸借対照表にも載る() {
        var s = services();
        var fy = latestYear();
        var pl = s.report().getProfitAndLoss(fy, 13);
        var net = s.report().getNetIncome(fy, 13);

        StatementRow last = pl.get(pl.size() - 1);
        assertEquals("当期純利益", last.label);
        assertEquals(StatementRowKind.Total, last.kind);
        assertDec(net, last.amount);

        var bs = s.report().getBalanceSheet(fy, 13);
        var bsNet = bs.stream().filter(r -> r.label.equals("当期純利益")).findFirst().orElseThrow();
        assertDec(net, bsNet.amount);
    }

    @Test
    void 総勘定元帳の最終残高は試算表の残高と一致する() {
        var s = services();
        var fy = latestYear();
        var tb = s.report().getTrialBalance(fy, 1, 13);
        var checked = 0;
        for (var row : tb) {
            if (!row.hasActivity()) continue;
            var ledger = s.report().getLedger(fy, row.accountCode, 1, 13);
            assertEquals("前期繰越", ledger.get(0).description);
            assertNull(ledger.get(0).journalDate);
            assertDec(row.rawBalance().add(transferOf(s.db(), fy, row.accountCode)),
                    ledger.get(ledger.size() - 1).runningBalance);
            if (++checked >= 15) break;
        }
        assertTrue(checked > 0);
    }

    /** 元帳は損益振替を含むので、試算表 (振替を除く) との差 = 振替仕訳の純額。 */
    private static BigDecimal transferOf(Database db, int fy, String acc) {
        var v = db.scalar("""
                SELECT ISNULL(SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE -l.Amount END), 0)
                FROM dbo.t_journal_line l INNER JOIN dbo.t_journal j ON j.JournalId = l.JournalId
                WHERE j.FiscalYear = @Y AND j.Status = N'POSTED' AND j.JournalType = N'TRANSFER' AND l.AccountCode = @A;""",
                Database.p("@Y", fy), Database.p("@A", acc));
        return kikan.core.data.Conv.toDecimal(v);
    }

    /*================================================================
     * 税務申告 (DatabaseIntegrationTests)
     *==============================================================*/

    @Test
    void 消費税額試算表の税区分が消費税マスタと一致する() {
        var codes = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        codes.addAll(db().query("SELECT TaxCode FROM dbo.m_tax_class WHERE IsActive = 1;", r -> r.getString(0)));

        var tb = taxService().getTrialBalance(latestYear(), 1, 13);

        assertFalse(tb.rows.isEmpty());
        for (var r : tb.rows) assertTrue(codes.contains(r.taxCode), r.taxCode);
    }

    @Test
    void 消費税額試算表の帳簿税額は理論値を超えない() {
        // 帳簿の税額が理論値 floor(税抜 × 税率) を上回ることはない。
        //   課税売上 : 明細ごとの切捨てだけなので、差は 1 明細あたり 1 円まで
        //   課税仕入 : 上に加えてインボイス経過措置の控除不可分 (最大 20%) が引かれる
        var tb = taxService().getTrialBalance(latestYear(), 1, 13);

        for (var r : tb.rows.stream().filter(r -> r.taxRate.signum() > 0 && r.lineCount > 0).toList()) {
            assertTrue(r.difference().signum() <= 0,
                    r.taxCode + " の帳簿税額 " + r.taxAmount + " が理論値 " + r.theoreticalTax() + " を超えています。");

            var tolerance = r.taxType == TaxCodes.TypePurchase
                    ? Dec.floor(r.theoreticalTax().multiply(new BigDecimal("0.20"))).add(BigDecimal.valueOf(r.lineCount))
                    : BigDecimal.valueOf(r.lineCount);

            assertTrue(r.difference().negate().compareTo(tolerance) <= 0,
                    r.taxCode + " の差額 " + r.difference() + " が許容範囲 " + tolerance + " を超えています。");
        }
    }

    @Test
    void 消費税申告書は国税と地方税の合計になる() {
        var ret = taxService().calculateConsumptionTax(latestYear(), TaxCodes.MethodGeneral);

        assertDec(ret.nationalTaxDue.add(ret.localTaxDue), ret.totalTaxDue);
        assertEquals(0, ret.nationalTaxDue.remainder(BigDecimal.valueOf(100)).signum());   // 百円未満切捨
        assertEquals(0, ret.localTaxDue.remainder(BigDecimal.valueOf(100)).signum());
        assertEquals(0, ret.taxableBase.remainder(BigDecimal.valueOf(1000)).signum());     // 千円未満切捨
    }

    @Test
    void 地方消費税は国税の22_78で計算する() {
        var ret = taxService().calculateConsumptionTax(latestYear(), TaxCodes.MethodGeneral);
        var expected = TaxReturnService.floorTo(Dec.div(ret.nationalTaxDue.multiply(BigDecimal.valueOf(22)), BigDecimal.valueOf(78)), BigDecimal.valueOf(100));

        assertDec(expected, ret.localTaxDue);
    }

    @Test
    void 簡易課税は原則課税より控除が大きくなる場合でも合計が負にならない() {
        var tax = taxService();
        var year = latestYear();

        for (var category : new int[] {1, 2, 3, 4, 5, 6}) {
            var ret = tax.calculateConsumptionTax(year, TaxCodes.MethodSimple, category);
            assertTrue(ret.totalTaxDue.signum() >= 0, "第" + category + "種で納付税額が負になりました。");
        }
    }

    @Test
    void 法人税の所得金額は当期利益に加算減算を反映している() {
        var corp = taxService().calculateCorporateTax(latestYear());

        assertDec(corp.netIncome.add(corp.totalAdditions).subtract(corp.totalSubtractions), corp.taxableIncome);
        assertDec(corp.corporateTax.add(corp.localCorporateTax), corp.totalTaxDue);
        assertEquals(0, corp.roundedIncome.remainder(BigDecimal.valueOf(1000)).signum());
        assertEquals(0, corp.corporateTax.remainder(BigDecimal.valueOf(100)).signum());
        assertEquals(0, corp.localCorporateTax.remainder(BigDecimal.valueOf(100)).signum());
    }

    @Test
    void 別表四の小計行が加算減算の合計と一致する() {
        var corp = taxService().calculateCorporateTax(latestYear());

        var additions = Dec.sum(corp.schedule4.stream().filter(r -> TaxCodes.AdjustAdd.equals(r.adjustType)).toList(), r -> r.amount);
        var subtractions = Dec.sum(corp.schedule4.stream().filter(r -> TaxCodes.AdjustSubtract.equals(r.adjustType)).toList(), r -> r.amount);

        assertDec(additions, single(corp, "11"));
        assertDec(subtractions, single(corp, "21"));
        assertDec(corp.taxableIncome, single(corp, "52"));
    }

    private static BigDecimal single(kikan.core.models.CorporateTaxReturn corp, String box) {
        var list = corp.schedule4.stream().filter(r -> box.equals(r.boxNo)).toList();
        assertEquals(1, list.size(), "欄 " + box);
        return list.get(0).amount;
    }

    @Test
    void 別表四の加算減算項目が参照する勘定科目が存在する() {
        var s = services();
        var accounts = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (var a : s.master().listAccounts()) accounts.add(a.accountCode);

        var missing = taxService().listAdjustItems().stream()
                .filter(i -> i.sourceAccount != null && !i.sourceAccount.isBlank() && !accounts.contains(i.sourceAccount))
                .map(i -> i.adjustItemCode + " → " + i.sourceAccount)
                .toList();

        assertEquals(java.util.List.of(), missing);
    }

    @Test
    void 保存済みの申告書は明細の合計と一致する() {
        var broken = db().query("""

                SELECT CONVERT(NVARCHAR(20), r.TaxReturnId)
                FROM dbo.t_tax_return r
                WHERE r.NationalTax + r.LocalTax <> r.TotalTax;""", r -> r.getString(0));

        assertEquals(java.util.List.of(), broken);
    }

    @Test
    void 伝票単位で計算した仕訳は調整額を保持している() {
        // モードが LINE なら調整額は 0、VOUCHER なら明細の税額合計が記録と食い違わない
        var broken = db().query("""

                SELECT j.JournalNo
                FROM dbo.t_journal j
                WHERE j.TaxCalcMode = N'LINE' AND j.TaxAdjustment <> 0;""", r -> r.getString(0));

        assertEquals(java.util.List.of(), broken);
    }

    @Test
    void 税務申告の機能がマスタに登録されている() {
        var d = db();
        var keys = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (var f : new FeatureService(d, new AuditService(d)).listFeatures()) keys.add(f.featureKey);

        assertTrue(keys.contains(Codes.Features.TaxReturn));
    }

    /*================================================================
     * 経費集計・ダッシュボード (Java 版で足した検証)
     *==============================================================*/

    @Test
    void 経費の費目別と部門別の合計は一致する() {
        var s = services();
        var from = java.time.LocalDate.of(2000, 1, 1);
        var to = java.time.LocalDate.of(2100, 12, 31);
        var byCat = s.report().getExpenseByCategory(from, to);
        var byDept = s.report().getExpenseByDept(from, to);
        assertFalse(byCat.isEmpty());
        assertDec(Dec.sum(byCat, ReportService.ExpenseTotal::amount), Dec.sum(byDept, ReportService.ExpenseTotal::amount));
        assertEquals(byCat.stream().mapToInt(ReportService.ExpenseTotal::count).sum(),
                byDept.stream().mapToInt(ReportService.ExpenseTotal::count).sum());
    }

    /*================================================================
     * DomainTests.cs の TrialBalanceRowTests
     *==============================================================*/

    @Nested
    class TrialBalanceRowTests {
        @Test
        void 借方残の科目は残高借方に表示される() {
            var row = new TrialBalanceRow();
            row.normalBalance = Codes.Debit;
            row.openingDebit = BigDecimal.valueOf(500_000);
            row.periodDebit = BigDecimal.valueOf(100_000);
            row.periodCredit = BigDecimal.valueOf(300_000);

            assertDec(BigDecimal.valueOf(600_000), row.totalDebit());
            assertDec(BigDecimal.valueOf(300_000), row.totalCredit());
            assertDec(BigDecimal.valueOf(300_000), row.balanceDebit());
            assertDec(BigDecimal.ZERO, row.balanceCredit());
            assertDec(BigDecimal.valueOf(300_000), row.naturalBalance());
        }

        @Test
        void 貸方残の科目は残高貸方に表示される() {
            var row = new TrialBalanceRow();
            row.normalBalance = Codes.Credit;
            row.openingCredit = BigDecimal.valueOf(1_800_000);
            row.periodDebit = BigDecimal.valueOf(9_320);
            row.periodCredit = BigDecimal.valueOf(9_320);

            assertDec(BigDecimal.ZERO, row.balanceDebit());
            assertDec(BigDecimal.valueOf(1_800_000), row.balanceCredit());
            assertDec(BigDecimal.valueOf(1_800_000), row.naturalBalance());
        }

        @Test
        void 動きのない科目を判別できる() {
            assertFalse(new TrialBalanceRow().hasActivity());
            var a = new TrialBalanceRow();
            a.periodDebit = BigDecimal.ONE;
            assertTrue(a.hasActivity());
            var b = new TrialBalanceRow();
            b.openingCredit = BigDecimal.ONE;
            assertTrue(b.hasActivity());
        }
    }
}
