package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.EbCodes;
import kikan.core.models.EbLine;
import kikan.core.models.PartnerAccount;
import kikan.core.models.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * EB データ (全銀 入出金明細) の取り込みをテスト用 DB で実際に動かす (G4 の動作確認)。
 *
 * 見本のファイル (いまの未入金の請求書から作る) を全銀 200 バイト固定長と CSV で作り、
 * 取込 → 候補 → 確定 (名義の学習) → 入金伝票 (請求書への引当) → 次回の自動一致 までを確かめる。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class EbImportServiceDbTests {

    private static Database db;
    private static EbImportService eb;
    private static ReceiptService receipt;
    private static User admin;
    private static Path dir;
    private static Path zenginFile;
    private static int importId;
    private static int confirmedLineId;
    private static final Charset Sjis = Charset.forName("windows-31j");

    @BeforeAll
    static void setUp() throws IOException {
        db = TestDb.database();
        var audit = new AuditService(db);
        var master = new MasterService(db, audit);
        var invoice = new InvoiceService(db, audit, master);
        receipt = new ReceiptService(db, audit, master, invoice);
        eb = new EbImportService(db, audit, master, invoice, receipt);
        admin = master.listUsers(false).stream().filter(u -> u.loginId.equals("admin")).findFirst().orElseThrow();
        dir = Files.createTempDirectory("g4-eb-");
    }

    /** C# の File.WriteAllLines(path, lines, Shift_JIS)。 */
    private static Path write(String name, List<String> lines) throws IOException {
        var sb = new StringBuilder();
        for (var l : lines) sb.append(l).append("\r\n");
        var path = dir.resolve(name);
        Files.write(path, sb.toString().getBytes(Sjis));
        return path;
    }

    private static EbLine lineOf(int importId, String partnerKana) {
        return eb.listLines(importId).stream().filter(l -> partnerKana.equals(l.payerName)).findFirst().orElseThrow();
    }

    @Test
    @Order(1)
    void 全銀固定長の見本を作って_バイト位置どおりに読める() throws IOException {
        var format = eb.getFormat("ZENGIN200");
        var lines = eb.buildSample(format);

        // ヘッダー + 未入金の請求書 2 件 + トレーラ + エンド。どの行も 200 バイト
        assertEquals(5, lines.size());
        for (var l : lines) assertEquals(200, l.getBytes(Sjis).length, l);
        assertEquals('1', lines.get(0).charAt(0));
        assertEquals('2', lines.get(1).charAt(0));

        zenginFile = write("eb_zengin.txt", lines);

        var read = eb.preview(zenginFile.toString(), format);
        assertNotNull(read.header);
        assertEquals("1234567", read.header.text(EbCodes.SelfAccountNo));
        assertEquals("ﾐﾎﾝｷﾞﾝｺｳ", read.header.text(EbCodes.SelfBankName));
        assertEquals("ｻﾝﾌﾟﾙｸｳﾁｮｳｾﾂﾋﾞ(ｶ", read.header.text(EbCodes.SelfAccountName));
        assertEquals(2, read.records.size());
        assertEquals(2, read.skippedCount);   // トレーラとエンド
        var first = read.records.get(0);
        assertEquals(LocalDate.now(), first.date(EbCodes.ValueDate));
        assertEquals("1", first.text(EbCodes.InOut));
        assertEquals("ﾐﾎﾝｷﾞﾝｺｳ", first.text(EbCodes.RemitBank));
        assertTrue(first.errors.isEmpty(), String.join(",", first.errors));
    }

    @Test
    @Order(2)
    void 取り込むと入金の行だけが入り_名義が無いので不明になる() {
        var result = eb.importFile(admin, zenginFile.toString(), "ZENGIN200");

        assertTrue(result.importNo.startsWith("EB-"), result.importNo);
        assertEquals(2, result.totalCount);
        assertEquals(2, result.depositCount);
        assertEquals(2, result.skippedCount);
        assertEquals(0, result.autoCount);
        assertEquals(2, result.unknownCount);
        assertEquals(0, new BigDecimal("2682600").compareTo(result.totalAmount));
        importId = result.importId;

        var imp = eb.getImport(importId);
        assertEquals("ﾐﾎﾝｷﾞﾝｺｳ ﾎﾝﾃﾝ 普通 1234567", imp.selfAccountText());
        assertEquals(2, imp.unknownCount);
        assertEquals(EbCodes.ImportImported, imp.status);
        assertEquals(64, imp.fileHash.length());

        var line = lineOf(importId, "ﾄｳｻﾞｲﾃﾞﾝｷ");
        assertEquals(EbCodes.MatchUnknown, line.matchStatus);
        assertEquals("登録されている名義と一致しません。", line.matchReason);
        assertEquals("ﾄｳｻﾞｲﾃﾞﾝｷ", line.normalizedName);
        assertEquals(0, new BigDecimal("520000").compareTo(line.amount));
        assertEquals(2, eb.listUnknown().stream().filter(l -> l.importId == importId).count());
    }

    @Test
    @Order(3)
    void 同じファイルは二重に取り込めない() {
        var ex = assertThrows(BusinessException.class, () -> eb.importFile(admin, zenginFile.toString(), "ZENGIN200"));
        assertTrue(ex.getMessage().startsWith("同じ内容のファイルが "), ex.getMessage());
    }

    @Test
    @Order(4)
    void 不明な行には_カナと同額の未入金から候補が出る() {
        var line = lineOf(importId, "ﾄｳｻﾞｲﾃﾞﾝｷ");
        var candidates = eb.candidates(line);

        assertFalse(candidates.isEmpty());
        var top = candidates.get(0);
        assertEquals("P0020", top.partnerCode);
        assertEquals(100, top.score);
        assertTrue(top.amountMatches);
        assertEquals("取引先のカナに似ています / 同じ金額の未入金があります", top.reason);
        assertEquals(0, new BigDecimal("520000").compareTo(top.openAmount));
    }

    @Test
    @Order(5)
    void 確定すると名義を覚え_入金伝票を作ると請求書に引き当てる() {
        var line = lineOf(importId, "ﾄｳｻﾞｲﾃﾞﾝｷ");
        eb.confirm(admin, line.lineId, "P0020", true);
        confirmedLineId = line.lineId;

        var confirmed = eb.getLine(line.lineId);
        assertEquals(EbCodes.MatchConfirmed, confirmed.matchStatus);
        assertEquals("P0020", confirmed.partnerCode);
        assertNotNull(confirmed.matchedAccountId);
        assertEquals("人が確定し、名義を登録しました。", confirmed.matchReason);

        var learned = eb.getAccount(confirmed.matchedAccountId);
        assertEquals(EbCodes.SourceLearned, learned.source);
        assertEquals("ﾄｳｻﾞｲﾃﾞﾝｷ", learned.normalizedName);

        // 引当 (請求書への充当) まで
        var receiptId = eb.createReceipt(admin, line.lineId);
        var done = eb.getLine(line.lineId);
        assertEquals(EbCodes.MatchDone, done.matchStatus);
        assertEquals(receiptId, done.receiptId);
        assertNotNull(done.receiptNo);

        var rc = receipt.get(receiptId, true);
        assertEquals("P0020", rc.partnerCode);
        assertEquals(0, new BigDecimal("520000").compareTo(rc.amount));
        assertEquals(LocalDate.now(), rc.receiptDate);
        assertEquals("EB 取込 : ﾄｳｻﾞｲﾃﾞﾝｷ", rc.remarks);
        assertEquals(1, rc.details.size());
        assertEquals(0, new BigDecimal("520000").compareTo(rc.details.get(0).appliedAmount));
        var invoiceNo = Conv.asString(db.scalar("SELECT InvoiceNo FROM dbo.t_invoice WHERE InvoiceId = @Id;",
                p("@Id", rc.details.get(0).invoiceId)));
        assertEquals("INV-202609-0002", invoiceNo);

        var again = assertThrows(BusinessException.class, () -> eb.createReceipt(admin, line.lineId));
        assertEquals("すでに入金 " + done.receiptNo + " を作成しています。", again.getMessage());
        var reset = assertThrows(BusinessException.class, () -> eb.reset(admin, line.lineId));
        assertEquals("入金伝票を作成済みのため、戻せません。先に入金を取り消してください。", reset.getMessage());
    }

    @Test
    @Order(6)
    void 次の取込では覚えた名義で自動一致する_CSV() throws IOException {
        var format = eb.getFormat("CSV_STD");
        var lines = eb.buildSample(format);
        assertTrue(lines.get(1).startsWith(kikan.core.Fmt.d(LocalDate.now(), "yyyy/MM/dd") + ",1,"), lines.get(1));
        var file = write("eb_std.csv", lines);

        var result = eb.importFile(admin, file.toString(), "CSV_STD");

        assertEquals(2, result.depositCount);
        assertEquals(1, result.autoCount);
        assertEquals(1, result.unknownCount);

        var auto = lineOf(result.importId, "ﾄｳｻﾞｲﾃﾞﾝｷ");
        assertEquals(EbCodes.MatchAuto, auto.matchStatus);
        assertEquals("P0020", auto.partnerCode);
        assertEquals("名義が一致しました (ﾄｳｻﾞｲﾃﾞﾝｷ)。", auto.matchReason);

        // 一致した回数が増える
        var acc = eb.getAccount(auto.matchedAccountId);
        assertEquals(1, acc.matchCount);
        assertNotNull(acc.lastMatchedAt);

        // まとめて入金を作る : 自動一致の 1 件だけ。未確定の入金が押さえている分は二重に充当しない
        var made = eb.createReceipts(admin, result.importId);
        assertEquals(1, made.created(), String.join(" / ", made.errors()));
        var rc = receipt.get(eb.getLine(auto.lineId).receiptId, true);
        assertTrue(rc.details.stream().allMatch(d -> d.appliedAmount.signum() == 0) || rc.details.isEmpty());

        // 不明の行は対象外にしてから戻せる
        var unknown = eb.listLines(result.importId, EbCodes.MatchUnknown).get(0);
        eb.ignore(admin, unknown.lineId);
        assertEquals(EbCodes.MatchIgnored, eb.getLine(unknown.lineId).matchStatus);
        eb.reset(admin, unknown.lineId);
        var back = eb.getLine(unknown.lineId);
        assertEquals(EbCodes.MatchUnknown, back.matchStatus);
        assertEquals("確定を取り消しました。", back.matchReason);
    }

    @Test
    @Order(7)
    void 入金を取り消すと確定に戻り_取込も取り消せる() {
        eb.cancelReceipt(admin, confirmedLineId);
        var line = eb.getLine(confirmedLineId);
        assertEquals(EbCodes.MatchConfirmed, line.matchStatus);
        assertNull(line.receiptId);
        assertTrue(line.canCreateReceipt());

        eb.cancelImport(admin, importId);
        assertNull(eb.getImport(importId));

        // 取り消したので、同じファイルをもう一度取り込める (今度は覚えた名義で自動一致)
        var result = eb.importFile(admin, zenginFile.toString(), "ZENGIN200");
        assertEquals(1, result.autoCount);
    }

    @Test
    @Order(8)
    void 名義の登録_同じ名義を別の取引先には付けられない() {
        var a = new PartnerAccount();
        a.partnerCode = "P0040";
        a.payerName = "ﾄｳｻﾞｲﾃﾞﾝｷ(ｶ";
        var ex = assertThrows(BusinessException.class, () -> eb.saveAccount(admin, a));
        assertTrue(ex.getMessage().startsWith("同じ名義が P0020 東西電機株式会社 に登録されています。"), ex.getMessage());

        // 口座番号まで入れれば区別できる
        a.accountNo = "7654321";
        var conflict = assertThrows(BusinessException.class, () -> eb.saveAccount(admin, a));
        assertNotNull(conflict);   // 学習した名義は口座番号を持たないので、やはり重なる

        var b = new PartnerAccount();
        b.partnerCode = "P0040";
        b.payerName = "ｶ)ﾃｽﾄｼｮｳｼﾞ";
        var id = eb.saveAccount(admin, b);
        assertEquals("ﾃｽﾄｼﾖｳｼﾞ", eb.getAccount(id).normalizedName);
        eb.deleteAccount(admin, id);
        assertNull(eb.getAccount(id));

        // 取込から参照されている名義は消さずに無効にする
        var learned = eb.listAccounts("P0020").get(0);
        eb.deleteAccount(admin, learned.accountId);
        assertFalse(eb.getAccount(learned.accountId).isActive);
    }

    @Test
    @Order(9)
    void 形式の保存と削除() {
        var copy = eb.getFormat("CSV_STD").clone();
        copy.formatCode = "G4_CSV";
        copy.formatName = "G4 テスト形式";
        copy.isDefault = false;
        eb.saveFormat(admin, copy);

        var saved = eb.getFormat("G4_CSV");
        assertEquals(copy.fields.size(), saved.fields.size());
        assertEquals("yyyy/MM/dd", saved.dateFormat);

        eb.deleteFormat(admin, "G4_CSV");
        assertNull(eb.getFormat("G4_CSV"));

        var used = assertThrows(BusinessException.class, () -> eb.deleteFormat(admin, "ZENGIN200"));
        assertTrue(used.getMessage().startsWith("この形式で取り込んだ記録が "), used.getMessage());
    }

    @Test
    @Order(10)
    void 勘定日を読めない行は取り込まず理由を残す() throws IOException {
        // C# 版は取り込んでしまい、入金伝票が今日の日付で計上されていた (Java 版で修正)
        var format = eb.getFormat("CSV_STD");
        var lines = new java.util.ArrayList<String>();
        if (format.hasHeaderLine) lines.add("勘定日,入出金区分,金額,振込依頼人名,摘要");
        lines.add("2026/10/01,1,1000,ｹﾞﾝｷｼｮｳｼﾞ,ﾌﾘｺﾐ");
        lines.add("ﾋﾂﾞｹﾅｼ,1,2000,ｹﾞﾝｷｼｮｳｼﾞ,ﾌﾘｺﾐ");
        var file = write("eb_baddate.csv", lines);

        var result = eb.importFile(admin, file.toString(), "CSV_STD");

        assertEquals(1, result.depositCount);
        assertEquals(1, result.skippedCount);
        int lineNo = format.hasHeaderLine ? 3 : 2;
        assertTrue(result.warnings.contains(lineNo + " 行目 : 勘定日を読めないため取り込みません。"), result.warnings.toString());
        assertTrue(eb.listLines(result.importId).stream().allMatch(l -> l.valueDate != null));
    }
}
