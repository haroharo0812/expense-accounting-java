package kikan.core.services;

import kikan.core.data.AppSettings;
import kikan.core.models.EdiCodes;
import kikan.core.models.EdiError;
import kikan.core.models.EdiFileLog;
import kikan.core.models.EdiInterface;
import kikan.core.models.EdiJobLog;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** メール通知と通知本文 (C# 版 EdiTests.cs の MailNotifierTests)。 */
class MailNotifierTests {

    @Test
    void 未設定なら送信せずに理由を返す() {
        var notifier = new MailNotifier(new AppSettings());
        assertFalse(notifier.isConfigured());

        var result = notifier.send(List.of("a@example.com"), "件名", "本文");
        assertFalse(result.sent());
        assertNotNull(result.errorMessage());
    }

    @Test
    void 宛先が空なら送信しない() {
        var settings = new AppSettings();
        settings.smtp = new AppSettings.SmtpSettings();
        settings.smtp.enabled = true;
        settings.smtp.host = "smtp.example.com";
        settings.smtp.fromAddress = "from@example.com";
        var notifier = new MailNotifier(settings);
        assertTrue(notifier.isConfigured());

        var result = notifier.send(List.of(), "件名", "本文");
        assertFalse(result.sent());
        assertTrue(result.errorMessage().contains("メールアドレス"));
    }

    @Test
    void ホストと差出人がそろって初めて有効になる() {
        var a = new AppSettings.SmtpSettings();
        a.enabled = true;
        a.fromAddress = "a@example.com";
        assertNotNull(a.describe());
        var b = new AppSettings.SmtpSettings();
        b.enabled = true;
        b.host = "smtp.example.com";
        assertNotNull(b.describe());
        var c = new AppSettings.SmtpSettings();
        c.enabled = true;
        c.host = "smtp.example.com";
        c.fromAddress = "a@example.com";
        assertNull(c.describe());
    }

    @Test
    void 通知の本文に件数とエラーの中身が入る() {
        var def = new EdiInterface();
        def.interfaceCode = "EDI-PO-01";
        def.interfaceName = "発注データ";
        def.dataType = EdiCodes.DataPurchaseOrder;
        def.sourcePath = "C:\\edi\\inbox";
        def.filePattern = "PO_*.csv";

        var job = new EdiJobLog();
        job.interfaceCode = def.interfaceCode;
        job.triggeredBy = EdiCodes.TriggerSchedule;
        job.startedAt = LocalDateTime.of(2026, 9, 7, 7, 0, 0);
        job.finishedAt = LocalDateTime.of(2026, 9, 7, 7, 0, 3);
        job.status = EdiCodes.StatusPartial;
        job.fileCount = 1;
        job.recordCount = 6;
        job.successCount = 4;
        job.errorCount = 2;
        job.message = "1 ファイル / 6 行 : 取込 4 件, エラー 2 件";

        var file = new EdiFileLog();
        file.fileName = "PO_20260907.csv";
        file.status = EdiCodes.StatusPartial;
        file.recordCount = 6;
        file.successCount = 4;
        file.errorCount = 2;
        var e1 = new EdiError();
        e1.lineNo = 3;
        e1.fieldName = "取引先コード";
        e1.message = "マスタにありません。";
        var e2 = new EdiError();
        e2.lineNo = 5;
        e2.fieldName = "数量";
        e2.message = "数値として読み取れません。";
        file.errors.add(e1);
        file.errors.add(e2);
        job.files.add(file);

        var body = EdiService.buildNotificationBody(def, job);

        assertTrue(body.contains("発注データ (EDI-PO-01)"));
        assertTrue(body.contains("一部エラー"));
        assertTrue(body.contains("スケジュール"));
        assertTrue(body.contains("PO_20260907.csv"));
        assertTrue(body.contains("3 行目 [取引先コード] : マスタにありません。"));
        assertTrue(body.contains("5 行目 [数量] : 数値として読み取れません。"));
        // C# の AppendLine (Windows) と同じ改行・時刻の書式
        assertTrue(body.contains("開始 / 終了 : 2026/09/07 07:00:00 〜 2026/09/07 07:00:03\r\n"));
    }
}
