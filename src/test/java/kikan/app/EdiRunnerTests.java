package kikan.app;

import kikan.TestDb;
import kikan.core.models.EdiCodes;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * コンソール版 EDI 実行 (kikan.app.EdiRunner) の引数と終了コード。
 * 接続先はテスト用 DB に差し替える (-Dkikan.edirunner.connection)。
 */
class EdiRunnerTests {

    @BeforeAll
    static void setUp() throws IOException {
        var db = TestDb.database();
        System.setProperty("kikan.edirunner.connection", TestDb.connectionString());

        // 取得元を空のフォルダにして、ファイルが無い状態で動かす
        var empty = Files.createTempDirectory("g4-runner-");
        db.execute("UPDATE dbo.m_edi_interface SET SourcePath = @P, ArchivePath = @P;", p("@P", empty.toString()));
    }

    @AfterAll
    static void tearDown() {
        System.clearProperty("kikan.edirunner.connection");
    }

    @Test
    void ヘルプは0で終わる() {
        assertEquals(0, EdiRunner.run(new String[] {"--help"}));
        assertEquals(0, EdiRunner.run(new String[] {"/?"}));
    }

    @Test
    void 一覧は0で終わる() {
        assertEquals(0, EdiRunner.run(new String[] {"--list"}));
    }

    @Test
    void 指定した連携を1件だけ実行する_ファイルが無ければ正常() {
        assertEquals(0, EdiRunner.run(new String[] {"--interface", "EDI-RC-01"}));

        var status = TestDb.database().scalar(
                "SELECT TOP 1 Status FROM dbo.t_edi_job_log WHERE InterfaceCode = N'EDI-RC-01' ORDER BY JobLogId DESC;");
        assertEquals(EdiCodes.StatusSuccess, status);
    }

    @Test
    void 見つからない連携は起動エラー3() {
        assertEquals(3, EdiRunner.run(new String[] {"-i", "NO-SUCH"}));
    }

    @Test
    void 取得元が無ければ失敗2() {
        TestDb.database().execute("UPDATE dbo.m_edi_interface SET SourcePath = N'C:\\no\\such\\folder\\g4' WHERE InterfaceCode = N'EDI-PO-01';");
        try {
            assertEquals(2, EdiRunner.run(new String[] {"--interface", "EDI-PO-01"}));
        } finally {
            TestDb.database().execute("UPDATE dbo.m_edi_interface SET SourcePath = ArchivePath WHERE InterfaceCode = N'EDI-PO-01';");
        }
    }

    @Test
    void 引数の解釈() {
        var o = EdiRunner.Options.parse(new String[] {"--LOOP"});
        assertEquals(60, o.loopSeconds);
        o = EdiRunner.Options.parse(new String[] {"-l", "15", "--list"});
        assertEquals(15, o.loopSeconds);
        assertTrue(o.list);
        o = EdiRunner.Options.parse(new String[] {"--interface", "EDI-PO-01"});
        assertEquals("EDI-PO-01", o.interfaceCode);
        assertNull(o.loopSeconds);
    }
}
