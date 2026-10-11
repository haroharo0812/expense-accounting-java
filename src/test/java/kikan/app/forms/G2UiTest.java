package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.app.printing.ReportOutput;
import kikan.app.printing.ReportPrinter;
import kikan.core.data.Conv;
import kikan.core.models.FiscalPeriod;
import kikan.core.models.ReportCatalog;
import kikan.core.models.TaxCodes;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.JComponent;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.zip.ZipInputStream;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G2 (レポート・決算・税務・帳票出力) の画面を実際に開いて撮影し、主な操作を DB で確かめる。
 * テスト用 DB (本番の複製) を使う。撮影は target/ui-shots/G2_*.png。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class G2UiTest {

    /** 他のテストの書き込みに左右されないよう、本番の複製から作り直して始める。 */
    @org.junit.jupiter.api.BeforeAll
    static void 新しいテスト用DBで始める() {
        kikan.TestDb.fresh();
    }


    private static Session admin;

    private static synchronized Session admin() {
        if (admin == null) admin = UiHarness.session("admin");
        return admin;
    }

    /** 画面を開いて (reloadData まで) 撮影し、その画面を返す。エラーがあれば失敗。 */
    private static <T extends ViewBase> T open(Session s, Supplier<T> create, String shot) {
        var ref = new AtomicReference<T>();
        var errors = UiHarness.openView(s, () -> {
            var v = create.get();
            ref.set(v);
            return v;
        }, shot);
        assertEquals(List.of(), errors, shot);
        return ref.get();
    }

    private static List<String> messagesOf(String kind) {
        return UiHarness.messages().stream().filter(m -> m.startsWith(kind + "|")).toList();
    }

    private static void assertDec(BigDecimal expected, BigDecimal actual) {
        assertEquals(0, expected.compareTo(actual), () -> "期待 " + expected + " / 実際 " + actual);
    }

    /*================================================================
     * ダッシュボード
     *==============================================================*/

    @Test
    @Order(1)
    void ダッシュボードを開ける_経理と一般社員でタイルの数が違う() {
        var s = admin();
        var v = open(s, () -> new DashboardView(s), "G2_ダッシュボード_admin");
        assertEquals(10, UiHarness.onEdt(v::tileCount));

        var y = UiHarness.session("yamada");
        var vy = open(y, () -> new DashboardView(y), "G2_ダッシュボード_yamada");
        assertEquals(6, UiHarness.onEdt(vy::tileCount));

        // 集計値は SQL で直接数えたものと一致する
        var sum = y.report.getDashboard(y.currentUser());
        var db = y.db;
        var me = y.currentUser().userId;
        assertEquals(Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.t_expense_request WHERE ApplicantUserId = @Me AND Status = N'DRAFT';", p("@Me", me))),
                sum.myDraftCount);
        assertEquals(Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.t_expense_request WHERE ApplicantUserId = @Me AND Status = N'RETURNED';", p("@Me", me))),
                sum.myReturnedCount);
        assertEquals(Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.t_journal WHERE Status = N'DRAFT';")), sum.unpostedJournalCount);
        assertEquals(Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.t_expense_request WHERE Status = N'APPROVED' AND JournalId IS NULL;")),
                sum.unjournalizedCount);
        assertTrue(sum.currentPeriodLabel.endsWith("(オープン)") || sum.currentPeriodLabel.endsWith("(締め済)")
                || sum.currentPeriodLabel.equals("会計期間が未登録です"), sum.currentPeriodLabel);
    }

    /*================================================================
     * 試算表・明細・元帳・印刷・Excel
     *==============================================================*/

    @Test
    @Order(2)
    void 合計残高試算表を開いて明細と印刷プレビューとExcelを出せる() throws Exception {
        var s = admin();
        var v = open(s, () -> new TrialBalanceView(s), "G2_合計残高試算表");
        var grid = v.grid();
        assertTrue(grid.rows.count() > 1);
        var last = grid.rows.get(grid.rows.count() - 1);
        assertEquals("合計", last.cells("AccountName").getValue());
        assertEquals(last.cells("BalanceDebit").getValue().toString(), last.cells("BalanceCredit").getValue().toString());
        assertTrue(v.summaryText().startsWith("貸借一致"), v.summaryText());

        // 下のボタン (元帳・明細・CSV + Excel・印刷・レイアウト)
        var texts = buttonTexts(v);
        assertTrue(texts.containsAll(List.of("元帳を表示", "明細を見る", "CSV出力", "Excel出力", "印刷", "レイアウト", "表示")), texts.toString());

        /*--- 明細 (ドリルダウン) : 現金の行を選ぶ ---*/
        var cashRow = -1;
        for (var r : grid.rows) if ("1110".equals(r.tag)) cashRow = r.index();
        assertTrue(cashRow >= 0);
        var row = cashRow;
        UiHarness.onEdt(() -> grid.selectRow(row));
        var drillErrors = UiHarness.openDialog(() -> UiHarness.onEdt(v::createDrillDown), f -> { }, "G2_明細ドリルダウン");
        assertEquals(List.of(), drillErrors);
        var drill = UiHarness.onEdt(v::createDrillDown);
        assertNotNull(drill);
        assertTrue(drill.footText().contains("集計と一致"), drill.footText());
        assertFalse(drill.rows().isEmpty());
        UiHarness.onEdt(() -> drill.setShowAll(true));
        assertFalse(drill.footText().contains("集計"), drill.footText());
        var csv = Path.of("target", "g2-drill.csv");
        drill.writeCsv(csv);
        var csvText = Files.readString(csv, java.nio.charset.Charset.forName("windows-31j"));
        assertTrue(csvText.startsWith("日付,種類,伝票番号,科目コード,科目,部門,取引先,金額,消費税,摘要\r\n"));
        drill.dispose();

        /*--- 印刷プレビュー ---*/
        var layout = ReportOutput.resolve(s, ReportCatalog.TrialBalance);
        var table = ReportOutput.buildTable(grid, layout, "合計残高試算表", "テスト");
        // 画面の合計行は帳票の明細に入れない (帳票の合計行で二重に足さないため)
        assertTrue(layout.showTotalRow);
        assertEquals(grid.rows.count() - 1, table.rows.size());
        var totalRow = table.buildTotalRow();
        var bdIdx = -1;
        for (var i = 0; i < table.columns.size(); i++) if (table.columns.get(i).columnKey.equals("BalanceDebit")) bdIdx = i;
        assertTrue(bdIdx >= 0);
        assertEquals(0, ((BigDecimal) last.cells("BalanceDebit").getValue()).compareTo((BigDecimal) totalRow[bdIdx]));
        assertFalse(table.columns.isEmpty());
        var printer = new ReportPrinter(table, layout, s.companyName());
        assertTrue(printer.pageCount() >= 1);

        var preview = new AtomicReference<ReportPrinter.PreviewForm>();
        var errors = UiHarness.openDialog(() -> {
            var f = new ReportPrinter.PreviewForm(printer, table.title);
            preview.set(f);
            return f;
        }, f -> { }, "G2_印刷プレビュー");
        assertEquals(List.of(), errors);
        assertEquals("印刷プレビュー - 合計残高試算表", preview.get().getText());
        for (var i = 0; i < printer.pageCount(); i++) {
            var img = printer.renderPageImage(i, 1.0);
            assertTrue(Math.min(img.getWidth(), img.getHeight()) > 700 && Math.max(img.getWidth(), img.getHeight()) > 1000, img.getWidth() + "x" + img.getHeight());
            ImageIO.write(img, "png", UiHarness.SHOTS.resolve("G2_印刷ページ" + (i + 1) + ".png").toFile());
        }

        /*--- Excel ---*/
        var xlsx = Path.of("target", "g2-trial.xlsx").toAbsolutePath();
        Files.deleteIfExists(xlsx);
        Ui.testMessages.clear();
        assertTrue(ReportOutput.writeExcel(null, xlsx.toString(), table, layout));
        assertTrue(messagesOf("INFO").get(0).contains("出力しました。"));
        var entries = unzip(Files.readAllBytes(xlsx));
        assertTrue(entries.containsKey("xl/worksheets/sheet1.xml"), entries.keySet().toString());
        assertTrue(entries.containsKey("[Content_Types].xml"));
        var sheet = entries.get("xl/worksheets/sheet1.xml");
        var all = String.join("", entries.values());
        assertTrue(sheet.contains("<sheetData>") || sheet.contains("<sheetData"), "sheetData");
        assertTrue(all.contains("合計残高試算表"), "表題");
        assertTrue(all.contains("現金"), "科目名");
    }

    private static java.util.Map<String, String> unzip(byte[] bytes) throws Exception {
        var map = new java.util.LinkedHashMap<String, String>();
        try (var zin = new ZipInputStream(new java.io.ByteArrayInputStream(bytes))) {
            java.util.zip.ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                var bout = new ByteArrayOutputStream();
                zin.transferTo(bout);
                map.put(e.getName(), bout.toString(StandardCharsets.UTF_8));
            }
        }
        return map;
    }

    private static List<String> buttonTexts(JComponent root) {
        var list = new ArrayList<String>();
        collect(root, list);
        return list;
    }

    private static void collect(java.awt.Container c, List<String> list) {
        for (var child : c.getComponents()) {
            if (child instanceof JButton b) list.add(b.getText());
            if (child instanceof java.awt.Container cc) collect(cc, list);
        }
    }

    @Test
    @Order(3)
    void 総勘定元帳を科目を指定して開ける() {
        var s = admin();
        LedgerView.pendingAccountCode = "1120";
        var v = open(s, () -> new LedgerView(s), "G2_総勘定元帳");
        assertNull(LedgerView.pendingAccountCode);
        assertEquals("1120", v.selectedAccountCode());
        var grid = v.grid();
        assertTrue(grid.rows.count() >= 1);
        assertEquals("前期繰越", grid.rows.get(0).cells("Description").getValue());
        assertTrue(v.summaryText().startsWith("1120 "), v.summaryText());

        // 最終残高は試算表の残高 (振替を含む) と一致する
        var fy = s.currentFiscalYear();
        var tb = s.report.getTrialBalance(fy, 1, 13, null, true).stream().filter(r -> r.accountCode.equals("1120")).findFirst().orElseThrow();
        var lastBalance = (BigDecimal) grid.rows.get(grid.rows.count() - 1).cells("Balance").getValue();
        assertDec(tb.rawBalance(), lastBalance);
    }

    @Test
    @Order(4)
    void 損益計算書と貸借対照表を開ける() {
        var s = admin();
        var v = open(s, () -> new StatementView(s), "G2_損益計算書");
        var pl = v.plGrid();
        assertEquals("【資産の部】", v.bsGrid().rows.get(0).cells("Label").getValue());
        assertTrue(pl.rows.count() > 10);
        assertEquals("当期純利益", pl.rows.get(pl.rows.count() - 1).cells("Label").getValue());

        var vb = open(s, () -> {
            var x = new StatementView(s);
            x.tabs().setSelectedIndex(1);
            return x;
        }, "G2_貸借対照表");
        var bs = vb.bsGrid();
        BigDecimal assets = null, le = null;
        for (var r : bs.rows) {
            if ("資産合計".equals(r.cells("Label").getValue())) assets = (BigDecimal) r.cells("Amount").getValue();
            if ("負債・純資産合計".equals(r.cells("Label").getValue())) le = (BigDecimal) r.cells("Amount").getValue();
        }
        assertNotNull(assets);
        assertDec(assets, le);
    }

    @Test
    @Order(5)
    void 経費集計を開ける() {
        var s = admin();
        var v = open(s, () -> new ExpenseSummaryView(s), "G2_経費集計");
        var cat = v.categoryGrid();
        var dept = v.deptGrid();
        if (cat.rows.count() > 0) {
            var catTotal = (BigDecimal) cat.rows.get(cat.rows.count() - 1).cells("Amount").getValue();
            var deptTotal = (BigDecimal) dept.rows.get(dept.rows.count() - 1).cells("Amount").getValue();
            assertDec(catTotal, deptTotal);
            assertEquals("100.0%", cat.rows.get(cat.rows.count() - 1).cells("Ratio").getValue());
        }
    }

    /*================================================================
     * 締め
     *==============================================================*/

    @Test
    @Order(6)
    void 月次締めの画面から締めて解除できる() {
        var s = admin();
        var v = open(s, () -> new ClosingView(s), "G2_月次締め");
        var cur = UiHarness.onEdt(() -> v.periodsGrid().getCurrentRow());
        assertNotNull(cur);
        var period = (FiscalPeriod) cur.tag;
        assertFalse(period.isClosed());
        assertTrue(v.checksGrid().rows.count() > 0);

        Ui.testMessages.clear();
        Ui.testConfirmAnswer = true;
        UiHarness.onEdt(v::clickCloseMonthly);
        var msgs = UiHarness.messages();
        assertTrue(msgs.stream().anyMatch(m -> m.startsWith("CONFIRM|月次締め|" + period.displayName() + " を締めます。")), msgs.toString());
        assertTrue(msgs.stream().anyMatch(m -> m.equals("INFO|情報|" + period.displayName() + " を締めました。")), msgs.toString());
        assertTrue(s.master.getPeriod(period.fiscalYear, period.periodNo).isClosed());

        // 締めた期間を選び直して解除する
        var fy = s.master.getFiscalYear(period.fiscalYear);
        UiHarness.onEdt(() -> v.reopenMonthly(fy, s.master.getPeriod(period.fiscalYear, period.periodNo), "UIテストで解除"));
        assertFalse(s.master.getPeriod(period.fiscalYear, period.periodNo).isClosed());

        // 確認で「いいえ」なら締めない
        Ui.testConfirmAnswer = false;
        try {
            UiHarness.onEdt(v::clickCloseMonthly);
        } finally {
            Ui.testConfirmAnswer = true;
        }
        assertFalse(s.master.getPeriod(period.fiscalYear, period.periodNo).isClosed());

        open(s, () -> {
            var x = new ClosingView(s);
            x.tabs().setSelectedIndex(1);
            return x;
        }, "G2_決算確定");
        var ob = open(s, () -> {
            var x = new ClosingView(s);
            x.tabs().setSelectedIndex(2);
            return x;
        }, "G2_期首残高");
        var opening = ob.openingGrid();
        assertEquals("合計", opening.rows.get(opening.rows.count() - 1).cells("AccountName").getValue());
    }

    @Test
    @Order(7)
    void 決算確定の画面はチェックで止まる() {
        var s = admin();
        var v = open(s, () -> new ClosingView(s), "G2_決算確定_チェック");
        Ui.testMessages.clear();
        UiHarness.onEdt(v::clickCloseFiscalYear);
        var warns = messagesOf("WARN");
        assertEquals(1, warns.size(), UiHarness.messages().toString());
        assertTrue(warns.get(0).contains("決算を確定できません。"), warns.get(0));
        assertTrue(v.yearChecksGrid().rows.count() > 0);
    }

    /*================================================================
     * 税務申告
     *==============================================================*/

    @Test
    @Order(8)
    void 税務申告の3つのタブを開いて保存と確定ができる() {
        var s = admin();
        var trial = open(s, () -> new TaxReturnView(s), "G2_消費税額試算表");
        assertTrue(trial.trialGrid().rows.count() > 0);

        var c = open(s, () -> {
            var x = new TaxReturnView(s);
            x.tabs().setSelectedIndex(1);
            return x;
        }, "G2_消費税申告書");
        assertNotNull(c.consumption());
        assertEquals(c.consumption().lines.size(), c.consumptionGrid().rows.count());

        Ui.testMessages.clear();
        UiHarness.onEdt(() -> c.saveConsumptionCore(false, "UIから試算"));
        assertTrue(messagesOf("INFO").contains("INFO|情報|保存しました。"), UiHarness.messages().toString());
        var saved = s.taxReturn.getReturn(c.consumption().fiscalYear, TaxCodes.ReturnConsumption);
        assertEquals("UIから試算", saved.remarks);
        assertTrue(c.ctaxStatusText().startsWith("試算"), c.ctaxStatusText());

        var corp = open(s, () -> {
            var x = new TaxReturnView(s);
            x.tabs().setSelectedIndex(2);
            return x;
        }, "G2_法人税申告書");
        var s4 = corp.schedule4Grid();
        assertTrue(s4.rows.count() > 5);
        assertEquals("当期利益又は当期欠損の額", s4.rows.get(0).cells("Item").getValue());

        // 加算の 1 行目に金額を入れて再計算 → 保存
        var before = corp.corporate().taxableIncome;
        var addRow = -1;
        for (var r : s4.rows) {
            if (r.tag instanceof String code) {
                var item = corp.corporate().schedule4.stream().filter(x -> code.equals(x.adjustItemCode)).findFirst().orElseThrow();
                if (TaxCodes.AdjustAdd.equals(item.adjustType)) {
                    addRow = r.index();
                    break;
                }
            }
        }
        assertTrue(addRow >= 0);
        var rowIndex = addRow;
        var code = (String) s4.rows.get(rowIndex).tag;
        UiHarness.onEdt(() -> {
            s4.rows.get(rowIndex).cells("Amount").setValue("1,000,000");
            corp.recalculateSchedule4();
        });
        assertDec(before.add(BigDecimal.valueOf(1_000_000)), corp.corporate().taxableIncome);
        var box11 = corp.corporate().schedule4.stream().filter(r -> "11".equals(r.boxNo)).findFirst().orElseThrow();
        assertDec(corp.corporate().totalAdditions, box11.amount);

        Ui.testMessages.clear();
        UiHarness.onEdt(corp::saveAdjustments);
        assertTrue(messagesOf("INFO").contains("INFO|情報|別表四の加算・減算を保存しました。"), UiHarness.messages().toString());
        assertDec(BigDecimal.valueOf(1_000_000), s.taxReturn.getAdjustments(corp.corporate().fiscalYear).get(code));

        // 確定 → 解除
        Ui.testConfirmAnswer = true;
        UiHarness.onEdt(() -> corp.saveCorporate(true));
        assertTrue(s.taxReturn.getReturn(corp.corporate().fiscalYear, TaxCodes.ReturnCorporate).isFixed());
        assertTrue(corp.corpStatusText().startsWith("確定"), corp.corpStatusText());
        UiHarness.onEdt(() -> corp.unfixCore(TaxCodes.ReturnCorporate, "UIテスト"));
        assertFalse(s.taxReturn.getReturn(corp.corporate().fiscalYear, TaxCodes.ReturnCorporate).isFixed());
    }

    @Test
    @Order(9)
    void 計算し直した税額はサービスの計算と一致する() {
        var s = admin();
        var fy = s.master.listFiscalYears().stream().mapToInt(y -> y.year).max().orElseThrow();
        var calc = s.taxReturn.calculateCorporateTax(fy);
        var copy = s.taxReturn.calculateCorporateTax(fy);
        TaxReturnView.recomputeTotals(copy);
        assertDec(calc.taxableIncome, copy.taxableIncome);
        assertDec(calc.totalTaxDue, copy.totalTaxDue);
        assertEquals(calc.taxCalculation.stream().filter(l -> !"NOTE".equals(l.category)).map(l -> l.itemName + "=" + l.amount).toList(),
                copy.taxCalculation.stream().map(l -> l.itemName + "=" + l.amount).toList());
    }

    /*================================================================
     * 最小の窓 (メイン画面 1180×720 → 中の画面 890×610) で重ならないこと
     *==============================================================*/

    private static void openMin(Session s, Supplier<ViewBase> create, String shot) {
        var errors = UiHarness.openView(s, create, shot, UiHarness.MIN_VIEW_WIDTH, UiHarness.MIN_VIEW_HEIGHT);
        assertEquals(List.of(), errors, shot);
    }

    @Test
    @Order(10)
    void 最小の大きさでも全画面を開ける() {
        var s = admin();
        openMin(s, () -> new DashboardView(s), "G2_最小_ダッシュボード");
        openMin(s, () -> new TrialBalanceView(s), "G2_最小_合計残高試算表");
        openMin(s, () -> new LedgerView(s), "G2_最小_総勘定元帳");
        openMin(s, () -> new StatementView(s), "G2_最小_損益計算書");
        openMin(s, () -> new ExpenseSummaryView(s), "G2_最小_経費集計");
        for (var i = 0; i < 3; i++) {
            var tab = i;
            openMin(s, () -> {
                var x = new ClosingView(s);
                x.tabs().setSelectedIndex(tab);
                return x;
            }, "G2_最小_締め_" + tab);
            openMin(s, () -> {
                var x = new TaxReturnView(s);
                x.tabs().setSelectedIndex(tab);
                return x;
            }, "G2_最小_税務申告_" + tab);
        }
        var y = UiHarness.session("yamada");
        openMin(y, () -> new DashboardView(y), "G2_最小_ダッシュボード_yamada");
    }
}
