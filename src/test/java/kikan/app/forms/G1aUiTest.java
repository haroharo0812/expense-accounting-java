package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.app.controls.EvidenceAddForm;
import kikan.app.win.FormBase;
import kikan.core.models.Codes;
import kikan.core.models.EvidenceSource;
import kikan.core.models.EvidenceStorage;
import kikan.core.models.ExpenseLine;
import kikan.core.models.ExpenseRequest;
import kikan.core.services.G1aTestData;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static kikan.core.services.G1aTestData.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G1a (経費・申請・承認) の画面を実際に開いて撮影し、主な操作の結果を DB で確かめる。
 * 証憑の保管先は一時フォルダにする (C# 版の receipts フォルダに書かない)。
 */
class G1aUiTest {

    private static Path store;
    private static Path src;

    @BeforeAll
    static void setUp() {
        store = tempDir("g1a_ui_store");
        src = tempDir("g1a_ui_src");
    }

    @AfterAll
    static void tearDown() {
        deleteTree(store);
        deleteTree(src);
    }

    private static Session session(String loginId) {
        var s = UiHarness.session(loginId);
        s.settings.receiptFolder = store.toString();
        return s;
    }

    private static Path sampleFile(String name) throws Exception {
        var p = src.resolve(name);
        Files.writeString(p, "sample " + name, StandardCharsets.UTF_8);
        return p;
    }

    private static List<String> businessErrors() {
        return UiHarness.messages().stream().filter(m -> m.startsWith("BUSINESS|") || m.startsWith("EXCEPTION|")).toList();
    }

    /*================================================================
     * 一覧画面
     *==============================================================*/

    @Test
    void 経費申請一覧を開く() {
        newExpenseDraft("G1a UI 一覧", 3300);
        var s = session("yamada");
        var view = new AtomicReference<ExpenseListView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new ExpenseListView(s);
            view.set(v);
            return v;
        }, "G1a_経費申請一覧"));
        assertTrue(view.get().grid().rows.count() > 0);
        assertTrue(view.get().summaryText().matches("\\d+ 件   合計 [\\d,]+ 円"), view.get().summaryText());
    }

    @Test
    void 経費申請一覧_すべての申請を管理者で開く() {
        var s = session("admin");
        var view = new AtomicReference<ExpenseListView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new ExpenseListView(s);
            v.setScope(2);
            view.set(v);
            return v;
        }, "G1a_経費申請一覧_すべて"));
        assertTrue(view.get().grid().rows.count() > 0);
    }

    @Test
    void 承認待ちを開いてまとめて承認する() {
        var a = newExpenseDraft("G1a UI 承認待ち A", 2200);
        var b = newExpenseDraft("G1a UI 承認待ち B", 1100);
        expense().submit(user("yamada"), a);
        expense().submit(user("yamada"), b);
        var g = newRingiDraft("G1a UI 承認待ち 稟議", 30_000);
        general().submit(user("yamada"), g);

        var s = session("suzuki");
        var view = new AtomicReference<ApprovalInboxView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new ApprovalInboxView(s);
            view.set(v);
            return v;
        }, "G1a_承認待ち"));
        var v = view.get();
        assertTrue(v.tabTitle(0).startsWith("経費精算 ("), v.tabTitle(0));
        assertTrue(v.tabTitle(1).startsWith("稟議・その他の申請 ("), v.tabTitle(1));
        assertTrue(v.summaryText().startsWith("表示中 "), v.summaryText());

        // 経費精算のタブで 2 件をまとめて承認
        UiHarness.onEdt(() -> v.approveMany(List.of(a, b), "まとめて承認"));
        assertEquals(2, expenseStep(a));
        assertEquals(2, expenseStep(b));
        assertTrue(UiHarness.messages().contains("INFO|情報|2 件を承認しました。"), UiHarness.messages().toString());

        // 稟議のタブ
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v2 = new ApprovalInboxView(s);
            view.set(v2);
            return v2;
        }, "G1a_承認待ち_稟議"));
        UiHarness.onEdt(() -> view.get().selectTab(1));
        UiHarness.shoot(view.get(), "G1a_承認待ち_稟議タブ");
        UiHarness.onEdt(() -> view.get().approveMany(List.of(g), null));
        assertEquals(2, generalStep(g));
    }

    @Test
    void 申請一覧_稟議などを開く() {
        newRingiDraft("G1a UI 申請一覧", 10_000);
        var s = session("yamada");
        var view = new AtomicReference<GeneralRequestListView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new GeneralRequestListView(s);
            view.set(v);
            return v;
        }, "G1a_申請一覧"));
        assertTrue(view.get().grid().rows.count() > 0);
    }

    /*================================================================
     * 経費申請の作成・編集
     *==============================================================*/

    @Test
    void 経費申請の作成画面で明細を足して下書き保存する() throws Exception {
        var s = session("yamada");
        var req = new ExpenseRequest();
        var u = s.currentUser();
        req.applicantUserId = u.userId;
        req.applicantName = u.userName;
        req.deptCode = u.deptCode;
        req.deptName = u.deptName;
        req.requestDate = LocalDate.now();
        var file = sampleFile("ui_receipt.pdf");

        var form = new AtomicReference<ExpenseEditForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new ExpenseEditForm(s, req);
            form.set(f);
            return f;
        }, f -> {
            var ef = (ExpenseEditForm) f;
            ef.setTitleText("G1a UI 新規下書き");
            ef.addLineForTest(G1aTestData.line(5500));
            ef.addLineForTest(G1aTestData.line(1100));
            ef.evidencePanel().addFiles(new String[] {file.toString()}, EvidenceStorage.Copy, false, null);
        }, "G1a_経費申請の作成"));

        var f = form.get();
        assertEquals(2, f.linesGrid().rows.count());
        assertTrue(f.totalsText().startsWith("件数 2 件    税込合計 6,600 円    費用計上額 6,000 円\r\n控除対象消費税 600 円"), f.totalsText());
        assertEquals(List.of("問題は見つかりませんでした。"), f.issueTexts());
        assertEquals("添付予定 1 件 (申請を保存すると登録されます)", f.evidencePanel().summaryText());

        UiHarness.onEdt(() -> f.runSave(false));
        assertEquals(List.of(), businessErrors());
        var id = f.request().requestId;
        assertTrue(id > 0);
        assertEquals(Codes.ReqDraft, expenseStatus(id));
        assertEquals(1, s.evidence.countFor(EvidenceSource.ExpenseRequest, id));
        assertTrue(UiHarness.messages().contains("INFO|情報|下書きを保存しました。\n申請番号 : " + f.request().requestNo), UiHarness.messages().toString());
    }

    @Test
    void 経費申請の編集画面から申請する() {
        var id = newExpenseDraft("G1a UI 編集して申請", 3300, 2200);
        var s = session("yamada");
        var req = s.expense.get(id);

        var form = new AtomicReference<ExpenseEditForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new ExpenseEditForm(s, req);
            form.set(f);
            return f;
        }, "G1a_経費申請の編集"));
        assertEquals(2, form.get().linesGrid().rows.count());

        Ui.testConfirmAnswer = true;
        UiHarness.onEdt(() -> form.get().runSave(true));
        assertEquals(List.of(), businessErrors());
        assertEquals(Codes.ReqPending, expenseStatus(id));
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.startsWith("CONFIRM|申請の確認|この内容で申請しますか?")), UiHarness.messages().toString());
    }

    @Test
    void 経費申請の作成画面_証憑タブと入力チェック() {
        var s = session("yamada");
        var req = new ExpenseRequest();
        req.applicantUserId = s.currentUser().userId;
        req.deptCode = s.currentUser().deptCode;
        req.paymentMethod = Codes.PayAdvance;
        req.advanceAmount = new BigDecimal("10000");

        var form = new AtomicReference<ExpenseEditForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new ExpenseEditForm(s, req);
            form.set(f);
            return f;
        }, f -> {
            var l = G1aTestData.line(3300);
            l.hasInvoiceReg = false;
            l.invoiceRegNo = null;
            ((ExpenseEditForm) f).addLineForTest(l);
        }, "G1a_経費申請の作成_仮払と警告"));
        var f = form.get();
        assertTrue(f.totalsText().contains("\r\n仮払 10,000 円 → 返金 6,700 円"), f.totalsText());
        assertTrue(f.issueTexts().get(0).startsWith("[エラー] 件名"), f.issueTexts().toString());

        // 件名が無いと保存できない
        UiHarness.onEdt(() -> f.runSave(false));
        assertTrue(UiHarness.messages().contains("WARN|確認|件名を入力してください。"), UiHarness.messages().toString());

        assertEquals(List.of(), UiHarness.openDialog(() -> new ExpenseEditForm(s, new ExpenseRequest()), ff -> ((ExpenseEditForm) ff).selectSideTab(1),
                "G1a_経費申請の作成_証憑タブ"));
    }

    @Test
    void 経費明細の入力画面() {
        var s = session("yamada");
        var line = new ExpenseLine();
        line.expenseDate = LocalDate.now();
        line.deptCode = "D100";

        var form = new AtomicReference<ExpenseLineForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new ExpenseLineForm(s, line, "D100");
            form.set(f);
            return f;
        }, f -> ((ExpenseLineForm) f).setInput("E110", "取引先との会食", new BigDecimal("11000"), true), "G1a_経費明細の追加"));
        var f = form.get();
        assertEquals("経費明細の追加", f.getTitle());
        assertTrue(f.calcText().contains("10,000"), f.calcText());

        UiHarness.onEdt(f::apply);
        var r = f.result();
        assertEquals("E110", r.categoryCode);
        assertEquals("6230", r.accountCode);
        assertEquals(0, new BigDecimal("11000").compareTo(r.amount));
        assertEquals(0, new BigDecimal("1000").compareTo(r.taxAmount));
        assertEquals("T10", r.taxCode);

        // 既存の明細の編集
        var existing = G1aTestData.line(2200);
        existing.lineId = 5;
        existing.categoryName = "消耗品";
        assertEquals(List.of(), UiHarness.openDialog(() -> new ExpenseLineForm(s, existing, "D100"), "G1a_経費明細の編集"));

        // 摘要が無いと確定できない
        var empty = new AtomicReference<ExpenseLineForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var ff = new ExpenseLineForm(s, new ExpenseLine(), "D100");
            empty.set(ff);
            return ff;
        }, ff -> ((ExpenseLineForm) ff).apply(), "G1a_経費明細の追加_未入力"));
        assertTrue(UiHarness.messages().contains("WARN|確認|摘要を入力してください。"), UiHarness.messages().toString());
    }

    /*================================================================
     * 経費申請の詳細・承認
     *==============================================================*/

    @Test
    void 経費申請の詳細画面から多段承認と差戻しをする() throws Exception {
        var id = newExpenseDraft("G1a UI 詳細で承認", 3300, 1100);
        expense().submit(user("yamada"), id, "申請します");
        evidence(store).register(user("yamada"), EvidenceSource.ExpenseRequest, id, null, sampleFile("detail.pdf").toString());

        // 申請者本人 : 承認ボタンは出ない
        var mine = new AtomicReference<ExpenseDetailForm>();
        var s0 = session("yamada");
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new ExpenseDetailForm(s0, id);
            mine.set(f);
            return f;
        }, "G1a_経費申請の詳細_申請者"));
        assertFalse(mine.get().canApproveVisible());

        // 部門長 : 承認
        var s1 = session("suzuki");
        var form = new AtomicReference<ExpenseDetailForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new ExpenseDetailForm(s1, id);
            form.set(f);
            return f;
        }, "G1a_経費申請の詳細_部門長"));
        assertTrue(form.get().canApproveVisible());
        UiHarness.onEdt(() -> form.get().doAct("APPROVE", "OK"));
        assertEquals(List.of(), businessErrors());
        assertEquals(2, expenseStep(id));
        assertFalse(form.get().canApproveVisible());
        assertEquals(2, form.get().historyGrid().rows.count());

        // 経理 : 承認 → 承認済み。仕訳の起票ボタンが出る
        var s2 = session("keiri");
        var form2 = new AtomicReference<ExpenseDetailForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new ExpenseDetailForm(s2, id);
            form2.set(f);
            return f;
        }, f -> ((ExpenseDetailForm) f).doAct("APPROVE", null), "G1a_経費申請の詳細_承認済み"));
        assertEquals(Codes.ReqApproved, expenseStatus(id));
        assertTrue(form2.get().journalizeVisible());

        // 差戻し
        var id2 = newExpenseDraft("G1a UI 詳細で差戻し", 2200);
        expense().submit(user("yamada"), id2);
        assertEquals(List.of(), UiHarness.openDialog(() -> new ExpenseDetailForm(s1, id2),
                f -> ((ExpenseDetailForm) f).doAct("RETURN", "金額を確認してください"), "G1a_経費申請の詳細_差戻し"));
        assertEquals(Codes.ReqReturned, expenseStatus(id2));

        // 却下
        var id3 = newExpenseDraft("G1a UI 詳細で却下", 2200);
        expense().submit(user("yamada"), id3);
        assertEquals(List.of(), UiHarness.openDialog(() -> new ExpenseDetailForm(s1, id3),
                f -> ((ExpenseDetailForm) f).doAct("REJECT", "対象外"), "G1a_経費申請の詳細_却下"));
        assertEquals(Codes.ReqRejected, expenseStatus(id3));
    }

    /*================================================================
     * 稟議など
     *==============================================================*/

    @Test
    void 申請種別の選択画面() {
        var s = session("yamada");
        var form = new AtomicReference<RequestTypePickerForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new RequestTypePickerForm(s);
            form.set(f);
            return f;
        }, f -> ((RequestTypePickerForm) f).selectIndex(1), "G1a_申請種別の選択"));
        var f = form.get();
        assertEquals(5, f.typeCount());
        assertNotNull(f.selectedType());
        assertTrue(f.routeText().startsWith("入力項目 : "), f.routeText());
        assertTrue(f.routeText().contains("承認ルート\r\n・"), f.routeText());
    }

    @Test
    void 稟議の作成画面から申請する() {
        var s = session("yamada");
        var type = s.general.getType("RINGI");
        var req = GeneralRequestListView.newRequestOf(s, type);

        var form = new AtomicReference<GeneralRequestEditForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new GeneralRequestEditForm(s, req, type);
            form.set(f);
            return f;
        }, f -> {
            var gf = (GeneralRequestEditForm) f;
            gf.setTitleText("G1a UI 稟議 新規");
            gf.setAmount(new BigDecimal("120000"));
            gf.setFieldValue(1, "テスト用の目的");
            gf.setFieldValue(2, LocalDate.now().plusDays(7).toString().replace('-', '/'));
            gf.setFieldValue(4, "一括払い");
        }, "G1a_稟議の作成"));
        var f = form.get();

        Ui.testConfirmAnswer = true;
        UiHarness.onEdt(() -> f.runSave(true));
        assertEquals(List.of(), businessErrors());
        var id = f.request().requestId;
        assertEquals(Codes.ReqPending, generalStatus(id));
        var saved = s.general.get(id);
        assertEquals("テスト用の目的", saved.values.get(1));
        assertEquals("一括払い", saved.values.get(4));
        assertEquals(0, new BigDecimal("120000").compareTo(saved.amount));
    }

    @Test
    void 汎用申請の編集画面_各種別() {
        var s = session("yamada");
        for (var code : List.of("RINGI", "TRIP", "LEAVE", "PURCHASE", "CONTRACT")) {
            var type = s.general.getType(code);
            var req = GeneralRequestListView.newRequestOf(s, type);
            assertEquals(List.of(), UiHarness.openDialog(() -> new GeneralRequestEditForm(s, req, type), "G1a_汎用申請の作成_" + code));
        }

        // 既存の下書き (入力値の読み込み)
        var id = newRingiDraft("G1a UI 稟議 既存", 40_000);
        var full = s.general.get(id);
        var form = new AtomicReference<GeneralRequestEditForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new GeneralRequestEditForm(s, full, s.general.getType("RINGI"));
            form.set(f);
            return f;
        }, "G1a_稟議の編集"));
        assertEquals(List.of("問題は見つかりませんでした。"), form.get().issueTexts());
        UiHarness.onEdt(() -> form.get().runSave(false));
        assertEquals(List.of(), businessErrors());
        assertEquals("業務効率化のため", s.general.get(id).values.get(1));
    }

    @Test
    void 汎用申請の詳細画面から承認する() {
        var id = newRingiDraft("G1a UI 稟議 詳細", 80_000);
        general().submit(user("yamada"), id);

        var s = session("suzuki");
        var form = new AtomicReference<GeneralRequestDetailForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new GeneralRequestDetailForm(s, id);
            form.set(f);
            return f;
        }, "G1a_汎用申請の詳細"));
        assertTrue(form.get().canApproveVisible());
        assertEquals(5, form.get().valuesGrid().rows.count());

        UiHarness.onEdt(() -> form.get().doAct("APPROVE", null));
        assertEquals(2, generalStep(id));

        var s2 = session("yakuin");
        assertEquals(List.of(), UiHarness.openDialog(() -> new GeneralRequestDetailForm(s2, id),
                f -> ((GeneralRequestDetailForm) f).doAct("APPROVE", "承認します"), "G1a_汎用申請の詳細_承認済み"));
        assertEquals(Codes.ReqApproved, generalStatus(id));

        var id2 = newRingiDraft("G1a UI 稟議 差戻し", 80_000);
        general().submit(user("yamada"), id2);
        assertEquals(List.of(), UiHarness.openDialog(() -> new GeneralRequestDetailForm(s, id2),
                f -> ((GeneralRequestDetailForm) f).doAct("RETURN", "再検討してください"), "G1a_汎用申請の詳細_差戻し"));
        assertEquals(Codes.ReqReturned, generalStatus(id2));
    }

    /*================================================================
     * 証憑
     *==============================================================*/

    @Test
    void 証憑の登録方法の画面() throws Exception {
        var s = session("yamada");
        var one = sampleFile("one.pdf").toString();
        var two = sampleFile("two.png").toString();
        assertEquals(List.of(), UiHarness.openDialog(() -> new EvidenceAddForm(s, new String[] {one}), "G1a_証憑の登録方法"));

        var form = new AtomicReference<EvidenceAddForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new EvidenceAddForm(s, new String[] {one, two});
            form.set(f);
            return f;
        }, f -> ((EvidenceAddForm) f).setOptions(false, true, "備考です"), "G1a_証憑の登録方法_参照してロック"));
        var f = form.get();
        assertEquals(EvidenceStorage.Link, f.storageMode());
        assertTrue(f.lockFolder());
        assertEquals("備考です", f.remarks());
    }

    @Test
    void 証憑の一覧で整合性チェックをする() throws Exception {
        var id = newExpenseDraft("G1a UI 証憑", 1100);
        var s = session("yamada");
        var file = sampleFile("verify.pdf");
        var req = s.expense.get(id);

        var form = new AtomicReference<ExpenseEditForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new ExpenseEditForm(s, req);
            form.set(f);
            return f;
        }, f -> {
            var ef = (ExpenseEditForm) f;
            ef.selectSideTab(1);
            ef.evidencePanel().addFiles(new String[] {file.toString()}, EvidenceStorage.Copy, false, "UI テスト");
            ef.evidencePanel().runVerify();
        }, "G1a_経費申請の編集_証憑"));
        var panel = form.get().evidencePanel();
        assertEquals("登録済み 1 件", panel.summaryText());
        assertEquals("登録時と同一のファイルです。", panel.grid().rows.get(0).cells("State").getValue());
        assertTrue(UiHarness.messages().contains("INFO|情報|1 件すべて、登録時と同一のファイルであることを確認しました。"), UiHarness.messages().toString());
        var errors = new ArrayList<>(businessErrors());
        assertEquals(List.of(), errors);
    }

    /*================================================================
     * 最小幅 (メイン画面を最小にしたとき) と小さな枠
     *==============================================================*/

    @Test
    void 一覧画面を最小幅で開く() {
        newExpenseDraft("G1a UI 最小幅", 1100);
        var s = session("yamada");
        int w = UiHarness.MIN_VIEW_WIDTH, h = UiHarness.MIN_VIEW_HEIGHT;
        assertEquals(List.of(), UiHarness.openView(s, () -> new ExpenseListView(s), "G1a_最小_経費申請一覧", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new GeneralRequestListView(s), "G1a_最小_申請一覧", w, h));
        var s2 = session("suzuki");
        assertEquals(List.of(), UiHarness.openView(s2, () -> new ApprovalInboxView(s2), "G1a_最小_承認待ち", w, h));
    }

    @Test
    void 詳細と編集の画面を最小の大きさで開く() {
        var id = newExpenseDraft("G1a UI 最小 詳細", 1100);
        var g = newRingiDraft("G1a UI 最小 稟議", 10_000);
        var s = session("yamada");
        java.util.function.Consumer<FormBase> toMin = f -> {
            f.setSize(f.getMinimumSize());
            f.validate();
        };
        assertEquals(List.of(), UiHarness.openDialog(() -> new ExpenseDetailForm(s, id), toMin, "G1a_最小_経費申請の詳細"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new ExpenseEditForm(s, s.expense.get(id)), toMin, "G1a_最小_経費申請の編集"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new GeneralRequestDetailForm(s, g), toMin, "G1a_最小_汎用申請の詳細"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new GeneralRequestEditForm(s, s.general.get(g), s.general.getType("RINGI")),
                toMin, "G1a_最小_稟議の編集"));
    }

    @Test
    void 証憑の一覧を小さな枠に入れても一覧が見える() throws Exception {
        var id = newExpenseDraft("G1a UI 小さな枠", 1100);
        evidence(store).register(user("yamada"), EvidenceSource.ExpenseRequest, id, null, sampleFile("small.pdf").toString());
        var s = session("yamada");
        var panel = new AtomicReference<kikan.app.controls.EvidencePanel>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new FormBase();
            f.setText("小さな枠");
            f.clientSize(460, 200);
            var card = Ui.card("証憑");
            card.dock(kikan.app.win.Dock.TOP).height(132);
            var p = new kikan.app.controls.EvidencePanel(s, EvidenceSource.ExpenseRequest);
            card.add(p);
            f.add(card);
            p.bind(id);
            panel.set(p);
            return f;
        }, f -> f.validate(), "G1a_証憑_小さな枠"));
        assertTrue(panel.get().isCompactMode());
        assertTrue(panel.get().grid().getHeight() >= 50, "一覧の高さ " + panel.get().grid().getHeight());

        // 大きな枠では従来どおりのボタン列
        var big = new AtomicReference<kikan.app.controls.EvidencePanel>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new FormBase();
            f.setText("大きな枠");
            f.clientSize(460, 400);
            var p = new kikan.app.controls.EvidencePanel(s, EvidenceSource.ExpenseRequest);
            f.add(p);
            p.bind(id);
            big.set(p);
            return f;
        }, f -> f.validate(), "G1a_証憑_大きな枠"));
        assertFalse(big.get().isCompactMode());
    }
}
