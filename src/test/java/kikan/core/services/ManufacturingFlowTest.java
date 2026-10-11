package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.Codes;
import kikan.core.models.ManufacturingFilter;
import kikan.core.models.Process;
import kikan.core.models.Product;
import kikan.core.models.ProductComponent;
import kikan.core.models.ProductProcess;
import kikan.core.models.ProductSupplier;
import kikan.core.models.SalesFilter;
import kikan.core.models.User;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 商品マスタ・販売見積・製造ロット・在庫 (G5a の 4 サービス) を、テスト用 DB で通しで確かめる。
 * C# 版と同じ SQL・同じ計算で、DB に同じ値が入ることを見る。
 */
class ManufacturingFlowTest {

    private static Database db() {
        return TestDb.database();
    }

    private static AuditService audit() {
        return new AuditService(db());
    }

    private static MasterService master() {
        return new MasterService(db(), audit());
    }

    private static ProductService product() {
        return new ProductService(db(), audit(), master());
    }

    private static SalesQuotationService salesQuote() {
        return new SalesQuotationService(db(), audit(), master(), product());
    }

    private static ManufacturingService manufacturing() {
        return new ManufacturingService(db(), audit(), master(), product());
    }

    private static InventoryService inventory() {
        return new InventoryService(db(), audit());
    }

    private static User user(String loginId) {
        return master().listUsers(false).stream().filter(u -> u.loginId.equals(loginId)).findFirst().orElseThrow();
    }

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static void assertDec(String expected, BigDecimal actual) {
        assertNotNull(actual, "値が null");
        assertEquals(0, d(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    /*================================================================
     * 商品マスタ
     *==============================================================*/

    @Test
    void セット品の原価は構成品の積み上げに加工費を足す() {
        // B1010 = A1010 (62,000) + A2020 (7,700) + A2030 (4,950) + 加工費 6,600
        var cost = product().calculateCost("B1010");

        assertEquals(Codes.ProductSet, cost.productType);
        assertEquals(3, cost.components.size());
        assertDec("74650", cost.componentCost);
        assertDec("6600", cost.processingCost);
        assertDec("81250", cost.totalCost());
        assertDec("62000", cost.components.get(0).unitCost);
    }

    @Test
    void 単品の原価は標準原価() {
        var cost = product().calculateCost("A2020");
        assertEquals(Codes.ProductSingle, cost.productType);
        assertDec("7700", cost.totalCost());
        assertTrue(cost.components.isEmpty());
    }

    @Test
    void 商品を構成品と仕入先付きで登録し原価を再計算できる() {
        var svc = product();
        var keiri = user("keiri");

        var p = svc.createNew();
        assertEquals("T10S", p.taxCode);
        assertEquals("個", p.unitName);

        p.productCode = "G5A-SET1";
        p.productName = "G5a テストセット";
        p.productType = Codes.ProductSet;
        p.standardPrice = d("150000");
        p.standardCost = d("1");
        p.processingCost = d("3000");

        var c1 = new ProductComponent();
        c1.childProductCode = "A1010";
        c1.quantity = d("1");
        var c2 = new ProductComponent();
        c2.childProductCode = "A2020";
        c2.quantity = d("2");
        p.components.addAll(List.of(c1, c2));

        var s1 = new ProductSupplier();
        s1.partnerCode = "P0010";
        s1.purchasePrice = d("90000");
        s1.isPrimary = true;
        var s2 = new ProductSupplier();
        s2.partnerCode = "P0020";
        s2.purchasePrice = d("88000");
        s2.priority = 2;
        p.suppliers.addAll(List.of(s1, s2));

        assertTrue(svc.validate(p, true).stream().noneMatch(i -> i.isError));
        svc.save(keiri, p, true);

        var got = svc.get("G5A-SET1");
        assertNotNull(got);
        assertEquals(2, got.components.size());
        assertEquals(2, got.suppliers.size());
        assertEquals("P0010", got.primarySupplier().partnerCode);
        assertEquals("株式会社ミライ商事", got.suppliers.get(0).partnerName);

        // 62,000 + 7,700 × 2 + 3,000
        assertDec("80400", svc.calculateCost("G5A-SET1").totalCost());

        // 標準原価 (1 円) を積み上げ結果に直す
        var n = svc.refreshCompositeCosts(keiri);
        assertTrue(n >= 1);
        assertDec("80400", svc.get("G5A-SET1", false).standardCost);

        // 同じコードでは登録できない (原価の再計算で行版が変わったので読み直す)
        got = svc.get("G5A-SET1");
        var dup = svc.validate(got, true);
        assertTrue(dup.stream().anyMatch(i -> i.isError && i.message.contains("既に登録")));

        // 更新 (行版で他人の更新を検知する)
        got.productName = "G5a テストセット (改)";
        svc.save(keiri, got, false);
        var stale = svc.get("G5A-SET1");
        stale.rowVer = got.rowVer;   // 更新前の行版
        var ex = assertThrows(BusinessException.class, () -> svc.save(keiri, stale, false));
        assertTrue(ex.getMessage().contains("他の利用者"));

        // 構成品として使われている商品は削除できない
        var ex2 = assertThrows(BusinessException.class, () -> svc.delete(keiri, "A2020"));
        assertTrue(ex2.getMessage().contains("取引") || ex2.getMessage().contains("構成品"), ex2.getMessage());

        svc.delete(keiri, "G5A-SET1");
        assertNull(svc.get("G5A-SET1"));

        var log = Conv.toInt(db().scalar("SELECT COUNT(*) FROM dbo.t_audit_log WHERE EventType = N'PRODUCT_DELETED' AND TargetId = N'G5A-SET1';"));
        assertEquals(1, log);
    }

    @Test
    void 入力チェックは自己参照と重複と逆ざやを見つける() {
        var p = new Product();
        p.productCode = "G5A-X";
        p.productName = "チェック用";
        p.productType = Codes.ProductProcessed;
        p.standardPrice = d("100");
        p.standardCost = d("200");
        var self = new ProductComponent();
        self.childProductCode = "g5a-x";
        var a = new ProductComponent();
        a.childProductCode = "A2020";
        var b = new ProductComponent();
        b.childProductCode = "a2020";
        p.components.addAll(List.of(self, a, b));
        var s1 = new ProductSupplier();
        s1.partnerCode = "P0010";
        s1.isPrimary = true;
        var s2 = new ProductSupplier();
        s2.partnerCode = "P0010";
        s2.isPrimary = true;
        p.suppliers.addAll(List.of(s1, s2));

        var issues = product().validate(p, true);
        var texts = issues.stream().map(Object::toString).toList();
        assertTrue(texts.contains("[エラー] 構成 : 自分自身を構成品にはできません。"), texts.toString());
        assertTrue(texts.contains("[警告] 構成 : 構成品 'A2020' が重複しています。数量にまとめられます。"), texts.toString());
        assertTrue(texts.contains("[エラー] 仕入先 : 既定の仕入先は 1 件だけ指定してください。"), texts.toString());
        assertTrue(texts.contains("[エラー] 仕入先 : 仕入先 'P0010' が重複しています。"), texts.toString());
        assertTrue(texts.contains("[警告] 粗利 : 標準原価が標準売価を上回っています (逆ざや)。"), texts.toString());

        var ex = assertThrows(BusinessException.class, () -> product().save(user("yamada"), p, true));
        assertEquals("商品マスタを更新できるのは、部門長・経理・システム管理者だけです。", ex.getMessage());
    }

    /*================================================================
     * 販売見積
     *==============================================================*/

    @Test
    void 販売見積を作って提出し受注して発注と請求に展開できる() {
        var svc = salesQuote();
        var ito = user("ito");

        var q = svc.createNew(ito);
        assertEquals(Codes.SqDraft, q.status);
        assertEquals(LocalDate.now().plusDays(30), q.expiryDate);
        q.partnerCode = "P0040";
        q.partnerName = "グランドホテル東京";
        q.title = "G5a 客室エアコン更新";

        var l1 = svc.buildLine("A1010", d("2"), q.deptCode);
        assertEquals("P0020", l1.supplierPartnerCode);   // 既定の仕入先
        assertDec("62000", l1.costUnitPrice);
        var l2 = svc.buildLine("B1010", d("1"), q.deptCode);
        assertNull(l2.supplierPartnerCode);              // セット品は構成品ごとに発注する
        assertDec("81250", l2.costUnitPrice);
        var l3 = svc.buildLine("A1010", d("1"), q.deptCode, "P0010");
        assertEquals("P0010", l3.supplierPartnerCode);
        assertDec("64900", l3.costUnitPrice);
        q.lines.addAll(List.of(l1, l2));

        var id = svc.save(ito, q);
        assertTrue(id > 0);
        assertTrue(q.quoteNo.startsWith("SQ-"), q.quoteNo);

        // 売上 : 176,000 (税 16,000) + 118,800 (税 10,800) / 原価 : 124,000 (控除 11,272) + 81,250 (控除 7,386)
        var got = svc.get(id);
        assertDec("294800", got.amount);
        assertDec("26800", got.taxAmount);
        assertDec("268000", got.netAmount);
        assertDec("205250", got.costAmount);
        assertDec("186592", got.costNetAmount);
        assertDec("81408", got.grossProfit);
        assertEquals(2, got.lines.size());
        assertDec("112728", got.lines.get(0).costNetAmount);
        assertEquals("東西電機株式会社", got.lines.get(0).supplierName);

        // 検索・粗利対比
        var f = new SalesFilter();
        f.keyword = "G5a 客室";
        assertEquals(1, svc.search(f).size());
        var prof = svc.listProfit(f);
        assertEquals(1, prof.size());
        assertDec("81408", prof.get(0).planGrossProfit);
        assertFalse(prof.get(0).hasActual());

        // 提出 → 受注
        svc.submit(ito, id);
        assertEquals(Codes.SqSubmitted, svc.get(id, false).status);
        var ex = assertThrows(BusinessException.class, () -> svc.submit(ito, id));
        assertEquals("ステータスが「提出済」の見積は提出できません。", ex.getMessage());

        svc.accept(ito, id, null);
        var accepted = svc.get(id, false);
        assertEquals(Codes.SqAccepted, accepted.status);
        assertNotNull(accepted.decidedAt);
        assertEquals(ito.userId, accepted.decidedByUserId);

        // 受注済みは編集できない
        var ex2 = assertThrows(BusinessException.class, () -> svc.save(ito, accepted));
        assertEquals("ステータスが「受注」の見積は編集できません。", ex2.getMessage());

        // 発注 : 仕入先ごと (P0020 = A1010 ×2 と B1010 の A1010、P0010 = A2020 と A2030)
        var orders = svc.buildOrders(id);
        assertEquals(2, orders.size());
        var o20 = orders.stream().filter(o -> o.partnerCode.equals("P0020")).findFirst().orElseThrow();
        var o10 = orders.stream().filter(o -> o.partnerCode.equals("P0010")).findFirst().orElseThrow();
        assertEquals(2, o20.lines.size());
        assertEquals(2, o10.lines.size());
        assertEquals("ルームエアコン 標準取付セット の構成品", o10.lines.get(0).remarks);
        assertEquals("見積明細 1", o20.lines.get(0).remarks);
        assertEquals("T10", o10.lines.get(0).taxCode);
        assertEquals("5120", o10.lines.get(0).accountCode);
        assertEquals(Codes.PoDraft, o10.status);
        assertEquals(got.quoteNo + " " + got.title, o10.title);

        // 請求
        var inv = svc.buildInvoice(id);
        assertEquals(2, inv.lines.size());
        assertEquals(Codes.InvDraft, inv.status);
        assertDec("62000", inv.lines.get(0).costUnitPrice);
        assertEquals("販売見積 " + got.quoteNo + " から作成", inv.remarks);

        var linked = svc.listLinked(id);
        assertTrue(linked.orders().isEmpty());
        assertTrue(linked.invoices().isEmpty());

        // 判断の取消 → 失注 → 取消
        svc.resetDecision(ito, id);
        assertEquals(Codes.SqSubmitted, svc.get(id, false).status);
        assertThrows(BusinessException.class, () -> svc.lose(ito, id, " "));
        svc.lose(ito, id, " 価格で負けた ");
        var lost = svc.get(id, false);
        assertEquals(Codes.SqLost, lost.status);
        assertEquals("価格で負けた", lost.resultReason);
        svc.cancel(ito, id, "テスト");
        assertEquals(Codes.SqCanceled, svc.get(id, false).status);
        assertThrows(BusinessException.class, () -> svc.accept(ito, id, null));

        svc.delete(ito, id);
        assertNull(svc.get(id));
        var events = db().query("SELECT EventType FROM dbo.t_audit_log WHERE TargetType = N'SALES_QUOTE' AND TargetId = @Id ORDER BY LogId;",
                r -> r.getString(0), p("@Id", String.valueOf(id)));
        assertEquals(List.of("SALES_QUOTE_CREATED", "SALES_QUOTE_SUBMITTED", "SALES_QUOTE_ACCEPTED",
                "SALES_QUOTE_DECISION_RESET", "SALES_QUOTE_LOST", "SALES_QUOTE_CANCELED", "SALES_QUOTE_DELETED"), events);
    }

    @Test
    void 見積の入力チェック() {
        var svc = salesQuote();
        var q = svc.createNew(user("ito"));
        q.expiryDate = q.quoteDate.minusDays(1);
        var texts = svc.validate(q).stream().map(Object::toString).toList();
        assertTrue(texts.contains("[エラー] 件名 : 件名を入力してください。"), texts.toString());
        assertTrue(texts.contains("[エラー] 得意先 : 得意先を選択してください。"), texts.toString());
        assertTrue(texts.contains("[エラー] 明細 : 明細を1件以上入力してください。"), texts.toString());
        assertTrue(texts.contains("[エラー] 有効期限 : 有効期限は見積日以降の日付にしてください。"), texts.toString());
        assertTrue(texts.contains("[警告] 金額 : 見積金額が 0 円です。内容を確認してください。"), texts.toString());
    }

    /*================================================================
     * 工程マスタ・製造ロット・在庫
     *==============================================================*/

    @Test
    void 工程マスタを登録して標準工順に使える() {
        var svc = manufacturing();
        var keiri = user("keiri");

        var pr = new Process();
        pr.processCode = "G5A-P";
        pr.processName = "G5a 研磨";
        pr.deptCode = "D200";
        pr.hourlyRate = d("3000");
        pr.overheadRate = d("500");
        pr.outputState = Codes.StockSemi;
        svc.saveProcess(keiri, pr, true);

        var got = svc.getProcess("g5a-p");
        assertNotNull(got);
        assertEquals("G5a 研磨", got.processName);
        assertDec("3500", got.totalRate());
        assertThrows(BusinessException.class, () -> svc.saveProcess(keiri, pr, true));

        var pp = new ProductProcess();
        pp.processCode = "G5A-P";
        pp.standardHours = d("0.25");
        svc.saveProductProcesses(keiri, "A3010", List.of(pp));
        var route = svc.listProductProcesses("A3010");
        assertEquals(1, route.size());
        assertEquals(1, route.get(0).lineNo);

        var ex = assertThrows(BusinessException.class, () -> svc.deleteProcess(keiri, "G5A-P"));
        assertEquals("この工程は 1 件で使われているため削除できません。無効にしてください。", ex.getMessage());

        svc.saveProductProcesses(keiri, "A3010", List.of());
        svc.deleteProcess(keiri, "G5A-P");
        assertNull(svc.getProcess("G5A-P"));
    }

    @Test
    void ロットを発行し材料を払い出し工程を進めて完成入庫する() {
        var svc = manufacturing();
        var inv = inventory();
        var ito = user("ito");
        var today = LocalDate.now();

        var beforeMat = inv.getStock("A2020", Codes.StockMaterial);
        var beforeFin = inv.getStock("C1010", Codes.StockFinished);
        assertNotNull(beforeMat);

        // C1010 (加工品) = A2020 × 2、工程 P10 → P20 → P30 → P50
        var lot = svc.buildLot("C1010", d("2"), "D200", today);
        assertEquals(1, lot.materials.size());
        assertDec("4", lot.materials.get(0).quantity);
        assertEquals("構成品から", lot.materials.get(0).remarks);
        assertEquals(4, lot.processes.size());
        assertDec("1.00", lot.processes.get(0).planHours);
        assertEquals(Codes.StockSemi, lot.processes.get(2).outputState);

        var lotId = svc.saveLot(ito, lot);
        assertTrue(lot.lotNo.startsWith("LOT-"), lot.lotNo);
        var saved = svc.getLot(lotId);
        assertEquals(Codes.LotPlanned, saved.status);
        assertEquals("0 / 4", saved.processProgress());

        // 計画のままでは払い出せない
        var ex = assertThrows(BusinessException.class, () -> svc.issueMaterials(ito, lotId, today));
        assertEquals("製造指示を出してから材料を払い出してください。", ex.getMessage());

        svc.releaseLot(ito, lotId);
        assertEquals(Codes.LotReleased, svc.getLot(lotId, false).status);

        // 材料の払出 : 在庫の移動平均単価で
        svc.issueMaterials(ito, lotId, today);
        var afterIssue = svc.getLot(lotId);
        assertEquals(Codes.LotWip, afterIssue.status);
        var unit = beforeMat.unitCost;
        var matAmount = unit.multiply(d("4")).setScale(0, java.math.RoundingMode.HALF_UP);
        assertDec(matAmount.toPlainString(), afterIssue.materialCost);
        assertTrue(afterIssue.materials.get(0).isIssued());
        assertEquals(today, afterIssue.startDate);
        var mat = inv.getStock("A2020", Codes.StockMaterial);
        assertDec(beforeMat.quantity.subtract(d("4")).toPlainString(), mat.quantity);

        var moves = inv.listMoves(filter("A2020", Codes.StockMaterial));
        var last = moves.get(0);
        assertEquals(Codes.MoveOut, last.moveType);
        assertDec("-4", last.quantity);
        assertEquals("LOT", last.sourceType);
        assertEquals(lotId, last.sourceId);
        assertEquals(saved.lotNo + " へ払出", last.description);

        // 工程を順に完了 (実績時間 × 賃率・製造経費率)
        var hours = new String[] {"1", "2.5", "1.5", "1"};
        for (int i = 0; i < 4; i++) {
            var lp = svc.getLot(lotId).processes.get(i);
            svc.completeProcess(ito, lp.lotProcessId, d(hours[i]), ito.userId, "工程" + (i + 1));
        }
        var done = svc.getLot(lotId);
        // P10 1h: 3,200 + 1,200 / P20 2.5h: 9,500 + 3,750 / P30 1.5h: 6,300 + 2,700 / P50 1h: 3,500 + 1,000
        assertDec("22500", done.laborCost);
        assertDec("8650", done.overheadCost);
        assertDec(matAmount.add(d("31150")).toPlainString(), done.totalCost);
        assertEquals(Codes.LotSemi, done.status);
        assertEquals("4 / 4", done.processProgress());
        assertEquals(ito.userName, done.processes.get(0).userName);
        var ex2 = assertThrows(BusinessException.class,
                () -> svc.completeProcess(ito, done.processes.get(0).lotProcessId, d("1"), null, null));
        assertEquals("この工程は既に完了しています。", ex2.getMessage());

        // 完成入庫 → 製品在庫 + 振替仕訳
        var journalId = svc.completeLot(ito, lotId, d("2"), BigDecimal.ZERO, today, true);
        assertTrue(journalId > 0);
        var fin = svc.getLot(lotId);
        assertEquals(Codes.LotFinished, fin.status);
        assertDec("2", fin.completedQty);
        assertNotNull(fin.journalNo);
        var unitCost = fin.totalCost.divide(d("2"), 4, java.math.RoundingMode.HALF_UP);
        assertDec(unitCost.toPlainString(), fin.unitCost);

        var finStock = inv.getStock("C1010", Codes.StockFinished);
        var beforeQty = beforeFin == null ? BigDecimal.ZERO : beforeFin.quantity;
        var beforeAmt = beforeFin == null ? BigDecimal.ZERO : beforeFin.amount;
        assertDec(beforeQty.add(d("2")).toPlainString(), finStock.quantity);
        var addAmount = unitCost.multiply(d("2")).setScale(0, java.math.RoundingMode.HALF_UP);
        assertDec(beforeAmt.add(addAmount).toPlainString(), finStock.amount);
        var avg = beforeAmt.add(addAmount).divide(beforeQty.add(d("2")), 4, java.math.RoundingMode.HALF_UP);
        assertDec(avg.toPlainString(), finStock.unitCost);

        var j = db().queryFirst("SELECT Status, TotalDebit FROM dbo.t_journal WHERE JournalId = @Id;",
                r -> r.getString(0) + ":" + r.getDecimal(1).stripTrailingZeros().toPlainString(), p("@Id", journalId));
        assertEquals(Codes.JnlPosted + ":" + fin.totalCost.stripTrailingZeros().toPlainString(), j);

        // 完成したロットは中止・削除できない
        assertThrows(BusinessException.class, () -> svc.cancelLot(ito, lotId, "x"));
        assertThrows(BusinessException.class, () -> svc.deleteLot(ito, lotId));

        var f = new ManufacturingFilter();
        f.keyword = fin.lotNo;
        assertEquals(1, svc.searchLots(f).size());
    }

    @Test
    void 計画中のロットは編集でき中止と削除ができる() {
        var svc = manufacturing();
        var ito = user("ito");

        var lot = svc.buildLot("C1010", d("1"), "D200", LocalDate.now());
        var id = svc.saveLot(ito, lot);
        var got = svc.getLot(id);
        got.plannedQty = d("3");
        got.remarks = "数量変更";
        svc.saveLot(ito, got);
        var again = svc.getLot(id);
        assertDec("3", again.plannedQty);
        assertEquals(4, again.processes.size());
        assertEquals(1, again.materials.size());

        // 行版が古いと更新できない
        got.rowVer = new byte[] {0, 0, 0, 0, 0, 0, 0, 1};
        var ex = assertThrows(BusinessException.class, () -> svc.saveLot(ito, got));
        assertTrue(ex.getMessage().contains("他の利用者"));

        svc.cancelLot(ito, id, " 不要になった ");
        var canceled = svc.getLot(id, false);
        assertEquals(Codes.LotCanceled, canceled.status);
        assertEquals("不要になった", canceled.remarks);
        svc.deleteLot(ito, id);
        assertNull(svc.getLot(id));
    }

    @Test
    void 在庫の入庫は移動平均で単価を求め棚卸で数量を合わせる() {
        var inv = inventory();
        var keiri = user("keiri");
        var today = LocalDate.now();

        var before = inv.getStock("A3010", Codes.StockMaterial);
        assertNull(before);

        inv.receive(keiri, "A3010", Codes.StockMaterial, d("10"), d("2700"), today, "MANUAL", null, "仕入");
        inv.receive(keiri, "A3010", Codes.StockMaterial, d("5"), d("3000"), today, "MANUAL", null, "仕入");
        var s = inv.getStock("A3010", Codes.StockMaterial);
        assertDec("15", s.quantity);
        assertDec("42000", s.amount);
        assertDec("2800", s.unitCost);   // (27,000 + 15,000) ÷ 15

        var unit = inv.issue(keiri, "A3010", Codes.StockMaterial, d("3"), today, "MANUAL", null, "出庫");
        assertDec("2800", unit);
        s = inv.getStock("A3010", Codes.StockMaterial);
        assertDec("12", s.quantity);
        assertDec("33600", s.amount);

        var ex = assertThrows(BusinessException.class,
                () -> inv.issue(keiri, "A3010", Codes.StockMaterial, d("100"), today, null, null, null));
        assertEquals("在庫が足りません。材料 A3010 : 在庫 12.00 / 出庫 100.00", ex.getMessage());

        inv.adjust(keiri, "A3010", Codes.StockMaterial, d("11"), today, " 棚卸 ");
        s = inv.getStock("A3010", Codes.StockMaterial);
        assertDec("11", s.quantity);
        assertDec("30800", s.amount);
        var moves = inv.listMoves(filter("A3010", Codes.StockMaterial));
        assertEquals(4, moves.size());
        assertEquals(Codes.MoveAdjust, moves.get(0).moveType);
        assertDec("-1", moves.get(0).quantity);
        assertDec("-2800", moves.get(0).amount);
        assertEquals("棚卸", moves.get(0).description);
        assertEquals(keiri.userName, moves.get(0).createdByName);

        var ex2 = assertThrows(BusinessException.class, () -> inv.adjust(keiri, "A3010", Codes.StockMaterial, d("11"), today, "x"));
        assertEquals("帳簿数量と一致しているため、調整は不要です。", ex2.getMessage());

        var summary = inv.summary();
        assertEquals(Codes.StockMaterial, summary.get(0).stockState());
    }

    @Test
    void 製造や在庫で使われた商品の削除は業務のメッセージで止める() {
        // C# 版は外部キーの SQL エラーがそのまま出ていた
        var keiri = user("keiri");
        var np = product().createNew();
        np.productCode = "G5A-DEL";
        np.productName = "削除できない商品";
        product().save(keiri, np, true);
        inventory().receive(keiri, "G5A-DEL", Codes.StockMaterial, d("1"), d("100"), LocalDate.now(), "MANUAL", null, null);

        var ex = assertThrows(BusinessException.class, () -> product().delete(keiri, "G5A-DEL"));
        assertEquals("この商品は製造ロット・在庫・計画などの記録で使われているため削除できません。使わない場合は「無効」にしてください。",
                ex.getMessage());
        assertNotNull(product().get("G5A-DEL"));
    }

    @Test
    void 在庫の行が無い商品も棚卸で数量を入れられる() {
        // C# 版は履歴だけが残り、在庫の行ができなかった
        var inv = inventory();
        assertNull(inv.getStock("A1020", Codes.StockMaterial));
        inv.adjust(user("keiri"), "A1020", Codes.StockMaterial, d("3"), LocalDate.now(), "初回棚卸");
        var s = inv.getStock("A1020", Codes.StockMaterial);
        assertNotNull(s);
        assertDec("3", s.quantity);
        assertEquals(1, inv.listMoves(filter("A1020", Codes.StockMaterial)).size());
    }

    private static ManufacturingFilter filter(String product, String state) {
        var f = new ManufacturingFilter();
        f.productCode = product;
        f.stockState = state;
        return f;
    }
}
