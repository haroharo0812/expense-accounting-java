package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.DbGrowthResult;
import kikan.core.models.DbGrowthRow;
import kikan.core.models.DbSnapshot;
import kikan.core.models.DbStatCodes;
import kikan.core.models.SizeText;
import kikan.core.models.TableCatalog;
import kikan.core.models.TableLoad;
import kikan.core.models.User;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * C# の DbStatTests.cs (TableCatalogTests / DbStatCalcTests / DbStatDatabaseTests)。
 * データベースを読むだけのテストは本番を、書き込むテストはテスト用 DB を使う。
 */
class DbStatTest {

    /** 他のテストの書き込みに左右されないよう、本番の複製から作り直して始める。 */
    @org.junit.jupiter.api.BeforeAll
    static void 新しいテスト用DBで始める() {
        kikan.TestDb.fresh();
    }


    private static void assertDec(String expected, BigDecimal actual) {
        assertNotNull(actual);
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    /**
     * テーブルと機能の対応表の検証。
     *
     * この表がずれると、画面に「(未分類)」が並ぶか、
     * もっと悪いことに<b>別の機能の名前で出てしまう</b>。
     * スキーマを足したときに書き忘れることが確実に起きるので、
     * 実データベースと突き合わせて見張る。
     */
    @Nested
    class TableCatalogTests {
        @Test
        void テーブル名は_重複していない() {
            var names = Arrays.stream(TableCatalog.Tables).map(t -> t.table).toList();
            var set = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            set.addAll(names);
            assertEquals(names.size(), set.size());
        }

        @Test
        void すべての行に_機能キーと内容が入っている() {
            for (var t : TableCatalog.Tables) {
                assertFalse(t.featureKey == null || t.featureKey.isBlank(), t.table + " に機能キーがありません");
                assertFalse(t.role == null || t.role.isBlank(), t.table + " に内容がありません");
            }
        }

        @Test
        void 共通の区分は_名前と区分を持っている() {
            for (var g : TableCatalog.CommonGroups) {
                assertFalse(g.name == null || g.name.isBlank());
                assertFalse(g.category == null || g.category.isBlank());
            }

            assertTrue(TableCatalog.isCommon(TableCatalog.CommonMaster));
            assertFalse(TableCatalog.isCommon("acc.journal"));
        }

        @Test
        void 探すときは_大文字小文字を区別しない() {
            assertNotNull(TableCatalog.find("t_journal"));
            assertNotNull(TableCatalog.find("T_JOURNAL"));
            assertNull(TableCatalog.find("t_nothing"));
        }

        @Test
        void 機能キーは_スクリプトに出てくるものだけ() throws Exception {
            /* m_feature に入るキーは db/*.sql が作る。
               一覧に書き間違いがあると、画面で機能名が出ずキーがそのまま出る。 */
            var scripts = Path.of(CompanyProvisioner.findScriptsDirectory());
            assumeTrue(Files.isDirectory(scripts), "db フォルダが見つからないためスキップします。");

            var sb = new StringBuilder();
            try (var files = Files.list(scripts)) {
                for (var f : files.filter(x -> x.toString().endsWith(".sql")).toList()) sb.append(Files.readString(f)).append('\n');
            }
            var sql = sb.toString();

            for (var key : Arrays.stream(TableCatalog.Tables).map(t -> t.featureKey).distinct().toList()) {
                if (TableCatalog.isCommon(key)) continue;
                assertTrue(sql.contains("N'" + key + "'"), key + " が db のスクリプトに見つかりません");
            }
        }

        @Test
        void 新しい2つのテーブルも_対応表に載っている() {
            assertEquals("sys.dbusage", TableCatalog.find("t_db_snapshot").featureKey);
            assertEquals("sys.dbusage", TableCatalog.find("t_db_snapshot_table").featureKey);
        }
    }

    /** 読み書きの差の取り方と、表示のための計算。 */
    @Nested
    class DbStatCalcTests {
        @Test
        void 累計が増えていれば_差がそのまま期間中の量になる() {
            var d = DbStatService.delta(100, 250);

            assertEquals(150, d.value());
            assertFalse(d.reset());
        }

        @Test
        void 累計が減っていたら_0に戻ったとみなす() {
            /* データベースが閉じると sys.dm_db_index_usage_stats は消える。
               「減った」と見せるより、後の値をそのまま期間中の量として出す。 */
            var d = DbStatService.delta(500, 30);

            assertEquals(30, d.value());
            assertTrue(d.reset());
        }

        @Test
        void 同じ値なら_0で戻っていない() {
            var d = DbStatService.delta(42, 42);

            assertEquals(0, d.value());
            assertFalse(d.reset());
        }

        @Test
        void 大きさは_桁に応じて単位を変える() {
            assertEquals("0 KB", SizeText.of(0));
            assertEquals("512 KB", SizeText.of(512));
            assertEquals("1.0 MB", SizeText.of(1024));
            assertEquals("1.50 GB", SizeText.of(1024 * 1024 * 3 / 2));
        }

        @Test
        void 一行あたりの大きさは_行が無ければ0() {
            var a = new TableLoad();
            a.rowCount = 0;
            a.totalKb = 800;
            assertEquals(0, a.bytesPerRow());
            var b = new TableLoad();
            b.rowCount = 10;
            b.totalKb = 80;
            assertEquals(8192, b.bytesPerRow());
        }

        private static TableLoad t(String table, String key, String feature, String category, long rows, long kb, long reads, long writes) {
            var x = new TableLoad();
            x.tableName = table;
            x.featureKey = key;
            x.featureName = feature;
            x.categoryName = category;
            x.rowCount = rows;
            x.totalKb = kb;
            x.reads = reads;
            x.writes = writes;
            return x;
        }

        @Test
        void 機能ごとの集計は_行数と大きさを足し上げる() {
            var tables = List.of(
                    t("t_journal", "acc.journal", "仕訳", "会計", 100, 40, 5, 2),
                    t("t_journal_line", "acc.journal", "仕訳", "会計", 300, 60, 7, 3),
                    t("m_user", "common.master", "共通マスタ", "管理", 9, 16, 0, 0));

            var summary = DbStatService.summarize(tables);

            assertEquals(2, summary.size());

            var journal = summary.stream().filter(f -> f.featureKey.equals("acc.journal")).findFirst().orElseThrow();
            assertEquals(2, journal.tableCount);
            assertEquals(400, journal.rowCount);
            assertEquals(100, journal.totalKb);
            assertEquals(17, journal.access());

            // 大きい順に並ぶ
            assertEquals("acc.journal", summary.get(0).featureKey);
        }

        @Test
        void 使用率は_確保した大きさに対する割合() {
            var s = new DbSnapshot();
            s.dataSizeKb = 1000;
            s.dataUsedKb = 250;
            s.logSizeKb = 200;
            s.logUsedKb = 20;

            assertDec("25.0", s.dataUsedPercent());
            assertDec("10.0", s.logUsedPercent());
            assertEquals(750, s.dataFreeKb());
            assertEquals(1200, s.fileSizeKb());
        }

        @Test
        void ファイルの大きさが0なら_使用率は0で割らない() {
            var s = new DbSnapshot();

            assertDec("0", s.dataUsedPercent());
            assertDec("0", s.logUsedPercent());
        }

        private static DbSnapshot snap(LocalDateTime at, long totalKb, long dataSize, long dataUsed) {
            var s = new DbSnapshot();
            s.takenAt = at;
            s.totalKb = totalKb;
            s.dataSizeKb = dataSize;
            s.dataUsedKb = dataUsed;
            return s;
        }

        @Test
        void 増え方から_空きを使い切るまでの日数を出す() {
            var g = new DbGrowthResult();
            g.from = snap(LocalDateTime.of(2026, 9, 1, 0, 0), 1000, 0, 0);
            g.to = snap(LocalDateTime.of(2026, 9, 11, 0, 0), 2000, 10_000, 5_000);

            assertEquals(10, g.days());
            assertEquals(1000, g.kbDelta());
            assertDec("100", g.kbPerDay());
            assertEquals(50, g.daysUntilFull());    // 空き 5,000KB ÷ 100KB/日
        }

        @Test
        void 増えていなければ_使い切るまでの日数は出さない() {
            var g = new DbGrowthResult();
            g.from = snap(LocalDateTime.of(2026, 9, 1, 0, 0), 2000, 0, 0);
            g.to = snap(LocalDateTime.of(2026, 9, 11, 0, 0), 2000, 10_000, 0);

            assertDec("0", g.kbPerDay());
            assertNull(g.daysUntilFull());
        }

        @Test
        void 同じ日の記録どうしでは_1日あたりを出さない() {
            // 0 日で割ると落ちる。出せないものは出さない
            var g = new DbGrowthResult();
            g.from = snap(LocalDateTime.of(2026, 9, 1, 9, 0, 0), 0, 0, 0);
            g.to = snap(LocalDateTime.of(2026, 9, 1, 18, 0, 0), 500, 0, 0);

            assertEquals(0, g.days());
            assertNull(g.kbPerDay());
            assertNull(g.daysUntilFull());
        }

        private static DbGrowthRow row(long from, long to) {
            var r = new DbGrowthRow();
            r.fromRows = from;
            r.toRows = to;
            return r;
        }

        @Test
        void 増加率は_もとが0なら100パーセント() {
            assertDec("100", row(0, 5).rowPercent());
            assertDec("0", row(0, 0).rowPercent());
            assertDec("50", row(100, 150).rowPercent());
        }

        @Test
        void 記録の取り方に_名前が付いている() {
            assertEquals("手動", DbStatCodes.takenByName(DbStatCodes.TakenManual));
            assertEquals("自動", DbStatCodes.takenByName(DbStatCodes.TakenAuto));
        }
    }

    /**
     * 実データベースに対する検証 (読むだけなので本番)。
     * SQL Server に接続できない環境ではスキップする。
     */
    @Nested
    class DbStatDatabaseTests {
        private Database db() {
            var db = TestDb.production();
            assumeTrue(db.testConnection() == null, "データベースに接続できないためスキップします。");
            return db;
        }

        private DbStatService service() {
            var db = db();
            var audit = new AuditService(db);
            return new DbStatService(db, audit, new MasterService(db, audit));
        }

        @Test
        void データベースの全テーブルが_対応表に載っている() {
            var actual = db().query(
                    "SELECT name FROM sys.tables WHERE is_ms_shipped = 0 ORDER BY name;",
                    r -> r.getString("name"));

            var missing = actual.stream().filter(t -> TableCatalog.find(t) == null).toList();

            assertTrue(missing.isEmpty(), "対応表に無いテーブル : " + String.join(", ", missing));
        }

        @Test
        void 対応表のテーブルが_すべて実在する() {
            var actual = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            actual.addAll(db().query("SELECT name FROM sys.tables WHERE is_ms_shipped = 0;", r -> r.getString("name")));

            var ghost = Arrays.stream(TableCatalog.Tables).filter(t -> !actual.contains(t.table)).map(t -> t.table).toList();

            assertTrue(ghost.isEmpty(), "実在しないテーブル : " + String.join(", ", ghost));
        }

        @Test
        void 機能キーが_すべて実在する() {
            var features = db().query("SELECT FeatureKey FROM dbo.m_feature;", r -> r.getString("FeatureKey"))
                    .stream().collect(Collectors.toSet());

            var missing = Arrays.stream(TableCatalog.Tables)
                    .map(t -> t.featureKey)
                    .distinct()
                    .filter(k -> !TableCatalog.isCommon(k) && !features.contains(k))
                    .toList();

            assertTrue(missing.isEmpty(), "m_feature に無い機能キー : " + String.join(", ", missing));
        }

        @Test
        void 負荷を読むと_全テーブルに機能名が付く() {
            var load = service().load();

            assertFalse(load.tables.isEmpty());
            assertTrue(load.tables.stream().noneMatch(t -> t.featureName.equals("(未分類)")));
            assertTrue(load.tables.stream().noneMatch(t -> t.categoryName == null || t.categoryName.isEmpty()));

            // まとめた合計は、明細の合計と一致する
            assertEquals(load.tables.stream().mapToLong(t -> t.totalKb).sum(), load.features.stream().mapToLong(f -> f.totalKb).sum());
            assertEquals(load.tables.stream().mapToLong(t -> t.rowCount).sum(), load.features.stream().mapToLong(f -> f.rowCount).sum());
        }

        @Test
        void 読み書きの回数が_いつからの値か分かる() {
            var load = service().load();

            /* 読めたなら「いつから」も出せていること。
               読めなかったなら、理由が画面に出せる形で入っていること。 */
            if (load.statsAvailable)
                assertTrue(load.statsSinceAt != null || load.statsNote != null);
            else
                assertFalse(load.statsNote == null || load.statsNote.isBlank());
        }

        @Test
        void ファイルの一覧に_データとログが出る() {
            var files = service().files();

            assertTrue(files.stream().anyMatch(f -> f.typeDesc.equals("ROWS")));
            assertTrue(files.stream().anyMatch(f -> f.typeDesc.equals("LOG")));
            assertTrue(files.stream().allMatch(f -> f.sizeKb > 0));
        }

        @Test
        void 設定が_9番のスクリプトで入っている() {
            var service = service();

            assertTrue(service.warnRows() > 0);
            assertTrue(service.warnKb() > 0);
            assertTrue(service.warnFragment() >= 1 && service.warnFragment() <= 100);
            assertTrue(service.fragmentMinPages() > 0);
        }

        @Test
        void 断片化も調べられる() {
            var load = service().load(true);
            assertTrue(load.fragmentChecked);
            // 断片化を測れた表は 0〜100 の範囲、小数 1 桁
            for (var t : load.tables) {
                if (t.maxFragmentPercent == null) continue;
                assertTrue(t.maxFragmentPercent.signum() >= 0 && t.maxFragmentPercent.compareTo(new BigDecimal("100")) <= 0);
                assertTrue(t.maxFragmentPercent.scale() <= 1);
            }
        }
    }

    /** 記録を取る・比べる・消す (テスト用 DB に書き込む)。 */
    @Nested
    class DbSnapshotWriteTests {
        private DbStatService service() {
            var db = TestDb.database();
            var audit = new AuditService(db);
            return new DbStatService(db, audit, new MasterService(db, audit));
        }

        private User user(String loginId) {
            var db = TestDb.database();
            var audit = new AuditService(db);
            return new MasterService(db, audit).listUsers(false).stream()
                    .filter(u -> u.loginId.equalsIgnoreCase(loginId)).findFirst().orElseThrow();
        }

        @Test
        void 記録を取って読み戻し_2つの記録の差を出せる() {
            var service = service();
            var db = TestDb.database();
            var admin = user("admin");

            var a = service.take(admin, "G9b 1 回目");
            assertTrue(a.snapshotId > 0);
            assertTrue(a.snapshotNo.startsWith("DBS-"), a.snapshotNo);
            assertTrue(a.tableCount > 100);
            assertTrue(a.dataSizeKb > 0 && a.logSizeKb > 0);
            assertEquals(1, a.dataFileCount);

            /* 行を増やしてから 2 回目を取る */
            for (int i = 0; i < 50; i++) {
                db.execute("INSERT INTO dbo.t_audit_log (UserId, LoginId, EventType, Detail) VALUES (@U, @L, N'G9B_TEST', @D);",
                        p("@U", admin.userId), p("@L", admin.loginId), p("@D", "増加の検証 " + i));
            }
            var b = service.take(admin, "G9b 2 回目");

            var got = service.getSnapshot(a.snapshotId);
            assertEquals(a.snapshotNo, got.snapshotNo);
            assertEquals("G9b 1 回目", got.note);
            assertEquals(admin.userName, got.takenByUserName);
            assertEquals(DbStatCodes.TakenManual, got.takenBy);
            assertEquals(a.tableCount, got.tables.size());
            assertEquals(a.totalRows, got.tables.stream().mapToLong(t -> t.rowCount).sum());
            assertEquals(a.totalKb, got.tables.stream().mapToLong(t -> t.totalKb).sum());

            // 一覧は新しい順
            var list = service.listSnapshots();
            assertEquals(b.snapshotId, list.get(0).snapshotId);
            assertEquals(a.snapshotId, list.get(1).snapshotId);

            /* 逆の順に渡しても、古い → 新しいに直して比べる */
            var g = service.compare(b.snapshotId, a.snapshotId);
            assertEquals(a.snapshotId, g.from.snapshotId);
            assertEquals(b.snapshotId, g.to.snapshotId);
            var audit = g.rows.stream().filter(r -> r.tableName.equals("t_audit_log")).findFirst().orElseThrow();
            assertTrue(audit.rowDelta() >= 50, "t_audit_log の増加 " + audit.rowDelta());
            assertEquals(got.tables.stream().filter(t -> t.tableName.equals("t_audit_log")).findFirst().orElseThrow().rowCount,
                    audit.fromRows);
            assertFalse(audit.featureName.isEmpty());
            // 増えた大きさの大きい順
            for (int i = 1; i < g.rows.size(); i++) assertTrue(g.rows.get(i - 1).kbDelta() >= g.rows.get(i).kbDelta());

            /* 監査ログに残る */
            var logged = Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.t_audit_log WHERE EventType = N'DBSTAT_TAKE' AND TargetId = @Id;",
                    p("@Id", Integer.toString(a.snapshotId))));
            assertEquals(1, logged);

            /* 消すと明細ごと消える */
            service.deleteSnapshot(admin, a.snapshotId);
            assertNull(service.getSnapshot(a.snapshotId));
            assertEquals(0, Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.t_db_snapshot_table WHERE SnapshotId = @Id;",
                    p("@Id", a.snapshotId))));
        }

        @Test
        void 管理者でなければ記録を取れない() {
            var ex = assertThrows(BusinessException.class, () -> service().take(user("keiri"), "x"));
            assertEquals("この操作はシステム管理者だけが行えます。", ex.getMessage());
        }

        @Test
        void 無い記録は比べられない() {
            var ex = assertThrows(BusinessException.class, () -> service().compare(-1, -2));
            assertEquals("比べるもとの記録が見つかりません。", ex.getMessage());
        }
    }
}
