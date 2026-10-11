package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.app.win.DataGridView;
import kikan.core.data.Conv;
import kikan.core.models.Codes;
import kikan.core.models.Partner;
import kikan.core.models.Process;
import kikan.core.models.Product;
import kikan.core.models.SalesFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G5a (商品・販売見積・粗利・製造ロット・在庫・工程) の画面を実際に開いて撮影し、
 * 主な操作 (保存・提出・受注・発注・請求・払出・工程完了・完成入庫・棚卸) を DB で確かめる。
 */
class G5aUiTest {

    private static Session session;

    private static Session s() {
        if (session == null) session = UiHarness.session("admin");
        return session;
    }

    @BeforeEach
    void setUp() {
        Ui.testConfirmAnswer = true;
    }

    @AfterEach
    void tearDown() {
        SalesQuotationEditForm.testPrompt = null;
        LotEditForm.testPrompt = null;
        LotEditForm.testProcessDialog = null;
        InventoryView.testAdjust = null;
        Ui.testConfirmAnswer = true;
    }

    /** 業務エラー (BUSINESS) も含めて、出てはいけないメッセージ。 */
    private static List<String> problems() {
        return UiHarness.messages().stream()
                .filter(m -> m.startsWith("BUSINESS|") || m.startsWith("EXCEPTION|") || m.startsWith("ERROR|") || m.startsWith("WARN|"))
                .toList();
    }

    private static int scalarInt(String sql, Object... args) {
        var ps = new ArrayList<kikan.core.data.Database.Param>();
        for (int i = 0; i < args.length; i += 2) ps.add(p((String) args[i], args[i + 1]));
        return Conv.toInt(s().db.scalar(sql, ps.toArray(kikan.core.data.Database.Param[]::new)));
    }

    /** 表の編集で値を入れる (利用者がセルに入力したのと同じ。入力用の空行なら本物の行になる)。 */
    private static void edit(DataGridView grid, int row, String column, Object value) {
        grid.table().setValueAt(value, row, grid.columns.indexOf(column));
    }

    private static int newRowIndex(DataGridView grid) {
        return grid.rows.count() - 1;
    }

    /*================================================================
     * 一覧画面
     *==============================================================*/

    @Test
    void 一覧画面を開ける() {
        var s = s();
        assertEquals(List.of(), UiHarness.openView(s, () -> new ProductListView(s), "G5a_商品マスタ"));
        assertEquals(List.of(), UiHarness.openView(s, () -> new SalesQuotationListView(s), "G5a_販売見積"));
        assertEquals(List.of(), UiHarness.openView(s, () -> new SalesProfitView(s), "G5a_粗利管理"));
        assertEquals(List.of(), UiHarness.openView(s, () -> new LotListView(s), "G5a_製造ロット"));
        assertEquals(List.of(), UiHarness.openView(s, () -> new InventoryView(s), "G5a_在庫管理"));
        assertEquals(List.of(), UiHarness.openView(s, () -> new ProcessListView(s), "G5a_工程マスタ"));
    }

    @Test
    void 最小の窓でも一覧画面が重ならない() {
        var s = s();
        int w = UiHarness.MIN_VIEW_WIDTH, h = UiHarness.MIN_VIEW_HEIGHT;
        assertEquals(List.of(), UiHarness.openView(s, () -> new ProductListView(s), "G5a_最小_商品マスタ", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new SalesQuotationListView(s), "G5a_最小_販売見積", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new SalesProfitView(s), "G5a_最小_粗利管理", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new LotListView(s), "G5a_最小_製造ロット", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new InventoryView(s), "G5a_最小_在庫管理", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new ProcessListView(s), "G5a_最小_工程マスタ", w, h));
    }

    /** ダイアログを最小の大きさにして撮る。 */
    private static java.util.function.Consumer<kikan.app.win.FormBase> shrink() {
        return f -> {
            var m = f.getMinimumSize();
            f.setSize(m.width, m.height);
            f.validate();
        };
    }

    @Test
    void 最小の大きさでもダイアログが重ならない() {
        var s = s();
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProductEditForm(s, s.product.get("B1010"), false), shrink(), "G5a_最小_商品の編集"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProductCostForm(s), shrink(), "G5a_最小_製造原価の反映"));
        var q = s.salesQuote.createNew(s.currentUser());
        q.lines.add(s.salesQuote.buildLine("A1010", BigDecimal.ONE, q.deptCode));
        assertEquals(List.of(), UiHarness.openDialog(() -> new SalesQuotationEditForm(s, q, false), f -> {
            shrink().accept(f);
            ((SalesQuotationEditForm) f).linesGrid();
        }, "G5a_最小_販売見積の編集"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new LotEditForm(s, null), shrink(), "G5a_最小_製造ロットの発行"));
    }

    @Test
    void 期限切れで絞り込むと有効期限を過ぎた見積が出る() {
        var s = s();
        var q = s.salesQuote.createNew(s.currentUser());
        q.partnerCode = "P0040";
        q.title = "G5a 期限切れの見積";
        q.quoteDate = LocalDate.now().minusDays(40);
        q.expiryDate = LocalDate.now().minusDays(10);
        q.lines.add(s.salesQuote.buildLine("A3010", BigDecimal.ONE, q.deptCode));
        var id = s.salesQuote.save(s.currentUser(), q);

        var view = new AtomicReference<SalesQuotationListView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new SalesQuotationListView(s);
            view.set(v);
            return v;
        }, "G5a_販売見積_期限切れ"));
        UiHarness.onEdt(() -> {
            view.get().statusCombo().setSelectedIndex(5);
            view.get().reloadData();
        });
        var ids = new ArrayList<Object>();
        for (var r : view.get().grid().rows) ids.add(r.tag);
        assertTrue(ids.contains(id), ids.toString());
        for (var r : view.get().grid().rows) assertNotEquals(Codes.SqAccepted, s.salesQuote.get((Integer) r.tag, false).status);
    }

    @Test
    void 商品マスタの一覧に件数と仕入先が出る() {
        var s = s();
        var view = new AtomicReference<ProductListView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new ProductListView(s);
            view.set(v);
            return v;
        }, "G5a_商品マスタ_一覧"));

        var grid = view.get().grid();
        var codes = new ArrayList<String>();
        for (var r : grid.rows) codes.add((String) r.tag);
        assertTrue(codes.containsAll(List.of("A1010", "B1010", "C1010")), codes.toString());
        var b = grid.rows.stream().filter(r -> "B1010".equals(r.tag)).findFirst().orElseThrow();
        assertEquals("セット品", b.cells("Type").getValue());
        var a = grid.rows.stream().filter(r -> "A1010".equals(r.tag)).findFirst().orElseThrow();
        assertEquals("東西電機株式会社 他 1 社", a.cells("Suppliers").getValue());
        assertEquals("29.5%", a.cells("MarginRate").getValue());

        // 原価の内訳 (B1010 を選んで)
        UiHarness.onEdt(() -> {
            Ui.testMessages.clear();
            grid.selectRow(b.index());
            view.get().showCost();
        });
        var info = UiHarness.messages().stream().filter(m -> m.startsWith("INFO|原価の内訳|")).findFirst().orElseThrow();
        assertTrue(info.contains("B1010 ルームエアコン 標準取付セット (セット品)"), info);
        assertTrue(info.contains("　構成品の合計 : 74,650 円"), info);
        assertTrue(info.contains("原価合計 : 81,250 円"), info);
        assertTrue(info.contains("粗利     : 37,550 円"), info);
    }

    /*================================================================
     * 商品
     *==============================================================*/

    @Test
    void 商品の編集画面で既存のセット品を開き構成から原価を反映できる() {
        var s = s();
        var b = s.product.get("B1010");
        var errors = UiHarness.openDialog(() -> new ProductEditForm(s, b, false), f -> {
            var form = (ProductEditForm) f;
            assertEquals(3, form.componentsGrid().rows.count() - 1);
            assertEquals(Codes.ProductSet, form.typeCombo().getSelectedItem());
            assertEquals("構成品", form.tabs().getTitleAt(2));
            form.applyComponentCost();
            assertEquals("81,250", form.costBox().getText());
        }, "G5a_商品の編集_セット品");
        assertEquals(List.of(), errors);
        assertTrue(UiHarness.messages().contains("INFO|情報|構成品の積み上げ結果を標準原価に反映しました。"));

        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new ProductEditForm(s, s.product.get("B1010"), false);
            f.tabs().setSelectedIndex(2);
            return f;
        }, "G5a_商品の編集_構成品タブ"));
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new ProductEditForm(s, s.product.get("A1010"), false);
            f.tabs().setSelectedIndex(1);
            return f;
        }, "G5a_商品の編集_仕入先タブ"));
    }

    @Test
    void 商品を画面から登録できる() {
        var s = s();
        var errors = UiHarness.openDialog(() -> new ProductEditForm(s, s.product.createNew(), true), f -> {
            var form = (ProductEditForm) f;
            assertEquals("構成品 (単品では使いません)", form.tabs().getTitleAt(2));
            form.codeBox().setText("G5A-UI1");
            form.nameBox().setText("G5a 画面から登録した単品");
            form.priceBox().setText("12,000");
            form.costBox().setText("8,000");

            var sup = form.suppliersGrid();
            edit(sup, newRowIndex(sup), "Partner", "P0010 株式会社ミライ商事");
            edit(sup, 0, "Price", "7900");
            edit(sup, 0, "MinQty", "2");
            form.save();
        }, "G5a_商品の登録");
        assertEquals(List.of(), errors);
        assertEquals(List.of(), problems());

        var p = s.product.get("G5A-UI1");
        assertNotNull(p);
        assertEquals("G5a 画面から登録した単品", p.productName);
        assertEquals(0, new BigDecimal("12000").compareTo(p.standardPrice));
        assertEquals(1, p.suppliers.size());
        assertEquals("P0010", p.suppliers.get(0).partnerCode);
        assertTrue(p.suppliers.get(0).isPrimary);   // 既定が無いので優先順位の高いものを既定に
        assertEquals(0, new BigDecimal("7900").compareTo(p.suppliers.get(0).purchasePrice));
        assertEquals(0, new BigDecimal("2").compareTo(p.suppliers.get(0).minOrderQty));

        assertEquals(List.of(), UiHarness.openDialog(() -> new ProductEditForm(s, s.product.createNew(), true), "G5a_商品の登録_新規"));
    }

    @Test
    void 製造原価の反映画面を開ける() {
        var s = s();
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProductCostForm(s), "G5a_製造原価を商品原価へ反映"));
    }

    /*================================================================
     * 販売見積
     *==============================================================*/

    @Test
    void 販売見積を画面で作成し提出と受注をして発注と請求を作る() {
        var s = s();

        // 新規作成
        var errors = UiHarness.openDialog(() -> new SalesQuotationEditForm(s, s.salesQuote.createNew(s.currentUser()), false), f -> {
            var form = (SalesQuotationEditForm) f;
            for (var it : form.partnerCombo().items())
                if (it instanceof Partner pt && pt.partnerCode.equals("P0040")) form.partnerCombo().setSelectedItem(it);
            form.titleBox().setText("G5a 画面の見積");

            var g = form.linesGrid();
            edit(g, newRowIndex(g), "Product", "A1010 ルームエアコン 6畳用");
            assertEquals("ルームエアコン 6畳用", g.rows.get(0).cells("Item").getValue());
            assertEquals("T10S 課税売上10%", g.rows.get(0).cells("Tax").getValue());
            assertEquals("P0020 東西電機株式会社", g.rows.get(0).cells("Supplier").getValue());
            edit(g, 0, "Qty", "3");
            assertEquals(0, new BigDecimal("264000").compareTo((BigDecimal) g.rows.get(0).cells("Amount").getValue()));
            assertEquals(0, new BigDecimal("78000").compareTo((BigDecimal) g.rows.get(0).cells("Profit").getValue()));
            assertEquals("29.5%", g.rows.get(0).cells("Rate").getValue());

            edit(g, newRowIndex(g), "Product", "B1010 ルームエアコン 標準取付セット");
            assertEquals("売価合計 382,800 円 (税込)   原価合計 267,250 円 (税込)", form.totalsLabel().getText());
            assertEquals("粗利 (税込ベースの概算) 115,550 円   粗利率 30.2%", form.marginLabel().getText());
            form.save();
        }, "G5a_販売見積_新規");
        assertEquals(List.of(), errors);
        assertEquals(List.of(), problems());

        var f = new SalesFilter();
        f.keyword = "G5a 画面の見積";
        var found = s.salesQuote.search(f);
        assertEquals(1, found.size());
        var id = found.get(0).salesQuotationId;
        var q = s.salesQuote.get(id);
        assertEquals(2, q.lines.size());
        assertEquals(0, new BigDecimal("382800").compareTo(q.amount));
        assertEquals("4120", q.lines.get(1).accountCode);

        // 既存を開いて提出
        assertEquals(List.of(), UiHarness.openDialog(() -> new SalesQuotationEditForm(s, s.salesQuote.get(id), false),
                ff -> ((SalesQuotationEditForm) ff).submit(), "G5a_販売見積_既存"));
        assertEquals(Codes.SqSubmitted, s.salesQuote.get(id, false).status);

        // 受注 (メモの入力は testPrompt で答える)
        SalesQuotationEditForm.testPrompt = (msg, init) -> "画面テストで受注";
        assertEquals(List.of(), UiHarness.openDialog(() -> new SalesQuotationEditForm(s, s.salesQuote.get(id), false),
                ff -> ((SalesQuotationEditForm) ff).accept(), "G5a_販売見積_受注"));
        var accepted = s.salesQuote.get(id, false);
        assertEquals(Codes.SqAccepted, accepted.status);
        assertEquals("画面テストで受注", accepted.resultReason);

        // 受注済みは読み取り専用で開き、発注と請求を作る
        var errors2 = UiHarness.openDialog(() -> new SalesQuotationEditForm(s, s.salesQuote.get(id), true), ff -> {
            var form = (SalesQuotationEditForm) ff;
            form.createOrders();
            form.createInvoice();
        }, "G5a_販売見積_受注済");
        assertEquals(List.of(), errors2);
        assertEquals(List.of(), problems());
        var linked = s.salesQuote.listLinked(id);
        assertEquals(2, linked.orders().size());
        assertEquals(1, linked.invoices().size());
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.startsWith("INFO|情報|発注を作成しました。")));

        // 展開済みの表示
        assertEquals(List.of(), UiHarness.openDialog(() -> new SalesQuotationEditForm(s, s.salesQuote.get(id), true), "G5a_販売見積_展開済み"));

        // 一覧・粗利管理に出る
        assertEquals(List.of(), UiHarness.openView(s, () -> new SalesQuotationListView(s), "G5a_販売見積_受注後"));
        assertEquals(List.of(), UiHarness.openView(s, () -> new SalesProfitView(s), "G5a_粗利管理_受注後"));
        var prof = s.salesQuote.listProfit(f);
        assertEquals(1, prof.size());
        assertEquals(1, prof.get(0).invoiceCount);
        assertEquals(0, prof.get(0).orderCount);   // 実績の発注は検収済みだけを数える (v_sales_profit)
    }

    /*================================================================
     * 工程・製造ロット・在庫
     *==============================================================*/

    @Test
    void 工程の画面を開ける() {
        var s = s();
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProcessEditForm(s, new Process(), true), "G5a_工程の登録"));
        var p10 = s.manufacturing.getProcess("P10");
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProcessEditForm(s, p10, false), f -> {
            var form = (ProcessEditForm) f;
            assertEquals("1 時間あたりの加工費 4,400 円 (賃率 + 製造経費率)", form.infoLabel().getText());
            assertEquals(Codes.StockWip, form.outputCombo().getSelectedItem());
        }, "G5a_工程の編集"));
    }

    @Test
    void 工程を画面から登録し標準工順を保存できる() {
        var s = s();
        var errors = UiHarness.openDialog(() -> new ProcessEditForm(s, new Process(), true), f -> {
            var form = (ProcessEditForm) f;
            form.codeBox().setText("G5A-UIP");
            form.nameBox().setText("G5a 梱包");
            form.rateBox().setText("2,000");
            form.overheadBox().setText("300");
            form.outputCombo().setSelectedItem(Codes.StockFinished);
            form.save();
        }, "G5a_工程の登録_保存");
        assertEquals(List.of(), errors);
        assertEquals(List.of(), problems());
        var p = s.manufacturing.getProcess("G5A-UIP");
        assertNotNull(p);
        assertEquals(Codes.StockFinished, p.outputState);
        assertEquals(0, new BigDecimal("2000").compareTo(p.hourlyRate));

        var view = new AtomicReference<ProcessListView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new ProcessListView(s);
            view.set(v);
            return v;
        }, "G5a_工程マスタ_登録後"));
        UiHarness.onEdt(() -> {
            Ui.testMessages.clear();
            var v = view.get();
            for (var it : v.productCombo().items())
                if (it instanceof Product pr && pr.productCode.equals("A2010")) v.productCombo().setSelectedItem(it);
            var g = v.routeGrid();
            assertEquals(1, g.rows.count());   // 入力用の空行だけ
            edit(g, newRowIndex(g), "Process", "G5A-UIP G5a 梱包");
            edit(g, 0, "Hours", "0.2");
            v.saveRoute();
        });
        assertEquals(List.of(), problems());
        var route = s.manufacturing.listProductProcesses("A2010");
        assertEquals(1, route.size());
        assertEquals("G5A-UIP", route.get(0).processCode);
        assertEquals(0, new BigDecimal("0.2").compareTo(route.get(0).standardHours));
    }

    @Test
    void 製造ロットを画面で発行し払出と工程完了と完成入庫まで進める() {
        var s = s();
        var lotId = new int[1];

        // 発行
        var errors = UiHarness.openDialog(() -> new LotEditForm(s, null), f -> {
            var form = (LotEditForm) f;
            for (var it : form.productCombo().items())
                if (it instanceof Product pr && pr.productCode.equals("C1010")) form.productCombo().setSelectedItem(it);
            form.qtyBox().setText("2");
            assertEquals(4, form.processesGrid().rows.count());
            assertEquals(1, form.materialsGrid().rows.count());
            form.save();
            lotId[0] = form.lotId();
        }, "G5a_製造ロットの発行");
        assertEquals(List.of(), errors);
        assertEquals(List.of(), problems());
        assertTrue(lotId[0] > 0);
        var lot = s.manufacturing.getLot(lotId[0]);
        assertEquals(Codes.LotPlanned, lot.status);
        assertEquals(0, new BigDecimal("2").compareTo(lot.plannedQty));
        assertEquals(0, new BigDecimal("4").compareTo(lot.materials.get(0).quantity));

        var matBefore = s.inventory.getStock("A2020", Codes.StockMaterial).quantity;
        var finBefore = s.inventory.getStock("C1010", Codes.StockFinished);

        // 指示 → 払出 → 工程完了 (4 工程) → 完成入庫
        LotEditForm.testProcessDialog = dlg -> {
            dlg.hoursBox().setText("1");
            dlg.ok();
            return true;
        };
        LotEditForm.testPrompt = (msg, init) -> init;
        var errors2 = UiHarness.openDialog(() -> new LotEditForm(s, lotId[0]), f -> {
            var form = (LotEditForm) f;
            form.release();
            assertEquals(Codes.LotReleased, form.lot().status);
            form.issueMaterials();
            assertTrue(form.lot().materials.get(0).isIssued());
            for (var lp : List.copyOf(form.lot().processes)) {
                assertTrue(form.selectProcess(lp.lotProcessId));
                form.completeProcess();
            }
            assertEquals("4 / 4", form.lot().processProgress());
            form.completeLot();
        }, "G5a_製造ロット_完成");
        assertEquals(List.of(), errors2);
        assertEquals(List.of(), problems());

        var done = s.manufacturing.getLot(lotId[0]);
        assertEquals(Codes.LotFinished, done.status);
        // 1h ずつ : (3,200+1,200) + (3,800+1,500) + (4,200+1,800) + (3,500+1,000)
        assertEquals(0, new BigDecimal("20200").compareTo(done.laborCost.add(done.overheadCost)));
        assertNotNull(done.journalId);
        assertEquals(0, matBefore.subtract(new BigDecimal("4")).compareTo(s.inventory.getStock("A2020", Codes.StockMaterial).quantity));
        var fin = s.inventory.getStock("C1010", Codes.StockFinished);
        var before = finBefore == null ? BigDecimal.ZERO : finBefore.quantity;
        assertEquals(0, before.add(new BigDecimal("2")).compareTo(fin.quantity));
        assertTrue(UiHarness.messages().contains("INFO|情報|完成入庫しました。"));

        assertEquals(List.of(), UiHarness.openDialog(() -> new LotEditForm(s, lotId[0]), "G5a_製造ロット_既存"));
        var lp = done.processes.get(0);
        assertEquals(List.of(), UiHarness.openDialog(() -> new ProcessCompleteForm(s, lp), "G5a_工程の完了"));

        assertEquals(List.of(), UiHarness.openView(s, () -> new LotListView(s), "G5a_製造ロット_完成後"));
    }

    @Test
    void 一覧から製造指示と中止と削除ができる() {
        var s = s();
        var lot = s.manufacturing.buildLot("C1010", BigDecimal.ONE, "D200", LocalDate.now());
        var id = s.manufacturing.saveLot(s.currentUser(), lot);

        var view = new AtomicReference<LotListView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new LotListView(s);
            view.set(v);
            return v;
        }, "G5a_製造ロット_一覧"));
        UiHarness.onEdt(() -> {
            Ui.testMessages.clear();
            var v = view.get();
            assertTrue(v.selectLot(id));
            v.release();
            assertTrue(v.selectLot(id));
            v.cancelLot();
            assertTrue(v.selectLot(id));
            v.delete();
        });
        assertEquals(List.of(), problems());
        assertNull(s.manufacturing.getLot(id));
        assertEquals(1, scalarInt("SELECT COUNT(*) FROM dbo.t_audit_log WHERE EventType = N'LOT_DELETED' AND TargetId = @Id;", "@Id", String.valueOf(id)));
    }

    @Test
    void 入庫と棚卸調整を画面から行える() {
        var s = s();
        var errors = UiHarness.openDialog(() -> new InventoryReceiveForm(s), f -> {
            var form = (InventoryReceiveForm) f;
            for (var it : form.productCombo().items())
                if (it instanceof Product pr && pr.productCode.equals("A2010")) form.productCombo().setSelectedItem(it);
            form.stateCombo().setSelectedItem(Codes.StockMaterial);
            form.qtyBox().setText("6");
            form.unitCostBox().setText("9,000");
            assertEquals("入庫額 54,000 円", form.infoLabel().getText());
            form.save();
        }, "G5a_入庫");
        assertEquals(List.of(), errors);
        assertEquals(List.of(), problems());
        var st = s.inventory.getStock("A2010", Codes.StockMaterial);
        assertEquals(0, new BigDecimal("6").compareTo(st.quantity));
        assertEquals(0, new BigDecimal("54000").compareTo(st.amount));

        assertEquals(List.of(), UiHarness.openDialog(() -> new InventoryReceiveForm(s), "G5a_入庫_新規"));

        InventoryView.testAdjust = (qty, reason) -> new String[] {"5", "棚卸で 1 個不足"};
        var view = new AtomicReference<InventoryView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new InventoryView(s);
            view.set(v);
            return v;
        }, "G5a_在庫管理_入庫後"));
        UiHarness.onEdt(() -> {
            Ui.testMessages.clear();
            var v = view.get();
            assertTrue(v.selectStock("A2010", Codes.StockMaterial));
            assertTrue(v.moveGrid().rows.count() >= 1);
            assertEquals("入庫", v.moveGrid().rows.get(0).cells("Type").getValue());
            v.adjust();
        });
        assertEquals(List.of(), problems());
        st = s.inventory.getStock("A2010", Codes.StockMaterial);
        assertEquals(0, new BigDecimal("5").compareTo(st.quantity));
        assertEquals(0, new BigDecimal("45000").compareTo(st.amount));
        assertEquals(2, scalarInt("SELECT COUNT(*) FROM dbo.t_inventory_move WHERE ProductCode = N'A2010' AND StockState = N'MATERIAL';"));
        assertTrue(view.get().summaryLabel().getText().contains("合計"), view.get().summaryLabel().getText());
    }
}
