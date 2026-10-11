package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.core.data.Conv;
import kikan.core.models.Codes;
import kikan.core.models.Note;
import kikan.core.models.NoteApplication;
import kikan.core.models.OpeningPartnerLine;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import javax.swing.JFrame;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G9a 班の画面 (手形・債権管理 / 期日管理・資金繰り / 明細検索 / 導入残高登録) を実際に開いて確かめる。
 * 撮影は target/ui-shots/G9a_*.png。
 */
class G9aUiTest {

    private static Session s;

    @BeforeAll
    static void setUp() {
        s = UiHarness.session("keiri");
    }

    /** 画面を開き reloadData してから、操作 (action) をして撮影する。戻り値は出たエラー。 */
    private static <T extends ViewBase> List<String> openView(Supplier<T> create, Consumer<T> action, String shot) {
        Ui.testMessages.clear();
        var errors = new ArrayList<String>();
        UiHarness.onEdt(() -> {
            JFrame frame = null;
            try {
                var view = create.get();
                frame = new JFrame(shot);
                frame.setUndecorated(true);
                frame.getContentPane().add(view);
                frame.setSize(1440, 860);
                frame.setLocation(-3000, 0);
                frame.setVisible(true);
                frame.validate();
                view.reloadData();
                frame.validate();
                action.accept(view);
                frame.validate();
                UiHarness.shoot(frame.getContentPane(), shot);
            } catch (Throwable t) {
                var sw = new java.io.StringWriter();
                t.printStackTrace(new java.io.PrintWriter(sw));
                errors.add("例外: " + sw);
            } finally {
                if (frame != null) frame.dispose();
            }
        });
        for (var m : UiHarness.messages())
            if (m.startsWith("EXCEPTION|") || m.startsWith("ERROR|")) errors.add(m);
        return errors;
    }

    private static Note receive(String instrument, String partner, String amount) {
        var n = new Note();
        n.instrumentType = instrument;
        n.partnerCode = partner;
        n.issueDate = LocalDate.now();
        n.dueDate = LocalDate.now().plusMonths(2);
        n.amount = new BigDecimal(amount);
        n.remarks = "画面テスト";
        var id = s.notes.receive(s.currentUser(), n, List.<NoteApplication>of());
        return s.notes.get(id);
    }

    private static String noteStatus(int id) {
        return Conv.asString(s.db.scalar("SELECT Status FROM dbo.t_note WHERE NoteId = @Id;", p("@Id", id)));
    }

    private static List<String> businessMessages() {
        return UiHarness.messages().stream().filter(m -> m.startsWith("BUSINESS|") || m.startsWith("WARN|")).toList();
    }

    /*================================================================
     * 手形・債権管理
     *==============================================================*/

    @Test
    void 手形債権管理を開くと一覧と履歴が出て_状態でボタンが切り替わる() {
        var view = new AtomicReference<NoteView>();
        var errors = openView(() -> new NoteView(s), v -> {
            view.set(v);
            assertFalse(v.rows().isEmpty(), "保有中の証書が無い");
            assertTrue(v.rows().stream().allMatch(Note::isOpen));
            assertNotNull(v.current());
            assertTrue(v.events().rows.count() >= 1, "履歴が出ていない");
            assertTrue(v.summaryText().contains("枚 (保有"), v.summaryText());

            /* 受取の証書なら割引・裏書などが押せ、支払の証書なら押せない */
            for (int i = 0; i < v.rows().size(); i++) {
                v.grid().selectRow(i);
                var enabled = v.actionEnabled();
                assertTrue(enabled[0] && enabled[5] && enabled[6]);
                assertEquals(v.current().isReceivable(), enabled[1]);
                assertEquals(v.current().isReceivable(), enabled[4]);
            }
            v.grid().selectRow(0);
        }, "G9a_手形・債権管理");
        assertEquals(List.of(), errors);

        /* 保有中だけを外すと、決済・割引したものも出る */
        var errors2 = openView(() -> new NoteView(s), v -> {
            v.openOnlyBox().setSelected(false);
            v.reloadData();
            assertTrue(v.rows().stream().anyMatch(n -> !n.isOpen()));
            var closed = v.rows().stream().filter(n -> !n.isOpen()).findFirst().orElseThrow();
            v.grid().selectRow(v.rows().indexOf(closed));
            var enabled = v.actionEnabled();
            for (var e : enabled) assertFalse(e, "動かせない証書でボタンが押せる");
        }, "G9a_手形・債権管理_すべて");
        assertEquals(List.of(), errors2);
    }

    @Test
    void 取り消しボタンで証書を取り消せる() {
        var note = receive(Codes.InstCheck, "P0030", "11000");
        Ui.testConfirmAnswer = true;
        var errors = openView(() -> new NoteView(s), v -> {
            v.grid().selectRow(v.rows().stream().map(n -> n.noteId).toList().indexOf(note.noteId));
            assertEquals(note.noteId, v.current().noteId);
            v.cancelCurrent();
        }, "G9a_手形・債権管理_取消後");
        assertEquals(List.of(), errors);
        assertEquals(Codes.NoteCanceled, noteStatus(note.noteId));
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.startsWith("CONFIRM|証書の取り消し|" + note.noteNo + " を取り消します。")));
    }

    @Test
    void 受取の登録画面で_請求書を消し込んで登録できる() {
        var before = Conv.toInt(s.db.scalar("SELECT COUNT(*) FROM dbo.t_note;"));
        var errors = UiHarness.openDialog(() -> new NoteEditForm(s, Codes.NoteReceivable), f -> {
            var form = (NoteEditForm) f;
            assertEquals("受取の登録", form.getTitle());
            form.fill(0, "P0040", "AB-12345", LocalDate.now(), LocalDate.now().plusMonths(3), new BigDecimal("150000"), "画面から登録");
            assertFalse(form.targetRows().isEmpty(), "P0040 の未回収の請求書が出ていない");
            form.setApplied(0, new BigDecimal("150000"));
            assertEquals("充当の合計 150,000 円 / 券面 150,000 円", form.pickedTotalText());
            UiHarness.shoot(form.getContentPane(), "G9a_受取の登録");
            form.save();
        }, "G9a_受取の登録_登録後");
        assertEquals(List.of(), errors);
        assertEquals(List.of(), businessMessages());
        assertEquals(before + 1, Conv.toInt(s.db.scalar("SELECT COUNT(*) FROM dbo.t_note;")));

        var id = Conv.toInt(s.db.scalar("SELECT MAX(NoteId) FROM dbo.t_note;"));
        var n = s.notes.get(id);
        assertEquals("AB-12345", n.draftNo);
        assertEquals(1, n.applications.size());
        assertEquals(0, new BigDecimal("150000").compareTo(n.applications.getFirst().appliedAmount));
    }

    @Test
    void 振出の登録画面は受取と聞く項目が違う_充当が券面を超えると赤字で出す() {
        var errors = UiHarness.openDialog(() -> new NoteEditForm(s, Codes.NotePayable), f -> {
            var form = (NoteEditForm) f;
            assertEquals("振出の登録", form.getTitle());
            form.fill(1, "P0020", null, LocalDate.now(), LocalDate.now().plusMonths(2), new BigDecimal("1000"), null);
            assertFalse(form.targetRows().isEmpty(), "P0020 の未払の債務が出ていない");
            form.setApplied(0, new BigDecimal("5000"));
            assertEquals("充当の合計 5,000 円 / 券面 1,000 円", form.pickedTotalText());
            form.save();   // 業務エラーで止まる (登録しない)
        }, "G9a_振出の登録");
        assertEquals(List.of(), errors);
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.contains("消し込む合計 5,000 円が、券面額 1,000 円を超えています。")),
                UiHarness.messages().toString());
    }

    @Test
    void 操作の画面はモードごとに必要な入力だけを出し_実行できる() {
        for (var mode : NoteActionForm.Mode.values()) {
            var note = receive(Codes.InstBill, "P0040", "300000");
            var errors = UiHarness.openDialog(() -> new NoteActionForm(s, note, mode), f -> {
                var form = (NoteActionForm) f;
                UiHarness.shoot(form.getContentPane(), "G9a_証書の操作_" + mode);
                switch (mode) {
                    case Settle -> assertEquals("1110", form.selectedBank());
                    case Discount -> form.fill(null, new BigDecimal("1500"), null, null, "割引");
                    case Endorse -> form.fill(null, null, "P0020", null, "裏書");
                    case Factor -> form.fill(null, new BigDecimal("3000"), "P0010", null, null);
                    case Jump -> form.fill(null, null, null, note.dueDate.plusMonths(2), "延期");
                    default -> { }
                }
                form.execute();
            }, "G9a_証書の操作_" + mode + "_実行後");
            assertEquals(List.of(), errors, mode.toString());
            assertEquals(List.of(), businessMessages(), mode.toString());

            var expected = switch (mode) {
                case Settle -> Codes.NoteSettled;
                case Discount -> Codes.NoteDiscounted;
                case Endorse -> Codes.NoteEndorsed;
                case Factor -> Codes.NoteFactored;
                case Dishonor -> Codes.NoteDishonored;
                case Jump -> Codes.NoteHeld;
            };
            assertEquals(expected, noteStatus(note.noteId), mode.toString());
            if (mode == NoteActionForm.Mode.Jump)
                assertEquals(note.dueDate.plusMonths(2), s.notes.get(note.noteId).dueDate);
            if (mode == NoteActionForm.Mode.Settle)
                assertEquals("1110", s.notes.get(note.noteId).settleAccountCode);
        }
    }

    /*================================================================
     * 期日管理・資金繰り
     *==============================================================*/

    @Test
    void 期日管理を開くと集計と内訳が出て_週別にも切り替えられる() {
        var errors = openView(() -> new DueScheduleView(s), v -> {
            assertFalse(v.summaryRows().isEmpty(), "集計が空");
            assertTrue(v.totalsText().startsWith("入金の予定 "), v.totalsText());
            /* 最初の行が選ばれ、その月の内訳に絞られている (C# と同じ) */
            assertTrue(v.detailHeadText().startsWith("選んだ行 — ") && v.detailHeadText().contains(" 件 / 合計 "), v.detailHeadText());
            assertTrue(v.detailGrid().rows.count() > 0);
        }, "G9a_期日管理・資金繰り");
        assertEquals(List.of(), errors);

        var errors2 = openView(() -> new DueScheduleView(s), v -> {
            v.setUnit(1);
            v.reloadData();
            assertTrue(v.summaryRows().stream().allMatch(r -> r.unit.equals("WEEK")));
            assertTrue(v.summaryGrid().rows.get(0).cells("Bucket").getValue().toString().endsWith(" の週"));
            v.tabs().setSelectedIndex(1);
        }, "G9a_期日管理・資金繰り_週別");
        assertEquals(List.of(), errors2);
    }

    /*================================================================
     * 明細検索
     *==============================================================*/

    @Test
    void 明細検索を開くと件数と内訳が出て_内訳を選ぶとその種類に絞る() {
        var errors = openView(() -> new DetailSearchView(s), v -> {
            /* C# と同じく、検索のたびに内訳の先頭行が選ばれて探す種類がその 1 つに絞られるので、全部に戻してから探す */
            v.setRange(LocalDate.of(2000, 1, 1), LocalDate.of(2100, 12, 31));
            v.checkAllSources();
            v.reloadData();
            assertTrue(v.countsText().startsWith("見つかった件数 "), v.countsText());
            assertFalse(v.breakdownRows().isEmpty(), "内訳が空");
            assertTrue(v.grid().rows.count() > 0);

            /* 証書の内訳を選ぶ */
            var idx = v.breakdownRows().stream().map(b -> b.sourceType).toList().indexOf(Codes.SrcNote);
            assertTrue(idx >= 0, "証書の明細が無い");
            v.breakdownGrid().selectRow(idx);
            assertTrue(v.countsText().startsWith("手形・債権 : "), v.countsText());
            for (int i = 0; i < Codes.DetailSources.size(); i++)
                assertEquals(Codes.DetailSources.get(i).value().equals(Codes.SrcNote), v.sourceChecked(i));
            for (var r : v.grid().rows) assertEquals("手形・債権", r.cells("SourceType").getValue());
        }, "G9a_明細検索");
        assertEquals(List.of(), errors);

        var errors2 = openView(() -> new DetailSearchView(s), v -> {
            v.setKeyword("該当しない文字列ZZZ");
            v.checkAllSources();
            v.reloadData();
            assertEquals("見つかった件数 0 件 / 金額の合計 0 円", v.countsText());
            assertEquals(0, v.grid().rows.count());
        }, "G9a_明細検索_0件");
        assertEquals(List.of(), errors2);
    }

    /*================================================================
     * 導入残高登録
     *==============================================================*/

    @Test
    void 導入残高を画面で作成し_明細を入れて検算して確定できる() {
        /*--- 作成 ---*/
        var errors = UiHarness.openDialog(() -> new OpeningCreateForm(s), f -> {
            var form = (OpeningCreateForm) f;
            UiHarness.shoot(form.getContentPane(), "G9a_導入残高の登録");
            form.fill("2026 年度 導入残高 (画面テスト)", "2026", LocalDate.of(2026, 3, 31), "画面から作成");
            form.create();
        }, "G9a_導入残高の登録_作成後");
        assertEquals(List.of(), errors);
        assertEquals(List.of(), businessMessages());
        var id = Conv.toInt(s.db.scalar("SELECT MAX(OpeningId) FROM dbo.t_opening_batch WHERE FiscalYear = 2026;"));
        assertEquals("2026 年度 導入残高 (画面テスト)", s.opening.getBatch(id).title);

        /* 年度が数字でなければ止める */
        var errors0 = UiHarness.openDialog(() -> new OpeningCreateForm(s), f -> {
            ((OpeningCreateForm) f).fill("x", "二〇二六", LocalDate.now(), null);
            ((OpeningCreateForm) f).create();
        }, "G9a_導入残高の登録_年度誤り");
        assertEquals(List.of(), errors0);
        assertTrue(UiHarness.messages().contains("WARN|確認|年度は数字で入力してください。"), UiHarness.messages().toString());

        /*--- 補助明細はサービスで入れ、科目残高は画面の表に打ち込んで保存する ---*/
        var ar = new OpeningPartnerLine();
        ar.section = Codes.OpeningAr;
        ar.partnerCode = "P0040";
        ar.accountCode = "1140";
        ar.deptCode = "D100";
        ar.dueDate = LocalDate.of(2026, 4, 30);
        ar.amount = new BigDecimal("500000");
        s.opening.savePartnerLines(s.currentUser(), id, Codes.OpeningAr, List.of(ar));

        var errors2 = openView(() -> new OpeningView(s), v -> {
            v.selectBatch(id);
            assertEquals(id, v.current().openingId);
            assertTrue(v.stateText().contains("(作成中)"), v.stateText());
            assertEquals(1, v.tabGrid(1).rows.stream().filter(r -> !r.isNewRow()).count());

            var grid = v.tabGrid(0);
            var r1 = grid.rows.get(grid.rows.add());
            r1.cells("Account").setValue("1140 売掛金");
            r1.cells("Dept").setValue("D100 営業部");
            r1.cells("Debit").setValue("500,000");
            var r2 = grid.rows.get(grid.rows.add());
            r2.cells("Account").setValue("3310 繰越利益剰余金");
            r2.cells("Dept").setValue("* 全社共通");
            r2.cells("Credit").setValue("500000");
            v.selectTab(0);
            v.saveActiveTab();

            assertEquals(2, s.opening.listAccounts(id).size());
            assertTrue(v.checkNoteText().contains("貸借も補助明細も一致しています。"), v.checkNoteText());
            assertEquals(1, v.checkGrid().rows.count());
            assertEquals("一致", v.checkGrid().rows.get(0).cells("Judge").getValue());
        }, "G9a_導入残高登録");
        assertEquals(List.of(), errors2);
        assertEquals(List.of(), businessMessages());

        /*--- 確定 ---*/
        Ui.testConfirmAnswer = true;
        var errors3 = openView(() -> new OpeningView(s), v -> {
            v.selectBatch(id);
            v.fix();
            v.selectBatch(id);
            assertTrue(v.stateText().contains("(確定)"), v.stateText());
            assertTrue(v.tabGrid(0).isReadOnly());
            v.selectTab(1);
        }, "G9a_導入残高登録_確定後");
        assertEquals(List.of(), errors3);
        assertEquals(Codes.OpeningFixed, s.opening.getBatch(id).status);
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.startsWith("INFO|情報|確定しました。")), UiHarness.messages().toString());
        assertEquals(2, Conv.toInt(s.db.scalar("SELECT COUNT(*) FROM dbo.t_opening_balance WHERE FiscalYear = 2026;")));

        /*--- 取消 (理由の画面) と削除 ---*/
        var errors4 = UiHarness.openDialog(() -> new ReasonForm("確定の取消", "取消の理由",
                "期首残高は消しますが、在庫への反映は戻しません。\n使い始めたあとの入出庫が乗っているため、戻すと帳簿と現物が合わなくなります。"),
                f -> ((ReasonForm) f).setReason("画面テスト"), "G9a_確定の取消");
        assertEquals(List.of(), errors4);

        var admin = s.master.listUsers().stream().filter(u -> u.loginId.equals("admin")).findFirst().orElseThrow();
        s.opening.unfix(admin, id, "画面テスト");
        var errors5 = openView(() -> new OpeningView(s), v -> {
            v.selectBatch(id);
            v.delete();
        }, "G9a_導入残高登録_削除後");
        assertEquals(List.of(), errors5);
        assertNull(s.opening.getBatch(id));
    }

    @Test
    void 導入残高の工事とロットの表は_見かたと合計を出す() {
        var id = s.opening.createBatch(s.currentUser(), 2034, LocalDate.of(2034, 3, 31), "工事とロット", null);
        var project = new kikan.core.models.OpeningProjectLine();
        project.projectCode = "P-1";
        project.projectName = "原価先行の工事";
        project.deptCode = "D200";
        project.accountCode = "1310";
        project.contractAmount = new BigDecimal("1000000");
        project.budgetAmount = new BigDecimal("800000");
        project.costToDate = new BigDecimal("560000");
        project.progressAmount = new BigDecimal("400000");
        project.billedAmount = new BigDecimal("100000");
        s.opening.saveProjects(s.currentUser(), id, List.of(project));
        var lot = new kikan.core.models.OpeningLotLine();
        lot.lotNo = "L-1";
        lot.productCode = "A1020";
        lot.deptCode = "D300";
        lot.accountCode = "1330";
        lot.plannedQty = BigDecimal.TEN;
        lot.completedQty = BigDecimal.ONE;
        lot.materialCost = new BigDecimal("1000");
        lot.laborCost = new BigDecimal("200");
        s.opening.saveLots(s.currentUser(), id, List.of(lot));

        var errors = openView(() -> new OpeningView(s), v -> {
            v.selectBatch(id);
            v.selectTab(5);
            var judge = v.tabGrid(5).rows.get(0).cells("Judge");
            assertEquals("原価 70.0% > 出来高 40.0% / 未請求 300,000", judge.getValue());
            assertEquals(Ui.Warning, judge.style().foreColor);
            assertEquals(0, new BigDecimal("1200").compareTo((BigDecimal) v.tabGrid(6).rows.get(0).cells("Total").getValue()));
            /* 科目残高が無いので、検算は不一致 */
            assertEquals("不一致", v.checkGrid().rows.get(0).cells("Judge").getValue());
        }, "G9a_導入残高登録_工事");
        assertEquals(List.of(), errors);
        s.opening.deleteBatch(s.currentUser(), id);
    }

    /*================================================================
     * 最小の大きさ (メイン画面 1180×720 のときの中の画面) でも重ならないこと
     *==============================================================*/

    @Test
    void 最小の大きさでも全画面が開ける() {
        int w = UiHarness.MIN_VIEW_WIDTH, h = UiHarness.MIN_VIEW_HEIGHT;
        assertEquals(List.of(), UiHarness.openView(s, () -> new NoteView(s), "G9a_最小_手形・債権管理", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new DueScheduleView(s), "G9a_最小_期日管理・資金繰り", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new DetailSearchView(s), "G9a_最小_明細検索", w, h));
        var id = s.opening.createBatch(s.currentUser(), 2035, LocalDate.of(2035, 3, 31), "最小の大きさの確認", null);
        try {
            assertEquals(List.of(), UiHarness.openView(s, () -> new OpeningView(s), "G9a_最小_導入残高登録", w, h));
        } finally {
            s.opening.deleteBatch(s.currentUser(), id);
        }
    }

    @Test
    void 明細検索は_利用者が内訳を選んだときだけ探す種類を絞る() {
        var errors = openView(() -> new DetailSearchView(s), v -> {
            v.setRange(LocalDate.of(2000, 1, 1), LocalDate.of(2100, 12, 31));
            v.reloadData();
            v.reloadData();
            /* 検索しただけでは絞らない (C# 版では先頭の種類だけに絞られていた) */
            for (int i = 0; i < Codes.DetailSources.size(); i++) assertTrue(v.sourceChecked(i), "検索だけで絞られた");
            assertNull(v.breakdownGrid().getCurrentRow(), "内訳の行が勝手に選ばれている");
            assertTrue(v.breakdownRows().size() > 1);

            /* 先頭の行も選べる */
            v.breakdownGrid().selectRow(0);
            var first = v.breakdownRows().getFirst().sourceType;
            for (int i = 0; i < Codes.DetailSources.size(); i++)
                assertEquals(Codes.DetailSources.get(i).value().equals(first), v.sourceChecked(i));
        }, "G9a_明細検索_内訳で絞る");
        assertEquals(List.of(), errors);
    }

    /*================================================================
     * 試算表からのドリルダウン : 第 13 期間 (決算整理) を期間番号で分ける
     *==============================================================*/

    @SuppressWarnings("unchecked")
    private static <T> T field(Object owner, String name) {
        try {
            var f = owner.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return (T) f.get(owner);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void 試算表の第1から12期間で決算振替を含むとき_ドリルダウンが試算表と一致する() {
        for (var toNo : new int[] {12, 13}) {
            var errors = openView(() -> new TrialBalanceView(s), v -> {
                kikan.app.win.ComboBox year = field(v, "year");
                for (int i = 0; i < year.getItemCount(); i++)
                    if (year.getItemAt(i) instanceof kikan.core.models.FiscalYear fy && fy.year == 2026) year.setSelectedIndex(i);
                kikan.app.win.ComboBox from = field(v, "fromPeriod");
                kikan.app.win.ComboBox to = field(v, "toPeriod");
                from.setSelectedIndex(0);
                for (int i = 0; i < to.getItemCount(); i++)
                    if (to.getItemAt(i) instanceof kikan.core.models.FiscalPeriod fp && fp.periodNo == toNo) to.setSelectedIndex(i);
                javax.swing.JCheckBox include = field(v, "includeTransfer");
                include.setSelected(true);
                v.reloadData();

                for (var account : List.of("6120", "1310", "1330")) {
                    var row = -1;
                    for (var r : v.grid().rows) if (account.equals(r.tag)) row = r.index();
                    /* 動きの無い科目は試算表に出ない (6120 は必ずある) */
                    if (row < 0 && !account.equals("6120")) continue;
                    assertTrue(row >= 0, account + " が試算表に無い");
                    v.grid().selectRow(row);
                    var drill = v.createDrillDown();
                    assertNotNull(drill);
                    assertTrue(drill.footText().contains("集計と一致"), toNo + " " + account + " : " + drill.footText());
                    if (account.equals("6120")) {
                        drill.showModeless(null);
                        drill.setLocation(-3000, 0);
                        drill.validate();
                        UiHarness.shoot(drill.getContentPane(), "G9a_試算表ドリルダウン_1から" + toNo + "期間_決算振替を含む");
                    }
                    drill.dispose();
                }
            }, "G9a_試算表_1から" + toNo + "期間_決算振替を含む");
            assertEquals(List.of(), errors);
        }
    }
}
