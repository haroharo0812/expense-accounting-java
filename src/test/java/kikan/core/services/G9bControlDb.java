package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.AppSettings;
import kikan.core.data.ConnectionStrings;
import kikan.core.data.Database;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

/**
 * G9b のテスト専用の統制データベース (使い捨て)。
 *
 * 本番の統制データベース (ExpenseAccountingCtlDb) には書き込まない。
 * db/00_control.sql のデータベース名を差し替えて、同じスキーマと初期データの
 * ExpenseAccountingCtlDb_JavaTest_G9b を作り、テストの後で消す。
 */
public final class G9bControlDb {
    private G9bControlDb() { }

    public static final String NAME = "ExpenseAccountingCtlDb_JavaTest_G9b";

    private static Path script() {
        var dir = CompanyProvisioner.findScriptsDirectory();
        var p = Path.of(dir, "00_control.sql");
        if (Files.exists(p)) return p;
        return Path.of("C:\\Users\\HideoA\\Desktop\\Calude\\expense-accounting-system\\db\\00_control.sql");
    }

    private static Database master() {
        return new Database(ConnectionStrings.withDatabase(TestDb.productionConnectionString(), "master"));
    }

    /** 00_control.sql の名前を差し替えて流し、使い捨ての統制データベースを作り直す。 */
    public static synchronized void create() {
        drop();
        String sql;
        try {
            sql = Files.readString(script());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        if (sql.startsWith("\uFEFF")) sql = sql.substring(1);
        sql = sql.replace("ExpenseAccountingCtlDb", NAME);

        var batches = new ArrayList<String>();
        var sb = new StringBuilder();
        for (var line : sql.split("\r?\n")) {
            if (line.strip().equalsIgnoreCase("GO")) {
                if (!sb.toString().isBlank()) batches.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(line).append('\n');
            }
        }
        if (!sb.toString().isBlank()) batches.add(sb.toString());

        try (var con = master().openConnection()) {
            for (var b : batches) Database.execute(con, b);
            // 使い回される接続が統制 DB を向いたまま残ると、次の DROP (ROLLBACK IMMEDIATE) で自分の接続が切られる
            Database.execute(con, "USE master;");
        }
    }

    /** 使い捨ての統制データベースを消す。 */
    public static synchronized void drop() {
        Database.clearAllPools();
        master().execute("USE master; IF DB_ID(N'" + NAME + "') IS NOT NULL BEGIN "
                + "ALTER DATABASE [" + NAME + "] SET SINGLE_USER WITH ROLLBACK IMMEDIATE; "
                + "DROP DATABASE [" + NAME + "]; END");
    }

    /** 使い捨ての統制データベースを向いた設定 (業務データはテスト用 DB)。 */
    public static AppSettings settings() {
        var s = AppSettings.load().copy();
        s.connectionString = TestDb.connectionString();
        s.controlDatabase = NAME;
        return s;
    }

    /** 本番の統制データベースを向いていないことを確かめる。 */
    public static void assertSafe(ClusterService cluster) {
        var db = ConnectionStrings.databaseOf(cluster.control().connectionString());
        if (!NAME.equalsIgnoreCase(db))
            throw new IllegalStateException("テストが本番の統制データベースを向いています: " + db);
    }
}
