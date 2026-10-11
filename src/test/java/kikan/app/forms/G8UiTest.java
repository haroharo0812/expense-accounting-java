package kikan.app.forms;

import kikan.TestDb;
import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.app.controls.ChartKind;
import kikan.app.controls.ChartPanel;
import kikan.app.controls.ChartSeries;
import kikan.app.controls.ReportLayoutEditor;
import kikan.core.data.ConnectionStrings;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.BiMetricCatalog;
import kikan.core.models.Budget;
import kikan.core.models.ChartKinds;
import kikan.core.models.Codes;
import kikan.core.models.Company;
import kikan.core.models.ConsolElimination;
import kikan.core.models.ReportCatalog;
import kikan.core.services.G8GroupDbs;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G8 (BI・予算・管理会計・レイアウト・グループ会社・連結) の画面を実際に開いて確かめる。
 * 撮影は target/ui-shots/G8_*.png。
 *
 * グループ・連結の画面は、G8GroupDbs が作る使い捨ての統制 DB と各社 DB の複製を向いた
 * Session で開く (本番の統制 DB・各社 DB には書き込まない)。
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class G8UiTest {

    /** 使い捨てのコピー先。テスト用 DB の名前から作る (-TestDb ごとに別になる。既定は ExpenseAccountingBiDb_JavaTest_G8)。 */
    static final String BI_DB = TestDb.NAME.startsWith("ExpenseAccountingDb")
            ? "ExpenseAccountingBiDb" + TestDb.NAME.substring("ExpenseAccountingDb".length())
            : TestDb.NAME + "_Bi";

    Session s;
    Database db;

    @BeforeAll
    void setUp() {
        s = UiHarness.session("admin");
        db = TestDb.database();
    }

    @AfterAll
    void tearDown() {
        Ui.testConfirmAnswer = true;
        Prompt.testAnswer = null;
        G8GroupDbs.drop();
        dropBiDb();
    }

    private static void dropBiDb() {
        Database.clearAllPools();
        var m = new Database(ConnectionStrings.withDatabase(TestDb.productionConnectionString(), "master"));
        m.execute("IF DB_ID(N'" + BI_DB + "') IS NOT NULL BEGIN ALTER DATABASE [" + BI_DB + "] SET SINGLE_USER WITH ROLLBACK IMMEDIATE; DROP DATABASE [" + BI_DB + "]; END");
    }

    /** 使い捨てのグループ一式 (統制 DB と各社 DB の複製) を向いた Session。 */
    private Session groupSession() {
        var settings = G8GroupDbs.settings();
        var gs = UiHarness.onEdt(() -> new Session(settings));
        G8GroupDbs.assertSafe(gs.companies);
        gs.currentCompany = gs.companies.listCompanies(true).stream().filter(c -> c.isParent).findFirst().orElseThrow();
        var user = gs.master.listUsers(false).stream().filter(u -> u.loginId.equalsIgnoreCase("admin")).findFirst().orElseThrow();
        gs.setUser(user);
        return gs;
    }

    private static List<String> business() {
        return UiHarness.messages().stream().filter(m -> m.startsWith("BUSINESS|") || m.startsWith("WARN|")).toList();
    }

    /*================================================================
     * グラフ
     *==============================================================*/

    @Test
    void グラフの5つの形を描ける() {
        var labels = List.of("4月", "5月", "6月", "7月", "8月", "9月");
        var a = List.of(bd(1_200_000), bd(1_500_000), bd(900_000), bd(2_100_000), bd(1_800_000), bd(2_400_000));
        var b = List.of(bd(800_000), bd(1_100_000), bd(1_300_000), bd(1_000_000), bd(-300_000), bd(1_600_000));
        UiHarness.onEdt(() -> {
            for (var kind : ChartKind.values()) {
                var chart = new ChartPanel();
                chart.kind = kind;
                chart.title = "見本 " + kind;
                chart.showValues = true;
                chart.setData(labels,
                        new ChartSeries("売上", ChartPanel.paletteAt(0), a),
                        new ChartSeries("費用", ChartPanel.paletteAt(2), b),
                        new ChartSeries("予算", ChartPanel.paletteAt(1), a).asLine(true));
                chart.setSize(640, 320);
                UiHarness.shoot(chart, "G8_グラフ_" + kind);
            }
            // 長い項目名の横棒 : 名前が左端で切れない (欄を広げ、入らなければ末尾を「…」)
            var hbar = new ChartPanel();
            hbar.kind = ChartKind.HorizontalBar;
            hbar.showValues = true;
            hbar.setData(List.of("業務用パッケージエアコン", "ルームエアコン 6畳用", "とても長い名前の商品で欄に入りきらないもの (業務用・大型・寒冷地向け)"),
                    new ChartSeries("消化率", ChartPanel.paletteAt(0), List.of(bd(35), bd(62), bd(80))));
            hbar.valueSuffix = "%";
            hbar.setSize(640, 240);
            UiHarness.shoot(hbar, "G8_グラフ_横棒_長い名前");

            var empty = new ChartPanel();
            empty.setSize(400, 200);
            UiHarness.shoot(empty, "G8_グラフ_空");
        });
    }

    private static BigDecimal bd(long v) {
        return BigDecimal.valueOf(v);
    }

    /*================================================================
     * 予算
     *==============================================================*/

    @Test
    void 予算入力の画面と作成編集複製() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new BudgetView(s), "G8_予算入力"));

        // 新規
        var year = s.currentFiscalYear();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var b = new Budget();
            b.fiscalYear = year;
            return new BudgetEditForm(s, b);
        }, "G8_予算の作成"));

        // 既存 (明細つき)
        var existing = s.budgets.listBudgets(year).stream().filter(b -> Codes.DeptCommon.equals(b.deptCode)).findFirst()
                .orElse(s.budgets.listBudgets(year).get(0));
        var full = s.budgets.get(existing.budgetId);
        // 全社共通 (*) の予算を開いても、部門は全社共通のまま (C# 版は先頭の部門に変わっていた)
        assertEquals(List.of(), UiHarness.openDialog(() -> new BudgetEditForm(s, full), f -> {
            var form = (BudgetEditForm) f;
            assertEquals(full.deptCode, ((kikan.core.models.Department) form.deptBox().getSelectedItem()).deptCode);
        }, "G8_予算の編集"));

        // 画面から保存する : 年度を足して、そこへ作る
        db.execute("""
                IF NOT EXISTS (SELECT 1 FROM dbo.m_fiscal_year WHERE FiscalYear = 2091)
                    INSERT INTO dbo.m_fiscal_year (FiscalYear, StartDate, EndDate, Status) VALUES (2091, '2091-04-01', '2092-03-31', N'OPEN');
                IF NOT EXISTS (SELECT 1 FROM dbo.m_fiscal_year WHERE FiscalYear = 2092)
                    INSERT INTO dbo.m_fiscal_year (FiscalYear, StartDate, EndDate, Status) VALUES (2092, '2092-04-01', '2093-03-31', N'OPEN');""");
        // 部門の選択肢に出る部門 (全社共通 "*" は選択肢に無いことがある)
        var dept = s.master.listDepartments().get(0).deptCode;
        var errors = UiHarness.openDialog(() -> {
            var b = new Budget();
            b.fiscalYear = 2091;
            b.deptCode = dept;
            return new BudgetEditForm(s, b);
        }, f -> {
            var form = (BudgetEditForm) f;
            var grid = form.linesGrid();
            var col = grid.columns.get("Account");
            var account = (String) col.items().get(0);
            var values = new ArrayList<Object>();
            values.add(account);
            for (int i = 0; i < 12; i++) values.add("");
            values.add("1,200,000");
            values.add("UIテスト");
            var r = grid.rows.add(values.toArray());
            grid.selectRow(r);
            form.doSpreadEvenly();
            assertEquals("100000", grid.rows.get(r).cells("M01").getValue());
            assertEquals("1,200,000", grid.rows.get(r).cells("Total").getValue());
            form.save();
        }, "G8_予算の作成_保存");
        assertEquals(List.of(), errors);
        assertEquals(List.of(), business());
        var created = s.budgets.find(2091, dept);
        assertNotNull(created);
        assertEquals(1, created.lines.size());
        assertEquals(0, new BigDecimal("1200000").compareTo(created.totalAmount));
        assertEquals("2091年度 " + created.deptName + "予算", created.title);

        // 複製の画面 (+5%)
        errors = UiHarness.openDialog(() -> new BudgetCopyForm(s, created), f -> {
            var form = (BudgetCopyForm) f;
            assertEquals(2092, form.yearBox().getSelectedItem());
            form.rateBox().setValue(new BigDecimal("5"));
            form.copy();
        }, "G8_予算の複製");
        assertEquals(List.of(), errors);
        var copied = s.budgets.find(2092, dept);
        assertNotNull(copied);
        assertEquals(0, new BigDecimal("1260000").compareTo(copied.totalAmount));
        assertEquals("2091年度の予算から複製 (増減 +5%)", copied.remarks);

        // 一覧から確定 → 削除できない → 解除
        UiHarness.onEdt(() -> {
            var view = new BudgetView(s);
            view.reloadData();
            view.yearBox().setSelectedItem(2091);
            for (var row : view.budgetsGrid().rows) {
                if (row.tag instanceof Integer id && id == created.budgetId) view.budgetsGrid().selectRow(row.index());
            }
            assertEquals(created.budgetId, view.current().budgetId);
            assertEquals(16, view.linesGrid().columns.count());
            view.doFix();
        });
        assertTrue(s.budgets.get(created.budgetId).isFixed());
        Prompt.testAnswer = "UIテストの解除";
        s.budgets.unfix(s.currentUser(), created.budgetId, "UIテストの解除");
        Prompt.testAnswer = null;
        s.budgets.delete(s.currentUser(), copied.budgetId);
        s.budgets.delete(s.currentUser(), created.budgetId);
        db.execute("DELETE FROM dbo.m_fiscal_year WHERE FiscalYear IN (2091, 2092);");
    }

    /*================================================================
     * 予実対比・管理会計
     *==============================================================*/

    @Test
    void 予実対比と管理会計の画面() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new VarianceView(s), "G8_予実対比"));

        var rows = new int[1];
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new VarianceView(s);
            v.reloadData();
            v.byDeptBox().setSelected(true);
            rows[0] = v.varianceGrid().rows.count();
            return v;
        }, "G8_予実対比_部門でまとめる"));
        assertTrue(rows[0] > 0);

        assertEquals(List.of(), UiHarness.openView(s, () -> new ManagementView(s), "G8_管理会計"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new ManagementView(s).buildBehaviorForm(), "G8_費用の性質"));
    }

    /*================================================================
     * BI
     *==============================================================*/

    @Test
    void 経営ダッシュボードと表示設定() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new BiDashboardView(s), "G8_経営ダッシュボード"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new BiLayoutForm(s), "G8_BI表示設定"));

        // 表示設定から保存 : 3 枚ずつ・全部出す・1 枚は表にする
        var errors = UiHarness.openDialog(() -> new BiLayoutForm(s), f -> {
            var form = (BiLayoutForm) f;
            form.layoutNameBox().setText("G8 UI テスト");
            form.columnCountBox().setValue(3);
            var grid = form.cardsGrid();
            for (var row : grid.rows) row.cells("Visible").setValue(true);
            grid.rows.get(0).cells("Kind").setValue(ChartKinds.name(ChartKinds.Table));
            form.save();
        }, "G8_BI表示設定_保存");
        assertEquals(List.of(), errors);
        assertEquals(List.of(), business());

        var saved = s.layouts.listBiLayouts(s.currentUser().userId).stream()
                .filter(l -> l.layoutName.equals("G8 UI テスト")).findFirst().orElseThrow();
        try {
            assertEquals(3, saved.columnCount);
            assertEquals(BiMetricCatalog.All.length, saved.visibleCards().size());
            assertEquals(ChartKinds.Table, saved.visibleCards().get(0).chartKind);
            assertEquals(s.currentUser().userId, saved.ownerUserId);

            var count = new int[1];
            assertEquals(List.of(), UiHarness.openView(s, () -> {
                var v = new BiDashboardView(s);
                v.reloadData();
                count[0] = v.cardCount();
                return v;
            }, "G8_経営ダッシュボード_3列"));
            assertEquals(BiMetricCatalog.All.length, count[0]);

            // KPI を隠し、2 列にまたがるカードを置く
            saved.showKpi = false;
            saved.cards.get(0).columnSpan = 2;
            s.layouts.saveBiLayout(saved, s.currentUser());
            assertEquals(List.of(), UiHarness.openView(s, () -> new BiDashboardView(s), "G8_経営ダッシュボード_KPIなし"));
        } finally {
            s.layouts.deleteBiLayout(saved.layoutId, s.currentUser());
        }
    }

    @Test
    void 分析用データのコピー画面から実行する() {
        dropBiDb();
        var before = Conv.asString(db.scalar("SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = @K;", p("@K", Codes.CfgBiTargetDatabase)));
        // テスト用 DB の設定だけを、使い捨てのコピー先に向ける
        db.execute("UPDATE dbo.m_system_config SET ConfigValue = @V WHERE ConfigKey = @K;",
                p("@V", BI_DB), p("@K", Codes.CfgBiTargetDatabase));
        try {
            assertEquals(List.of(), UiHarness.openView(s, () -> new BiExportView(s), "G8_分析用データのコピー"));

            Ui.testConfirmAnswer = true;
            var errors = UiHarness.openView(s, () -> {
                var v = new BiExportView(s);
                v.reloadData();
                v.run();
                return v;
            }, "G8_分析用データのコピー_実行後");
            assertEquals(List.of(), errors);
            var msgs = UiHarness.messages();
            assertTrue(msgs.stream().anyMatch(m -> m.startsWith("INFO|") && m.contains("コピーが完了しました")), msgs.toString());

            var last = s.biExport.listSnapshots(1).get(0);
            assertTrue(last.isSuccess(), last.errorMessage);
            assertEquals(BI_DB, last.targetDatabase);
        } finally {
            db.execute("UPDATE dbo.m_system_config SET ConfigValue = @V WHERE ConfigKey = @K;",
                    p("@V", before), p("@K", Codes.CfgBiTargetDatabase));
            dropBiDb();
        }
    }

    /*================================================================
     * 帳票レイアウト
     *==============================================================*/

    @Test
    void 帳票レイアウトの設定画面() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new ReportLayoutView(s), "G8_帳票レイアウト設定"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new ReportLayoutForm(s, ReportCatalog.InvoiceList), "G8_帳票レイアウト設定_請求一覧"));

        // 保存 → 一覧に出る → 削除
        var errors = UiHarness.openDialog(() -> new ReportLayoutForm(s, ReportCatalog.ExpenseList), f -> {
            var editor = ((ReportLayoutForm) f).editor();
            editor.layoutNameBox().setText("G8 UI テスト");
            editor.columnsGrid().rows.get(0).cells("Visible").setValue(false);
            editor.save();
        }, "G8_帳票レイアウト設定_保存後");
        assertEquals(List.of(), errors);
        var saved = s.layouts.listReportLayouts(ReportCatalog.ExpenseList, s.currentUser().userId).stream()
                .filter(l -> l.layoutName.equals("G8 UI テスト")).findFirst().orElseThrow();
        assertEquals(s.currentUser().userId, saved.ownerUserId);
        assertFalse(saved.columns.stream().sorted((a, b) -> Integer.compare(a.displayOrder, b.displayOrder)).findFirst().orElseThrow().isVisible);

        errors = UiHarness.openDialog(() -> new ReportLayoutForm(s, ReportCatalog.ExpenseList), f -> {
            var editor = ((ReportLayoutForm) f).editor();
            assertEquals(saved.layoutId, editor.currentLayout().layoutId);
            editor.delete();
        }, "G8_帳票レイアウト設定_削除後");
        assertEquals(List.of(), errors);
        assertNull(s.layouts.getReportLayout(saved.layoutId));
    }

    /*================================================================
     * グループ会社・連結
     *==============================================================*/

    @Test
    void グループ会社の画面と編集() {
        var gs = groupSession();
        assertEquals(List.of(), UiHarness.openView(gs, () -> new GroupCompanyView(gs), "G8_グループ会社"));

        var company = gs.companies.listCompanies(false).get(1);
        assertEquals(List.of(), UiHarness.openDialog(() -> new CompanyEditForm(gs, company, false), f -> {
            ((CompanyEditForm) f).doTestConnection();
            assertTrue(((CompanyEditForm) f).stateText().contains("接続できます"));
        }, "G8_グループ会社の編集"));

        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var c = new Company();
            c.displayOrder = 50;
            return new CompanyEditForm(gs, c, true);
        }, f -> {
            var form = (CompanyEditForm) f;
            form.codeBox().setText("C099");
            assertEquals("ExpenseAccountingDb_C099", form.dbBox().getText());
        }, "G8_グループ会社の追加"));
    }

    @Test
    void 連結パッケージから精算表まで() {
        var gs = groupSession();
        var actor = gs.currentUser();
        var year = gs.currentFiscalYear();

        // 同じ年度・期の残りを消してから作る
        for (var old : gs.consolidation.listConsolidations().stream().filter(c -> c.fiscalYear == year && c.periodNo == 13).toList()) {
            if (Codes.CnsFixed.equals(old.status)) gs.consolidation.unfix(actor, old.consolidationId);
            gs.consolidation.delete(actor, old.consolidationId);
        }

        assertEquals(List.of(), UiHarness.openDialog(() -> new ConsolidationCreateForm(gs), "G8_連結パッケージの新規作成"));

        // 分散処理 (統制 DB のジョブ) は通さず、1 社ずつサービスで取り込む (画面の [取込] と同じ処理)
        var id = gs.consolidation.create(actor, year, 13, "画面テストの連結", LocalDate.of(year + 1, 3, 31));
        try {
            for (var c : gs.consolidation.listConsolCompanies(id))
                if (!Codes.ConsolNone.equals(c.consolidationScope)) gs.consolidation.importOneCompany(id, c.companyCode);
            gs.consolidation.finishImport(actor, id);
            for (var c : gs.consolidation.listConsolCompanies(id))
                if (!Codes.ConsolNone.equals(c.consolidationScope)) gs.consolidation.extractIntercoFor(id, c.companyCode);
            gs.consolidation.matchInterco(id);

            // 画面の [消去仕訳を自動作成]
            Ui.testConfirmAnswer = true;
            var errors = UiHarness.openView(gs, () -> {
                var v = new ConsolidationView(gs);
                v.reloadData();
                v.select(id);
                v.doGenerateAuto();
                v.select(id);
                return v;
            }, "G8_連結パッケージ");
            assertEquals(List.of(), errors);
            var msgs = UiHarness.messages();
            assertTrue(msgs.stream().anyMatch(m -> m.startsWith("INFO|") && m.contains("消去仕訳を")), msgs.toString());

            var elims = gs.consolidation.listEliminations(id);
            assertFalse(elims.isEmpty());
            assertTrue(elims.stream().allMatch(ConsolElimination::isBalanced));
            assertEquals(Codes.CnsEliminated, gs.consolidation.get(id).status);

            // 消去仕訳の画面 : 既存を開く / 手で 1 件足す
            var first = elims.get(0);
            assertEquals(List.of(), UiHarness.openDialog(() -> new ConsolEliminationForm(gs, first), f -> {
                assertTrue(((ConsolEliminationForm) f).balanceText().contains("(一致)"));
            }, "G8_消去仕訳の編集"));

            errors = UiHarness.openDialog(() -> {
                var e = new ConsolElimination();
                e.consolidationId = id;
                return new ConsolEliminationForm(gs, e);
            }, f -> {
                var form = (ConsolEliminationForm) f;
                form.descBox().setText("画面テストの手入力");
                var grid = form.linesGrid();
                var accounts = grid.columns.get("Account").items();
                var r1 = grid.rows.add("借方", accounts.get(0), null, "借方の行");
                var r2 = grid.rows.add("貸方", accounts.get(1), null, "貸方の行");
                // 入力したときと同じく、値の変更で貸借の表示が変わる
                grid.rows.get(r1).cells("Amount").setValue("1,000");
                grid.rows.get(r2).cells("Amount").setValue("1000");
                assertTrue(form.balanceText().contains("借方 1,000 / 貸方 1,000"), form.balanceText());
                form.save();
            }, "G8_消去仕訳の追加");
            assertEquals(List.of(), errors);
            assertEquals(List.of(), business());
            var manual = gs.consolidation.listEliminations(id).stream().filter(e -> !e.isAuto).toList();
            assertEquals(1, manual.size());
            assertEquals("画面テストの手入力", manual.get(0).description);
            assertEquals(Codes.ElimOther, manual.get(0).elimType);

            // 精算表・統合 BI・連結税務
            var text = new String[1];
            assertEquals(List.of(), UiHarness.openView(gs, () -> {
                var v = new ConsolWorksheetView(gs);
                v.reloadData();
                text[0] = v.profitText();
                return v;
            }, "G8_連結精算表"));
            assertTrue(text[0].contains("親会社株主に帰属する当期純利益"), text[0]);

            assertEquals(List.of(), UiHarness.openView(gs, () -> new GroupBiView(gs), "G8_統合BI"));
            assertEquals(List.of(), UiHarness.openView(gs, () -> new GroupTaxView(gs), "G8_連結税務"));

            // 確定すると自動作成はできない
            gs.consolidation.fix(actor, id);
            assertEquals(List.of(), UiHarness.openView(gs, () -> {
                var v = new ConsolidationView(gs);
                v.reloadData();
                v.select(id);
                v.doGenerateAuto();
                return v;
            }, "G8_連結パッケージ_確定後"));
            assertTrue(business().stream().anyMatch(m -> m.contains("確定済み")), UiHarness.messages().toString());
            gs.consolidation.unfix(actor, id);
        } finally {
            gs.consolidation.delete(actor, id);
        }
    }

    @Test
    void 最小の大きさでも全画面を開ける() {
        int w = UiHarness.MIN_VIEW_WIDTH, h = UiHarness.MIN_VIEW_HEIGHT;
        var gs = groupSession();
        assertEquals(List.of(), UiHarness.openView(s, () -> new BudgetView(s), "G8_最小_予算入力", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new VarianceView(s), "G8_最小_予実対比", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new ManagementView(s), "G8_最小_管理会計", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new BiDashboardView(s), "G8_最小_経営ダッシュボード", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new BiExportView(s), "G8_最小_分析用データのコピー", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new ReportLayoutView(s), "G8_最小_帳票レイアウト設定", w, h));
        assertEquals(List.of(), UiHarness.openView(gs, () -> new GroupCompanyView(gs), "G8_最小_グループ会社", w, h));
        assertEquals(List.of(), UiHarness.openView(gs, () -> new ConsolidationView(gs), "G8_最小_連結パッケージ", w, h));
        assertEquals(List.of(), UiHarness.openView(gs, () -> new ConsolWorksheetView(gs), "G8_最小_連結精算表", w, h));
        assertEquals(List.of(), UiHarness.openView(gs, () -> new GroupBiView(gs), "G8_最小_統合BI", w, h));
        assertEquals(List.of(), UiHarness.openView(gs, () -> new GroupTaxView(gs), "G8_最小_連結税務", w, h));
    }

    @Test
    void 統合BIと連結税務は本番の統制DBのままでも開ける() {
        // UiHarness.session の Session は本番の統制 DB を向く。ここでは読むだけ
        assertEquals(List.of(), UiHarness.openView(s, () -> new GroupBiView(s), "G8_統合BI_本番統制"));
        assertEquals(List.of(), UiHarness.openView(s, () -> new GroupTaxView(s), "G8_連結税務_本番統制"));
        assertEquals(List.of(), UiHarness.openView(s, () -> new ConsolWorksheetView(s), "G8_連結精算表_テストDB"));
        assertEquals(List.of(), UiHarness.openView(s, () -> new ConsolidationView(s), "G8_連結パッケージ_テストDB"));
    }
}
