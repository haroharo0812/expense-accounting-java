package kikan.core.services;

import kikan.TestDb;
import kikan.core.Dec;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.AcceptanceFilter;
import kikan.core.models.Codes;
import kikan.core.models.Estimate;
import kikan.core.models.EstimateLine;
import kikan.core.models.Project;
import kikan.core.models.ProjectBudgetLine;
import kikan.core.models.ProjectFilter;
import kikan.core.models.ProjectJvMember;
import kikan.core.models.ProjectLabor;
import kikan.core.models.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.math.BigDecimal;
import java.time.LocalDate;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 工事の一連の流れを、テスト用 DB (本番の複製) で実際に動かして確かめる。
 *
 *   工事の登録 (JV) → 実行予算 → 工数 → 労務費の振替 → 出来高査定 → 工事進行基準の収益計上
 *   → 工事原価 → 完成工事振替 / 取消 → 配賦 → 積算 (複合単価) → 経審の評点 → 発注書・請書
 *
 * 経審の評点は、C# 版が同じデータで計算して DB に残した値 (X1=1341 / X2=915 / Y=725 / Z=931 / W=360 / P=904)
 * と一致することを確かめる。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ConstructionFlowTest {

    static Database db;
    static AuditService audit;
    static MasterService master;
    static ProjectService projects;
    static ProjectBudgetService budgets;
    static ProjectLaborService labor;
    static AllocationService allocation;
    static EstimateService estimates;
    static KeishinService keishin;
    static OrderAcceptanceService acceptance;
    static User admin;

    static int projectId;

    @BeforeAll
    static void setUp() {
        kikan.TestDb.fresh();   // 他のテストの書き込みに左右されないよう、作り直して始める
        db = TestDb.database();
        audit = new AuditService(db);
        master = new MasterService(db, audit);
        projects = new ProjectService(db, audit, master);
        budgets = new ProjectBudgetService(db, audit, master);
        labor = new ProjectLaborService(db, audit, master);
        allocation = new AllocationService(db, audit, master);
        estimates = new EstimateService(db, audit, master);
        keishin = new KeishinService(db, audit, master);
        acceptance = new OrderAcceptanceService(db, audit, master);
        admin = master.listUsers(false).stream().filter(u -> u.loginId.equals("admin")).findFirst().orElseThrow();
    }

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static void assertDec(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    private static ProjectJvMember member(String name, String partner, String rate, boolean self, boolean sponsor) {
        var m = new ProjectJvMember();
        m.memberName = name;
        m.partnerCode = partner;
        m.shareRate = d(rate);
        m.isSelf = self;
        m.isSponsor = sponsor;
        return m;
    }

    @Test
    @Order(1)
    void JVの工事を登録して状態を進める() {
        var p = projects.createNew(admin);
        assertEquals(Codes.PjPlanned, p.status);
        assertEquals(Codes.RecogCompleted, p.recognitionMethod);

        p.projectCode = "G6-TEST-001";
        p.projectName = "G6 試験工事 (JV)";
        p.partnerCode = master.listPartners().get(0).partnerCode;
        p.contractAmount = d("11000000");
        p.recognitionMethod = Codes.RecogPercentage;
        p.isJv = true;
        p.jvShareRate = d("60");
        p.jvMembers.add(member("自社", null, "60", true, true));
        p.jvMembers.add(member("相手方建設", null, "40", false, false));

        // 合計が 100% でないとエラー
        p.jvMembers.get(1).shareRate = d("30");
        var issues = projects.validate(p, true);
        assertTrue(issues.stream().anyMatch(i -> i.isError && i.message.equals("構成員の出資比率の合計が 90% です。100% にしてください。")),
                issues.toString());
        p.jvMembers.get(1).shareRate = d("40");
        assertTrue(projects.validate(p, true).stream().noneMatch(i -> i.isError));

        projectId = projects.save(admin, p, true);
        assertTrue(projectId > 0);

        var saved = projects.get(projectId);
        assertEquals("G6-TEST-001", saved.projectCode);
        assertEquals(2, saved.jvMembers.size());
        assertTrue(saved.jvMembers.get(0).isSponsor);          // 幹事会社が先頭
        assertDec("6600000", saved.selfContractAmount());     // 1,100 万 × 60%

        // 同じ工事番号は登録できない
        var dup = projects.createNew(admin);
        dup.projectCode = "G6-TEST-001";
        dup.projectName = "重複";
        dup.partnerCode = p.partnerCode;
        assertThrows(BusinessException.class, () -> projects.save(admin, dup, true));

        // 計画 → 受注 → 施工中
        projects.changeStatus(admin, projectId, Codes.PjOrdered, null);
        projects.changeStatus(admin, projectId, Codes.PjActive, null);
        var ex = assertThrows(BusinessException.class, () -> projects.changeStatus(admin, projectId, Codes.PjDone, null));
        assertEquals("完成にするには「完成工事振替」を実行してください。", ex.getMessage());
        assertEquals(Codes.PjActive, projects.get(projectId).status);
        assertTrue(projects.listOpenProjects().stream().anyMatch(x -> x.projectId == projectId));

        var f = new ProjectFilter();
        f.keyword = "G6-TEST";
        assertEquals(1, projects.search(f).size());
    }

    @Test
    @Order(2)
    void 実行予算を組んで確定する() {
        var b = budgets.createNextVersion(projectId);
        assertEquals(1, b.version);
        assertEquals("当初予算", b.title);

        b.lines.add(budgetLine(Codes.CostMaterial, "配管材", "1", "2200000"));
        b.lines.add(budgetLine(Codes.CostSubcon, "設備工事", "1", "3300000"));
        var id = budgets.saveBudget(admin, b);

        var saved = budgets.getBudget(id);
        assertDec("5500000", saved.totalAmount);
        assertDec("5000000", saved.netAmount);         // 仕入税 T10 (税込) の税抜
        assertEquals(2, saved.lines.size());
        assertEquals(1, saved.lines.get(0).lineNo);

        budgets.fixBudget(admin, id);
        var current = budgets.getCurrentBudget(projectId);
        assertEquals(id, current.budgetId);
        assertTrue(current.isFixed());

        // 確定した版は編集・削除できない
        assertThrows(BusinessException.class, () -> budgets.saveBudget(admin, current));
        assertThrows(BusinessException.class, () -> budgets.deleteBudget(admin, id));

        // 次の版は前の版を引き継ぐ
        var next = budgets.createNextVersion(projectId);
        assertEquals(2, next.version);
        assertEquals("第1回変更", next.title);
        assertEquals(2, next.lines.size());
    }

    private static ProjectBudgetLine budgetLine(String category, String name, String qty, String price) {
        var l = new ProjectBudgetLine();
        l.costCategory = category;
        l.itemName = name;
        l.quantity = d(qty);
        l.unitPrice = d(price);
        return l;
    }

    @Test
    @Order(3)
    void 工数を入れて労務費に振り替える() {
        var l = new ProjectLabor();
        l.projectId = projectId;
        l.userId = admin.userId;
        l.workDate = LocalDate.now();
        l.hours = d("8");
        l.hourlyRate = labor.defaultHourlyRate();
        l.workType = "配管";
        assertTrue(labor.validate(l).stream().noneMatch(i -> i.isError));

        var id = labor.save(admin, l);
        var saved = labor.get(id);
        assertDec("28000", saved.amount);    // 8h × 3,500

        // 24 時間を超える入力はエラー
        var over = new ProjectLabor();
        over.projectId = projectId;
        over.userId = admin.userId;
        over.hours = d("25");
        assertTrue(labor.validate(over).stream().anyMatch(i -> i.isError && i.target.equals("作業時間")));

        var period = kikan.core.Fmt.d(LocalDate.now(), "yyyyMM");
        var pending = labor.pendingTransfers(period);
        var mine = pending.stream().filter(x -> x.projectId() == projectId).findFirst().orElseThrow();
        assertDec("8", mine.hours());
        assertDec("28000", mine.amount());

        var journalId = labor.transferLabor(admin, period, LocalDate.now().withDayOfMonth(1).plusMonths(1).minusDays(1), true);
        assertTrue(journalId > 0);
        assertTrue(labor.get(id).isTransferred());
        assertThrows(BusinessException.class, () -> labor.delete(admin, id));

        // 未成工事支出金に乗った
        var wip = Conv.toDecimal(db.scalar("""
                SELECT SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE -l.Amount END) FROM dbo.t_journal_line l
                INNER JOIN dbo.t_journal j ON j.JournalId = l.JournalId
                WHERE l.ProjectId = @Id AND l.AccountCode = N'1310' AND j.Status = N'POSTED';""", p("@Id", projectId)));
        assertDec("28000", wip);
    }

    @Test
    @Order(4)
    void 出来高を確定して工事進行基準で収益を計上する() {
        var period = kikan.core.Fmt.d(LocalDate.now(), "yyyyMM");
        var g = budgets.createProgress(projectId, period);
        assertDec("0", g.previousAmount);

        g.progressRate = d("50");
        g.assessedAmount = d("5000000");
        var id = budgets.saveProgress(admin, g);
        budgets.fixProgress(admin, id);
        assertTrue(budgets.getProgress(id).isFixed());

        // 出来高率の範囲外はエラー
        var bad = budgets.createProgress(projectId, "209912");
        bad.progressRate = d("120");
        assertThrows(BusinessException.class, () -> budgets.saveProgress(admin, bad));

        var fp = master.findPeriodByDate(LocalDate.now());
        var rev = budgets.calculateRevenue(projectId, fp.fiscalYear, fp.periodNo, d("50"));
        assertDec("5000000", rev.revenueAmount);   // 請負 1,100 万 (税込) → 税抜 1,000 万 × 50%
        assertDec("2500000", rev.costAmount);      // 実行予算 税抜 500 万 × 50%

        var revenueId = budgets.postRevenue(admin, rev, LocalDate.now(), true);
        assertTrue(revenueId > 0);
        var posted = budgets.listRevenue(projectId, null);
        assertEquals(1, posted.size());
        assertTrue(posted.get(0).isPosted());
        assertNotNull(posted.get(0).journalNo);

        // 同じ期は二重に計上できない
        assertThrows(BusinessException.class, () -> budgets.postRevenue(admin, budgets.calculateRevenue(projectId, fp.fiscalYear, fp.periodNo, d("60")), LocalDate.now(), true));

        // 計上済みを差し引く
        var again = budgets.calculateRevenue(projectId, fp.fiscalYear, fp.periodNo, d("60"));
        assertDec("1000000", again.revenueAmount);
        assertDec("500000", again.costAmount);
    }

    @Test
    @Order(5)
    void 工事原価の一覧に予算と実績と進捗が出る() {
        var cost = projects.getCost(projectId);
        assertNotNull(cost);
        assertDec("5000000", cost.budgetAmount);
        assertDec("8", cost.laborHours);
        assertDec("28000", cost.laborCost);
        assertDec("50", cost.progressRate);
        assertDec("5000000", cost.recognizedRevenue);
        assertDec("2500000", cost.recognizedCost);

        // 進行基準で原価を取り崩したので、未成工事支出金は残っていない → 完成工事振替はできない
        var ex = assertThrows(BusinessException.class, () -> projects.completeProject(admin, projectId, LocalDate.now(), true));
        assertTrue(ex.getMessage().startsWith("未成工事支出金の残高がありません"), ex.getMessage());
    }

    @Test
    @Order(6)
    void 完成工事振替と取消() {
        // 既存の施工中の工事 K2026-001 (未成工事支出金 11,695,250 円)
        var p = projects.getByCode("K2026-001");
        var journalId = projects.completeProject(admin, p.projectId, LocalDate.now(), true);
        var done = projects.get(p.projectId);
        assertEquals(Codes.PjDone, done.status);
        assertEquals(journalId, done.transferJournalId.intValue());
        assertEquals(LocalDate.now(), done.actualEndDate);

        var lines = db.query("SELECT DrCr, AccountCode, Amount FROM dbo.t_journal_line WHERE JournalId = @Id ORDER BY [LineNo];",
                r -> r.getString(0) + " " + r.getString(1) + " " + r.getDecimal(2).toPlainString(), p("@Id", journalId));
        assertEquals(java.util.List.of("D 5110 11695250.00", "C 1310 11695250.00"), lines);

        projects.cancelCompletion(admin, p.projectId, "テスト");
        var back = projects.get(p.projectId);
        assertEquals(Codes.PjActive, back.status);
        assertNull(back.transferJournalId);
    }

    @Test
    @Order(7)
    void 配賦を試算して実行し取り消す() {
        var a = allocation.calculate("ALLOC_COMMON", "202609");
        assertDec("80000", a.sourceAmount);
        assertFalse(a.lines.isEmpty());
        assertDec("80000", Dec.sum(a.lines, l -> l.amount));        // 端数を寄せて合計が一致する
        assertEquals(a.projectCount, a.lines.size());

        var eq = allocation.calculate("ALLOC_EQUAL", "202609");
        assertDec("600", Dec.sum(eq.lines, l -> l.amount));

        assertThrows(BusinessException.class, () -> allocation.calculate("ALLOC_COMMON", "2026AB"));
        // C# は int.TryParse("-9") が通り、new DateTime で ArgumentOutOfRangeException になる
        assertThrows(IllegalArgumentException.class, () -> allocation.calculate("ALLOC_COMMON", "2026-9"));

        var id = allocation.execute(admin, a, LocalDate.of(2026, 9, 30), true);
        assertTrue(id > 0);
        var history = allocation.listHistory("202609");
        assertTrue(history.stream().anyMatch(h -> h.allocationId == id && h.isPosted()));
        assertEquals(a.lines.size(), allocation.listLines(id).size());

        // 同じ月の二重配賦はできない
        var again = allocation.calculate("ALLOC_COMMON", "202609");
        assertThrows(BusinessException.class, () -> allocation.execute(admin, again, LocalDate.of(2026, 9, 30), true));

        allocation.cancel(admin, id, "テスト");
        assertTrue(allocation.listHistory("202609").stream().anyMatch(h -> h.allocationId == id && Codes.AllocCanceled.equals(h.status)));

        // 取り消した月に同じ基準で配賦し直せる (C# 版では UQ_t_allocation で失敗していた不具合を修正)
        var redo = allocation.calculate("ALLOC_COMMON", "202609");
        var id2 = allocation.execute(admin, redo, LocalDate.of(2026, 9, 30), true);
        var after = allocation.listHistory("202609").stream().filter(h -> h.ruleCode.equals("ALLOC_COMMON")).toList();
        assertEquals(1, after.size());
        assertEquals(id2, after.get(0).allocationId);
        assertTrue(after.get(0).isPosted());
        assertEquals(redo.lines.size(), allocation.listLines(id2).size());
        assertDec("80000", Dec.sum(allocation.listLines(id2), l -> l.amount));
    }

    @Test
    @Order(8)
    void 複合単価を展開して積算を作り確定して予算と見積へ渡す() {
        var composites = estimates.listComposites(true);
        assertFalse(composites.isEmpty());
        var c = composites.get(0);
        assertFalse(c.lines.isEmpty());

        // 複合単価の合計は内訳の積み上げと一致する
        var copy = new kikan.core.models.CompositePrice();
        copy.lines = c.lines;
        copy.recalculate();
        assertEquals(0, copy.totalCost.compareTo(c.totalCost), c.compositeCode);

        var rates = estimates.defaultRates();
        var e = new Estimate();
        e.title = "G6 積算テスト";
        e.deptCode = admin.deptCode;
        e.projectId = projectId;
        e.partnerCode = master.listPartners().get(0).partnerCode;
        e.commonTempRate = rates.commonTemp();
        e.siteMgmtRate = rates.siteMgmt();
        e.generalAdminRate = rates.general();
        e.taxCode = "T10";

        var head = new EstimateLine();
        head.itemLevel = 1;
        head.itemName = "A 設備";
        e.lines.add(head);

        var expanded = estimates.expandComposite(c, d("12"));
        assertEquals(c.totalCost, expanded.unitPrice);
        assertDec(Dec.roundHalfUp(c.totalCost.multiply(d("12")), 0).toPlainString(), expanded.amount);
        assertEquals("複合単価から展開", expanded.remarks);
        e.lines.add(expanded);

        var price = estimates.listUnitPrices().get(0);
        var detail = new EstimateLine();
        detail.itemLevel = 3;
        detail.itemName = price.priceName;
        detail.priceCode = price.priceCode;
        detail.costType = price.costType;
        detail.quantity = d("3");
        detail.unitPrice = price.price;
        e.lines.add(detail);

        var id = estimates.save(admin, e);
        var saved = estimates.get(id);
        assertTrue(saved.estimateNo.startsWith("EST-"), saved.estimateNo);
        assertEquals(3, saved.lines.size());
        var direct = expanded.amount.add(Dec.roundHalfUp(price.price.multiply(d("3")), 0));
        assertEquals(0, direct.compareTo(saved.directCost));
        assertEquals(0, direct.compareTo(saved.lines.get(0).amount));      // 大科目に配下の合計
        assertEquals(0, saved.materialCost.add(saved.laborCost).add(saved.subconCost).add(saved.machineCost).add(saved.otherCost)
                .compareTo(saved.directCost));

        estimates.fix(admin, id);
        assertThrows(BusinessException.class, () -> estimates.delete(admin, id));

        var budgetLines = estimates.buildBudgetLines(id);
        var overhead = saved.commonTempCost.add(saved.siteMgmtCost).add(saved.generalAdminCost);
        assertEquals(0, Dec.sum(budgetLines, l -> l.amount).compareTo(saved.directCost.add(overhead)));
        assertEquals("現場経費・一般管理費", budgetLines.get(budgetLines.size() - 1).itemName);

        var quote = estimates.buildSalesQuote(id);
        assertEquals(1, quote.lines.size());          // 大科目ごとに 1 行
        assertEquals("式", quote.lines.get(0).unitName);
        assertEquals("積算 " + saved.estimateNo + " から作成", quote.remarks);
    }

    @Test
    @Order(9)
    void 経審の評点はCSharp版の計算結果と一致する() {
        var k = keishin.listKeishin().stream().filter(x -> x.keishinNo.equals("KSN-202703-0001")).findFirst().orElseThrow();
        var b = keishin.calculate(admin, k.keishinId);

        // C# 版が同じデータで計算した値
        assertDec("1341", b.x1);
        assertDec("915", b.x2);
        assertDec("725", b.y);
        assertDec("931", b.z);
        assertDec("360", b.w);
        assertDec("904", b.p);

        var after = keishin.get(k.keishinId);
        assertEquals(Codes.KsnCalculated, after.status);
        assertDec("1016000000", after.totalSales);
        assertDec("849500000", after.primeSales);
        assertDec("38", after.engineerPoints);
        assertDec("904", after.scoreP);
    }

    @Test
    @Order(10)
    void 経審を作って完成工事高と技術職員を集計する() {
        var id = keishin.create(admin, 2027, LocalDate.of(2028, 3, 31), "G6 経審テスト");
        var k = keishin.get(id);
        assertTrue(k.keishinNo.startsWith("KSN-"));
        assertEquals(Codes.KsnDraft, k.status);

        keishin.collectWorks(admin, id);
        var n = keishin.collectEngineers(admin, id);
        var after = keishin.get(id);
        assertEquals(n, after.engineers.size());
        for (var e : after.engineers)
            assertEquals(0, e.unitPoint.multiply(BigDecimal.valueOf(e.personCount)).compareTo(e.totalPoint));

        // 試算前は提出できない
        assertThrows(BusinessException.class, () -> keishin.submit(admin, id));
        keishin.calculate(admin, id);
        keishin.submit(admin, id);
        assertThrows(BusinessException.class, () -> keishin.delete(admin, id));
    }

    @Test
    @Order(11)
    void 発注書を発行して請書を受け取る() {
        // 下書きの発注には発注書を出せない
        var draftId = Conv.toInt(db.scalar("SELECT MIN(PurchaseOrderId) FROM dbo.t_purchase_order WHERE Status = N'DRAFT';"));
        var ex = assertThrows(BusinessException.class, () -> acceptance.issue(admin, draftId, Codes.SendPrint, LocalDate.now()));
        assertEquals("発注が確定していません。先に発注を確定してください。", ex.getMessage());

        // 発注を確定済みにすると、発注書未発行の一覧に出る
        db.execute("UPDATE dbo.t_purchase_order SET Status = N'ORDERED' WHERE PurchaseOrderId = @Id;", p("@Id", draftId));
        assertTrue(acceptance.listOrdersWithoutAcceptance().stream().anyMatch(o -> o.orderId() == draftId));

        var id = acceptance.issue(admin, draftId, Codes.SendEmail, LocalDate.now());
        var a = acceptance.get(id);
        assertEquals(Codes.AccWaiting, a.status);
        assertEquals(LocalDate.now().plusDays(14), a.dueDate);     // ACCEPTANCE_DUE_DAYS の既定 14 日
        assertTrue(acceptance.listOrdersWithoutAcceptance().stream().noneMatch(o -> o.orderId() == draftId));

        // 再発行は同じ記録を更新する
        assertEquals(id, acceptance.issue(admin, draftId, Codes.SendFax, LocalDate.now(), LocalDate.now().plusDays(7)));
        assertEquals(Codes.SendFax, acceptance.get(id).sendMethod);

        acceptance.remind(admin, id);
        assertEquals(1, acceptance.get(id).reminderCount);

        // 送付日より前の受領日はエラー
        assertThrows(BusinessException.class,
                () -> acceptance.receive(admin, id, LocalDate.now().minusDays(1), Codes.RecvPaper, a.orderAmount));

        acceptance.receive(admin, id, LocalDate.now(), Codes.RecvPaper, a.orderAmount.add(d("1000")), null, "金額違い");
        var r = acceptance.get(id);
        assertEquals(Codes.AccReceived, r.status);
        assertDec("1000", r.amountDiff);
        assertTrue(r.hasAmountGap());
        assertThrows(BusinessException.class, () -> acceptance.remind(admin, id));

        var html = acceptance.buildOrderSheetHtml(draftId);
        assertTrue(html.startsWith("<!DOCTYPE html><html lang=\"ja\">"));
        assertTrue(html.contains(r.orderNo));

        // 期限切れの件数 (既存の 2026/09/08 期限の未受領が数えられる)
        var f = new AcceptanceFilter();
        f.overdueOnly = true;
        assertEquals(acceptance.search(f).size(), acceptance.countOverdue());
    }
}
