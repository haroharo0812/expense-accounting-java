package kikan.core.services;

import kikan.core.data.AppSettings;
import kikan.core.data.ConnectionStrings;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.Company;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 会社のデータベースを作る仕組みの検証 (C# 版 CompanyProvisionTests.cs の 3 クラスをまとめたもの)。
 *
 * 会社を足したあとにデータベースを作れないと、
 * 登録はできたのに使えない、という行き止まりになる。
 * ここではスクリプトの揃いと書き方、登録済みの会社の状態を確かめ、
 * 使い捨てのデータベース (ExpenseAccountingDb_JavaProvTest) を実際に作って消す。
 */
class CompanyProvisionTest {

    private static String scripts() {
        return CompanyProvisioner.findScriptsDirectory();
    }

    private static String read(String name) throws IOException {
        var s = Files.readString(Path.of(scripts(), name), StandardCharsets.UTF_8);
        return s.startsWith("﻿") ? s.substring(1) : s;
    }

    /*================================================================
     * CompanyProvisionTests
     *==============================================================*/

    @Test
    void 会社ごとに流すスクリプトが_全部そろっている() {
        var provisioner = new CompanyProvisioner("Server=.;", scripts());

        assertTrue(provisioner.missingScripts().isEmpty());
        assertEquals(12, CompanyProvisioner.CompanyScripts.length);
    }

    @Test
    void スクリプトは_番号の順に並んでいる() {
        // 01 → 02 → … の順に流す前提で書かれている。
        // 並びが崩れると、まだ無いテーブルを参照して落ちる。
        var names = CompanyProvisioner.CompanyScripts;
        var sorted = names.clone();
        Arrays.sort(sorted);
        assertArrayEquals(sorted, names);
    }

    /**
     * 会社ごとのスクリプトは、初期化ツールが master に繋いだまま流す。
     * 先頭で自分のデータベースへ切り替えないと、master に対して実行されてしまう。
     */
    @Test
    void 会社ごとのスクリプトは_自分のデータベースへ切り替えている() throws IOException {
        var missing = new ArrayList<String>();

        for (var name : CompanyProvisioner.CompanyScripts) {
            var path = Path.of(scripts(), name);
            if (!Files.exists(path)) continue;

            var hasUse = read(name).lines().anyMatch(l -> l.stripLeading().toUpperCase()
                    .startsWith(("USE [" + CompanyProvisioner.DefaultDatabaseName + "]").toUpperCase()));

            if (!hasUse) missing.add(name);
        }

        assertTrue(missing.isEmpty(), "USE でデータベースを切り替えていないスクリプト : " + String.join(", ", missing));
    }

    @Test
    void 既定のデータベース名は_スクリプトが使っている名前と同じ() throws IOException {
        // スクリプト中のこの名前を、会社ごとの名前へ置き換えて流す。
        // 食い違うと置換が効かず、全社が同じデータベースを指してしまう。
        var schema = Path.of(scripts(), "01_schema.sql");
        assumeTrue(Files.exists(schema), "01_schema.sql が見つからないためスキップします。");

        assertTrue(read("01_schema.sql").contains("USE [" + CompanyProvisioner.DefaultDatabaseName + "]"));
    }

    @Test
    void スクリプトの置き場所が_見つかる() {
        assertTrue(Files.isDirectory(Path.of(scripts())), "db フォルダが見つかりません : " + scripts());
        assertTrue(Files.exists(Path.of(scripts(), "00_control.sql")));
    }

    @Test
    void Java版の中のdbフォルダを使っている() {
        // (Java 版で追加) C# のリポジトリではなく、Java 版のプロジェクト直下の db を見つける
        var dir = Path.of(scripts()).toAbsolutePath();
        assertTrue(Files.exists(dir.getParent().resolve("pom.xml")), "Java 版の db フォルダではありません : " + dir);
    }

    /*================================================================
     * CompanyProvisionDatabaseTests (登録済みの会社を読むだけ)
     *==============================================================*/

    private static boolean controlAvailable(AppSettings settings) {
        return new Database(settings.controlConnectionString()).testConnection() == null;
    }

    @Test
    void 使う会社は_すべてデータベースが作られている() {
        var settings = AppSettings.load();
        assumeTrue(controlAvailable(settings), "統制データベースに接続できないためスキップします。");

        var companies = new CompanyService(settings).listCompanies();
        assumeTrue(!companies.isEmpty(), "会社が登録されていないためスキップします。");

        var provisioner = new CompanyProvisioner(settings);

        var notReady = companies.stream()
                .filter(c -> !provisioner.isReady(c))
                .map(c -> c.companyCode + " (" + c.databaseName + ")")
                .toList();

        assertTrue(notReady.isEmpty(), "データベースがまだ無い会社があります : " + String.join(", ", notReady));
    }

    @Test
    void 会社のデータベースは_自分の会社コードを持っている() {
        var settings = AppSettings.load();
        assumeTrue(controlAvailable(settings), "統制データベースに接続できないためスキップします。");

        var service = new CompanyService(settings);
        var provisioner = new CompanyProvisioner(settings);

        for (var c : service.listCompanies().stream().filter(provisioner::isReady).toList()) {
            var code = service.databaseFor(c).scalar(
                    "SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = N'COMPANY_CODE';");

            assertEquals(c.companyCode, code instanceof String s ? s : null);
        }
    }

    @Test
    void 会社ごとに_別のデータベースを使っている() {
        var settings = AppSettings.load();
        assumeTrue(controlAvailable(settings), "統制データベースに接続できないためスキップします。");

        var names = new CompanyService(settings)
                .listCompanies(false).stream()
                .map(c -> (c.serverName == null ? "" : c.serverName) + "/" + c.databaseName)
                .toList();

        // 2 社が同じデータベースを指すと、データが混ざる
        var distinct = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        distinct.addAll(names);
        assertEquals(names.size(), distinct.size());
    }

    @Test
    void 接続を確かめると_無いデータベースはそう言う() {
        // (Java 版で追加) CompanyService.testCompany の説明文
        var settings = AppSettings.load();
        assumeTrue(controlAvailable(settings), "統制データベースに接続できないためスキップします。");

        var c = new Company();
        c.companyCode = "ZZ";
        c.databaseName = "ExpenseAccountingDb_JavaNoSuchDb";
        assertEquals("データベース 'ExpenseAccountingDb_JavaNoSuchDb' がまだありません。 [データベースを作成] で作成してください。",
                new CompanyService(settings).testCompany(c));
        assertTrue(new CompanyService(settings).groupName().length() > 0);
    }

    /*================================================================
     * 実際に作る (使い捨てのデータベース)
     *==============================================================*/

    private static final String ProvDb = "ExpenseAccountingDb_JavaProvTest";

    private static void dropProvDb(AppSettings settings) {
        Database.clearAllPools();
        var master = new Database(ConnectionStrings.withDatabase(settings.connectionString, "master"));
        master.execute("""
                IF DB_ID(N'ExpenseAccountingDb_JavaProvTest') IS NOT NULL
                BEGIN
                    ALTER DATABASE ExpenseAccountingDb_JavaProvTest SET SINGLE_USER WITH ROLLBACK IMMEDIATE;
                    DROP DATABASE ExpenseAccountingDb_JavaProvTest;
                END""");
    }

    @Test
    void 会社のデータベースを作って_会社コードを記録できる() {
        var settings = AppSettings.load();
        var masterDb = new Database(ConnectionStrings.withDatabase(settings.connectionString, "master"));
        assumeTrue(masterDb.testConnection() == null, "SQL Server に接続できないためスキップします。");

        var company = new Company();
        company.companyCode = "JPT";
        company.companyName = "Java 移植テスト";
        company.databaseName = ProvDb;

        var provisioner = new CompanyProvisioner(settings);
        dropProvDb(settings);
        try {
            assertFalse(provisioner.isReady(company));

            var steps = new ArrayList<String>();
            provisioner.provision(company, false, steps::add);

            var expected = new ArrayList<>(List.of(CompanyProvisioner.CompanyScripts));
            expected.add("会社コードの記録");
            expected.add("完了");
            assertEquals(expected, steps);

            assertTrue(provisioner.isReady(company));
            var target = new Database(ConnectionStrings.withDatabase(settings.connectionString, ProvDb));
            assertEquals("JPT", target.scalar("SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = N'COMPANY_CODE';"));
            assertTrue(Conv.toInt(target.scalar("SELECT COUNT(*) FROM dbo.m_account;")) > 0);
            assertTrue(Conv.toInt(target.scalar("SELECT COUNT(*) FROM dbo.m_feature;")) > 0);

            // もうテーブルがあるときは、作り直しの指定が無ければ断る
            var ex = assertThrows(BusinessException.class, () -> provisioner.provision(company));
            assertEquals("データベース '" + ProvDb + "' には、もうテーブルがあります。\n作り直すと、その会社の業務データは消えます。",
                    ex.getMessage());
        } finally {
            dropProvDb(settings);
        }
    }

    @Test
    void バッチが失敗すると_ファイル名と番号を添えて知らせる() {
        var settings = AppSettings.load();
        var cs = ConnectionStrings.withDatabase(settings.connectionString, "tempdb");
        assumeTrue(new Database(cs).testConnection() == null, "SQL Server に接続できないためスキップします。");

        var messages = new ArrayList<String>();
        CompanyProvisioner.runSql(cs, "PRINT N'one'\nGO\n  go  \nSELECT 1;\nGO", "ok.sql", messages::add);
        assertTrue(messages.contains("one"), messages.toString());
        assertEquals("2 バッチを実行しました。", messages.get(messages.size() - 1));

        var ex = assertThrows(IllegalStateException.class,
                () -> CompanyProvisioner.runSql(cs, "SELECT 1;\nGO\nSELECT 1;\nSELECT * FROM dbo.no_such_table_xyz;", "bad.sql"));
        assertTrue(ex.getMessage().startsWith("bad.sql のバッチ 2 で失敗しました。\n"), ex.getMessage());
        assertTrue(ex.getMessage().contains("--- SQL ---\nSELECT 1;"), ex.getMessage());
    }

    /*================================================================
     * SchemaNameTests
     *==============================================================*/

    private record NameAt(String file, String name) { }

    /** スクリプトに出てくる制約・索引の名前を、ファイルごとに拾う。 */
    private static List<NameAt> collectNames() throws IOException {
        var pattern = Pattern.compile("\\b(?:CONSTRAINT|INDEX)\\s+((?:DF|CK|FK|PK|UQ|IX)_[A-Za-z0-9_]+)", Pattern.CASE_INSENSITIVE);

        var found = new ArrayList<NameAt>();
        for (var name : CompanyProvisioner.CompanyScripts) {
            if (!Files.exists(Path.of(scripts(), name))) continue;
            var m = pattern.matcher(read(name));
            while (m.find()) found.add(new NameAt(name, m.group(1)));
        }
        return found;
    }

    /** 先に DROP CONSTRAINT してから作り直している名前を拾う。 */
    private static Set<String> collectRedefined() throws IOException {
        var pattern = Pattern.compile("DROP\\s+CONSTRAINT\\s+((?:DF|CK|FK|PK|UQ|IX)_[A-Za-z0-9_]+)", Pattern.CASE_INSENSITIVE);

        var found = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (var name : CompanyProvisioner.CompanyScripts) {
            if (!Files.exists(Path.of(scripts(), name))) continue;
            var m = pattern.matcher(read(name));
            while (m.find()) found.add(m.group(1));
        }
        return found;
    }

    @Test
    void 制約と索引の名前は_データベース全体で重ならない() throws IOException {
        var redefined = collectRedefined();

        Map<String, Set<String>> filesByName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (var x : collectNames()) {
            if (redefined.contains(x.name())) continue;
            filesByName.computeIfAbsent(x.name(), k -> new LinkedHashSet<>()).add(x.file());
        }
        var duplicated = filesByName.entrySet().stream()
                .filter(e -> e.getValue().size() > 1)
                .map(e -> e.getKey() + " (" + String.join(" と ", e.getValue()) + ")")
                .toList();

        assertTrue(duplicated.isEmpty(), "別のスクリプトと名前がぶつかっています : " + String.join(" / ", duplicated));
    }

    @Test
    void 作り直す制約は_先に消してから足している() throws IOException {
        var names = collectNames();
        for (var name : collectRedefined()) {
            var files = names.stream().filter(x -> x.name().equals(name)).map(NameAt::file).distinct().toList();
            assertFalse(files.isEmpty(), name + " を消しているのに、作り直していません");
        }
    }

    @Test
    void フィルター付きの索引があるスクリプトは_QUOTED_IDENTIFIERを明示している() throws IOException {
        var missing = new ArrayList<String>();
        var unique = Pattern.compile("CREATE\\s+UNIQUE\\s+INDEX[^;]*?;", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        var where = Pattern.compile("WHERE", Pattern.CASE_INSENSITIVE);

        for (var name : CompanyProvisioner.CompanyScripts) {
            if (!Files.exists(Path.of(scripts(), name))) continue;
            var text = read(name);

            var hasFiltered = unique.matcher(text).results().anyMatch(m -> where.matcher(m.group()).find());

            if (hasFiltered && !text.toUpperCase().contains("SET QUOTED_IDENTIFIER ON"))
                missing.add(name);
        }

        assertTrue(missing.isEmpty(), "SET QUOTED_IDENTIFIER ON が要るスクリプト : " + String.join(", ", missing));
    }
}
