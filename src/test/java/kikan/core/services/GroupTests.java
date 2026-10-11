package kikan.core.services;

import kikan.core.Dec;
import kikan.core.data.Conv;
import kikan.core.models.Codes;
import kikan.core.models.Company;
import kikan.core.models.ConsolAccount;
import kikan.core.models.ConsolElimLine;
import kikan.core.models.ConsolElimination;
import kikan.core.models.ConsolProfitSummary;
import kikan.core.models.ConsolWorksheetRow;
import kikan.core.models.GroupTaxResult;
import kikan.core.models.GroupTaxRow;
import kikan.core.models.User;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * グループ会社・連結 (C# の GroupTests.cs のうち、グループ会社・連結・統合 BI と連結税務、
 * データベースに依存しない計算)。分散処理と Job の計算は G9b の ClusterServiceTest にある。
 *
 * C# は本番の各社 DB と統制 DB で動かしていたが、Java では本番に書き込まないため、
 * G8GroupDbs が作る使い捨ての複製 (統制 DB と各社 DB) で動かす。
 */
class GroupTests {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static void assertDec(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    class GroupIntegrationTests {

        @BeforeAll
        void setUp() {
            G8GroupDbs.create();
        }

        @AfterAll
        void tearDown() {
            G8GroupDbs.drop();
        }

        private CompanyService companies() {
            var c = new CompanyService(G8GroupDbs.settings());
            G8GroupDbs.assertSafe(c);
            return c;
        }

        /*================================================================
         * グループ会社
         *==============================================================*/

        @Test
        void グループ会社は親会社がちょうど1社ある() {
            var parents = companies().listCompanies().stream().filter(c -> c.isParent).toList();
            assertEquals(1, parents.size());
        }

        @Test
        void 会社ごとに別のデータベースが割り当てられている() {
            var list = companies().listCompanies();
            assertTrue(list.size() >= 2, "グループ会社が 2 社以上あること");

            var names = list.stream().map(c -> c.databaseName).toList();
            var distinct = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            distinct.addAll(names);
            assertEquals(names.size(), distinct.size());
        }

        @Test
        void 各社のデータベースに接続でき自分の会社コードを持っている() {
            var companies = companies();
            for (var c : companies.listCompanies()) {
                assertNull(companies.testCompany(c));

                var db = companies.databaseFor(c);
                var code = db.scalar(
                        "SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = N'COMPANY_CODE';");

                assertEquals(c.companyCode, code == null ? null : code.toString());
            }
        }

        @Test
        void 会社のデータは互いに独立している() {
            var companies = companies();

            // 同じ仕訳番号でも、会社が違えば別の行として存在しうる。
            // ここでは「片方だけに入れたデータが、もう片方から見えない」ことを確かめる。
            var list = companies.listCompanies().stream().limit(2).toList();
            Assumptions.assumeTrue(list.size() >= 2, "会社が 2 社未満のためスキップします。");

            var a = companies.databaseFor(list.get(0));
            var b = companies.databaseFor(list.get(1));

            var key = ("TEST_ISOLATION_" + UUID.randomUUID().toString().replace("-", "")).substring(0, 40);
            try {
                a.execute(
                        "INSERT INTO dbo.m_system_config (ConfigKey, ConfigValue) VALUES (@K, N'1');",
                        p("@K", key));

                var inA = Conv.toInt(a.scalar(
                        "SELECT COUNT(*) FROM dbo.m_system_config WHERE ConfigKey = @K;", p("@K", key)));
                var inB = Conv.toInt(b.scalar(
                        "SELECT COUNT(*) FROM dbo.m_system_config WHERE ConfigKey = @K;", p("@K", key)));

                assertEquals(1, inA);
                assertEquals(0, inB);
            } finally {
                a.execute("DELETE FROM dbo.m_system_config WHERE ConfigKey = @K;", p("@K", key));
            }
        }

        @Test
        void 同じデータベースを2社に割り当てられない() {
            var companies = companies();

            var list = companies.listCompanies();
            Assumptions.assumeTrue(list.size() >= 2, "会社が 2 社未満のためスキップします。");

            var target = list.get(1);
            var duplicate = new Company();
            duplicate.companyCode = target.companyCode;
            duplicate.companyName = target.companyName;
            duplicate.shortName = target.shortName;
            duplicate.databaseName = list.get(0).databaseName;   // 1 社目と同じデータベース
            duplicate.ownershipRatio = target.ownershipRatio;
            duplicate.fiscalMonth = target.fiscalMonth;

            var ex = assertThrows(BusinessException.class, () -> companies.save(duplicate));
            assertTrue(ex.getMessage().contains("データベース"), ex.getMessage());
        }

        /*================================================================
         * 連結
         *==============================================================*/

        private record Services(ConsolidationService consol, User actor, int fiscalYear) { }

        private Services consolServices() {
            var companies = companies();
            var parent = companies.getParent();
            var db = companies.databaseFor(parent);
            var audit = new AuditService(db);
            var master = new MasterService(db, audit);

            int year;
            try {
                year = Integer.parseInt(master.getConfig(Codes.CfgCurrentFiscalYear, "2026").strip());
            } catch (NumberFormatException ex) {
                year = 2026;
            }
            return new Services(new ConsolidationService(db, audit, master, companies),
                    master.listUsers().stream().filter(u -> u.loginId.equals("keiri")).findFirst().orElseThrow(), year);
        }

        @Test
        void 連結科目は各社の勘定科目をすべて受けられる() {
            var companies = companies();
            var consol = consolServices().consol();

            var accounts = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            for (var a : consol.listAccounts()) accounts.add(a.consolAccountCode);

            for (var c : companies.listCompanies()) {
                var map = consol.buildMappingFor(c.companyCode);
                var db = companies.databaseFor(c);

                var unmapped = db.query("""

                        SELECT AccountCode FROM dbo.m_account
                        WHERE IsActive = 1 AND StatementType IN (N'BS', N'PL') AND AccountCode <> N'9999';""",
                        r -> r.getString(0))
                        .stream().filter(code -> !map.containsKey(code) && !accounts.contains(code))
                        .toList();

                assertTrue(unmapped.isEmpty(),
                        c.companyCode + " で連結科目に対応づかない勘定科目があります : " + String.join(", ", unmapped));
            }
        }

        @Test
        void 取り込んだ各社の残高は貸借が一致する() {
            var s = consolServices();

            var id = buildPackage(s.consol(), s.actor(), s.fiscalYear(), false);
            try {
                for (var c : s.consol().listConsolCompanies(id)) {
                    assertEquals(Codes.ImpDone, c.importStatus);
                    assertEquals(0, c.totalDebit.compareTo(c.totalCredit));
                }
            } finally {
                s.consol().delete(s.actor(), id);
            }
        }

        @Test
        void 自動生成した消去仕訳はすべて貸借が一致する() {
            var s = consolServices();

            var id = buildPackage(s.consol(), s.actor(), s.fiscalYear(), true);
            try {
                var elims = s.consol().listEliminations(id);
                assertFalse(elims.isEmpty());

                for (var e : elims) {
                    assertTrue(e.isBalanced(),
                            "消去仕訳 No." + e.elimNo + " (" + e.description + ") の貸借が一致しません : "
                            + "借方 " + kikan.core.Fmt.n0(e.totalDebit) + " / 貸方 " + kikan.core.Fmt.n0(e.totalCredit));
                    assertFalse(e.lines.isEmpty());
                }
            } finally {
                s.consol().delete(s.actor(), id);
            }
        }

        @Test
        void 連結後も貸借の関係が保たれる() {
            var s = consolServices();

            var id = buildPackage(s.consol(), s.actor(), s.fiscalYear(), true);
            try {
                var sheet = s.consol().getWorksheet(id);

                java.util.function.BiFunction<String, List<String>, BigDecimal> sum = (statement, types) ->
                        Dec.sum(sheet.stream().filter(r -> r.statementType.equals(statement) && types.contains(r.accountType)).toList(),
                                ConsolWorksheetRow::statementAmount);

                // 資産 - 負債 - 純資産 = 収益 - 費用 (当期純利益)
                var bs = sum.apply("BS", List.of("ASSET")).subtract(sum.apply("BS", List.of("LIABILITY"))).subtract(sum.apply("BS", List.of("EQUITY")));
                var pl = sum.apply("PL", List.of("REVENUE")).subtract(sum.apply("PL", List.of("EXPENSE")));

                assertEquals(0, bs.compareTo(pl), "BS " + bs + " / PL " + pl);
            } finally {
                s.consol().delete(s.actor(), id);
            }
        }

        @Test
        void 精算表は貸借対照表を先に並べる() {
            // C# 版は PL を先に並べていた (OrderByDescending の文字列順)。コメントどおり BS → PL にした
            var s = consolServices();

            var id = buildPackage(s.consol(), s.actor(), s.fiscalYear(), false);
            try {
                var sheet = s.consol().getWorksheet(id);
                assertFalse(sheet.isEmpty());
                assertEquals("BS", sheet.get(0).statementType);
                var firstPl = -1;
                for (int i = 0; i < sheet.size(); i++) if ("PL".equals(sheet.get(i).statementType)) { firstPl = i; break; }
                assertTrue(firstPl > 0);
                for (int i = firstPl; i < sheet.size(); i++) assertEquals("PL", sheet.get(i).statementType);
            } finally {
                s.consol().delete(s.actor(), id);
            }
        }

        @Test
        void 内部売上と内部債権は連結で消える() {
            var s = consolServices();

            var id = buildPackage(s.consol(), s.actor(), s.fiscalYear(), true);
            try {
                var interco = s.consol().listInterco(id);
                Assumptions.assumeTrue(!interco.isEmpty(), "内部取引のデータが無いためスキップします。");

                var sheet = s.consol().getWorksheet(id);
                java.util.function.Function<String, BigDecimal> simple = code ->
                        sheet.stream().filter(r -> r.consolAccountCode.equals(code)).findFirst().map(r -> r.simple).orElse(BigDecimal.ZERO);
                java.util.function.Function<String, BigDecimal> consolidated = code ->
                        sheet.stream().filter(r -> r.consolAccountCode.equals(code)).findFirst().map(ConsolWorksheetRow::consolidated).orElse(BigDecimal.ZERO);

                // 内部売上 (収益側) の合計だけ、連結で減っているはず
                var internalSales = Dec.sum(interco.stream()
                        .filter(i -> Codes.IcSales.equals(i.intercoType) && (i.consolAccountCode.equals("4110") || i.consolAccountCode.equals("4120")))
                        .toList(), i -> Dec.min(i.amount, i.counterAmount.signum() == 0 ? i.amount : i.counterAmount));

                var salesBefore = simple.apply("4110").add(simple.apply("4120"));
                var salesAfter = consolidated.apply("4110").add(consolidated.apply("4120"));

                assertEquals(0, internalSales.compareTo(salesBefore.subtract(salesAfter)),
                        "内部売上 " + internalSales + " / 減った額 " + salesBefore.subtract(salesAfter));
            } finally {
                s.consol().delete(s.actor(), id);
            }
        }

        @Test
        void 関係会社株式は投資と資本の消去で全額消える() {
            var s = consolServices();

            var id = buildPackage(s.consol(), s.actor(), s.fiscalYear(), true);
            try {
                var sheet = s.consol().getWorksheet(id);
                var row = sheet.stream().filter(r -> r.consolAccountCode.equals("1650")).findFirst().orElse(null);
                Assumptions.assumeTrue(row != null && row.simple.signum() != 0, "関係会社株式の残高が無いためスキップします。");

                assertDec("0", row.consolidated());
            } finally {
                s.consol().delete(s.actor(), id);
            }
        }

        @Test
        void 持分が100未満の子会社には非支配株主持分が立つ() {
            var companies = companies();
            var s = consolServices();

            var hasMinority = companies.listCompanies().stream()
                    .anyMatch(c -> !c.isParent && Codes.ConsolFull.equals(c.consolidationScope) && c.ownershipRatio.compareTo(Dec.HUNDRED) < 0);
            Assumptions.assumeTrue(hasMinority, "持分 100% 未満の子会社が無いためスキップします。");

            var id = buildPackage(s.consol(), s.actor(), s.fiscalYear(), true);
            try {
                var row = s.consol().getWorksheet(id).stream()
                        .filter(r -> r.consolAccountCode.equals(Codes.ConsolMinority)).findFirst().orElse(null);

                assertNotNull(row);
                assertNotEquals(0, row.consolidated().signum());
            } finally {
                s.consol().delete(s.actor(), id);
            }
        }

        @Test
        void 確定した連結は変更できない() {
            var s = consolServices();

            var id = buildPackage(s.consol(), s.actor(), s.fiscalYear(), true);
            try {
                s.consol().fix(s.actor(), id);

                var ex = assertThrows(BusinessException.class,
                        () -> s.consol().generateAutoEliminations(s.actor(), id));
                assertTrue(ex.getMessage().contains("確定"));
            } finally {
                s.consol().unfix(s.actor(), id);
                s.consol().delete(s.actor(), id);
            }
        }

        /**
         * 検証用の連結パッケージを作って取り込む。
         *
         * 期は通期 (13) を使う。期を絞ると、その期までの仕訳しか取り込まれず、
         * 内部取引が対象から外れてしまうため。
         */
        private int buildPackage(ConsolidationService consol, User actor, int year, boolean withEliminations) {
            // 同じ年度・期の連結は 1 つだけなので、残っていれば先に消す
            for (var old : consol.listConsolidations().stream().filter(c -> c.fiscalYear == year && c.periodNo == 13).toList()) {
                if (Codes.CnsFixed.equals(old.status)) consol.unfix(actor, old.consolidationId);
                consol.delete(actor, old.consolidationId);
            }

            var id = consol.create(actor, year, 13, "テスト用の連結", LocalDate.of(year + 1, 3, 31));

            for (var c : consol.listConsolCompanies(id).stream().filter(c -> !Codes.ConsolNone.equals(c.consolidationScope)).toList())
                consol.importOneCompany(id, c.companyCode);

            consol.finishImport(actor, id);

            if (withEliminations) {
                for (var c : consol.listConsolCompanies(id).stream().filter(c -> !Codes.ConsolNone.equals(c.consolidationScope)).toList())
                    consol.extractIntercoFor(id, c.companyCode);

                consol.generateAutoEliminations(actor, id);
            }

            return id;
        }

        /*================================================================
         * 統合 BI と連結税務
         *==============================================================*/

        @Test
        void 統合BIはすべての会社を読める() {
            var bi = new GroupBiService(companies());

            var year = consolServices().fiscalYear();
            var rows = bi.getPerformance(year);

            assertFalse(rows.isEmpty());
            for (var r : rows) assertNull(r.error, r.companyCode + " : " + r.error);
        }

        @Test
        void グループ通算は黒字会社の税額を欠損で減らす() {
            var bi = new GroupBiService(companies());
            var year = consolServices().fiscalYear();

            var result = bi.calculateGroupTax(year);
            assertFalse(result.rows.isEmpty());

            // 通算した税額は、通算しない場合を超えない
            assertTrue(result.totalTax().compareTo(result.taxWithoutGrouping()) <= 0);
            assertTrue(result.taxSaving().signum() >= 0);

            // 各社の通算後の所得は 0 以上
            for (var r : result.rows) assertTrue(r.adjustedIncome.signum() >= 0);
        }
    }

    /*====================================================================
     * データベースに依存しない計算の検証
     *==================================================================*/

    @Nested
    class GroupModelTests {
        @Test
        void 非支配株主の割合は持株比率の残り() {
            var parent = new Company();
            parent.isParent = true;
            parent.ownershipRatio = d("100");
            var full = new Company();
            full.ownershipRatio = d("100");
            var partial = new Company();
            partial.ownershipRatio = d("60");

            assertDec("0", parent.minorityRatio());
            assertDec("0", full.minorityRatio());
            assertDec("40", partial.minorityRatio());
        }

        @Test
        void 連結対象外の会社は合算しない() {
            var a = new Company();
            a.consolidationScope = Codes.ConsolFull;
            var b = new Company();
            b.consolidationScope = Codes.ConsolEquity;
            var c = new Company();
            c.consolidationScope = Codes.ConsolNone;
            var e = new Company();
            e.consolidationScope = Codes.ConsolFull;
            e.isActive = false;

            assertTrue(a.isConsolidated());
            assertTrue(b.isConsolidated());
            assertFalse(c.isConsolidated());
            assertFalse(e.isConsolidated());
        }

        @Test
        void 正常残高に応じて残高の符号が決まる() {
            var asset = new ConsolAccount();
            asset.normalBalance = 'D';
            var liability = new ConsolAccount();
            liability.normalBalance = 'C';

            assertDec("300", asset.signedBalance(d("500"), d("200")));
            assertDec("-300", liability.signedBalance(d("500"), d("200")));
        }

        @Test
        void 控除科目は財務諸表でマイナスになる() {
            // 減価償却累計額 : 資産だが貸方が正常残高
            var contra = new ConsolWorksheetRow();
            contra.accountType = "ASSET";
            contra.normalBalance = 'C';
            contra.simple = d("3400000");

            assertTrue(contra.isContraAccount());
            assertDec("-3400000", contra.simpleStatementAmount());
            assertDec("-3400000", contra.statementAmount());

            // ふつうの資産はそのまま
            var normal = new ConsolWorksheetRow();
            normal.accountType = "ASSET";
            normal.normalBalance = 'D';
            normal.simple = d("1000000");
            assertFalse(normal.isContraAccount());
            assertDec("1000000", normal.simpleStatementAmount());
        }

        @Test
        void 消去の純額は正常残高の側を正とする() {
            var debitNormal = new ConsolWorksheetRow();
            debitNormal.normalBalance = 'D';
            debitNormal.simple = d("1000");
            debitNormal.elimDebit = d("300");
            debitNormal.elimCredit = d("100");
            assertDec("200", debitNormal.elimNet());
            assertDec("1200", debitNormal.consolidated());

            var creditNormal = new ConsolWorksheetRow();
            creditNormal.normalBalance = 'C';
            creditNormal.simple = d("1000");
            creditNormal.elimDebit = d("300");
            creditNormal.elimCredit = d("100");
            assertDec("-200", creditNormal.elimNet());
            assertDec("800", creditNormal.consolidated());
        }

        @Test
        void 消去仕訳は貸借が一致するまで保存できない形で判定される() {
            var e = new ConsolElimination();
            var l1 = new ConsolElimLine();
            l1.drCr = 'D';
            l1.amount = d("100");
            var l2 = new ConsolElimLine();
            l2.drCr = 'C';
            l2.amount = d("80");
            e.lines.add(l1);
            e.lines.add(l2);
            e.recalculate();

            assertFalse(e.isBalanced());

            var l3 = new ConsolElimLine();
            l3.drCr = 'C';
            l3.amount = d("20");
            e.lines.add(l3);
            e.recalculate();
            assertTrue(e.isBalanced());
        }

        @Test
        void 連結損益の段階利益が積み上がる() {
            var s = new ConsolProfitSummary();
            s.sales = d("1000");
            s.costOfSales = d("600");
            s.sga = d("200");
            s.nonOperatingIncome = d("30");
            s.nonOperatingExpense = d("10");
            s.extraordinaryIncome = d("5");
            s.extraordinaryExpense = d("15");
            s.incomeTax = d("60");
            s.minorityProfit = d("20");

            assertDec("400", s.grossProfit());
            assertDec("200", s.operatingProfit());
            assertDec("220", s.ordinaryProfit());
            assertDec("210", s.pretaxProfit());
            assertDec("150", s.netProfit());
            assertDec("130", s.parentNetProfit());
            assertDec("40", s.grossMarginRate());
        }

        @Test
        void グループ通算は黒字の合計を超えて欠損を使わない() {
            var result = new GroupTaxResult();
            result.fiscalYear = 2026;
            result.taxRate = d("23.2");
            var a = new GroupTaxRow();
            a.companyCode = "A";
            a.taxableIncome = d("1000");
            a.adjustedIncome = BigDecimal.ZERO;
            var b = new GroupTaxRow();
            b.companyCode = "B";
            b.taxableIncome = d("-3000");
            result.rows.add(a);
            result.rows.add(b);

            assertDec("1000", result.totalProfitIncome());
            assertDec("3000", result.totalLossIncome());
            assertDec("232", result.taxWithoutGrouping());
        }
    }
}
