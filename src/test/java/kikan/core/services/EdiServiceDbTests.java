package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.AppSettings;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.Codes;
import kikan.core.models.EdiCodes;
import kikan.core.models.EdiLogFilter;
import kikan.core.models.User;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * EDI 連携をテスト用 DB (本番の複製) で実際に動かす (G4 の動作確認)。
 *
 * 発注データ (CSV / UTF-8) と検収データ (固定長 / Shift_JIS) のファイルを作ってフォルダに置き、
 * 取得 → 読込 → 取込 → 後処理 (移動) → ログ → 通知 までを確かめる。
 * SMTP は無効なので、通知は「未送信」で記録される。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class EdiServiceDbTests {

    private static Database db;
    private static EdiService edi;
    private static PurchaseOrderService order;
    private static User admin;
    private static Path inbox;
    private static Path archive;
    private static final String ExternalNo = "G4-" + System.currentTimeMillis();

    @BeforeAll
    static void setUp() throws IOException {
        db = TestDb.database();
        var audit = new AuditService(db);
        var master = new MasterService(db, audit);
        var quotation = new QuotationService(db, audit, master);
        order = new PurchaseOrderService(db, audit, master, quotation);
        var settings = new AppSettings();   // SMTP は無効 (既定)
        edi = new EdiService(db, audit, master, order, new MailNotifier(settings));
        admin = master.listUsers(false).stream().filter(u -> u.loginId.equals("admin")).findFirst().orElseThrow();

        var root = Files.createTempDirectory("g4-edi-");
        inbox = Files.createDirectories(root.resolve("inbox"));
        archive = root.resolve("archive");

        // 既存の 2 つの連携を、テスト用のフォルダに向け直す (保存の処理も確かめる)
        for (var code : new String[] {"EDI-PO-01", "EDI-RC-01"}) {
            var def = edi.getInterface(code);
            assertNotNull(def, code);
            def.sourcePath = inbox.toString();
            def.archivePath = archive.toString();
            edi.saveInterface(admin, def, false);
        }
    }

    private static void write(String name, String content, Charset cs) throws IOException {
        Files.write(inbox.resolve(name), content.getBytes(cs));
    }

    @Test
    @Order(1)
    void 連携の設定を保存して読み直せる() {
        var def = edi.getInterface("EDI-PO-01");
        assertEquals(inbox.toString(), def.sourcePath);
        assertEquals(13, def.fields.size());
        assertEquals("ORDER_DATE", def.fields.get(2).targetField);
        assertEquals("yyyyMMdd", def.fields.get(2).fieldFormat);

        var rc = edi.getInterface("EDI-RC-01");
        assertEquals(Duration.ofHours(7), rc.dailyTime);   // TIME 列 ↔ Duration
        assertEquals(EdiCodes.FormatFixed, rc.fileFormat);
        assertTrue(edi.validate(rc).stream().noneMatch(i -> i.isError));
    }

    @Test
    @Order(2)
    void 発注データを取り込み_エラー行はログに残し_通知は未送信で記録する() throws IOException {
        var header = "伝票番号,取引先コード,発注日,納期,件名,部門コード,品名,仕様,数量,単位,単価,計上科目,税区分\r\n";
        var body = ExternalNo + ",P0020,20261001,20261020,G4 EDI テスト,D100,温度センサー,TS-100,2,個,\"12,000\",,T10\r\n"
                + ExternalNo + ",P0020,20261001,20261020,G4 EDI テスト,D100,取付金具,,4,個,1500,,\r\n"
                + "X-NOPARTNER,ZZZZ,20261001,,,D100,品名,,1,個,100,,\r\n"
                + "X-BADQTY,P0020,20261001,,,D100,品名,,たくさん,個,100,,\r\n";
        write("PO_g4test.csv", header + body, StandardCharsets.UTF_8);

        var job = edi.runNow(admin, "EDI-PO-01");

        assertEquals(EdiCodes.StatusPartial, job.status, job.message);
        assertEquals(1, job.fileCount);
        assertEquals(4, job.recordCount);
        assertEquals(1, job.successCount);
        assertEquals(2, job.errorCount);
        assertEquals("1 ファイル / 4 行 : 取込 1 件, エラー 2 件", job.message);

        // 発注ができ、先方伝票番号が入っている
        var orderNo = Conv.asString(db.scalar("SELECT OrderNo FROM dbo.t_purchase_order WHERE ExternalNo = @E;", p("@E", ExternalNo)));
        assertNotNull(orderNo);
        var id = Conv.toInt(db.scalar("SELECT PurchaseOrderId FROM dbo.t_purchase_order WHERE ExternalNo = @E;", p("@E", ExternalNo)));
        var po = order.get(id, true);
        assertEquals(2, po.lines.size());
        assertEquals("6250", po.lines.get(0).accountCode);   // 計上科目が空なら既定 (EDI_DEFAULT_ORDER_ACCOUNT)
        assertEquals(Codes.PoDraft, po.status);
        assertTrue(po.remarks.contains("EDI 連携 EDI-PO-01 / 伝票 " + ExternalNo));

        // ファイルは処理済みフォルダへ移動している
        assertFalse(Files.exists(inbox.resolve("PO_g4test.csv")));
        try (var s = Files.list(archive)) {
            assertTrue(s.anyMatch(f -> f.getFileName().toString().startsWith("PO_g4test_")));
        }

        // ジョブログ・ファイルログ・エラー明細
        var saved = edi.getJob(job.jobLogId);
        assertEquals(EdiCodes.StatusPartial, saved.status);
        assertEquals(1, saved.files.size());
        var file = saved.files.get(0);
        assertEquals("PO_g4test.csv", file.fileName);
        assertNotNull(file.sha256);
        assertEquals(64, file.sha256.length());
        assertNotNull(file.archivedPath);
        assertEquals(2, file.errors.size());
        assertEquals(4, file.errors.get(0).lineNo);
        assertEquals("取引先コード 'ZZZZ' がマスタにありません。", file.errors.get(0).message);
        assertEquals(5, file.errors.get(1).lineNo);
        assertEquals("数量", file.errors.get(1).fieldName);
        assertEquals("数値として読み取れません。", file.errors.get(1).message);
        assertEquals("たくさん", file.errors.get(1).rawValue);

        // 失敗通知 : SMTP 無効なので「未送信」
        var notes = edi.listNotifications(job.jobLogId);
        assertEquals(1, notes.size());
        assertEquals(EdiCodes.NotifySkipped, notes.get(0).status);
        assertEquals("未送信", notes.get(0).statusName());
        assertEquals("edi-alert@example.co.jp", notes.get(0).toAddress);
        assertEquals("[一部エラー] EDI 連携 購買システムからの発注データ (EDI-PO-01)", notes.get(0).subject);
        assertTrue(notes.get(0).body.contains("4 行目 [PARTNER_CODE] : 取引先コード 'ZZZZ' がマスタにありません。"));
        assertNotNull(notes.get(0).errorMessage);

        // 前回結果と次回予定 (一定間隔 60 分)
        var def = edi.getInterface("EDI-PO-01");
        assertEquals(EdiCodes.StatusPartial, def.lastStatus);
        assertNotNull(def.nextRunAt);
        assertNull(def.runningSince);

        // 実行ログの検索 (失敗・一部エラーのみ)
        var f = new EdiLogFilter();
        f.from = LocalDate.now();
        f.to = LocalDate.now();
        f.interfaceCode = "EDI-PO-01";
        f.failureOnly = true;
        assertTrue(edi.searchJobs(f).stream().anyMatch(j -> j.jobLogId == job.jobLogId));
    }

    @Test
    @Order(3)
    void 同じ伝票番号は二重に取り込まない() throws IOException {
        var header = "伝票番号,取引先コード,発注日,納期,件名,部門コード,品名,仕様,数量,単位,単価,計上科目,税区分\r\n";
        write("PO_g4again.csv", header + ExternalNo + ",P0020,20261001,,,D100,温度センサー,,1,個,100,,\r\n", StandardCharsets.UTF_8);

        var job = edi.runNow(admin, "EDI-PO-01");

        assertEquals(EdiCodes.StatusFailed, job.status);
        var err = job.files.get(0).errors.get(0);
        assertTrue(err.message.startsWith("伝票番号 '" + ExternalNo + "' は既に PO-"), err.message);
        // 失敗したファイルは原因調査のため残す
        assertTrue(Files.exists(inbox.resolve("PO_g4again.csv")));
        Files.delete(inbox.resolve("PO_g4again.csv"));
    }

    @Test
    @Order(4)
    void 検収データ_固定長ShiftJIS_で発注を検収する() throws IOException {
        var id = Conv.toInt(db.scalar("SELECT PurchaseOrderId FROM dbo.t_purchase_order WHERE ExternalNo = @E;", p("@E", ExternalNo)));
        order.placeOrder(admin, id);
        var po = order.get(id, false);
        assertEquals(Codes.PoOrdered, po.status);

        // 発注番号 20 桁 + 検収日 8 桁 + メモ 40 桁 (全角を含む。文字数で数える)
        var line = String.format("%-20s", po.orderNo) + "20261015" + String.format("%-40s", "全数検収");
        write("RC_g4test.txt", line + "\r\n" + String.format("%-20s", "PO-NOTFOUND") + "20261015\r\n",
                Charset.forName("windows-31j"));

        var job = edi.runNow(admin, "EDI-RC-01");

        assertEquals(EdiCodes.StatusPartial, job.status, job.message);
        assertEquals(1, job.successCount);
        assertEquals("発注番号 'PO-NOTFOUND' が見つかりません。", job.files.get(0).errors.get(0).message);

        var received = order.get(id, false);
        assertEquals(Codes.PoReceived, received.status);
        assertEquals(LocalDate.of(2026, 10, 15), received.receivedDate);
        assertEquals("全数検収 / EDI 連携 EDI-RC-01 により検収", received.receiptNote);

        // 毎日 7:00 の連携なので、次回予定は 7:00
        var def = edi.getInterface("EDI-RC-01");
        assertEquals(7, def.nextRunAt.getHour());
        assertEquals(0, def.nextRunAt.getMinute());
    }

    @Test
    @Order(5)
    void 対象のファイルが無ければ成功で終わり通知もしない() {
        var job = edi.runNow(admin, "EDI-RC-01");

        assertEquals(EdiCodes.StatusSuccess, job.status);
        assertEquals("対象のファイルはありませんでした。", job.message);
        assertTrue(edi.listNotifications(job.jobLogId).isEmpty());
    }

    @Test
    @Order(6)
    void 予定が来た連携をまとめて実行する() {
        // 次回予定を過去にして、スケジュール実行の対象にする
        db.execute("UPDATE dbo.m_edi_interface SET NextRunAt = DATEADD(HOUR, -1, SYSDATETIME()), RunningSince = NULL;");

        var jobs = edi.runDue(LocalDateTime.now());

        assertEquals(2, jobs.size());
        assertTrue(jobs.stream().allMatch(j -> EdiCodes.TriggerSchedule.equals(j.triggeredBy)));
        assertTrue(jobs.stream().allMatch(j -> EdiCodes.StatusSuccess.equals(j.status)));
        // 実行したので次回予定は未来になり、もう一度呼んでも何も実行しない
        assertTrue(edi.runDue(LocalDateTime.now()).isEmpty());
    }

    @Test
    @Order(7)
    void 権限と削除の制限() {
        var yamada = new MasterService(db, new AuditService(db)).listUsers(false).stream()
                .filter(u -> u.loginId.equals("yamada")).findFirst().orElseThrow();
        var ex = assertThrows(BusinessException.class, () -> edi.runNow(yamada, "EDI-PO-01"));
        assertEquals("EDI 連携を実行する権限がありません。経理担当者に依頼してください。", ex.getMessage());

        var ex2 = assertThrows(BusinessException.class, () -> edi.deleteInterface(admin, "EDI-PO-01"));
        assertEquals("実行ログが残っているため削除できません。無効にしてください。", ex2.getMessage());
    }

    @Test
    @Order(8)
    void 新しい連携を登録して削除できる() {
        var def = edi.getInterface("EDI-RC-01");
        def.interfaceCode = "G4-TEST";
        def.interfaceName = "G4 テスト連携";
        def.scheduleType = EdiCodes.ScheduleManual;
        edi.saveInterface(admin, def, true);

        var saved = edi.getInterface("G4-TEST");
        assertEquals(3, saved.fields.size());
        assertNull(saved.fields.get(0).columnIndex);
        assertEquals(20, saved.fields.get(0).fieldLength);

        var dup = assertThrows(BusinessException.class, () -> edi.saveInterface(admin, def, true));
        assertEquals("連携コード 'G4-TEST' は既に登録されています。", dup.getMessage());

        edi.deleteInterface(admin, "G4-TEST");
        assertNull(edi.getInterface("G4-TEST"));
    }

    @Test
    @Order(9)
    void 入力チェックは必須の取り込み先と重複を知らせる() {
        var def = edi.getInterface("EDI-PO-01");
        def.fields.removeIf(f -> f.targetField.equals("ITEM_NAME"));
        def.fields.get(0).targetField = "partner_code";   // 大文字小文字を区別せずに重複とみなす
        var issues = edi.validate(def);
        assertTrue(issues.stream().anyMatch(i -> i.message.equals("必須の取り込み先「品名」が割り当てられていません。")));
        assertTrue(issues.stream().anyMatch(i -> i.message.equals("取り込み先 'partner_code' が重複しています。")));
        assertTrue(issues.stream().anyMatch(i -> i.message.equals("必須の取り込み先「先方伝票番号 (行のまとめキー)」が割り当てられていません。")));
    }
}
