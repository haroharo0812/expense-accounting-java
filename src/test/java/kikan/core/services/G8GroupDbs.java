package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.AppSettings;
import kikan.core.data.ConnectionStrings;
import kikan.core.data.Conv;
import kikan.core.data.Database;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static kikan.core.data.Database.p;

/**
 * G8 (連結・グループ) のテスト専用の、使い捨てのグループ一式。
 *
 * 連結は「親会社の DB へ書き、各社の DB を読む」。C# のテストは本番の各社 DB を
 * そのまま使っていたが、Java では本番に書き込まないため、次の複製を作って使う。
 *
 * <ul>
 *   <li>親会社 (C001) の業務 DB … テスト用 DB (TestDb = ExpenseAccountingDb_JavaTest_G8) をそのまま使う</li>
 *   <li>子会社の業務 DB … {テスト用 DB 名}_{会社コード} (本番の各社 DB の複製)</li>
 *   <li>統制 DB … {テスト用 DB 名}_Ctl (ExpenseAccountingCtlDb の複製。会社の DB 名を上の複製へ向け直す)</li>
 * </ul>
 * 本番の DB は BACKUP (COPY_ONLY) で読むだけ。テストの後で複製を消す。
 */
public final class G8GroupDbs {
    private G8GroupDbs() { }

    /** 複製の名前はテスト用 DB の名前から作る (-TestDb を変えれば別の名前になり、他の実行と奪い合わない)。 */
    public static final String PREFIX = TestDb.NAME + "_";
    public static final String CONTROL = PREFIX + "Ctl";

    private static final List<String> created = new ArrayList<>();
    private static boolean ready;

    private static Database master() {
        return new Database(ConnectionStrings.withDatabase(TestDb.productionConnectionString(), "master"));
    }

    /** 複製を作る (この JVM で 1 回)。 */
    public static synchronized void create() {
        if (ready) return;
        TestDb.database();   // 親会社の DB (テスト用 DB) を用意する

        var productionControl = new Database(AppSettings.load().controlConnectionString());
        var companies = productionControl.query(
                "SELECT CompanyCode, DatabaseName, IsParent FROM dbo.m_company ORDER BY CompanyCode;",
                r -> new String[] {r.getString(0), r.getString(1), r.getBool(2) ? "1" : "0"});

        var mapping = new LinkedHashMap<String, String>();
        for (var c : companies) {
            if ("1".equals(c[2])) {
                mapping.put(c[0], TestDb.NAME);
            } else {
                var copy = PREFIX + c[0];
                copyDatabase(c[1], copy);
                mapping.put(c[0], copy);
            }
        }

        copyDatabase(AppSettings.load().controlDatabase, CONTROL);

        var control = new Database(ConnectionStrings.withDatabase(TestDb.productionConnectionString(), CONTROL));
        for (Map.Entry<String, String> e : mapping.entrySet()) {
            control.execute("UPDATE dbo.m_company SET DatabaseName = @Db WHERE CompanyCode = @Code;",
                    p("@Db", e.getValue()), p("@Code", e.getKey()));
        }
        ready = true;
    }

    /** 複製をすべて消す。 */
    public static synchronized void drop() {
        Database.clearAllPools();
        for (var name : List.copyOf(created)) {
            master().execute("IF DB_ID(N'" + name + "') IS NOT NULL BEGIN "
                    + "ALTER DATABASE [" + name + "] SET SINGLE_USER WITH ROLLBACK IMMEDIATE; "
                    + "DROP DATABASE [" + name + "]; END");
        }
        created.clear();
        ready = false;
    }

    /** 使い捨ての統制 DB を向いた設定 (業務データはテスト用 DB)。 */
    public static AppSettings settings() {
        create();
        var s = AppSettings.load().copy();
        s.connectionString = TestDb.connectionString();
        s.controlDatabase = CONTROL;
        return s;
    }

    /** 本番の統制 DB を向いていないことを確かめる。 */
    public static void assertSafe(CompanyService companies) {
        var db = ConnectionStrings.databaseOf(companies.control().connectionString());
        if (!CONTROL.equalsIgnoreCase(db))
            throw new IllegalStateException("テストが本番の統制データベースを向いています: " + db);
        for (var c : companies.listCompanies(false)) {
            if (!c.databaseName.equalsIgnoreCase(TestDb.NAME) && !c.databaseName.startsWith(PREFIX))
                throw new IllegalStateException("会社 " + c.companyCode + " が本番の DB を向いています: " + c.databaseName);
        }
    }

    /** 本番の DB を COPY_ONLY でバックアップし、別名で戻す。 */
    private static void copyDatabase(String source, String target) {
        var m = master();
        var data = Conv.asString(m.scalar("SELECT CAST(SERVERPROPERTY('InstanceDefaultDataPath') AS NVARCHAR(4000))"));
        var dir = Conv.asString(m.scalar("SELECT CAST(SERVERPROPERTY('InstanceDefaultBackupPath') AS NVARCHAR(4000))"));
        var file = dir + (dir.endsWith("\\") ? "" : "\\") + "kikan_g8_" + source + ".bak";

        m.execute("BACKUP DATABASE [" + source.replace("]", "]]") + "] TO DISK = @file WITH COPY_ONLY, INIT, FORMAT;",
                p("@file", file));

        // 論理ファイル名を調べて MOVE する
        record LogicalFile(String name, String type) { }
        var files = m.query("RESTORE FILELISTONLY FROM DISK = @file;",
                r -> new LogicalFile(r.getString("LogicalName"), r.getString("Type")), p("@file", file));

        var sb = new StringBuilder();
        var params = new ArrayList<Database.Param>();
        params.add(p("@file", file));
        int i = 0;
        for (var f : files) {
            var ext = "L".equals(f.type()) ? "_log.ldf" : (i == 0 ? ".mdf" : "_" + i + ".ndf");
            sb.append(", MOVE @l").append(i).append(" TO @p").append(i);
            params.add(p("@l" + i, f.name()));
            params.add(p("@p" + i, data + target + ext));
            i++;
        }

        Database.clearAllPools();
        m.execute("IF DB_ID(N'" + target + "') IS NOT NULL ALTER DATABASE [" + target + "] SET SINGLE_USER WITH ROLLBACK IMMEDIATE;");
        m.execute("RESTORE DATABASE [" + target + "] FROM DISK = @file WITH REPLACE" + sb + ";",
                params.toArray(new Database.Param[0]));
        m.execute("ALTER DATABASE [" + target + "] SET MULTI_USER;");

        // 復元した DB は元の DB の設定を引き継ぐ（AUTO_CLOSE ON の頃のバックアップなら ON のまま）ので、OFF にし直す
        m.execute("ALTER DATABASE [" + target + "] SET AUTO_CLOSE OFF;");
        if (!created.contains(target)) created.add(target);
    }
}
