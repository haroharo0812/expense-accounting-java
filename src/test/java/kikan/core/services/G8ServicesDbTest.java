package kikan.core.services;

import kikan.TestDb;
import kikan.core.Dec;
import kikan.core.data.ConnectionStrings;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.BiLayout;
import kikan.core.models.BiMetricCatalog;
import kikan.core.models.Budget;
import kikan.core.models.BudgetLine;
import kikan.core.models.ChartKinds;
import kikan.core.models.Codes;
import kikan.core.models.ReportCatalog;
import kikan.core.models.User;
import kikan.core.models.VarianceFilter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G8 のサービスを、テスト用 DB (本番の複製) で動かして確かめる。
 * 予算の作成・複製 (増減率)・確定 → 予実対比、管理会計、表示レイアウトの保存と解決、
 * 分析用データのコピー (使い捨ての ExpenseAccountingBiDb_JavaTest_G8 へ。最後に消す)。
 */
class G8ServicesDbTest {

    /** 使い捨てのコピー先。テスト用 DB の名前から作る (-TestDb ごとに別になる。既定は ExpenseAccountingBiDb_JavaTest_G8)。 */
    static final String BI_DB = TestDb.NAME.startsWith("ExpenseAccountingDb")
            ? "ExpenseAccountingBiDb" + TestDb.NAME.substring("ExpenseAccountingDb".length())
            : TestDb.NAME + "_Bi";

    static Database db;
    static AuditService audit;
    static MasterService master;
    static BudgetService budgets;
    static ManagementAccountingService management;
    static LayoutService layouts;
    static BiExportService bi;
    static User admin;

    @BeforeAll
    static void setUp() {
        db = TestDb.database();
        audit = new AuditService(db);
        master = new MasterService(db, audit);
        budgets = new BudgetService(db, audit);
        management = new ManagementAccountingService(db, master);
        layouts = new LayoutService(db, audit);
        bi = new BiExportService(db, audit, master);
        admin = master.listUsers(false).stream().filter(u -> u.loginId.equalsIgnoreCase("admin")).findFirst().orElseThrow();
    }

    @AfterAll
    static void tearDown() {
        dropBiDb();
    }

    static void dropBiDb() {
        Database.clearAllPools();
        var m = new Database(ConnectionStrings.withDatabase(TestDb.productionConnectionString(), "master"));
        m.execute("IF DB_ID(N'" + BI_DB + "') IS NOT NULL BEGIN ALTER DATABASE [" + BI_DB + "] SET SINGLE_USER WITH ROLLBACK IMMEDIATE; DROP DATABASE [" + BI_DB + "]; END");
    }

    private static void assertDec(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    /** まだ予算の無い年度。テスト用 DB に年度 (m_fiscal_year) が無ければ足す (後で消す)。 */
    private static int freeYear(String dept) {
        for (int y = 2090; y < 2095; y++) {
            if (budgets.find(y, dept) != null) continue;
            for (int k = 0; k < 4; k++) addFiscalYear(y + k);
            return y;
        }
        throw new IllegalStateException("空いている年度がありません");
    }

    private static void addFiscalYear(int y) {
        db.execute("""
                IF NOT EXISTS (SELECT 1 FROM dbo.m_fiscal_year WHERE FiscalYear = @Y)
                    INSERT INTO dbo.m_fiscal_year (FiscalYear, StartDate, EndDate, Status)
                    VALUES (@Y, DATEFROMPARTS(@Y, 4, 1), DATEFROMPARTS(@Y + 1, 3, 31), N'OPEN');""", p("@Y", y));
    }

    private static void removeFiscalYears(int from) {
        db.execute("DELETE FROM dbo.m_fiscal_year WHERE FiscalYear BETWEEN @F AND @F + 3 AND FiscalYear >= 2090;", p("@F", from));
    }

    private static BudgetLine line(String code, long... months) {
        var a = master.listAccounts().stream().filter(x -> x.accountCode.equals(code)).findFirst().orElseThrow();
        var l = new BudgetLine();
        l.accountCode = a.accountCode;
        l.accountName = a.accountName;
        l.accountType = a.accountType;
        l.costBehavior = a.costBehavior;
        for (int i = 0; i < months.length; i++) l.months[i] = BigDecimal.valueOf(months[i]);
        l.recalculate();
        return l;
    }

    /*================================================================
     * 予算
     *==============================================================*/

    @Test
    void 予算を作って複製し増減率で金額が変わる() {
        var dept = master.listDepartments().get(0).deptCode;
        var revenue = master.listAccounts().stream().filter(a -> a.accountType == Codes.TypeRevenue && Codes.StPl.equals(a.statementType) && !a.isControl && !"SUMM".equals(a.plCategory)).findFirst().orElseThrow();
        var expense = master.listAccounts().stream().filter(a -> a.accountType == Codes.TypeExpense && Codes.StPl.equals(a.statementType) && !a.isControl && !"SUMM".equals(a.plCategory)).findFirst().orElseThrow();
        var year = freeYear(dept);

        var b = new Budget();
        b.fiscalYear = year;
        b.deptCode = dept;
        b.title = year + "年度 テスト予算";
        b.lines.add(line(revenue.accountCode, 1000, 1000, 1000, 1000, 1000, 1000, 1000, 1000, 1000, 1000, 1000, 1001));
        b.lines.add(line(expense.accountCode, 333, 333, 333, 333, 333, 333, 333, 333, 333, 333, 333, 333));

        var id = budgets.save(admin, b);
        var saved = budgets.get(id);
        assertEquals(2, saved.lines.size());
        assertDec("12001", saved.revenueTotal());
        assertDec("3996", saved.expenseTotal());
        assertDec(String.valueOf(12001 + 3996), saved.totalAmount);
        assertEquals(Codes.BudgetDraft, saved.status);

        // 同じ年度・部門は 2 つ作れない
        var dup = new Budget();
        dup.fiscalYear = year;
        dup.deptCode = dept;
        dup.title = "重複";
        dup.lines.add(line(revenue.accountCode, 1));
        var ex = assertThrows(BusinessException.class, () -> budgets.save(admin, dup));
        assertTrue(ex.getMessage().contains("既に作られています"), ex.getMessage());

        // 増減率 +10% で翌年度へ複製 (各月は切り捨て)
        var copyId = budgets.copyFrom(admin, id, year + 1, new BigDecimal("10"));
        var copy = budgets.get(copyId);
        assertEquals(year + 1, copy.fiscalYear);
        assertEquals((year + 1) + "年度 " + saved.deptName + "予算", copy.title);
        assertEquals(year + "年度の予算から複製 (増減 +10%)", copy.remarks);
        var rl = copy.lines.stream().filter(l -> l.accountCode.equals(revenue.accountCode)).findFirst().orElseThrow();
        assertDec("1100", rl.months[0]);
        assertDec("1101", rl.months[11]);   // 1001 × 1.1 = 1101.1 → 1101
        var el = copy.lines.stream().filter(l -> l.accountCode.equals(expense.accountCode)).findFirst().orElseThrow();
        assertDec("366", el.months[0]);     // 333 × 1.1 = 366.3 → 366

        // 増減率 -2.5% (書式の確認)
        var minusId = budgets.copyFrom(admin, id, year + 2, new BigDecimal("-2.5"));
        assertEquals(year + "年度の予算から複製 (増減 -2.5%)", budgets.get(minusId).remarks);
        var zeroId = budgets.copyFrom(admin, id, year + 3, BigDecimal.ZERO);
        assertEquals(year + "年度の予算から複製 (増減 0%)", budgets.get(zeroId).remarks);

        // 確定すると編集・削除できない。解除には理由が要る
        budgets.fix(admin, id);
        assertTrue(budgets.get(id).isFixed());
        var fixedBudget = budgets.get(id);
        assertThrows(BusinessException.class, () -> budgets.save(admin, fixedBudget));
        assertThrows(BusinessException.class, () -> budgets.delete(admin, id));
        assertThrows(BusinessException.class, () -> budgets.unfix(admin, id, " "));
        budgets.unfix(admin, id, "組み替え");
        assertFalse(budgets.get(id).isFixed());

        // 監査ログ
        var logs = Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.t_audit_log WHERE TargetType = N'BUDGET' AND TargetId = @Id;", p("@Id", String.valueOf(id))));
        assertTrue(logs >= 3);

        for (var x : List.of(copyId, minusId, zeroId, id)) budgets.delete(admin, x);
        assertNull(budgets.get(id));
        removeFiscalYears(year);
    }

    @Test
    void 予算の入力チェック() {
        var b = new Budget();
        b.title = " ";
        b.deptCode = "";
        var l = new BudgetLine();
        l.accountCode = "4110";
        l.months[0] = new BigDecimal("-1");
        b.lines.add(l);
        var l2 = new BudgetLine();
        l2.accountCode = "4110";
        b.lines.add(l2);

        var issues = budgets.validate(b);
        var text = issues.stream().map(Object::toString).toList();
        assertTrue(text.contains("[エラー] 名称 : 予算の名称を入力してください。"), text.toString());
        assertTrue(text.contains("[エラー] 部門 : 部門を選んでください。"), text.toString());
        assertTrue(text.contains("[エラー] 明細 : 同じ勘定科目が重複しています : 4110"), text.toString());
        assertTrue(text.contains("[エラー] 金額 : 予算にマイナスは入力できません。"), text.toString());
        assertTrue(text.contains("[警告] 明細 : 金額がすべて 0 円の行があります。"), text.toString());

        var employee = new User();
        employee.roleCode = Codes.RoleEmployee;
        assertFalse(BudgetService.canEdit(employee));
        assertThrows(BusinessException.class, () -> BudgetService.requirePermission(employee));
    }

    /*================================================================
     * 予実対比・管理会計
     *==============================================================*/

    @Test
    void 予実対比は予算と実績を科目で突き合わせる() {
        // 実績のある年度で、予算を 1 本作って突き合わせる
        var year = Conv.toInt(db.scalar("SELECT TOP 1 FiscalYear FROM dbo.v_journal_line_ext WHERE Status = N'POSTED' GROUP BY FiscalYear ORDER BY COUNT(*) DESC;"));
        var dept = Conv.asString(db.scalar("""
                SELECT TOP 1 v.DeptCode FROM dbo.v_journal_line_ext v
                WHERE v.Status = N'POSTED' AND v.FiscalYear = @Y AND v.StatementType = N'PL' AND v.AccountType = 4
                GROUP BY v.DeptCode ORDER BY SUM(v.CreditAmount) DESC;""", p("@Y", year)));

        var f = new VarianceFilter();
        f.fiscalYear = year;
        f.deptCode = dept;
        var before = management.getVariance(f);
        assertFalse(before.isEmpty(), "実績がある");

        // 予算の無い部門・年度なら、作ってから比べる
        var existing = budgets.find(year, dept);
        Integer createdId = null;
        if (existing == null) {
            var revenueRow = before.stream().filter(r -> r.isRevenue()).findFirst().orElseThrow();
            var b = new Budget();
            b.fiscalYear = year;
            b.deptCode = dept;
            b.title = "予実テスト";
            var l = line(revenueRow.accountCode);
            l.spreadEvenly(new BigDecimal("1200000"));
            b.lines.add(l);
            createdId = budgets.save(admin, b);
        }
        try {
            var rows = management.getVariance(f);
            var revenueRows = rows.stream().filter(r -> r.isRevenue() && r.budgetAmount.signum() != 0).toList();
            assertFalse(revenueRows.isEmpty());

            // 期間を 1〜6 に絞ると、予算は前半の 6 か月分になる
            var half = new VarianceFilter();
            half.fiscalYear = year;
            half.deptCode = dept;
            half.fromPeriod = 1;
            half.toPeriod = 6;
            var halfRows = management.getVariance(half);
            var full = Dec.sum(rows, r -> r.budgetAmount);
            var h = Dec.sum(halfRows, r -> r.budgetAmount);
            assertTrue(h.compareTo(full) < 0, "半期 " + h + " < 通期 " + full);

            // 部門でまとめると「収益」「費用」の 2 種類になる
            var byDept = new VarianceFilter();
            byDept.fiscalYear = year;
            byDept.groupByDept = true;
            var grouped = management.getVariance(byDept);
            assertTrue(grouped.stream().allMatch(r -> r.accountCode.equals("REVENUE") || r.accountCode.equals("EXPENSE")));
            assertTrue(grouped.stream().anyMatch(r -> r.accountName.equals("収益")));
        } finally {
            if (createdId != null) budgets.delete(admin, createdId);
        }
    }

    @Test
    void 管理会計の部門別採算と月次推移() {
        var year = Conv.toInt(db.scalar("SELECT TOP 1 FiscalYear FROM dbo.v_journal_line_ext WHERE Status = N'POSTED' GROUP BY FiscalYear ORDER BY COUNT(*) DESC;"));

        var byDept = management.getProfitByDept(year, null, null);
        assertFalse(byDept.isEmpty());

        var total = management.getProfitTotal(year, null, null);
        assertEquals(Codes.DeptCommon, total.deptCode);
        assertEquals("全社", total.deptName);
        assertDec(Dec.sum(byDept, x -> x.revenue).toPlainString(), total.revenue);
        assertTrue(total.revenue.signum() > 0);

        var trend = management.getMonthlyTrend(year);
        assertEquals(12, trend.size());
        assertTrue(trend.get(0).periodName.endsWith("月") || trend.get(0).periodName.startsWith("第"));
        // 月次の収益の合計は、全社の売上 (収益) と同じ
        assertDec(total.revenue.toPlainString(), Dec.sum(trend, t -> t.revenue));

        var breakdown = management.getExpenseBreakdown(year, null, null, null, 3);
        assertTrue(breakdown.size() <= 4);
        if (breakdown.size() == 4) assertEquals("その他", breakdown.get(3).name());
        for (int i = 1; i < Math.min(3, breakdown.size()); i++)
            assertTrue(breakdown.get(i - 1).amount().compareTo(breakdown.get(i).amount()) >= 0);

        assertDec("35.0", management.targetMarginRate());
        assertNotNull(management.listUnclassifiedAccounts());
    }

    /*================================================================
     * 表示レイアウト
     *==============================================================*/

    @Test
    void BIレイアウトは自分の既定を優先し消すと全社の既定に戻る() {
        var before = layouts.resolveBiLayout(admin.userId);

        var mine = new BiLayout();
        mine.layoutName = "G8 テスト用";
        mine.ownerUserId = admin.userId;
        mine.columnCount = 3;
        mine.cardHeight = 300;
        mine.isDefault = true;
        mine.cards = BiMetricCatalog.defaultCards();
        mine.cards.get(4).isVisible = true;   // 売上高の累計も出す

        var id = layouts.saveBiLayout(mine, admin);
        try {
            var resolved = layouts.resolveBiLayout(admin.userId);
            assertEquals(id, resolved.layoutId);
            assertEquals(3, resolved.columnCount);
            assertEquals(5, resolved.visibleCards().size());

            // 出せない形・列数超えは保存できない
            var bad = layouts.getBiLayout(id);
            bad.cards.get(0).chartKind = ChartKinds.Pie;   // 月次の収益と費用は円にできない
            var ex = assertThrows(BusinessException.class, () -> layouts.saveBiLayout(bad, admin));
            assertTrue(ex.getMessage().contains("円グラフ では出せません"), ex.getMessage());

            var wide = layouts.getBiLayout(id);
            wide.columnCount = 1;
            wide.cards.get(0).columnSpan = 2;
            assertThrows(BusinessException.class, () -> layouts.saveBiLayout(wide, admin));
        } finally {
            layouts.deleteBiLayout(id, admin);
        }

        assertEquals(before.layoutId, layouts.resolveBiLayout(admin.userId).layoutId);
    }

    @Test
    void 帳票レイアウトを保存して解決し削除する() {
        var key = ReportCatalog.TrialBalance;
        var layout = ReportCatalog.defaultLayout(key);
        layout.layoutName = "G8 テスト";
        layout.ownerUserId = admin.userId;
        layout.isDefault = true;
        layout.orientation = "LANDSCAPE";
        layout.columns.get(0).isVisible = false;

        var id = layouts.saveReportLayout(layout, admin);
        try {
            var resolved = layouts.resolveReportLayout(key, admin.userId);
            assertEquals(id, resolved.layoutId);
            assertTrue(resolved.isLandscape());
            assertFalse(resolved.columns.stream().filter(c -> c.columnKey.equals(layout.columns.get(0).columnKey)).findFirst().orElseThrow().isVisible);

            // 文字の列は合計できない
            var bad = layouts.getReportLayout(id);
            var text = bad.columns.stream().filter(c -> c.valueFormat.equals(kikan.core.models.ValueFormats.Text)).findFirst().orElseThrow();
            text.isTotal = true;
            var ex = assertThrows(BusinessException.class, () -> layouts.saveReportLayout(bad, admin));
            assertTrue(ex.getMessage().contains("合計できません"), ex.getMessage());
        } finally {
            layouts.deleteReportLayout(id, admin);
        }
        assertNotEquals(id, layouts.resolveReportLayout(key, admin.userId).layoutId);
    }

    /*================================================================
     * 分析用データのコピー
     *==============================================================*/

    @Test
    void 分析用データを別のデータベースへコピーする() {
        dropBiDb();

        var target = bi.loadTarget();
        assertFalse(target.tables.isEmpty());
        target.database = BI_DB;   // 本番のコピー先 (ExpenseAccountingBiDb) は使わない

        var test = bi.testConnection(target);
        assertTrue(test.ok(), test.message());
        assertTrue(test.message().contains("まだありません"), test.message());

        var year = Conv.toInt(db.scalar("SELECT TOP 1 FiscalYear FROM dbo.v_journal_line_ext GROUP BY FiscalYear ORDER BY COUNT(*) DESC;"));
        var progress = new java.util.ArrayList<String>();
        var snapshot = bi.export(admin, target, year, progress::add);

        assertTrue(snapshot.isSuccess(), snapshot.errorMessage + " / " + snapshot.tables.stream()
                .filter(t -> !t.isSuccess()).map(t -> t.tableName + ": " + t.errorMessage).toList());
        assertEquals(target.tables.size(), snapshot.tableCount);
        assertEquals("コピー先のデータベースを確認しています ...", progress.get(0));

        var copy = new Database(target.connectionString());
        for (var t : snapshot.tables) {
            var rows = Conv.toLong(copy.scalar("SELECT COUNT_BIG(*) FROM dbo.[" + t.tableName + "];"));
            assertEquals(t.rowCountCopied, rows, t.tableName);
        }

        // 年度の列を持つ対象は、その年度だけが写る
        var years = copy.query("SELECT DISTINCT FiscalYear FROM dbo.v_journal_line_ext;", r -> r.getInt(0));
        assertEquals(List.of(year), years);

        // 業務側の件数と一致する (年度を持たないマスタは全件)
        assertEquals(Conv.toLong(db.scalar("SELECT COUNT_BIG(*) FROM dbo.m_account;")),
                Conv.toLong(copy.scalar("SELECT COUNT_BIG(*) FROM dbo.m_account;")));

        // 文字列の長さは元のまま (NVARCHAR(n))、金額は DECIMAL(18,4)
        var type = Conv.asString(copy.scalar("""
                SELECT TYPE_NAME(c.user_type_id) + '(' + CAST(c.max_length AS NVARCHAR(10)) + ')'
                FROM sys.columns c WHERE c.object_id = OBJECT_ID('dbo.m_account') AND c.name = 'AccountCode';"""));
        assertEquals("nvarchar(20)", type);

        assertFalse(bi.listSnapshots().isEmpty());
        assertEquals(snapshot.snapshotId, bi.listSnapshots(1).get(0).snapshotId);

        // 業務用と同じ DB へは写せない
        var same = bi.loadTarget();
        same.database = ConnectionStrings.databaseOf(db.connectionString());
        same.server = ConnectionStrings.serverOf(db.connectionString());
        assertThrows(BusinessException.class, () -> bi.export(admin, same, null));

        Database.clearAllPools();
        dropBiDb();
    }
}
