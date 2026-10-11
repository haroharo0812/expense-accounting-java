package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.Codes;
import kikan.core.models.OpeningAccountLine;
import kikan.core.models.OpeningLotLine;
import kikan.core.models.OpeningNoteLine;
import kikan.core.models.OpeningPartnerLine;
import kikan.core.models.OpeningProjectLine;
import kikan.core.models.OpeningStockLine;
import kikan.core.models.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * (Java 版で追加) 導入残高を、テスト用 DB で作成 → 明細 (科目・売掛・買掛・在庫・手形・工事・ロット)
 * → 検算 → 確定 → 取消 → 削除 まで通して確かめる。
 */
class OpeningServiceTest {

    private static Database db;
    private static OpeningService opening;
    private static User keiri;
    private static User admin;
    private static User yamada;

    @BeforeAll
    static void setUp() {
        db = TestDb.database();
        var audit = new AuditService(db);
        var master = new MasterService(db, audit);
        opening = new OpeningService(db, audit);
        keiri = master.listUsers().stream().filter(u -> u.loginId.equals("keiri")).findFirst().orElseThrow();
        admin = master.listUsers().stream().filter(u -> u.loginId.equals("admin")).findFirst().orElseThrow();
        yamada = master.listUsers().stream().filter(u -> u.loginId.equals("yamada")).findFirst().orElseThrow();
    }

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static OpeningAccountLine acc(String account, String dept, String dr, String cr) {
        var l = new OpeningAccountLine();
        l.accountCode = account;
        l.deptCode = dept;
        l.debitAmount = d(dr);
        l.creditAmount = d(cr);
        return l;
    }

    private static OpeningPartnerLine partner(String section, String partnerCode, String account, String amount) {
        var l = new OpeningPartnerLine();
        l.section = section;
        l.partnerCode = partnerCode;
        l.accountCode = account;
        l.deptCode = "D100";
        l.documentNo = "OLD-" + partnerCode;
        l.documentDate = LocalDate.of(2025, 3, 1);
        l.dueDate = LocalDate.of(2025, 4, 30);
        l.amount = d(amount);
        return l;
    }

    /** 貸借の合った科目残高 (年度 2025 用 : m_fiscal_year にある年度でないと期首残高を入れられない)。 */
    private static List<OpeningAccountLine> balancedAccounts() {
        return List.of(
                acc("1140", "D100", "300000", "0"),
                acc("2110", "D100", "0", "200000"),
                acc("1350", "D000", "40000", "0"),
                acc("1145", "D100", "100000", "0"),
                acc("1310", "D200", "50000", "0"),
                acc("1330", "D300", "30000", "0"),
                acc("3310", "*", "0", "320000"));
    }

    @Test
    void 作成から確定_取消_削除まで通る() {
        assertThrows(BusinessException.class,
                () -> opening.createBatch(yamada, 2025, LocalDate.of(2025, 3, 31), "テスト", null));
        assertEquals("名称を入力してください。", assertThrows(BusinessException.class,
                () -> opening.createBatch(keiri, 2025, LocalDate.of(2025, 3, 31), " ", null)).getMessage());
        assertEquals("年度を正しく入力してください。", assertThrows(BusinessException.class,
                () -> opening.createBatch(keiri, 1800, LocalDate.of(2025, 3, 31), "x", null)).getMessage());

        var id = opening.createBatch(keiri, 2025, LocalDate.of(2025, 3, 31), " 2025 年度 導入残高 ", "Java 版テスト");
        var batch = opening.getBatch(id);
        assertEquals("2025 年度 導入残高", batch.title);
        assertEquals(Codes.OpeningDraft, batch.status);
        assertTrue(batch.openingNo.startsWith("OPN-202503"), batch.openingNo);
        assertTrue(opening.listBatches().stream().anyMatch(b -> b.openingId == id));

        /*--- 科目残高 ---*/
        assertTrue(assertThrows(BusinessException.class, () -> opening.saveAccounts(keiri, id,
                List.of(acc("1140", "D100", "1", "1")))).getMessage().contains("借方と貸方の両方には入力できません"));
        assertEquals("同じ科目と部門の行が重複しています : 1140/D100", assertThrows(BusinessException.class,
                () -> opening.saveAccounts(keiri, id, List.of(acc("1140", "D100", "1", "0"), acc("1140", "D100", "2", "0")))).getMessage());
        opening.saveAccounts(keiri, id, balancedAccounts());
        assertEquals(7, opening.listAccounts(id).size());

        /*--- 売掛金・買掛金 ---*/
        opening.savePartnerLines(keiri, id, Codes.OpeningAr, List.of(partner(Codes.OpeningAr, "P0040", "1140", "290000")));
        opening.savePartnerLines(keiri, id, Codes.OpeningAp, List.of(partner(Codes.OpeningAp, "P0020", "2110", "200000")));
        var ar = opening.listReceivables(id);
        assertEquals(1, ar.size());
        assertEquals("OLD-P0040", ar.getFirst().documentNo);
        assertNotNull(ar.getFirst().partnerName);
        assertEquals(Codes.OpeningAp, opening.listPayables(id).getFirst().section);

        /*--- 在庫 (金額を入れなければ数量 × 単価) ---*/
        var stock = new OpeningStockLine();
        stock.productCode = "A1010";
        stock.stockState = Codes.StockFinished;
        stock.accountCode = "1350";
        stock.deptCode = "D000";
        stock.quantity = d("10");
        stock.unitCost = d("4000");
        opening.saveStocks(keiri, id, List.of(stock));
        var stocks = opening.listStocks(id);
        assertEquals(0, d("40000").compareTo(stocks.getFirst().amount));
        assertEquals("本部", stocks.getFirst().placeLabel());

        /*--- 手形 ---*/
        var note = new OpeningNoteLine();
        note.noteDirection = Codes.NoteReceive;
        note.noteType = "PROMISSORY";
        note.noteNo = " N-001 ";
        note.partnerCode = "P0040";
        note.dueDate = LocalDate.of(2025, 6, 30);
        note.accountCode = "1145";
        note.deptCode = "D100";
        note.amount = d("100000");
        var early = new OpeningNoteLine();
        early.noteNo = "N-OLD";
        early.partnerCode = "P0040";
        early.deptCode = "D100";
        early.amount = d("1");
        early.dueDate = LocalDate.of(2025, 3, 1);
        assertTrue(assertThrows(BusinessException.class, () -> opening.saveNotes(keiri, id, List.of(early)))
                .getMessage().startsWith("N-OLD : 期日 2025-03-01 が基準日 2025-03-31 より前です。"));
        opening.saveNotes(keiri, id, List.of(note));
        assertEquals("N-001", opening.listNotes(id).getFirst().noteNo);

        /*--- 工事 ---*/
        var project = new OpeningProjectLine();
        project.projectCode = "X-001";
        project.projectName = "テスト工事";
        project.partnerCode = "P0040";
        project.constTypeCode = "01";
        project.deptCode = "D200";
        project.accountCode = "1310";
        project.contractAmount = d("1000000");
        project.budgetAmount = d("800000");
        project.costToDate = d("50000");
        project.progressAmount = d("60000");
        var billedOver = new OpeningProjectLine();
        billedOver.projectCode = "X-002";
        billedOver.projectName = "請求超過";
        billedOver.deptCode = "D200";
        billedOver.progressAmount = d("100");
        billedOver.billedAmount = d("200");
        assertTrue(assertThrows(BusinessException.class, () -> opening.saveProjects(keiri, id, List.of(billedOver)))
                .getMessage().contains("請求済額 200 が出来高 100 を超えています。"));
        opening.saveProjects(keiri, id, List.of(project));
        assertEquals("テスト工事", opening.listProjects(id).getFirst().projectName);

        /*--- 製造ロット ---*/
        var lot = new OpeningLotLine();
        lot.lotNo = "LOT-X1";
        lot.productCode = "A1020";
        lot.deptCode = "D300";
        lot.accountCode = "1330";
        lot.plannedQty = d("10");
        lot.completedQty = d("2");
        lot.materialCost = d("30000");
        var empty = new OpeningLotLine();
        empty.lotNo = "LOT-E";
        empty.productCode = "A1020";
        empty.deptCode = "D300";
        empty.plannedQty = d("1");
        assertEquals("LOT-E : 材料費・労務費・経費のいずれかを入力してください。",
                assertThrows(BusinessException.class, () -> opening.saveLots(keiri, id, List.of(empty))).getMessage());
        opening.saveLots(keiri, id, List.of(lot));

        assertEquals(7 + 1 + 1 + 1 + 1 + 1 + 1, opening.getDetail(id).totalLineCount());

        /*--- 検算 : 売掛金だけ 1 万円ずれている ---*/
        var check = opening.check(id);
        assertTrue(check.isBalanced());
        assertEquals(6, check.rows.size());
        var mismatched = check.mismatched();
        assertEquals(1, mismatched.size());
        assertEquals("1140", mismatched.getFirst().accountCode);
        assertEquals("売掛金", mismatched.getFirst().accountName);
        assertEquals(0, d("10000").compareTo(mismatched.getFirst().diff()));
        /* 買掛金は貸方科目なので、符号を合わせて一致する */
        var ap = check.rows.stream().filter(r -> r.section.equals(Codes.OpeningAp)).findFirst().orElseThrow();
        assertEquals(0, d("200000").compareTo(ap.accountAmount));
        assertTrue(ap.isMatched(BigDecimal.ZERO));

        var ex = assertThrows(BusinessException.class, () -> opening.fix(keiri, id));
        assertTrue(ex.getMessage().startsWith("科目残高と補助明細が合いません。売掛金 売掛金 科目 300,000 ≠ 明細 290,000"), ex.getMessage());

        /*--- 直して確定 ---*/
        opening.savePartnerLines(keiri, id, Codes.OpeningAr, List.of(partner(Codes.OpeningAr, "P0040", "1140", "300000")));
        assertTrue(opening.check(id).canFix());

        var result = opening.fix(keiri, id);
        assertTrue(result.canFix());
        assertEquals(Codes.OpeningFixed, opening.getBatch(id).status);
        assertNotNull(opening.getBatch(id).fixedAt);
        assertEquals(7, Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.t_opening_balance WHERE FiscalYear = 2025;")));
        assertEquals(0, d("10").compareTo(Conv.toDecimal(db.scalar(
                "SELECT Quantity FROM dbo.t_inventory WHERE ProductCode = @P AND StockState = @S;",
                p("@P", "A1010"), p("@S", Codes.StockFinished)))));

        /* 確定したものは直せない・同じ年度でもう 1 本は作れない */
        assertEquals("確定した導入残高は変更できません。", assertThrows(BusinessException.class,
                () -> opening.saveAccounts(keiri, id, balancedAccounts())).getMessage());
        assertEquals("確定した導入残高は削除できません。", assertThrows(BusinessException.class,
                () -> opening.deleteBatch(keiri, id)).getMessage());
        assertEquals("2025 年度の導入残高は既に確定しています。", assertThrows(BusinessException.class,
                () -> opening.createBatch(keiri, 2025, LocalDate.of(2025, 3, 31), "2 本目", null)).getMessage());

        /*--- 確定の取消は管理者だけ ---*/
        assertEquals("確定の取り消しはシステム管理者だけが行えます。", assertThrows(BusinessException.class,
                () -> opening.unfix(keiri, id, "誤り")).getMessage());
        assertEquals("取り消しの理由を入力してください。", assertThrows(BusinessException.class,
                () -> opening.unfix(admin, id, " ")).getMessage());
        opening.unfix(admin, id, "テストのため");
        assertEquals(Codes.OpeningDraft, opening.getBatch(id).status);
        assertEquals(0, Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.t_opening_balance WHERE FiscalYear = 2025;")));
        assertEquals("まだ確定していません。", assertThrows(BusinessException.class,
                () -> opening.unfix(admin, id, "もう一度")).getMessage());

        /*--- 名称の変更と削除 (明細も一緒に消える) ---*/
        var b = opening.getBatch(id);
        b.title = "名称変更";
        opening.updateBatch(keiri, b);
        assertEquals("名称変更", opening.getBatch(id).title);

        opening.deleteBatch(keiri, id);
        assertNull(opening.getBatch(id));
        assertEquals(0, Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.t_opening_account WHERE OpeningId = @Id;", p("@Id", id))));
        assertEquals("導入残高が見つかりません。", assertThrows(BusinessException.class, () -> opening.getDetail(id)).getMessage());
    }

    @Test
    void 貸借が合わなければ確定できない() {
        var id = opening.createBatch(admin, 2033, LocalDate.of(2033, 3, 31), "貸借ずれ", null);
        opening.saveAccounts(admin, id, List.of(acc("1140", "D100", "1000", "0"), acc("3310", "*", "0", "900")));

        var ex = assertThrows(BusinessException.class, () -> opening.fix(admin, id));
        assertEquals("貸借が 100 円ずれています。借方 1,000 / 貸方 900", ex.getMessage());

        var empty = opening.createBatch(admin, 2033, LocalDate.of(2033, 3, 31), "空", null);
        assertEquals("科目残高が 1 行もありません。",
                assertThrows(BusinessException.class, () -> opening.fix(admin, empty)).getMessage());

        opening.deleteBatch(admin, id);
        opening.deleteBatch(admin, empty);
    }
}
