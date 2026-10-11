package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.app.win.DataGridView;
import kikan.app.win.FormBase;
import kikan.core.data.Conv;
import kikan.core.models.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G3 (購買・販売請求・入金) の画面を実際に開いて確かめる。
 * テスト用 DB (本番の複製) で、一覧は reloadData まで、編集画面は新規と既存の両方を開いて撮影し、
 * 主要な操作 (保存・発注確定・検収・発行・入金の確定) をボタンの処理から呼んで結果を DB で見る。
 */
class G3UiTest {

    private static Session s;

    @BeforeAll
    static void setUp() {
        s = UiHarness.session("keiri");
    }

    private static int idOf(String sql, String no) {
        return Conv.toInt(s.db.scalar(sql, p("@No", no)));
    }

    private static int quotationId(String no) {
        return idOf("SELECT QuotationId FROM dbo.t_quotation WHERE QuotationNo = @No;", no);
    }

    private static int orderId(String no) {
        return idOf("SELECT PurchaseOrderId FROM dbo.t_purchase_order WHERE OrderNo = @No;", no);
    }

    private static int invoiceId(String no) {
        return idOf("SELECT InvoiceId FROM dbo.t_invoice WHERE InvoiceNo = @No;", no);
    }

    private static int receiptId(String no) {
        return idOf("SELECT ReceiptId FROM dbo.t_receipt WHERE ReceiptNo = @No;", no);
    }

    /** 行の Tag が id の行を選ぶ。 */
    private static void select(DataGridView grid, int id) {
        for (var r : grid.rows) {
            if (r.tag instanceof Integer t && t == id) {
                grid.selectRow(r.index());
                return;
            }
        }
        fail("一覧に見つかりません: " + id);
    }

    private static List<String> column(DataGridView grid, String name) {
        return grid.rows.stream().map(r -> String.valueOf(r.cells(name).getValue())).toList();
    }

    private static List<String> businessMessages() {
        return UiHarness.messages().stream().filter(m -> m.startsWith("BUSINESS|") || m.startsWith("WARN|")).toList();
    }

    /*================================================================
     * 見積
     *==============================================================*/

    @Test
    void 見積一覧を開ける() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new QuotationListView(s), "G3_見積一覧"));
    }

    @Test
    void 見積一覧で申請内の比較ができる() {
        var v = UiHarness.onEdt(() -> {
            var view = new QuotationListView(s);
            view.reloadData();
            return view;
        });
        UiHarness.onEdt(() -> {
            var nos = column(v.grid(), "QuotationNo");
            assertTrue(nos.containsAll(List.of("QUO-202608-0001", "QUO-202608-0002", "QUO-202608-0003")), nos.toString());
            assertTrue(v.summaryLabel().getText().matches("\\d+ 件   採用 \\d+ 件"), v.summaryLabel().getText());

            select(v.grid(), quotationId("QUO-202608-0001"));
            v.compare();
            assertEquals(3, v.grid().rows.count());
            assertEquals("QUO-202608-0001", v.grid().rows.get(0).cells("QuotationNo").getValue());   // 採用が先頭
            assertEquals("採用", v.grid().rows.get(0).cells("Status").getValue());
            assertTrue(v.summaryLabel().getText().startsWith("申請 PUR-202608-0001 の見積 3 件   最安 "), v.summaryLabel().getText());
            assertEquals(Ui.Accent, v.grid().rows.get(0).cells("Status").style().foreColor);
            assertEquals(Ui.FontBold, v.grid().rows.get(0).defaultCellStyle.font);
            assertEquals("6250", v.defaultExpenseAccount());
        });
    }

    @Test
    void 見積の登録画面で入力して保存できる() {
        var q = new Quotation();
        q.quotationDate = LocalDate.now();
        q.status = Codes.QuoReceived;
        var errors = UiHarness.openDialog(() -> new QuotationEditForm(s, q), f -> {
            var form = (QuotationEditForm) f;
            assertEquals("見積の登録", form.getText());
            assertEquals(1, form.linesGrid().rows.count());               // 空の行が 1 行
            assertEquals("T10", form.linesGrid().rows.get(0).cells("Tax").getValue());

            form.partnerCombo().setSelectedItem(form.partnerCombo().items().stream()
                    .filter(o -> o instanceof Partner pt && pt.partnerCode.equals("P0020")).findFirst().orElseThrow());
            form.titleBox().setText("G3UI 見積 プリンター");
            var row = form.linesGrid().rows.get(0);
            row.cells("Item").setValue("レーザープリンター");
            row.cells("Qty").setValue("3");
            row.cells("Unit").setValue("台");
            row.cells("Price").setValue("55,000");
            form.addLine();
            var row2 = form.linesGrid().rows.get(1);
            row2.cells("Item").setValue("トナー");
            row2.cells("Price").setValue("8800");
            form.recalculateForTest();
            assertEquals("税込合計 173,800 円   (税抜 158,000 円 / 消費税 15,800 円)", form.totalsLabel().getText());
            assertEquals(0, new BigDecimal("165000").compareTo((BigDecimal) row.cells("Amount").getValue()));
            form.validate();
            UiHarness.shoot(form.getContentPane(), "G3_見積の登録_入力後");
            form.save();
        }, "G3_見積の登録");
        assertEquals(List.of(), errors);
        assertEquals(List.of(), businessMessages());

        assertTrue(q.quotationId > 0);
        var saved = s.quotation.get(q.quotationId);
        assertEquals("G3UI 見積 プリンター", saved.title);
        assertEquals("P0020", saved.partnerCode);
        assertEquals(Codes.QuoReceived, saved.status);
        assertEquals(0, new BigDecimal("173800").compareTo(saved.amount));
        assertEquals(2, saved.lines.size());
        assertEquals("台", saved.lines.get(0).unitName);
        assertEquals(0, BigDecimal.ONE.compareTo(saved.lines.get(1).quantity));
    }

    @Test
    void 見積の編集画面で既存の見積を開ける() {
        var q = s.quotation.get(quotationId("QUO-202608-0001"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new QuotationEditForm(s, q), f -> {
            var form = (QuotationEditForm) f;
            assertEquals("見積の編集 - QUO-202608-0001", form.getText());
            assertEquals(q.lines.size(), form.linesGrid().rows.count());
            assertEquals(q.partnerCode, ((Partner) form.partnerCombo().getSelectedItem()).partnerCode);
            assertTrue(form.requestCombo().getSelectedItem() instanceof GeneralRequest r && r.requestId == q.requestId);
            assertTrue(form.totalsLabel().getText().startsWith("税込合計 " + kikan.core.Fmt.n0(q.amount) + " 円"), form.totalsLabel().getText());
        }, "G3_見積の編集"));
    }

    /*================================================================
     * 発注
     *==============================================================*/

    private static int draftOrder(String title, long price) {
        var o = new PurchaseOrder();
        o.partnerCode = "P0010";
        o.deptCode = "D800";
        o.title = title;
        o.orderDate = LocalDate.now();
        var l = new PurchaseOrderLine();
        l.itemName = "備品";
        l.quantity = BigDecimal.ONE;
        l.unitPrice = BigDecimal.valueOf(price);
        l.accountCode = "6250";
        l.taxCode = "T10";
        o.lines.add(l);
        return s.order.save(s.currentUser(), o);
    }

    @Test
    void 発注一覧を開ける() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new PurchaseOrderListView(s), "G3_発注一覧"));
    }

    @Test
    void 発注一覧から発注確定できる() {
        var id = draftOrder("G3UI 発注確定", 22_000);
        var v = UiHarness.onEdt(() -> {
            var view = new PurchaseOrderListView(s);
            view.reloadData();
            return view;
        });
        UiHarness.onEdt(() -> {
            select(v.grid(), id);
            Ui.testConfirmAnswer = true;
            Ui.testMessages.clear();
            v.place();
            assertTrue(UiHarness.messages().stream().anyMatch(m -> m.startsWith("CONFIRM|") && m.contains("この内容で発注を確定しますか?")
                    && m.contains("※ 根拠の申請に紐づいていません (100,000 円以上は紐づけが必要です)。")), UiHarness.messages().toString());
            assertTrue(UiHarness.messages().contains("INFO|情報|発注を確定しました。納品後に「検収」を実行すると費用が計上されます。"), UiHarness.messages().toString());
            assertTrue(v.summaryLabel().getText().contains("未検収 "), v.summaryLabel().getText());
        });
        assertEquals(Codes.PoOrdered, s.order.get(id).status);
    }

    @Test
    void 発注の作成画面で入力して保存できる() {
        var o = new PurchaseOrder();
        o.deptCode = s.currentUser().deptCode;
        o.orderDate = LocalDate.now();
        Ui.testConfirmAnswer = true;
        var errors = UiHarness.openDialog(() -> new PurchaseOrderEditForm(s, o), f -> {
            var form = (PurchaseOrderEditForm) f;
            assertEquals("発注の作成", form.getText());
            form.partnerCombo().setSelectedItem(form.partnerCombo().items().stream()
                    .filter(x -> x instanceof Partner pt && pt.partnerCode.equals("P0050")).findFirst().orElseThrow());
            form.titleBox().setText("G3UI 発注 弁当");
            var row = form.linesGrid().rows.get(0);
            row.cells("Item").setValue("弁当");
            row.cells("Qty").setValue("10");
            row.cells("Price").setValue("1100");
            form.recalculateForTest();
            assertTrue(form.totalsLabel().getText().startsWith("税込合計 11,000 円   (税抜 10,000 円 / 消費税 1,000 円)   ※ 控除対象外 "),
                    form.totalsLabel().getText());
            form.validate();
            UiHarness.shoot(form.getContentPane(), "G3_発注の作成_入力後");
            form.save();
        }, "G3_発注の作成");
        assertEquals(List.of(), errors);
        assertTrue(o.purchaseOrderId > 0);
        var saved = s.order.get(o.purchaseOrderId);
        assertEquals("G3UI 発注 弁当", saved.title);
        assertEquals(s.currentUser().deptCode, saved.deptCode);
        // 計上科目の初期値は費用科目の先頭 (統制勘定を除く)
        var firstExpense = s.master.listAccounts().stream().filter(a -> !a.isControl && a.accountType == Codes.TypeExpense)
                .findFirst().orElseThrow().accountCode;
        assertEquals(firstExpense, saved.lines.get(0).accountCode);
        assertTrue(saved.nonDeductibleTax.signum() > 0);
        // 非登録事業者の警告を確認して保存した
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.startsWith("CONFIRM|") && m.contains("[インボイス]")), UiHarness.messages().toString());
    }

    @Test
    void 発注の編集画面で既存の発注と見積からの発注を開ける() {
        var existing = s.order.get(orderId("PO-202609-0004"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new PurchaseOrderEditForm(s, existing), f -> {
            var form = (PurchaseOrderEditForm) f;
            assertEquals("発注の編集 - PO-202609-0004", form.getText());
            assertEquals(existing.lines.size(), form.linesGrid().rows.count());
        }, "G3_発注の編集"));

        var fromQuote = s.order.createFromQuotation(s.currentUser(), quotationId("QUO-202608-0001"), "6250");
        assertEquals(List.of(), UiHarness.openDialog(() -> new PurchaseOrderEditForm(s, fromQuote), f -> {
            var form = (PurchaseOrderEditForm) f;
            assertEquals(fromQuote.lines.size(), form.linesGrid().rows.count());
            assertTrue(form.requestCombo().getSelectedItem() instanceof GeneralRequest);
        }, "G3_発注の作成_見積から"));
    }

    @Test
    void 検収画面で仕訳を確認して検収できる() {
        var id = draftOrder("G3UI 検収", 44_000);
        s.order.placeOrder(s.currentUser(), id);
        var o = s.order.get(id);
        Ui.testConfirmAnswer = true;
        var errors = UiHarness.openDialog(() -> new ReceiveOrderForm(s, o), f -> {
            var form = (ReceiveOrderForm) f;
            assertEquals("検収 - " + o.orderNo, form.getText());
            assertEquals(3, form.previewGrid().rows.count());
            assertEquals(List.of("借方", "借方", "貸方"), column(form.previewGrid(), "DrCr"));
            assertEquals("6250 消耗品費", form.previewGrid().rows.get(0).cells("Account").getValue());
            assertEquals("借方合計 44,000 円   貸方合計 44,000 円   貸借一致", form.balanceLabel().getText());
            form.validate();
            UiHarness.shoot(form.getContentPane(), "G3_検収_確認");
            form.execute();
        }, "G3_検収");
        assertEquals(List.of(), errors);
        var received = s.order.get(id);
        assertEquals(Codes.PoReceived, received.status);
        assertEquals(Codes.JnlPosted, Conv.asString(s.db.scalar("SELECT Status FROM dbo.t_journal WHERE JournalId = @Id;", p("@Id", received.journalId))));
    }

    /*================================================================
     * 請求
     *==============================================================*/

    @Test
    void 請求一覧を開ける() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new InvoiceListView(s), "G3_請求一覧"));
    }

    @Test
    void 請求一覧で複製の中身を作れる() {
        var v = UiHarness.onEdt(() -> {
            var view = new InvoiceListView(s);
            view.reloadData();
            return view;
        });
        UiHarness.onEdt(() -> {
            var nos = column(v.grid(), "InvoiceNo");
            assertTrue(nos.contains("INV-202609-0002"), nos.toString());
            assertTrue(v.summaryLabel().getText().contains("未入金 "), v.summaryLabel().getText());
            var copy = v.buildCopy(invoiceId("INV-202609-0002"));
            var src = s.invoice.get(invoiceId("INV-202609-0002"));
            assertEquals(src.partnerCode, copy.partnerCode);
            assertEquals(src.lines.size(), copy.lines.size());
            assertEquals(Codes.InvDraft, copy.status);
            assertEquals(LocalDate.now(), copy.invoiceDate);
            assertEquals(0, copy.invoiceId);
        });
    }

    @Test
    void 請求書の作成画面で入力して保存できる() {
        var inv = new Invoice();
        inv.deptCode = "D100";
        inv.invoiceDate = LocalDate.now();
        inv.dueDate = LocalDate.now().plusMonths(1);
        var errors = UiHarness.openDialog(() -> new InvoiceEditForm(s, inv), f -> {
            var form = (InvoiceEditForm) f;
            assertEquals("請求書の作成", form.getText());
            assertEquals("T10S", form.linesGrid().rows.get(0).cells("Tax").getValue());
            assertEquals("4120", form.linesGrid().rows.get(0).cells("Account").getValue());
            form.partnerCombo().setSelectedItem(form.partnerCombo().items().stream()
                    .filter(x -> x instanceof Partner pt && pt.partnerCode.equals("P0010")).findFirst().orElseThrow());
            // 得意先の支払条件から入金期日を補完する
            assertEquals(s.master.getPartner("P0010").calculateDueDate(LocalDate.now()), form.dueDatePicker().getValue());
            form.titleBox().setText("G3UI 請求 作業費");
            var row = form.linesGrid().rows.get(0);
            row.cells("Item").setValue("作業費");
            row.cells("Qty").setValue("1.5");
            row.cells("Price").setValue("22000");
            form.recalculateForTest();
            assertEquals("請求金額 (税込) 33,000 円   (税抜 30,000 円 / 消費税 3,000 円)", form.totalsLabel().getText());
            form.validate();
            UiHarness.shoot(form.getContentPane(), "G3_請求書の作成_入力後");
            form.save();
        }, "G3_請求書の作成");
        assertEquals(List.of(), errors);
        assertEquals(List.of(), businessMessages());
        assertTrue(inv.invoiceId > 0);
        var saved = s.invoice.get(inv.invoiceId);
        assertEquals("G3UI 請求 作業費", saved.title);
        assertEquals(0, new BigDecimal("33000").compareTo(saved.amount));
        assertEquals(0, new BigDecimal("1.5").compareTo(saved.lines.get(0).quantity));
        assertEquals(s.master.getPartner("P0010").calculateDueDate(LocalDate.now()), saved.dueDate);
    }

    @Test
    void 請求書の編集画面と発行画面() {
        var existing = s.invoice.get(invoiceId("INV-202609-0002"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new InvoiceEditForm(s, existing), f -> {
            var form = (InvoiceEditForm) f;
            assertEquals("請求書の編集 - INV-202609-0002", form.getText());
            assertEquals(existing.lines.size(), form.linesGrid().rows.count());
            assertEquals(existing.dueDate, form.dueDatePicker().getValue());   // 既存は期日を書き換えない
        }, "G3_請求書の編集"));

        // 未発行の請求書を作って発行画面から発行する
        var inv = new Invoice();
        inv.partnerCode = "P0030";
        inv.deptCode = "D200";
        inv.title = "G3UI 発行";
        inv.invoiceDate = LocalDate.now();
        inv.dueDate = LocalDate.now().plusMonths(1);
        var l = new InvoiceLine();
        l.itemName = "点検";
        l.unitPrice = new BigDecimal("55000");
        l.accountCode = "4120";
        l.taxCode = "T10S";
        inv.lines.add(l);
        var id = s.invoice.save(s.currentUser(), inv);
        var draft = s.invoice.get(id);
        Ui.testConfirmAnswer = true;
        assertEquals(List.of(), UiHarness.openDialog(() -> new IssueInvoiceForm(s, draft), f -> {
            var form = (IssueInvoiceForm) f;
            assertEquals("請求書の発行 - " + draft.invoiceNo, form.getText());
            assertEquals(List.of("借方", "貸方", "貸方"), column(form.previewGrid(), "DrCr"));
            assertEquals("1140 売掛金", form.previewGrid().rows.get(0).cells("Account").getValue());
            assertEquals("借方合計 55,000 円   貸方合計 55,000 円   貸借一致", form.balanceLabel().getText());
            form.validate();
            UiHarness.shoot(form.getContentPane(), "G3_請求書の発行_確認");
            form.execute();
        }, "G3_請求書の発行"));
        assertEquals(Codes.InvIssued, s.invoice.get(id).status);
    }

    /*================================================================
     * 入金
     *==============================================================*/

    @Test
    void 入金一覧を開ける() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new ReceiptListView(s), "G3_入金一覧"));
    }

    @Test
    void 入金一覧に消込した請求と未回収の売掛金が出る() {
        var v = UiHarness.onEdt(() -> {
            var view = new ReceiptListView(s);
            view.reloadData();
            return view;
        });
        UiHarness.onEdt(() -> {
            var row = v.grid().rows.stream().filter(r -> "RCP-202609-0001".equals(r.cells("ReceiptNo").getValue())).findFirst().orElseThrow();
            assertFalse(String.valueOf(row.cells("Invoices").getValue()).isEmpty());
            assertEquals("確定", row.cells("Status").getValue());
            assertTrue(v.outstandingLabel().getText().startsWith("未回収の売掛金 "), v.outstandingLabel().getText());
        });
    }

    @Test
    void 入金の登録画面で充当して確定できる() {
        var invId = invoiceId("INV-202609-0002");   // P0020 一部入金 (残 520,000 円)
        var before = s.invoice.get(invId);
        var outstanding = before.outstandingAmount();

        var r = new Receipt();
        r.receiptDate = LocalDate.now();
        r.depositAccountCode = s.master.getConfig(Codes.CfgAccBank, "1120");
        r.status = Codes.RcpDraft;
        Ui.testConfirmAnswer = true;
        var errors = UiHarness.openDialog(() -> new ReceiptEditForm(s, r), f -> {
            var form = (ReceiptEditForm) f;
            assertEquals("入金の登録", form.getText());
            form.partnerCombo().setSelectedItem(form.partnerCombo().items().stream()
                    .filter(x -> x instanceof Partner pt && pt.partnerCode.equals("P0020")).findFirst().orElseThrow());
            assertTrue(form.detailsGrid().rows.count() >= 1);
            form.amountBox().setValue(outstanding.subtract(new BigDecimal("660")));
            form.feeBox().setValue(new BigDecimal("660"));
            form.autoAllocate(true);
            var row = form.detailsGrid().rows.stream().filter(x -> x.tag instanceof Integer t && t == invId).findFirst().orElseThrow();
            assertEquals(0, outstanding.compareTo((BigDecimal) row.cells("Applied").getValue()));
            assertEquals(0, BigDecimal.ZERO.compareTo((BigDecimal) row.cells("After").getValue()));
            assertTrue(form.balanceLabel().getText().endsWith("貸借一致"), form.balanceLabel().getText());
            assertEquals(4, form.previewGrid().rows.count());   // 預金・手数料・仮払消費税・売掛金
            form.validate();
            UiHarness.shoot(form.getContentPane(), "G3_入金の登録_充当後");
            form.save(true);
        }, "G3_入金の登録");
        assertEquals(List.of(), errors);
        assertTrue(r.receiptId > 0);
        assertEquals(Codes.RcpConfirmed, s.receipt.get(r.receiptId).status);
        var after = s.invoice.get(invId);
        assertEquals(Codes.InvPaid, after.status);
        assertEquals(0, after.amount.compareTo(after.receivedAmount));
    }

    @Test
    void 入金の編集画面で既存の入金を開ける() {
        var existing = s.receipt.get(receiptId("RCP-202609-0001"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new ReceiptEditForm(s, existing), f -> {
            var form = (ReceiptEditForm) f;
            assertEquals("入金の編集 - RCP-202609-0001", form.getText());
            assertEquals(existing.partnerCode, ((Partner) form.partnerCombo().getSelectedItem()).partnerCode);
            assertEquals(0, existing.amount.compareTo(form.amountBox().getValue()));
        }, "G3_入金の編集"));
    }

    @Test
    void 入金一覧から未確定の入金を確定できる() {
        var rc = new Receipt();
        rc.partnerCode = "P0030";
        rc.receiptDate = LocalDate.now();
        rc.depositAccountCode = "1120";
        rc.amount = new BigDecimal("12345");
        var id = s.receipt.save(s.currentUser(), rc);
        var v = UiHarness.onEdt(() -> {
            var view = new ReceiptListView(s);
            view.reloadData();
            return view;
        });
        UiHarness.onEdt(() -> {
            select(v.grid(), id);
            Ui.testConfirmAnswer = true;
            v.confirm();
        });
        assertEquals(Codes.RcpConfirmed, s.receipt.get(id).status);
    }

    /** 最小の窓 (メイン画面 1180×720 のときの中の画面) でも開ける。重なり・はみ出しは撮影した画面で確かめる。 */
    @Test
    void 一覧画面を最小の窓で開ける() {
        int w = UiHarness.MIN_VIEW_WIDTH, h = UiHarness.MIN_VIEW_HEIGHT;
        assertEquals(List.of(), UiHarness.openView(s, () -> new QuotationListView(s), "G3_最小_見積一覧", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new PurchaseOrderListView(s), "G3_最小_発注一覧", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new InvoiceListView(s), "G3_最小_請求一覧", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new ReceiptListView(s), "G3_最小_入金一覧", w, h));
    }

    /** 折り返した部品が重ならない (検索条件・ボタン列の部品どうしの矩形が交わらない)。 */
    @Test
    void 最小の窓で部品が重ならない() {
        for (var make : List.<java.util.function.Supplier<ViewBase>>of(
                () -> new QuotationListView(s), () -> new PurchaseOrderListView(s),
                () -> new InvoiceListView(s), () -> new ReceiptListView(s))) {
            var problems = UiHarness.onEdt(() -> {
                var view = make.get();
                var frame = new javax.swing.JFrame();
                frame.setUndecorated(true);
                frame.getContentPane().add(view);
                frame.setSize(UiHarness.MIN_VIEW_WIDTH, UiHarness.MIN_VIEW_HEIGHT);
                frame.setLocation(-3000, 0);
                frame.setVisible(true);
                frame.validate();
                view.reloadData();
                frame.validate();
                frame.validate();
                var list = new java.util.ArrayList<String>();
                for (var c : view.getComponents()) {
                    if (!(c instanceof G3WrapPanel p)) continue;
                    var kids = p.getComponents();
                    for (var k : kids) {
                        var r = k.getBounds();
                        if (r.x < 0 || r.x + r.width > p.getWidth() || r.y + r.height > p.getHeight())
                            list.add(view.getClass().getSimpleName() + ": はみ出し " + r + " / " + p.getSize());
                    }
                    for (int i = 0; i < kids.length; i++)
                        for (int j = i + 1; j < kids.length; j++)
                            if (kids[i].getBounds().intersects(kids[j].getBounds()))
                                list.add(view.getClass().getSimpleName() + ": 重なり " + kids[i].getBounds() + " " + kids[j].getBounds());
                }
                frame.dispose();
                return list;
            });
            assertEquals(List.of(), problems);
        }
    }

    /** 入力画面はすべて FormBase (ダイアログ) である。 */
    @Test
    void ダイアログはすべてFormBaseである() {
        Class<?>[] forms = {QuotationEditForm.class, PurchaseOrderEditForm.class, ReceiveOrderForm.class,
                InvoiceEditForm.class, IssueInvoiceForm.class, ReceiptEditForm.class};
        for (var c : forms) assertTrue(FormBase.class.isAssignableFrom(c), c.getName());
    }
}
