package kikan.app.forms;

import kikan.TestDb;
import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.app.controls.CodePickerBox;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.core.data.Conv;
import kikan.core.models.Codes;
import kikan.core.models.ProductionPlan;
import kikan.core.models.SubcontractOrder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import javax.swing.AbstractButton;
import javax.swing.JFrame;
import javax.swing.Timer;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G5b (生産計画・所要量・外注・設備負荷・製造小売 SPA) の画面を、テスト用 DB で実際に開いて確かめる。
 * 一覧画面は reloadData まで、編集画面は新規と既存の両方を開いて撮影する (target/ui-shots/G5b_*.png)。
 * 主要な操作はボタンを押して、結果を DB で確かめる。ボタンから開くダイアログは、開いたところで入力して閉じる。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class G5bUiTest {

    private static Session s;

    @BeforeAll
    static void setUp() {
        kikan.TestDb.fresh();   // 他のテストの書き込みに左右されないよう、作り直して始める
        s = UiHarness.session("admin");
        Ui.testConfirmAnswer = true;
    }

    /*================================================================
     * 補助
     *==============================================================*/

    /** 画面の中から、型の合う部品を並び順に集める。 */
    static <T extends Component> List<T> find(Container root, Class<T> type) {
        var list = new ArrayList<T>();
        for (var c : root.getComponents()) {
            if (type.isInstance(c)) list.add(type.cast(c));
            if (c instanceof Container cc) list.addAll(find(cc, type));
        }
        return list;
    }

    /** その列を持つ表 (画面に表がいくつもあるときに見分ける)。 */
    static DataGridView grid(Container root, String columnName, String header) {
        for (var g : find(root, DataGridView.class)) {
            if (g.columns.contains(columnName) && g.columns.get(columnName).headerText.equals(header)) return g;
        }
        throw new AssertionError("表がありません: " + columnName + " / " + header);
    }

    static AbstractButton button(Container root, String text) {
        for (var b : find(root, AbstractButton.class)) if (text.equals(b.getText())) return b;
        throw new AssertionError("ボタンがありません: " + text);
    }

    static void click(Container root, String text) {
        button(root, text).doClick();
    }

    static Container root(Component c) {
        return c instanceof FormBase f ? f.getContentPane() : (Container) c;
    }

    /** 次に開くダイアログ (指定の型) が表示されたら、action を実行する。モーダルの間も EDT のタイマーは動く。 */
    static void onNextDialog(Class<? extends FormBase> type, Consumer<FormBase> action) {
        var timer = new Timer(100, null);
        timer.addActionListener(e -> {
            for (var w : Window.getWindows()) {
                if (type.isInstance(w) && w.isShowing()) {
                    timer.stop();
                    action.accept((FormBase) w);
                    return;
                }
            }
        });
        timer.start();
    }

    /** 画面を開いて reloadData し、操作してから撮影する (UiHarness.openView に操作を足したもの)。 */
    static <V extends ViewBase> List<String> withView(Supplier<V> create, String shotName, Consumer<V> action) {
        Ui.testMessages.clear();
        var errors = new ArrayList<String>();
        UiHarness.onEdt(() -> {
            JFrame frame = null;
            try {
                var view = create.get();
                frame = new JFrame(shotName);
                frame.setUndecorated(true);
                frame.getContentPane().add(view);
                frame.setSize(1440, 860);
                frame.setLocation(-3000, 0);
                frame.setVisible(true);
                frame.validate();
                Ui.busy(view, view::reloadData);
                frame.validate();
                action.accept(view);
                frame.validate();
                UiHarness.shoot(frame.getContentPane(), shotName);
            } catch (Throwable t) {
                var sw = new java.io.StringWriter();
                t.printStackTrace(new java.io.PrintWriter(sw));
                errors.add("例外: " + t + "\n" + sw);
            } finally {
                if (frame != null) frame.dispose();
            }
        });
        for (var m : UiHarness.messages()) {
            if (m.startsWith("EXCEPTION|") || m.startsWith("ERROR|")) errors.add(m);
        }
        return errors;
    }

    static void selectByTag(DataGridView grid, Object tag) {
        for (var row : grid.rows) {
            if (tag.equals(row.tag)) {
                row.setSelected(true);
                return;
            }
        }
        throw new AssertionError("行がありません: " + tag);
    }

    static int scalarInt(String sql, kikan.core.data.Database.Param... prms) {
        return Conv.toInt(TestDb.database().scalar(sql, prms));
    }

    static String scalarStr(String sql, kikan.core.data.Database.Param... prms) {
        return Conv.asString(TestDb.database().scalar(sql, prms));
    }

    static LocalDate dueMonday() {
        return LocalDate.now().plusDays(14).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
    }

    static boolean hasMessage(String kind, String contains) {
        return UiHarness.messages().stream().anyMatch(m -> m.startsWith(kind + "|") && m.contains(contains));
    }

    /*================================================================
     * 生産計画
     *==============================================================*/

    private static int newPlanId;

    @Test
    @Order(1)
    void 生産計画の一覧と編集画面を開ける() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new ProductionPlanView(s), "G5b_生産計画"));

        var plan = new ProductionPlan();
        plan.deptCode = s.currentUser().deptCode;
        plan.title = "2026年10月 生産計画";
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProductionPlanEditForm(s, plan), "G5b_生産計画の新規作成"));

        var existing = s.production.listPlans().get(0);
        var full = s.production.getPlan(existing.planId);
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProductionPlanEditForm(s, full), "G5b_生産計画の編集"));
    }

    @Test
    @Order(2)
    void 生産計画の編集画面で明細を入れて保存できる() {
        var before = scalarInt("SELECT COUNT(*) FROM dbo.t_production_plan;");
        var plan = new ProductionPlan();
        plan.deptCode = s.currentUser().deptCode;
        plan.title = "x";
        plan.planFrom = LocalDate.now();
        plan.planTo = LocalDate.now().plusDays(60);
        var due = dueMonday();

        var errors = UiHarness.openDialog(() -> new ProductionPlanEditForm(s, plan), f -> {
            find(root(f), TextBox.class).get(0).setText("G5b 画面から作った計画");
            var grid = find(root(f), DataGridView.class).get(0);
            var products = grid.columns.get("Product").items();
            var c1010 = products.stream().filter(x -> x.toString().startsWith("C1010  ")).findFirst().orElseThrow();
            grid.rows.add(c1010, kikan.core.Fmt.d(due, "yyyy/MM/dd"), "40", "受注", "画面テスト");
            UiHarness.shoot(root(f), "G5b_生産計画の新規作成_入力後");
            click(root(f), "保存");
        }, "G5b_生産計画の保存");
        assertEquals(List.of(), errors);
        assertEquals(before + 1, scalarInt("SELECT COUNT(*) FROM dbo.t_production_plan;"));

        newPlanId = scalarInt("SELECT MAX(PlanId) FROM dbo.t_production_plan;");
        var saved = s.production.getPlan(newPlanId);
        assertEquals("G5b 画面から作った計画", saved.title);
        assertEquals(1, saved.lines.size());
        assertEquals("C1010", saved.lines.get(0).productCode);
        assertEquals(Codes.DemandOrder, saved.lines.get(0).demandType);
        assertEquals(0, new BigDecimal("40").compareTo(saved.lines.get(0).planQty));
        assertEquals(due, saved.lines.get(0).dueDate);
    }

    @Test
    @Order(3)
    void 生産計画の画面で確定と設備負荷の計算ができる() {
        var errors = withView(() -> new ProductionPlanView(s), "G5b_生産計画_確定後", v -> {
            var grid = grid(v, "Period", "期間");
            selectByTag(grid, newPlanId);
            click(v, "確定");
            assertEquals(Codes.PlanFixed, scalarStr("SELECT Status FROM dbo.t_production_plan WHERE PlanId = @Id;", p("@Id", newPlanId)));

            selectByTag(grid, newPlanId);
            click(v, "設備負荷を計算");
            assertTrue(hasMessage("INFO", "作業区ごとの負荷を 3 行に展開しました。"), UiHarness.messages().toString());
        });
        assertEquals(List.of(), errors);
        assertEquals(3, scalarInt("SELECT COUNT(*) FROM dbo.t_workcenter_load WHERE PlanId = @Id;", p("@Id", newPlanId)));
    }

    /*================================================================
     * 所要量計算・設備負荷
     *==============================================================*/

    @Test
    @Order(4)
    void 所要量計算の画面で計算して製造ロットを起こせる() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new MrpView(s), "G5b_所要量計算"));

        var runsBefore = scalarInt("SELECT COUNT(*) FROM dbo.t_mrp_run WHERE PlanId = @Id;", p("@Id", newPlanId));
        var errors = withView(() -> new MrpView(s), "G5b_所要量計算_計算後", v -> {
            var combo = find(v, ComboBox.class).get(0);
            var index = -1;
            for (int i = 0; i < combo.itemCount(); i++)
                if (combo.items().get(i).toString().contains("G5b 画面から作った計画")) index = i;
            assertTrue(index >= 0, "確定した計画が選択肢にありません");
            combo.setSelectedIndex(index);

            click(v, "所要量を計算");
            var grid = grid(v, "Gross", "総所要");
            assertTrue(grid.rows.count() > 0, "計算結果が出ていません");

            click(v, "製造ロットを起こす");
            assertTrue(hasMessage("INFO", "製造ロットを"), UiHarness.messages().toString());
        });
        assertEquals(List.of(), errors);
        assertEquals(runsBefore + 1, scalarInt("SELECT COUNT(*) FROM dbo.t_mrp_run WHERE PlanId = @Id;", p("@Id", newPlanId)));
        var runId = scalarInt("SELECT MAX(MrpRunId) FROM dbo.t_mrp_run WHERE PlanId = @Id;", p("@Id", newPlanId));
        assertEquals(Codes.MrpDone, scalarStr("SELECT Status FROM dbo.t_mrp_run WHERE MrpRunId = @Id;", p("@Id", runId)));
        // C1010 (自社製造) の製造ロットができている
        assertEquals(1, scalarInt("""
                SELECT COUNT(*) FROM dbo.t_lot l INNER JOIN dbo.t_mrp_result r ON r.MrpResultId = l.MrpResultId
                WHERE r.MrpRunId = @Id AND r.ProductCode = N'C1010';""", p("@Id", runId)));
    }

    @Test
    @Order(5)
    void 設備負荷の画面で山積みを計算できる() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new WorkcenterLoadView(s), "G5b_設備負荷"));

        var errors = withView(() -> new WorkcenterLoadView(s), "G5b_設備負荷_計算後", v -> {
            var combo = find(v, ComboBox.class).get(0);
            for (int i = 0; i < combo.itemCount(); i++)
                if (combo.items().get(i).toString().contains("G5b 画面から作った計画")) combo.setSelectedIndex(i);
            click(v, "山積みを計算");
            assertTrue(hasMessage("INFO", "山積みを 3 行に展開しました。"), UiHarness.messages().toString());
            var summary = grid(v, "Over", "超過日数");
            assertEquals(3, summary.rows.count());
            var days = grid(v, "Free", "空き (h)");
            assertEquals(1, days.rows.count());
        });
        assertEquals(List.of(), errors);
    }

    /*================================================================
     * 外注加工
     *==============================================================*/

    private static int subId;

    @Test
    @Order(6)
    void 外注加工の一覧と編集画面を開ける() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new SubcontractView(s), "G5b_外注加工"));

        var draft = new SubcontractOrder();
        draft.deptCode = s.currentUser().deptCode;
        draft.dueDate = LocalDate.now().plusDays(14);
        assertEquals(List.of(), UiHarness.openDialog(() -> new SubcontractEditForm(s, draft), "G5b_外注加工の新規作成"));

        var list = s.production.searchSubcontracts(new kikan.core.models.SubcontractFilter());
        assertFalse(list.isEmpty());
        var existing = s.production.getSubcontract(list.get(0).subcontractId);
        assertEquals(List.of(), UiHarness.openDialog(() -> new SubcontractEditForm(s, existing), "G5b_外注加工の編集"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new SubcontractReceiveForm(existing), "G5b_外注加工の受入"));
    }

    @Test
    @Order(7)
    void 外注加工を画面から作って_発注_支給_受入_取消ができる() {
        var before = scalarInt("SELECT COUNT(*) FROM dbo.t_subcontract_order;");
        var draft = new SubcontractOrder();
        draft.deptCode = s.currentUser().deptCode;
        draft.orderDate = LocalDate.now();
        draft.dueDate = LocalDate.now().plusDays(14);

        var errors = UiHarness.openDialog(() -> new SubcontractEditForm(s, draft), f -> {
            var r = root(f);
            find(r, CodePickerBox.class).get(0).selectByCode("P0010");
            var combos = find(r, ComboBox.class);   // 作業区・品目・工程・ロット・支給方式
            var product = combos.get(1);
            for (int i = 0; i < product.itemCount(); i++)
                if (product.items().get(i).toString().startsWith("C1010  ")) product.setSelectedIndex(i);
            combos.get(4).setSelectedIndex(1);   // 有償支給
            var nums = find(r, NumericUpDown.class);
            nums.get(0).setValue(new BigDecimal("3"));
            nums.get(1).setValue(new BigDecimal("30000"));

            var grid = find(r, DataGridView.class).get(0);
            var a2020 = grid.columns.get("Product").items().stream()
                    .filter(x -> x.toString().startsWith("A2020  ")).findFirst().orElseThrow();
            grid.rows.add(a2020, "2", "7000", "画面テスト");
            UiHarness.shoot(r, "G5b_外注加工の新規作成_入力後");
            click(r, "保存");
        }, "G5b_外注加工の保存");
        assertEquals(List.of(), errors);
        assertEquals(before + 1, scalarInt("SELECT COUNT(*) FROM dbo.t_subcontract_order;"));
        subId = scalarInt("SELECT MAX(SubcontractId) FROM dbo.t_subcontract_order;");
        var saved = s.production.getSubcontract(subId);
        assertEquals("P0010", saved.partnerCode);
        assertEquals("C1010", saved.productCode);
        assertEquals(Codes.SupplyPaid, saved.supplyType);
        assertEquals(1, saved.lines.size());
        assertEquals(0, new BigDecimal("14000").compareTo(saved.supplyAmount));

        var material = scalarStr("SELECT CAST(Quantity AS NVARCHAR(40)) FROM dbo.t_inventory WHERE ProductCode = N'A2020' AND StockState = N'MATERIAL';");

        var errors2 = withView(() -> new SubcontractView(s), "G5b_外注加工_受入後", v -> {
            var grid = find(v, DataGridView.class).get(0);
            selectByTag(grid, subId);
            click(v, "発注");
            assertEquals(Codes.SbcOrdered, scalarStr("SELECT Status FROM dbo.t_subcontract_order WHERE SubcontractId = @Id;", p("@Id", subId)));

            selectByTag(grid, subId);
            click(v, "材料を支給");
            assertEquals(Codes.SbcSupplied, scalarStr("SELECT Status FROM dbo.t_subcontract_order WHERE SubcontractId = @Id;", p("@Id", subId)));

            // 受入のダイアログが開いたら、良品数 (残りの 3) のまま受入を押す
            selectByTag(grid, subId);
            onNextDialog(SubcontractReceiveForm.class, f -> {
                UiHarness.shoot(f.getContentPane(), "G5b_外注加工の受入_ボタンから");
                click(f.getContentPane(), "受入");
            });
            click(v, "受入");
            assertEquals(Codes.SbcReceived, scalarStr("SELECT Status FROM dbo.t_subcontract_order WHERE SubcontractId = @Id;", p("@Id", subId)));
        });
        assertEquals(List.of(), errors2);
        var after = new BigDecimal(scalarStr("SELECT CAST(Quantity AS NVARCHAR(40)) FROM dbo.t_inventory WHERE ProductCode = N'A2020' AND StockState = N'MATERIAL';"));
        assertEquals(0, new BigDecimal(material).subtract(new BigDecimal("2")).compareTo(after), "支給で材料が減る");
        assertEquals(0, new BigDecimal("3").compareTo(s.production.getSubcontract(subId).receivedQty));

        /*--- 取消 (理由の入力ダイアログに入れて取消を押す) ---*/
        var c = new SubcontractOrder();
        c.partnerCode = "P0010";
        c.deptCode = s.currentUser().deptCode;
        c.productCode = "C1010";
        c.orderQty = BigDecimal.ONE;
        c.supplyType = Codes.SupplyNone;
        var cid = s.production.saveSubcontract(s.currentUser(), c);
        var errors3 = withView(() -> new SubcontractView(s), "G5b_外注加工_取消後", v -> {
            var grid = find(v, DataGridView.class).get(0);
            selectByTag(grid, cid);
            onNextDialog(CommentForm.class, f -> {
                ((CommentForm) f).setComment("画面から取消");
                ((CommentForm) f).apply();
            });
            click(v, "取消");
        });
        assertEquals(List.of(), errors3);
        assertEquals(Codes.SbcCanceled, scalarStr("SELECT Status FROM dbo.t_subcontract_order WHERE SubcontractId = @Id;", p("@Id", cid)));
        assertTrue(scalarStr("SELECT Remarks FROM dbo.t_subcontract_order WHERE SubcontractId = @Id;", p("@Id", cid)).contains("[取消] 画面から取消"));
    }

    /*================================================================
     * 店舗・店舗在庫
     *==============================================================*/

    @Test
    @Order(8)
    void 店舗の画面と_店舗の登録_在庫を動かす画面を開ける() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new StoreView(s), "G5b_店舗・店舗在庫"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new StoreEditForm(s, null), "G5b_店舗の登録"));
        var existing = s.spa.getStore("S001");
        assertEquals(List.of(), UiHarness.openDialog(() -> new StoreEditForm(s, existing), "G5b_店舗の修正"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new StoreMoveForm(s, Codes.SMoveShip, "S001"), "G5b_店舗在庫を動かす_出荷"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new StoreMoveForm(s, Codes.SMoveTransfer, "S001"), "G5b_店舗在庫を動かす_移動"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new StoreMoveForm(s, Codes.SMoveReturn, "S001"), "G5b_店舗在庫を動かす_返品"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new StoreMoveForm(s, Codes.SMoveAdjust, "S001"), "G5b_店舗在庫を動かす_棚卸"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new StoreSaleForm(s), "G5b_店頭売上の登録"));
    }

    @Test
    @Order(9)
    void 店舗を画面から登録して_出荷_売上ができる() {
        // 店舗の登録 (一覧のボタンから開いたダイアログに入力して保存)
        var errors = withView(() -> new StoreView(s), "G5b_店舗・店舗在庫_登録後", v -> {
            onNextDialog(StoreEditForm.class, f -> {
                var texts = find(f.getContentPane(), TextBox.class);   // コード・名前・カナ・エリア・面積・備考・表示順
                texts.get(0).setText("G5BUI");
                texts.get(1).setText("G5b 画面テスト店");
                texts.get(4).setText("88.5");
                click(f.getContentPane(), "保存");
            });
            click(v, "店舗を登録");
        });
        assertEquals(List.of(), errors);
        var store = s.spa.getStore("G5BUI");
        assertNotNull(store, "店舗が登録されていません");
        assertEquals("G5b 画面テスト店", store.storeName);
        assertEquals(0, new BigDecimal("88.5").compareTo(store.floorSpace));

        // 本部から出荷 (A1010 を 4 個)
        var whBefore = new BigDecimal(scalarStr("SELECT CAST(Quantity AS NVARCHAR(40)) FROM dbo.t_inventory WHERE ProductCode = N'A1010' AND StockState = N'FINISHED';"));
        var errors2 = UiHarness.openDialog(() -> new StoreMoveForm(s, Codes.SMoveShip, "G5BUI"), f -> {
            var r = root(f);
            var combos = find(r, ComboBox.class);   // 種類・移動元・移動先・商品
            var product = combos.get(3);
            for (int i = 0; i < product.itemCount(); i++)
                if (product.items().get(i).toString().startsWith("A1010 ")) product.setSelectedIndex(i);
            assertTrue(((StoreMoveForm) f).stockNoteText().startsWith("本部の在庫 : "), ((StoreMoveForm) f).stockNoteText());
            find(r, TextBox.class).get(0).setText("4");
            UiHarness.shoot(r, "G5b_店舗在庫を動かす_出荷_入力後");
            click(r, "実行");
        }, "G5b_店舗在庫を動かす_出荷_実行");
        assertEquals(List.of(), errors2);
        var whAfter = new BigDecimal(scalarStr("SELECT CAST(Quantity AS NVARCHAR(40)) FROM dbo.t_inventory WHERE ProductCode = N'A1010' AND StockState = N'FINISHED';"));
        assertEquals(0, whBefore.subtract(new BigDecimal("4")).compareTo(whAfter));
        assertEquals(0, new BigDecimal("4").compareTo(s.spa.listStoreStock("G5BUI", "A1010").get(0).quantity));

        // 店頭売上 (1 個を 85,000 円で)
        var errors3 = UiHarness.openDialog(() -> new StoreSaleForm(s), f -> {
            var r = root(f);
            var combos = find(r, ComboBox.class);   // 店舗・商品
            var st = combos.get(0);
            for (int i = 0; i < st.itemCount(); i++) if (st.items().get(i).toString().startsWith("G5BUI ")) st.setSelectedIndex(i);
            var product = combos.get(1);
            for (int i = 0; i < product.itemCount(); i++)
                if (product.items().get(i).toString().startsWith("A1010 ")) product.setSelectedIndex(i);
            var texts = find(r, TextBox.class);     // 販売数・売価・備考
            texts.get(0).setText("1");
            texts.get(1).setText("85000");
            UiHarness.shoot(r, "G5b_店頭売上の登録_入力後");
            click(r, "登録");
        }, "G5b_店頭売上の登録_実行");
        assertEquals(List.of(), errors3);
        var k = s.spa.listStoreStock("G5BUI", "A1010").get(0);
        assertEquals(0, new BigDecimal("3").compareTo(k.quantity));
        assertEquals(0, new BigDecimal("85000").compareTo(k.salesAmount));

        // 一覧で店舗の行を押すと、その店の在庫だけになる
        var errors4 = withView(() -> new StoreView(s), "G5b_店舗・店舗在庫_絞り込み", v -> {
            var combo = find(v, ComboBox.class).get(0);
            for (int i = 0; i < combo.itemCount(); i++) if (combo.items().get(i).toString().startsWith("G5BUI ")) combo.setSelectedIndex(i);
            var stock = grid(v, "Category", "分類");
            assertEquals(1, stock.rows.count());
            assertEquals("A1010", stock.rows.get(0).cells("Code").getValue());
        });
        assertEquals(List.of(), errors4);
    }

    /*================================================================
     * 販売計画
     *==============================================================*/

    @Test
    @Order(10)
    void 販売計画の一覧と編集画面を開ける() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new SalesPlanView(s), "G5b_販売計画"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new SalesPlanEditForm(s, null), "G5b_販売計画の作成"));
        var existing = s.spa.listPlans().get(0);
        assertEquals(List.of(), UiHarness.openDialog(() -> new SalesPlanEditForm(s, existing.planId), "G5b_販売計画の表示"));
        var full = s.spa.getPlan(existing.planId);
        assertEquals(List.of(), UiHarness.openDialog(() -> new SalesPlanReleaseForm(s, full), "G5b_生産計画へ展開"));
    }

    @Test
    @Order(11)
    void 販売計画を画面で作って_確定し_生産計画へ展開できる() {
        var before = scalarInt("SELECT COUNT(*) FROM dbo.t_sales_plan;");
        var month = kikan.core.Fmt.d(LocalDate.now(), "yyyy-MM");
        var errors = UiHarness.openDialog(() -> new SalesPlanEditForm(s, null), f -> {
            var r = root(f);
            find(r, TextBox.class).get(0).setText("G5b 画面の販売計画");
            var grid = find(r, DataGridView.class).get(0);
            var b1010 = grid.columns.get("Product").items().stream()
                    .filter(x -> x.toString().startsWith("B1010 ")).findFirst().orElseThrow();
            grid.rows.add("(全店)", b1010, month, "8", "118800", "", "全店ぶん");
            // 全店の行を店舗ごとに割り振る
            click(r, "店舗ごとに展開");
            var stores = s.spa.listStores().size();
            assertEquals(Math.min(stores, 8), grid.rows.stream().filter(x -> !x.isNewRow()).count());
            UiHarness.shoot(r, "G5b_販売計画の作成_入力後");
            assertTrue(((SalesPlanEditForm) f).totalText().startsWith("8 点"), ((SalesPlanEditForm) f).totalText());
            click(r, "保存");
        }, "G5b_販売計画の保存");
        assertEquals(List.of(), errors);
        assertEquals(before + 1, scalarInt("SELECT COUNT(*) FROM dbo.t_sales_plan;"));
        var planId = scalarInt("SELECT MAX(PlanId) FROM dbo.t_sales_plan;");
        var plan = s.spa.getPlan(planId);
        assertEquals("G5b 画面の販売計画", plan.title);
        assertEquals(0, new BigDecimal("8").compareTo(plan.totalQty()));
        assertTrue(plan.lines.stream().noneMatch(l -> l.isAllStores()));

        // 一覧で確定
        var errors2 = withView(() -> new SalesPlanView(s), "G5b_販売計画_確定後", v -> {
            var grid = grid(v, "Mps", "展開先の生産計画");
            for (var row : grid.rows) if (plan.planNo.equals(row.cells("No").getValue())) row.setSelected(true);
            click(v, "確定");
        });
        assertEquals(List.of(), errors2);
        assertEquals(Codes.PlanFixed, s.spa.getPlan(planId).status);

        // 生産計画へ展開
        var fixedPlan = s.spa.getPlan(planId);
        var errors3 = UiHarness.openDialog(() -> new SalesPlanReleaseForm(s, fixedPlan), f -> {
            assertTrue(((SalesPlanReleaseForm) f).summaryText().startsWith("作る行 1 件"), ((SalesPlanReleaseForm) f).summaryText());
            UiHarness.shoot(root(f), "G5b_生産計画へ展開_確定後");
            click(root(f), "生産計画を作る");
            assertTrue(hasMessage("INFO", "を作りました。"), UiHarness.messages().toString());
        }, "G5b_生産計画へ展開_実行");
        assertEquals(List.of(), errors3);
        var released = s.spa.getPlan(planId);
        assertTrue(released.isReleased());
        var mps = s.production.getPlan(released.productionPlanId);
        assertEquals(1, mps.lines.size());
        assertEquals("B1010", mps.lines.get(0).productCode);
        assertEquals(Codes.DemandSalesPlan, mps.lines.get(0).demandType);
    }

    /*================================================================
     * 店舗売上・消化率、製造原価の反映
     *==============================================================*/

    @Test
    @Order(12)
    void 店舗売上_消化率の画面と原価の反映画面を開ける() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new SellThroughView(s), "G5b_店舗売上・消化率"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProductCostForm(s), "G5b_製造原価を商品原価へ反映"));

        // 画面の合計は、サービスの結果と同じ
        var errors = withView(() -> new SellThroughView(s), "G5b_店舗売上・消化率_確認", v -> {
            var from = LocalDate.now().withDayOfMonth(1);
            var r = s.spa.sellThrough(from, from.plusMonths(1).plusDays(-1));
            var byStore = grid(v, "Area", "エリア");
            assertEquals(r.byStore.size(), byStore.rows.count());
            var labels = find(v, javax.swing.JLabel.class).stream().map(javax.swing.JLabel::getText).toList();
            var expected = "売上 " + Ui.yen(r.totalSales()) + " ／ 粗利 " + Ui.yen(r.totalProfit());
            assertTrue(labels.stream().anyMatch(t -> t != null && t.startsWith(expected)), labels.toString());
        });
        assertEquals(List.of(), errors);
    }

    @Test
    @Order(14)
    void 最小の窓でも全画面を開ける() {
        int w = UiHarness.MIN_VIEW_WIDTH, h = UiHarness.MIN_VIEW_HEIGHT;
        assertEquals(List.of(), UiHarness.openView(s, () -> new ProductionPlanView(s), "G5b_最小_生産計画", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new MrpView(s), "G5b_最小_所要量計算", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new WorkcenterLoadView(s), "G5b_最小_設備負荷", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new SubcontractView(s), "G5b_最小_外注加工", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new StoreView(s), "G5b_最小_店舗・店舗在庫", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new SalesPlanView(s), "G5b_最小_販売計画", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new SellThroughView(s), "G5b_最小_店舗売上・消化率", w, h));
    }

    @Test
    @Order(13)
    void 製造原価の反映画面で_候補があれば反映できる() {
        var candidates = s.spa.listCostCandidates(s.spa.costMethod());
        var errors = UiHarness.openDialog(() -> new ProductCostForm(s), f -> {
            if (candidates.isEmpty()) {
                click(root(f), "反映する");
                assertTrue(hasMessage("WARN", "商品を選んでください。"));
                return;
            }
            var grid = find(root(f), DataGridView.class).get(0);
            grid.rows.get(0).setSelected(true);
            click(root(f), "反映する");
        }, "G5b_製造原価を商品原価へ反映_実行");
        assertEquals(List.of(), errors);
        if (!candidates.isEmpty()) {
            var c = candidates.get(0);
            var cost = new BigDecimal(scalarStr("SELECT CAST(StandardCost AS NVARCHAR(40)) FROM dbo.m_product WHERE ProductCode = @P;", p("@P", c.productCode)));
            assertEquals(0, c.newCostFor(s.spa.costMethod()).compareTo(cost));
        }
    }
}
