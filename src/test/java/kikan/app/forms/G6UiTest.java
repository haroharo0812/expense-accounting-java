package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.core.data.Conv;
import kikan.core.models.Codes;
import kikan.core.models.Engineer;
import kikan.core.models.Estimate;
import kikan.core.models.EstimateFilter;
import kikan.core.models.Project;
import kikan.core.models.ProjectProgress;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G6 (工事: 案件・実行予算・労務・進捗・原価・積算・経審・注文請書) の画面を実際に開いて確かめる。
 * 撮影は target/ui-shots/G6_*.png。テスト用 DB (本番の複製) に書き込む。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class G6UiTest {

    private static Session session;

    private static Session s() {
        if (session == null) session = UiHarness.session("admin");
        return session;
    }

    /** 業務エラー (BUSINESS) も含めて、出たメッセージに失敗が無いこと。 */
    private static void assertNoBusinessError() {
        var bad = UiHarness.messages().stream()
                .filter(m -> m.startsWith("BUSINESS|") || m.startsWith("EXCEPTION|") || m.startsWith("WARN|")).toList();
        assertEquals(List.of(), bad);
    }

    private static int scalarInt(String sql, kikan.core.data.Database.Param... ps) {
        return Conv.toInt(s().db.scalar(sql, ps));
    }

    /*================================================================
     * 工事マスタ
     *==============================================================*/

    @Test
    @Order(1)
    void 工事マスタの一覧を開ける() {
        var s = s();
        var ref = new AtomicReference<ProjectListView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new ProjectListView(s);
            ref.set(v);
            return v;
        }, "G6_工事マスタ"));
        assertTrue(UiHarness.onEdt(() -> ref.get().rowCount()) >= 4);
    }

    @Test
    @Order(2)
    void 工事の登録画面で新規に登録できる() {
        var s = s();
        Ui.testConfirmAnswer = true;
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProjectEditForm(s, s.projects.createNew(s.currentUser()), true), f -> {
            var form = (ProjectEditForm) f;
            form.codeBox().setText("G6-UI-001");
            form.nameBox().setText("G6 画面テスト工事");
            form.partnerBox().setSelectedIndex(0);
            form.contractBox().setText("3,300,000");
        }, "G6_工事の登録_新規"));

        UiHarness.onEdt(() -> {
            var form = new ProjectEditForm(s, s.projects.createNew(s.currentUser()), true);
            form.codeBox().setText("G6-UI-001");
            form.nameBox().setText("G6 画面テスト工事");
            form.partnerBox().setSelectedIndex(0);
            form.contractBox().setText("3,300,000");
            form.save();
            form.dispose();
        });
        assertNoBusinessError();
        var saved = s.projects.getByCode("G6-UI-001");
        assertNotNull(saved);
        assertEquals("G6 画面テスト工事", saved.projectName);
        assertEquals(0, new BigDecimal("3300000").compareTo(saved.contractAmount));
        assertEquals(Codes.PjPlanned, saved.status);
    }

    @Test
    @Order(3)
    void 既存のJV工事の編集画面を開いて保存できる() {
        var s = s();
        Ui.testConfirmAnswer = true;
        var jv = s.projects.getByCode("K2026-004");
        var p = s.projects.get(jv.projectId);
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProjectEditForm(s, p, false), "G6_工事の編集_JV"));

        UiHarness.onEdt(() -> {
            var form = new ProjectEditForm(s, s.projects.get(jv.projectId), false);
            assertFalse(form.codeBox().isEnabled());
            assertTrue(form.jvCheck().isSelected());
            assertEquals(p.jvMembers.size(), form.jvGrid().rows.stream().filter(r -> !r.isNewRow()).count());
            form.nameBox().setText(p.projectName + " (画面で更新)");
            // JV の表を画面から直す (C# 版では ReadOnly で入力できなかった不具合を修正)
            assertFalse(form.jvGrid().isReadOnly());
            assertTrue(form.jvGrid().isAllowUserToAddRows());
            var first = form.jvGrid().rows.get(0);
            first.cells("Remarks").setValue("画面で入力");
            form.save();
            form.dispose();
        });
        assertNoBusinessError();
        var after = s.projects.get(jv.projectId);
        assertTrue(after.projectName.endsWith("(画面で更新)"));
        assertEquals(p.jvMembers.size(), after.jvMembers.size());
        assertTrue(after.jvMembers.stream().anyMatch(m -> "画面で入力".equals(m.remarks)));
    }

    @Test
    @Order(4)
    void 一覧から状態を進められる() {
        var s = s();
        Ui.testConfirmAnswer = true;
        var p = s.projects.getByCode("G6-UI-001");
        UiHarness.onEdt(() -> {
            var v = new ProjectListView(s);
            v.reloadData();
            v.selectProject(p.projectId);
            v.clickChangeStatus();      // 計画 → 受注
            v.selectProject(p.projectId);
            v.clickChangeStatus();      // 受注 → 施工中
        });
        assertNoBusinessError();
        assertEquals(Codes.PjActive, s.projects.get(p.projectId).status);
    }

    /*================================================================
     * 実行予算
     *==============================================================*/

    @Test
    @Order(5)
    void 実行予算の画面で版を作って保存し確定できる() {
        var s = s();
        Ui.testConfirmAnswer = true;
        var p = s.projects.getByCode("G6-UI-001");

        // 予算の無い工事 : 新しい版 (未保存) で開く
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProjectBudgetForm(s, p.projectId), f -> {
            var form = (ProjectBudgetForm) f;
            form.grid().rows.add("材料費", "配管材", "", "10", "m", "22000", null, "");
            form.grid().rows.add("外注費", "据付工事", "", "1", "式", "1100000", null, "");
        }, "G6_実行予算_新しい版"));

        UiHarness.onEdt(() -> {
            var form = new ProjectBudgetForm(s, p.projectId);
            form.grid().rows.add("材料費", "配管材", "", "10", "m", "22000", null, "");
            form.grid().rows.add("外注費", "据付工事", "", "1", "式", "1100000", null, "");
            form.save();
            assertTrue(form.totalsLabel().getText().contains("予算合計 1,320,000 円"), form.totalsLabel().getText());
            form.fix();
            form.dispose();
        });
        var bad = UiHarness.messages().stream().filter(m -> m.startsWith("BUSINESS|") || m.startsWith("EXCEPTION|")).toList();
        assertEquals(List.of(), bad);

        var current = s.projectBudget.getCurrentBudget(p.projectId);
        assertNotNull(current);
        assertEquals(0, new BigDecimal("1320000").compareTo(current.totalAmount));
        assertEquals(0, new BigDecimal("1200000").compareTo(current.netAmount));

        // 既存の工事 (確定した版がある) で開く
        var k1 = s.projects.getByCode("K2026-001");
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProjectBudgetForm(s, k1.projectId), "G6_実行予算_既存"));
    }

    /*================================================================
     * 工数入力
     *==============================================================*/

    @Test
    @Order(6)
    void 工数入力の画面で登録できる() {
        var s = s();
        Ui.testConfirmAnswer = true;
        var p = s.projects.getByCode("G6-UI-001");
        var ref = new AtomicReference<ProjectLaborView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new ProjectLaborView(s);
            ref.set(v);
            return v;
        }, "G6_工数入力"));

        var before = scalarInt("SELECT COUNT(*) FROM dbo.t_project_labor WHERE ProjectId = @Id;", p("@Id", p.projectId));
        UiHarness.onEdt(() -> {
            var v = ref.get();
            v.fillInput(p.projectId, s.currentUser().userId, LocalDate.now(), "7.5", "4,000", "据付", "画面テスト");
            v.clickAdd();
        });
        var bad = UiHarness.messages().stream().filter(m -> m.startsWith("BUSINESS|") || m.startsWith("EXCEPTION|")).toList();
        assertEquals(List.of(), bad);
        assertEquals(before + 1, scalarInt("SELECT COUNT(*) FROM dbo.t_project_labor WHERE ProjectId = @Id;", p("@Id", p.projectId)));
        assertEquals(0, new BigDecimal("30000").compareTo(Conv.toDecimal(s.db.scalar(
                "SELECT MAX(Amount) FROM dbo.t_project_labor WHERE ProjectId = @Id;", p("@Id", p.projectId)))));

        // 登録後の一覧を撮る
        assertEquals(List.of(), UiHarness.openView(s, () -> new ProjectLaborView(s), "G6_工数入力_登録後"));
    }

    /*================================================================
     * 出来高査定
     *==============================================================*/

    @Test
    @Order(7)
    void 出来高査定の画面と入力ダイアログ() {
        var s = s();
        Ui.testConfirmAnswer = true;
        assertEquals(List.of(), UiHarness.openView(s, () -> new ProjectProgressView(s), "G6_出来高査定"));

        // 新規の査定 (K2026-002 は工事進行基準)
        var p2 = s.projects.get(s.projects.getByCode("K2026-002").projectId, false);
        var period = kikan.core.Fmt.d(LocalDate.now(), "yyyyMM");
        var progress = s.projectBudget.createProgress(p2.projectId, period);
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProgressEditForm(s, p2, progress), f -> {
            ((ProgressEditForm) f).setValues("60", "4,800,000");
        }, "G6_出来高査定_入力"));

        UiHarness.onEdt(() -> {
            var form = new ProgressEditForm(s, p2, s.projectBudget.createProgress(p2.projectId, period));
            form.setValues("60", "4,800,000");
            assertTrue(form.infoText().contains("請負金額 × 60% = 5,280,000 円"), form.infoText());
            form.save();
            form.dispose();
        });
        var saved = s.projectBudget.listProgress(p2.projectId, period);
        assertEquals(1, saved.size());
        assertEquals(0, new BigDecimal("60").compareTo(saved.get(0).progressRate));

        // 既存の査定 (確定済み) を開く
        ProjectProgress existing = s.projectBudget.listProgress(null, null).stream().filter(ProjectProgress::isFixed).findFirst().orElseThrow();
        var pe = s.projects.get(existing.projectId, false);
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProgressEditForm(s, pe, existing), "G6_出来高査定_既存"));

        // 一覧から確定して収益を計上する
        var progressId = saved.get(0).progressId;
        UiHarness.onEdt(() -> {
            var v = new ProjectProgressView(s);
            v.reloadData();
            v.selectProject(p2.projectId);
            v.selectProgress(progressId);
            v.clickFix();
            v.selectProgress(progressId);
            v.clickPostRevenue();
        });
        var bad = UiHarness.messages().stream().filter(m -> m.startsWith("BUSINESS|") || m.startsWith("EXCEPTION|")).toList();
        assertEquals(List.of(), bad);
        var revenues = s.projectBudget.listRevenue(p2.projectId, null);
        assertEquals(2, revenues.size());
        // 税抜 800 万 × 60% − 計上済み 320 万 = 160 万
        assertEquals(0, new BigDecimal("1600000").compareTo(revenues.get(0).revenueAmount));

        assertEquals(List.of(), UiHarness.openView(s, () -> new ProjectProgressView(s), "G6_出来高査定_計上後"));
    }

    /*================================================================
     * 工事原価管理
     *==============================================================*/

    @Test
    @Order(8)
    void 工事原価管理の画面で配賦を試算して実行できる() {
        var s = s();
        Ui.testConfirmAnswer = true;
        var ref = new AtomicReference<ProjectCostView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new ProjectCostView(s);
            ref.set(v);
            return v;
        }, "G6_工事原価管理"));

        UiHarness.onEdt(() -> {
            var v = ref.get();
            v.selectRule("ALLOC_LABOR");
            v.setPeriod("202608");
            v.clickPreview();
            assertTrue(v.allocationGrid().rows.count() > 0);
            assertTrue(v.summaryText().contains("配賦元 1,827,625 円"), v.summaryText());
            v.clickExecute();
        });
        var bad = UiHarness.messages().stream().filter(m -> m.startsWith("BUSINESS|") || m.startsWith("EXCEPTION|")).toList();
        assertEquals(List.of(), bad);
        assertEquals(1, scalarInt("SELECT COUNT(*) FROM dbo.t_allocation WHERE RuleCode = N'ALLOC_LABOR' AND PeriodYm = N'202608' AND Status = N'POSTED';"));

        assertEquals(List.of(), UiHarness.openView(s, () -> new ProjectCostView(s), "G6_工事原価管理_配賦後"));
    }

    /*================================================================
     * 積算
     *==============================================================*/

    @Test
    @Order(9)
    void 積算の一覧と編集画面() {
        var s = s();
        Ui.testConfirmAnswer = true;
        var ref = new AtomicReference<EstimateListView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new EstimateListView(s);
            ref.set(v);
            v.setRange(LocalDate.of(2020, 1, 1), LocalDate.now());
            return v;
        }, "G6_積算"));

        // 既存の積算を開く
        var existing = s.estimates.search(new EstimateFilter()).get(0);
        var e1 = s.estimates.get(existing.estimateId);
        assertEquals(List.of(), UiHarness.openDialog(() -> new EstimateEditForm(s, e1), "G6_積算の編集_既存"));

        // 新規 : 複合単価を展開して保存
        var composite = s.estimates.listComposites(true).get(0);
        var rates = s.estimates.defaultRates();
        java.util.function.Supplier<Estimate> fresh = () -> {
            var e = new Estimate();
            e.deptCode = s.currentUser().deptCode;
            e.estimateDate = LocalDate.now();
            e.commonTempRate = rates.commonTemp();
            e.siteMgmtRate = rates.siteMgmt();
            e.generalAdminRate = rates.general();
            e.taxCode = "T10";
            return e;
        };
        assertEquals(List.of(), UiHarness.openDialog(() -> new EstimateEditForm(s, fresh.get()), f -> {
            var form = (EstimateEditForm) f;
            form.titleBox().setText("G6 画面テスト積算");
            form.addComposite(composite, new BigDecimal("4"));
        }, "G6_積算の編集_新規"));

        var before = s.estimates.search(new EstimateFilter()).size();
        UiHarness.onEdt(() -> {
            var form = new EstimateEditForm(s, fresh.get());
            form.titleBox().setText("G6 画面テスト積算");
            form.addComposite(composite, new BigDecimal("4"));
            assertTrue(form.totalsText().contains("直接工事費 " + kikan.core.Fmt.n0(kikan.core.Dec.roundHalfUp(composite.totalCost.multiply(new BigDecimal("4")), 0))),
                    form.totalsText());
            form.save();
            form.dispose();
        });
        var bad = UiHarness.messages().stream().filter(m -> m.startsWith("BUSINESS|") || m.startsWith("EXCEPTION|") || m.startsWith("WARN|")).toList();
        assertEquals(List.of(), bad);
        var list = s.estimates.search(new EstimateFilter());
        assertEquals(before + 1, list.size());
        var created = s.estimates.get(list.get(0).estimateId);
        assertEquals("G6 画面テスト積算", created.title);
        // 複合単価コードが保存される (C# 版では落ちていた不具合を修正)
        assertEquals(composite.compositeCode, created.lines.get(0).compositeCode);
        assertEquals("複合単価から展開", created.lines.get(0).remarks);
        assertEquals(composite.compositeName, created.lines.get(0).itemName);

        assertEquals(List.of(), UiHarness.openDialog(() -> new UnitPricePickerForm(s), "G6_単価マスタ"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new CompositePickerForm(s), "G6_複合単価"));
    }

    /*================================================================
     * 経営事項審査
     *==============================================================*/

    @Test
    @Order(10)
    void 経審の画面で評点を試算できる() throws Exception {
        var s = s();
        Ui.testConfirmAnswer = true;
        var ref = new AtomicReference<KeishinView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new KeishinView(s);
            ref.set(v);
            return v;
        }, "G6_経営事項審査"));

        var k = s.keishin.listKeishin().stream().filter(x -> x.keishinNo.equals("KSN-202703-0001")).findFirst().orElseThrow();
        var dir = Files.createTempDirectory("g6keishin");
        UiHarness.onEdt(() -> {
            var v = ref.get();
            v.selectKeishin(k.keishinId);
            assertEquals(k.keishinId, v.current().keishinId);
            v.clickCalculate();
            assertTrue(v.scoresText().contains("= 904"), v.scoresText());
            v.exportReportsForTest(dir);
        });
        var bad = UiHarness.messages().stream().filter(m -> m.startsWith("BUSINESS|") || m.startsWith("EXCEPTION|")).toList();
        assertEquals(List.of(), bad);
        assertEquals(0, new BigDecimal("904").compareTo(s.keishin.get(k.keishinId).scoreP));
        try (var files = Files.list(dir)) {
            assertEquals(4, files.count());
        }

        assertEquals(List.of(), UiHarness.openDialog(() -> new KeishinCreateForm(2026), "G6_経審の新規作成"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new EngineerEditForm(s, new Engineer()), "G6_技術職員の追加"));
        var eng = s.keishin.listEngineers().get(0);
        assertEquals(List.of(), UiHarness.openDialog(() -> new EngineerEditForm(s, s.keishin.getEngineer(eng.engineerId)), "G6_技術職員の編集"));

        // 技術職員を画面から保存する
        UiHarness.onEdt(() -> {
            var form = new EngineerEditForm(s, s.keishin.getEngineer(eng.engineerId));
            form.nameBox().setText(eng.engineerName + "改");
            form.save();
            form.dispose();
        });
        assertEquals(eng.engineerName + "改", s.keishin.getEngineer(eng.engineerId).engineerName);
    }

    /*================================================================
     * 発注書・請書
     *==============================================================*/

    @Test
    @Order(11)
    void 発注書と請書の画面() {
        var s = s();
        Ui.testConfirmAnswer = true;
        var ref = new AtomicReference<AcceptanceView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new AcceptanceView(s);
            ref.set(v);
            return v;
        }, "G6_発注書・請書"));

        var waiting = s.acceptance.search(new kikan.core.models.AcceptanceFilter()).stream()
                .filter(a -> Codes.AccWaiting.equals(a.status)).findFirst().orElseThrow();
        UiHarness.onEdt(() -> {
            var v = ref.get();
            v.selectAcceptance(waiting.acceptanceId);
            v.clickRemind();
            v.selectAcceptance(waiting.acceptanceId);
            v.clickPrint();
        });
        var bad = UiHarness.messages().stream().filter(m -> m.startsWith("BUSINESS|") || m.startsWith("EXCEPTION|")).toList();
        assertEquals(List.of(), bad);
        assertEquals(waiting.reminderCount + 1, s.acceptance.get(waiting.acceptanceId).reminderCount);

        assertEquals(List.of(), UiHarness.openDialog(
                () -> new AcceptanceIssueForm("PO-202609-0004", "テスト外注", new BigDecimal("550000")), "G6_発注書の発行"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new AcceptanceReceiveForm(waiting), f -> {
            ((AcceptanceReceiveForm) f).setAmount(waiting.orderAmount.add(new BigDecimal("2000")));
        }, "G6_請書の受領"));
        UiHarness.onEdt(() -> {
            var form = new AcceptanceReceiveForm(waiting);
            assertEquals("発注額と一致しています。", form.diffText());
            form.setAmount(waiting.orderAmount.add(new BigDecimal("2000")));
            assertEquals("発注額との差 : 2,000 円", form.diffText());
            form.dispose();
        });
    }

    /*================================================================
     * 最小の窓 (メイン画面 1180×720 のときの中の画面) で重ならないこと
     *==============================================================*/

    @Test
    @Order(12)
    void 最小の大きさでも全画面を開ける() {
        var s = s();
        int w = UiHarness.MIN_VIEW_WIDTH, h = UiHarness.MIN_VIEW_HEIGHT;
        assertEquals(List.of(), UiHarness.openView(s, () -> new ProjectListView(s), "G6_最小_工事マスタ", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new ProjectCostView(s), "G6_最小_工事原価管理", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new ProjectLaborView(s), "G6_最小_工数入力", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new ProjectProgressView(s), "G6_最小_出来高査定", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new EstimateListView(s), "G6_最小_積算", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new KeishinView(s), "G6_最小_経営事項審査", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new AcceptanceView(s), "G6_最小_発注書・請書", w, h));
    }
}
