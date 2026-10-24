package kikan;

import kikan.core.data.AppSettings;
import kikan.core.data.ConnectionStrings;
import kikan.core.data.Conv;
import kikan.core.data.Database;

/**
 * 書き込みを伴うテスト用のデータベース。
 *
 * 本番 (ExpenseAccountingDb) をバックアップから複製した ExpenseAccountingDb_JavaTest を使う。
 * C# 版と共有している本番のデータを、テストで書き換えないため。
 * バックアップは SQL Server の既定のバックアップフォルダの kikan_java_test_src.bak
 * (無ければ本番から COPY_ONLY で取り直す)。
 */
public final class TestDb {
    private TestDb() { }

    /** テスト用 DB の名前。並行して作業する人ごとに -Dkikan.testdb=… で分ける (tools\test.ps1 -TestDb)。 */
    public static final String NAME = System.getProperty("kikan.testdb", "ExpenseAccountingDb_JavaTest");

    private static Database cached;

    /** 本番の接続文字列 (読むだけのテスト用)。 */
    public static String productionConnectionString() {
        return AppSettings.load().connectionString;
    }

    /** 本番 DB (読むだけのテストに使う)。 */
    public static Database production() {
        return new Database(productionConnectionString());
    }

    /** テスト用 DB の接続文字列。 */
    public static String connectionString() {
        return ConnectionStrings.withDatabase(productionConnectionString(), NAME);
    }

    /** テスト用 DB。この JVM で初めて呼ばれたときに本番から複製し直す。 */
    public static synchronized Database database() {
        if (cached == null) {
            reset();
            cached = new Database(connectionString());
        }
        return cached;
    }

    private static String controlName;

    /**
     * テスト用の統制 DB (ExpenseAccountingCtlDb の複製) の名前。この JVM で初めて呼ばれたときに作り直す。
     * 画面のテスト (クラスタ監視など) が本番の統制 DB に書き込まないようにするため。
     */
    public static synchronized String controlDatabase() {
        if (controlName != null) return controlName;
        var name = NAME + "_Ctl";
        var master = new Database(ConnectionStrings.withDatabase(productionConnectionString(), "master"));
        var data = Conv.asString(master.scalar("SELECT CAST(SERVERPROPERTY('InstanceDefaultDataPath') AS NVARCHAR(4000))"));
        var dir = Conv.asString(master.scalar("SELECT CAST(SERVERPROPERTY('InstanceDefaultBackupPath') AS NVARCHAR(4000))"));
        var file = dir + (dir.endsWith("\\") ? "" : "\\") + "kikan_java_test_ctl_" + NAME + ".bak";
        master.execute("BACKUP DATABASE ExpenseAccountingCtlDb TO DISK = @file WITH COPY_ONLY, INIT, FORMAT;", Database.p("@file", file));
        master.execute("IF EXISTS (SELECT 1 FROM sys.databases WHERE name = N'" + name + "' AND state_desc <> N'ONLINE') DROP DATABASE [" + name + "];");
        master.execute("IF DB_ID(N'" + name + "') IS NOT NULL ALTER DATABASE [" + name + "] SET SINGLE_USER WITH ROLLBACK IMMEDIATE;");
        var files = master.query("RESTORE FILELISTONLY FROM DISK = @file", r -> new String[] {r.getString("LogicalName"), r.getString("Type")},
                Database.p("@file", file));
        var sql = new StringBuilder("RESTORE DATABASE [" + name + "] FROM DISK = @file WITH REPLACE");
        var prms = new java.util.ArrayList<Database.Param>();
        prms.add(Database.p("@file", file));
        int i = 0;
        for (var f : files) {
            sql.append(", MOVE N'").append(f[0].replace("'", "''")).append("' TO @f").append(i);
            prms.add(Database.p("@f" + i, data + name + (f[1].equals("L") ? "_log" + i + ".ldf" : "_" + i + ".mdf")));
            i++;
        }
        master.execute(sql + ";", prms.toArray(Database.Param[]::new));
        master.execute("ALTER DATABASE [" + name + "] SET MULTI_USER;");

        // 復元した DB は元の DB の設定を引き継ぐ（AUTO_CLOSE ON の頃のバックアップなら ON のまま）ので、OFF にし直す
        master.execute("ALTER DATABASE [" + name + "] SET AUTO_CLOSE OFF;");
        controlName = name;
        return name;
    }

    /**
     * テスト用 DB を作り直してから使う。他のテストが書き込んだデータに左右される
     * (件数・金額を数えて比べる) テストクラスの @BeforeAll で呼ぶ。
     */
    public static synchronized Database fresh() {
        reset();
        cached = new Database(connectionString());
        return cached;
    }

    /** テスト用 DB を本番の複製で作り直す。 */
    public static synchronized void reset() {
        Database.clearAllPools();
        var master = new Database(ConnectionStrings.withDatabase(productionConnectionString(), "master"));
        var data = Conv.asString(master.scalar("SELECT CAST(SERVERPROPERTY('InstanceDefaultDataPath') AS NVARCHAR(4000))"));
        var dir = Conv.asString(master.scalar("SELECT CAST(SERVERPROPERTY('InstanceDefaultBackupPath') AS NVARCHAR(4000))"));
        var file = dir + (dir.endsWith("\\") ? "" : "\\") + "kikan_java_test_src.bak";
        master.execute("""
                DECLARE @exists INT;
                EXEC master.dbo.xp_fileexist @file, @exists OUTPUT;
                IF @exists = 0
                    BACKUP DATABASE ExpenseAccountingDb TO DISK = @file WITH COPY_ONLY, INIT, FORMAT;
                """, Database.p("@file", file));
        var name = NAME.replace("]", "");
        // 前回の復元が途中で止まって RESTORING のまま残っていたら、消してから作り直す
        master.execute("IF EXISTS (SELECT 1 FROM sys.databases WHERE name = N'" + name + "' AND state_desc <> N'ONLINE') DROP DATABASE [" + name + "];");
        master.execute("IF DB_ID(N'" + name + "') IS NOT NULL ALTER DATABASE [" + name + "] SET SINGLE_USER WITH ROLLBACK IMMEDIATE;");
        master.execute("RESTORE DATABASE [" + name + "] FROM DISK = @file WITH REPLACE, "
                + "MOVE N'ExpenseAccountingDb' TO @mdf, MOVE N'ExpenseAccountingDb_log' TO @ldf;",
                Database.p("@file", file), Database.p("@mdf", data + name + ".mdf"), Database.p("@ldf", data + name + "_log.ldf"));
        master.execute("ALTER DATABASE [" + name + "] SET MULTI_USER;");

        // 復元した DB は元の DB の設定を引き継ぐ（AUTO_CLOSE ON の頃のバックアップなら ON のまま）ので、OFF にし直す
        master.execute("ALTER DATABASE [" + name + "] SET AUTO_CLOSE OFF;");
        cached = null;
    }
}
