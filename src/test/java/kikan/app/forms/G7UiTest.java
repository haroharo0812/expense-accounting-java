package kikan.app.forms;

import kikan.TestDb;
import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.core.data.Conv;
import kikan.core.models.Assignment;
import kikan.core.models.Codes;
import kikan.core.models.Employee;
import kikan.core.models.EmployeeFilter;
import kikan.core.services.BulletinService;
import kikan.core.services.TaskService;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G7 (社内: 掲示板・作業依頼・人事・給与・源泉徴収票・人員手配) の画面を実際に開いて確かめる。
 * 撮影は target/ui-shots/G7_*.png。テスト用 DB (本番の複製) に書き込む。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class G7UiTest {

    private static Session session;

    private static Session s() {
        if (session == null) session = UiHarness.session("admin");
        return session;
    }

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase();
    }

    /** 業務エラー (BUSINESS) も含めて、出たメッセージに失敗が無いこと。 */
    private static void assertNoBusinessError() {
        var bad = UiHarness.messages().stream().filter(m -> m.startsWith("BUSINESS|") || m.startsWith("EXCEPTION|")).toList();
        assertEquals(List.of(), bad);
    }

    /** 画面をメイン画面と同じ大きさの枠に入れ、操作をしてから撮る (UiHarness.openView の reloadData なし版)。 */
    private static void shootInFrame(ViewBase view, Runnable action, String name) {
        UiHarness.onEdt(() -> {
            var frame = new javax.swing.JFrame(name);
            try {
                frame.setUndecorated(true);
                frame.getContentPane().add(view);
                frame.setSize(1440, 860);
                frame.setLocation(-3000, 0);
                frame.setVisible(true);
                frame.validate();
                action.run();
                frame.validate();
                UiHarness.shoot(frame.getContentPane(), name);
            } finally {
                frame.dispose();
            }
        });
    }

    private static void savePng(BufferedImage img, String name) throws Exception {
        Files.createDirectories(UiHarness.SHOTS);
        ImageIO.write(img, "png", new File(UiHarness.SHOTS.resolve(name + ".png").toString()));
    }

    /*================================================================
     * 掲示板
     *==============================================================*/

    @Test
    @Order(1)
    void 掲示板を開いて新規作成から公開と既読と掲載終了まで() {
        var s = s();
        Ui.testConfirmAnswer = true;

        // 新規作成 (宛先は 部門 + 個人)
        var title = unique("G7画面 掲示 ");
        var newForm = new AtomicReference<BulletinEditForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new BulletinEditForm(s, BulletinService.createNew());
            newForm.set(f);
            return f;
        }, f -> {
            var form = (BulletinEditForm) f;
            form.fill(title, "全社の皆さまへ\r\n点検のお知らせです。", Codes.BoardRule, Codes.ImpHigh, true);
            form.clearTargets();
            // 表を利用者と同じように編集する (C# 版は ReadOnly で編集できなかった)
            assertTrue(form.typeTargetRow("部門", "部門:D200 工事部"));
            assertTrue(form.typeTargetRow("個人", "個人:" + s.currentUser().userId + " " + s.currentUser().userName));
            assertEquals("部門:D200 工事部 に所属する人", form.noteOf(0));
            assertFalse(form.noteEditable());
        }, "G7_掲示の作成"));

        UiHarness.onEdt(() -> newForm.get().clickSave(true));
        assertNoBusinessError();
        var id = Conv.toInt(TestDb.database().scalar("SELECT BulletinId FROM dbo.t_bulletin WHERE Title = @T;", p("@T", title)));
        var saved = s.bulletin.get(s.currentUser(), id);
        assertEquals(Codes.BoardPublished, saved.status);
        assertEquals(Codes.BoardRule, saved.category);
        assertTrue(saved.isPinned);
        assertEquals(2, saved.targets.size());
        assertEquals("D200", saved.targets.get(0).targetKey);

        // 既存の掲示の編集画面 : 宛先にロールを足して保存
        var editForm = new AtomicReference<BulletinEditForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new BulletinEditForm(s, s.bulletin.get(s.currentUser(), id));
            editForm.set(f);
            return f;
        }, f -> assertTrue(((BulletinEditForm) f).typeTargetRow("ロール", "ロール:ACCOUNTING 経理")), "G7_掲示の編集"));
        UiHarness.onEdt(() -> editForm.get().clickSave(false));
        assertNoBusinessError();
        var edited = s.bulletin.get(s.currentUser(), id);
        assertEquals(3, edited.targets.size());
        assertTrue(edited.targets.stream().anyMatch(t -> Codes.TargetRole.equals(t.targetType) && "ACCOUNTING".equals(t.targetKey)));

        // 一覧 : 自分宛て (個人あてで届く) → 選ぶと既読になる
        var view = new AtomicReference<BulletinView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new BulletinView(s);
            view.set(v);
            return v;
        }, "G7_掲示板"));
        UiHarness.onEdt(() -> {
            view.get().reloadData();
            view.get().selectBulletin(id);
        });
        assertEquals(title, view.get().detailTitleText());
        assertTrue(s.bulletin.get(s.currentUser(), id).isRead);

        // 既読状況
        UiHarness.onEdt(() -> view.get().clickReaders());
        var info = UiHarness.messages().stream().filter(m -> m.startsWith("INFO|既読状況|")).findFirst().orElseThrow();
        assertTrue(info.contains("既読 1 人"), info);
        assertTrue(info.contains("── 未読 ──"));

        // 自分宛て以外も表示 → 掲載終了
        UiHarness.onEdt(() -> {
            view.get().setAllPosts(true);
            view.get().selectBulletin(id);
            view.get().clickClose();
        });
        assertNoBusinessError();
        assertEquals(Codes.BoardClosed, s.bulletin.get(s.currentUser(), id).status);
        shootInFrame(view.get(), () -> { }, "G7_掲示板_すべて");
    }

    /*================================================================
     * 作業依頼
     *==============================================================*/

    @Test
    @Order(2)
    void 作業依頼を作成し担当と履歴と進捗を更新する() {
        var s = s();
        Ui.testConfirmAnswer = true;
        var tanaka = s.master.listUsers().stream().filter(u -> u.loginId.equals("tanaka")).findFirst().orElseThrow();

        var title = unique("G7画面 作業 ");
        var form = new AtomicReference<TaskEditForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new TaskEditForm(s, TaskService.createNew(s.currentUser()));
            form.set(f);
            return f;
        }, f -> ((TaskEditForm) f).fill(title, tanaka.userId, Codes.WorkAssigned), "G7_作業依頼の作成"));

        UiHarness.onEdt(() -> form.get().clickSave());
        assertNoBusinessError();
        var taskId = form.get().task().taskId;
        assertTrue(taskId > 0);
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.startsWith("INFO|情報|保存しました。番号 : TSK-")));

        // 既存の作業依頼を開いて、履歴にコメントを足す
        var edit = new AtomicReference<TaskEditForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new TaskEditForm(s, s.tasks.get(taskId));
            edit.set(f);
            return f;
        }, f -> {
            var ef = (TaskEditForm) f;
            ef.fillComment("現地を確認しました", "1.5");
            ef.clickAddComment();
        }, "G7_作業依頼の編集"));
        assertNoBusinessError();
        assertEquals(2, edit.get().historyCount());
        assertEquals(0, new BigDecimal("1.5").compareTo(s.tasks.get(taskId).actualHours));

        // 進捗の更新ダイアログ (完了を選ぶと 100%)
        var progress = new AtomicReference<TaskProgressForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new TaskProgressForm(s, s.tasks.get(taskId));
            progress.set(f);
            return f;
        }, f -> ((TaskProgressForm) f).fill(Codes.WorkDone, "2", "完了"), "G7_進捗の更新"));
        assertEquals(100, progress.get().progressValue());
        s.tasks.updateProgress(s.currentUser(), taskId, progress.get().newStatus(), progress.get().newProgress(),
                progress.get().spentHours(), progress.get().comment());

        // 一覧 (すべて・未完了以外も) → 取消
        var view = new AtomicReference<TaskListView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new TaskListView(s);
            view.set(v);
            return v;
        }, "G7_作業依頼"));
        UiHarness.onEdt(() -> {
            view.get().setScope(3);
            view.get().setOpenOnly(false);
        });
        assertTrue(view.get().rowCount() > 0);
        assertTrue(view.get().workloadText().startsWith("担当者ごとの未完了") || view.get().workloadText().equals("未完了の作業はありません。"));
        UiHarness.onEdt(() -> {
            view.get().selectTask(taskId);
            view.get().clickCancel();
        });
        assertNoBusinessError();
        assertEquals(Codes.WorkCanceled, s.tasks.get(taskId).status);
        shootInFrame(view.get(), () -> { }, "G7_作業依頼_すべて");
    }

    /*================================================================
     * 社員マスタ
     *==============================================================*/

    @Test
    @Order(3)
    void 社員を登録し編集し異動を登録する() {
        var s = s();
        Ui.testConfirmAnswer = true;

        var no = unique("G7U");
        var form = new AtomicReference<EmployeeEditForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new EmployeeEditForm(s, new Employee());
            form.set(f);
            return f;
        }, f -> {
            var ef = (EmployeeEditForm) f;
            ef.fill(no, "画面", "花子", new BigDecimal("260000"));
            ef.setBirth(LocalDate.of(1992, 3, 3));
            ef.selectDept("D300");
            ef.selectPosition("P60");
            assertTrue(ef.typePayRow("資格手当", "12000"));   // C# 版は ReadOnly で編集できなかった
        }, "G7_社員の登録"));
        assertTrue(form.get().estimateText().contains("基本給 260,000 + 役職手当 15,000"), form.get().estimateText());

        UiHarness.onEdt(() -> form.get().clickSave());
        assertNoBusinessError();
        var f = new EmployeeFilter();
        f.keyword = no;
        f.status = null;
        var created = s.employees.search(f);
        assertEquals(1, created.size());
        var emp = s.employees.get(created.get(0).employeeId);
        assertEquals("D300", emp.deptCode);
        assertEquals("P60", emp.positionCode);
        assertEquals(1, emp.fixedPays.size());
        assertEquals(0, new BigDecimal("12000").compareTo(emp.fixedPays.get(0).amount));

        // 既存の社員 (基本給を変えて保存 → 給与改定の履歴)
        var edit = new AtomicReference<EmployeeEditForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var ef = new EmployeeEditForm(s, s.employees.get(emp.employeeId));
            edit.set(ef);
            return ef;
        }, "G7_社員の編集"));
        UiHarness.onEdt(() -> {
            edit.get().fill(no, "画面", "花子", new BigDecimal("270000"));
            assertTrue(edit.get().editPayAmount(0, "13000"));        // 既存の手当の金額を直す
            assertTrue(edit.get().typePayRow("家族手当", "8000"));   // 手当を足す
            edit.get().clickSave();
        });
        assertNoBusinessError();
        assertTrue(s.employees.listHistory(emp.employeeId).stream().anyMatch(h -> Codes.HrSalary.equals(h.eventType)));
        var pays = s.employees.get(emp.employeeId).fixedPays;
        assertEquals(2, pays.size());
        assertTrue(pays.stream().anyMatch(x -> x.payItemCode.equals("QUALIFY") && x.amount.compareTo(new BigDecimal("13000")) == 0));
        assertTrue(pays.stream().anyMatch(x -> x.payItemCode.equals("FAMILY") && x.amount.compareTo(new BigDecimal("8000")) == 0));

        // 異動の登録
        var hist = new AtomicReference<EmployeeHistoryForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var hf = new EmployeeHistoryForm(s, s.employees.get(emp.employeeId));
            hist.set(hf);
            return hf;
        }, hf -> ((EmployeeHistoryForm) hf).fill(Codes.HrLeave, "育児休業"), "G7_人事異動の登録"));
        UiHarness.onEdt(() -> hist.get().clickSave());
        assertNoBusinessError();
        assertTrue(s.employees.listHistory(emp.employeeId).stream().anyMatch(h -> "育児休業".equals(h.description)));

        // 一覧と履歴
        var view = new AtomicReference<EmployeeListView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new EmployeeListView(s);
            view.set(v);
            return v;
        }, "G7_社員マスタ"));
        assertTrue(view.get().rowCount() > 0);
        assertTrue(view.get().summaryText().contains("名 (在籍"));
        shootInFrame(view.get(), () -> view.get().selectEmployee(emp.employeeId), "G7_社員マスタ_履歴");
        assertTrue(view.get().historyCount() >= 3);
    }

    /*================================================================
     * 給与計算・給与明細・源泉徴収票
     *==============================================================*/

    @Test
    @Order(4)
    void 給与の作成と計算と勤怠と明細と確定と源泉徴収票() throws Exception {
        var s = s();
        Ui.testConfirmAnswer = true;

        // 対象年月の作成 (2026 年 12 月)
        var create = new AtomicReference<PayrollCreateForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new PayrollCreateForm(s);
            create.set(f);
            return f;
        }, f -> ((PayrollCreateForm) f).select(2026, 12), "G7_対象年月の作成"));
        assertEquals(LocalDate.of(2027, 1, 25), create.get().payDateValue());   // 翌月 25 日
        UiHarness.onEdt(() -> create.get().clickCreate());
        assertNoBusinessError();
        var payrollId = create.get().createdPayrollId();
        assertTrue(payrollId > 0);

        // 一覧で選んで計算
        var view = new AtomicReference<PayrollView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new PayrollView(s);
            view.set(v);
            return v;
        }, "G7_給与計算_一覧"));
        UiHarness.onEdt(() -> {
            view.get().selectPayroll(payrollId);
            view.get().clickCalculate();
        });
        assertNoBusinessError();
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.startsWith("INFO|情報|計算しました。")));
        var targets = s.employees.listPayrollTargets().size();
        assertEquals(targets, view.get().detailCount());
        assertTrue(view.get().statusText().startsWith("2026年12月分 : "), view.get().statusText());

        // 勤怠の入力 → 保存 (再計算は画面側の処理)
        var detail = view.get().current().details.get(0);
        var input = new AtomicReference<PayrollInputForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new PayrollInputForm(s, view.get().current(), detail);
            input.set(f);
            return f;
        }, f -> ((PayrollInputForm) f).fill(new BigDecimal("21"), new BigDecimal("10.5"), new BigDecimal("3000")), "G7_勤怠の入力"));
        UiHarness.onEdt(() -> input.get().clickSave());
        assertNoBusinessError();
        s.payroll.calculate(s.currentUser(), payrollId);
        var recalculated = s.payroll.get(payrollId).details.stream()
                .filter(d -> d.employeeId == detail.employeeId).findFirst().orElseThrow();
        assertEquals(0, new BigDecimal("10.5").compareTo(recalculated.overtimeHours));
        assertEquals(0, new BigDecimal("3000").compareTo(recalculated.lines.stream()
                .filter(l -> l.payItemCode.equals("OTHERDED")).findFirst().orElseThrow().amount));

        shootInFrame(view.get(), () -> {
            view.get().reloadData();
            view.get().selectPayroll(payrollId);
        }, "G7_給与計算_計算後");

        // 給与明細と印刷の絵
        var payroll = s.payroll.get(payrollId);
        var one = s.payroll.getDetail(recalculated.payrollDetailId);
        var slipForm = new AtomicReference<PaySlipForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new PaySlipForm(s, payroll, one);
            slipForm.set(f);
            return f;
        }, "G7_給与明細"));
        assertEquals(one.earnings().size() + 1, slipForm.get().earningRows());
        assertEquals(one.deductions().size() + 1, slipForm.get().deductionRows());
        savePng(UiHarness.onEdt(() -> slipForm.get().renderPage(0.8)), "G7_給与明細_印刷");
        assertEquals(List.of(), UiHarness.openDialog(
                () -> new SlipPrintPreview(slipForm.get().drawer()), "G7_給与明細_印刷プレビュー"));

        // 確定して仕訳 (その他控除 3,000 円がある状態のまま確定できる。C# 版はここで貸借不一致の業務エラーになった)
        UiHarness.onEdt(() -> {
            view.get().reloadData();
            view.get().selectPayroll(payrollId);
            view.get().clickFix();
        });
        assertNoBusinessError();
        var fixedPayroll = s.payroll.get(payrollId);
        assertTrue(fixedPayroll.isFixed());
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.contains("確定しました。給与仕訳 (仕訳ID")));
        record J(BigDecimal debit, BigDecimal credit) { }
        var j = TestDb.database().queryFirst("SELECT TotalDebit, TotalCredit FROM dbo.t_journal WHERE JournalId = @Id;",
                r -> new J(r.getDecimal(0), r.getDecimal(1)), p("@Id", fixedPayroll.journalId));
        assertEquals(0, j.debit().compareTo(j.credit()));

        // 源泉徴収票 (2026 年)
        var ws = new AtomicReference<WithholdingSlipView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new WithholdingSlipView(s);
            ws.set(v);
            return v;
        }, "G7_源泉徴収票_一覧"));
        UiHarness.onEdt(() -> {
            ws.get().setYear(2026);
            ws.get().clickCreate();
        });
        assertNoBusinessError();
        assertTrue(ws.get().rowCount() > 0);
        assertTrue(ws.get().summaryText().contains("源泉徴収税額"), ws.get().summaryText());
        shootInFrame(ws.get(), () -> { }, "G7_源泉徴収票_作成後");

        var slip = ws.get().first();
        var wf = new AtomicReference<WithholdingSlipForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new WithholdingSlipForm(s, slip);
            wf.set(f);
            return f;
        }, "G7_源泉徴収票"));
        savePng(UiHarness.onEdt(() -> wf.get().renderPage(0.8)), "G7_源泉徴収票_印刷");

        UiHarness.onEdt(() -> {
            ws.get().reloadData();
            ws.get().clickFix();
        });
        assertNoBusinessError();
        assertEquals(Codes.SlipFixed, s.payroll.listSlips(2026).stream().filter(x -> x.slipId == slip.slipId).findFirst().orElseThrow().status);
    }

    /*================================================================
     * 人員手配
     *==============================================================*/

    @Test
    @Order(5)
    void 人員手配を登録し重なりを表示し確定する() {
        var s = s();
        Ui.testConfirmAnswer = true;

        var f = new EmployeeFilter();
        var emp = s.employees.search(f).get(0);
        var from = LocalDate.of(LocalDate.now().getYear(), LocalDate.now().getMonthValue(), 1);

        var count = new AtomicInteger();
        var form = new AtomicReference<AssignmentEditForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var a = new Assignment();
            a.startDate = from;
            a.endDate = from.plusDays(6);
            var ef = new AssignmentEditForm(s, a);
            form.set(ef);
            return ef;
        }, ef -> {
            var af = (AssignmentEditForm) ef;
            af.fill(Codes.AsgProject, emp.employeeId, 80, new BigDecimal("40"));
            af.selectFirstTarget();   // 新規では手配先は未選択 (C# 版と同じ)
            count.set(af.targetCount());
        }, "G7_人員手配の登録"));
        assertTrue(count.get() > 0);
        assertTrue(form.get().overlapText().startsWith("この期間"), form.get().overlapText());

        UiHarness.onEdt(() -> form.get().clickSave());
        assertNoBusinessError();
        var id = Conv.toInt(TestDb.database().scalar(
                "SELECT MAX(AssignmentId) FROM dbo.t_assignment WHERE EmployeeId = @E AND AllocationRate = 80;", p("@E", emp.employeeId)));
        var saved = s.assignments.get(id);
        assertEquals(from, saved.startDate);
        assertEquals(Codes.AsgPlanned, saved.status);

        // 既存の手配の編集画面
        assertEquals(List.of(), UiHarness.openDialog(() -> new AssignmentEditForm(s, s.assignments.get(id)), "G7_人員手配の編集"));

        var view = new AtomicReference<AssignmentView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new AssignmentView(s);
            view.set(v);
            return v;
        }, "G7_人員手配"));
        assertTrue(view.get().rowCount() > 0);
        assertTrue(view.get().workloadCount() > 0);
        assertTrue(view.get().summaryText().contains("件 / 予定工数"), view.get().summaryText());
        UiHarness.onEdt(() -> {
            view.get().selectAssignment(id);
            view.get().clickConfirm();
        });
        assertNoBusinessError();
        assertEquals(Codes.AsgConfirmed, s.assignments.get(id).status);
    }

    /*================================================================
     * 最小の大きさ (メイン画面の最小 1180×720 の中の画面) で重なり・文字切れが無いこと
     *==============================================================*/

    @Test
    @Order(6)
    void 最小の大きさでも全画面を開ける() {
        var s = s();
        int w = UiHarness.MIN_VIEW_WIDTH, h = UiHarness.MIN_VIEW_HEIGHT;
        assertEquals(List.of(), UiHarness.openView(s, () -> new BulletinView(s), "G7_最小_掲示板", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new TaskListView(s), "G7_最小_作業依頼", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new EmployeeListView(s), "G7_最小_社員マスタ", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new PayrollView(s), "G7_最小_給与計算", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new WithholdingSlipView(s), "G7_最小_源泉徴収票", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new AssignmentView(s), "G7_最小_人員手配", w, h));
    }
}
