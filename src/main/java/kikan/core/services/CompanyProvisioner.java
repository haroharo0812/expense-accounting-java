package kikan.core.services;

import kikan.core.data.AppPaths;
import kikan.core.data.AppSettings;
import kikan.core.data.ConnectionStrings;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.Company;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static kikan.core.data.Database.p;

/**
 * 会社のデータベースを作る。
 *
 * グループ会社は会社ごとに別のデータベースを使う。
 * m_company に行を足しただけでは中身が無いため、この処理で
 * 同じスキーマと初期マスタを作って、使える状態にする。
 *
 * もともと DbSetup (コンソール) の中だけにあったが、
 * 「画面から会社を足したのにデータベースが無い」という行き止まりができるので、
 * 画面からも同じ手順を呼べるようにここへ出した。
 * DbSetup もこのクラスを通す。手順が 2 つに分かれないようにするため。
 */
public final class CompanyProvisioner {

    /** スクリプトに書かれている既定のデータベース名。会社ごとの名前に差し替える。 */
    public static final String DefaultDatabaseName = "ExpenseAccountingDb";

    /** 会社のデータベースに流すスクリプト。この順に実行する。 */
    public static final String[] CompanyScripts = {
        "01_schema.sql", "02_master_seed.sql",
        "03_group_schema.sql", "04_industry_schema.sql", "05_extension_seed.sql",
        "06_notes_schema.sql",
        "07_layout_schema.sql",
        "08_eb_schema.sql",
        "09_dbstat_schema.sql",
        "10_spa_schema.sql",
        "11_opening_schema.sql",
        "12_demo_schema.sql",
    };

    private final String baseConnectionString;
    private final String scriptsDirectory;

    public CompanyProvisioner(AppSettings settings) {
        this(settings.connectionString, null);
    }

    public CompanyProvisioner(AppSettings settings, String scriptsDirectory) {
        this(settings.connectionString, scriptsDirectory);
    }

    public CompanyProvisioner(String baseConnectionString) {
        this(baseConnectionString, null);
    }

    /** 接続文字列を直接渡す形。DbSetup は --server で差し替えた値を使う。 */
    public CompanyProvisioner(String baseConnectionString, String scriptsDirectory) {
        this.baseConnectionString = baseConnectionString;
        this.scriptsDirectory = scriptsDirectory != null ? scriptsDirectory : findScriptsDirectory();
    }

    public String scriptsDirectory() {
        return scriptsDirectory;
    }

    /*================================================================
     * スクリプトの置き場所
     *==============================================================*/

    /**
     * db フォルダを、実行ファイルの位置から上へたどって探す。
     * 配布では実行ファイルの隣、開発中はプロジェクトの直下にある。
     */
    public static String findScriptsDirectory() {
        // Java 版では、実行フォルダで見つからなければ作業フォルダからもたどる
        // (テストや開発中は一時フォルダのクラスから動くことがあるため)
        for (var start : new Path[] { AppPaths.baseDirectory(), Path.of("") }) {
            var dir = start.toAbsolutePath();
            while (dir != null) {
                var candidate = dir.resolve("db");
                if (Files.isDirectory(candidate) && Files.exists(candidate.resolve("01_schema.sql")))
                    return candidate.toString();
                dir = dir.getParent();
            }
        }
        return AppPaths.baseDirectory().resolve("db").toString();
    }

    /** スクリプトが一式そろっているか。足りなければその名前を返す。 */
    public List<String> missingScripts() {
        return Arrays.stream(CompanyScripts)
                .filter(name -> !Files.exists(Path.of(scriptsDirectory, name)))
                .toList();
    }

    /*================================================================
     * 状態
     *==============================================================*/

    /** その会社のデータベースが、もう使える状態にあるか。 */
    public boolean isReady(Company company) {
        try {
            var db = new Database(connectionFor(company));
            if (db.testConnection() != null) return false;
            return Conv.toInt(db.scalar(
                    "SELECT COUNT(*) FROM sys.tables WHERE name = N'm_user';")) > 0;
        } catch (Exception ex) {
            return false;
        }
    }

    /*================================================================
     * 作成
     *==============================================================*/

    public void provision(Company company) {
        provision(company, false, null);
    }

    public void provision(Company company, boolean recreate) {
        provision(company, recreate, null);
    }

    /**
     * 会社のデータベースを作る。
     *
     * 既にテーブルがある場合は、recreate が true のときだけ作り直す。
     * 作り直すと<b>その会社の業務データは消える</b>ため、呼ぶ側で必ず確認を取ること。
     *
     * @param progress 進み具合の通知。画面に出すために使う。
     */
    public void provision(Company company, boolean recreate, Consumer<String> progress) {
        if (company.databaseName == null || company.databaseName.isBlank())
            throw new BusinessException("データベース名が設定されていません。");

        var missing = missingScripts();
        if (!missing.isEmpty()) {
            throw new BusinessException(
                    "データベースを作るスクリプトが見つかりません。\n" +
                    "探した場所 : " + scriptsDirectory + "\n" +
                    "足りないもの : " + String.join(" / ", missing));
        }

        if (!recreate && isReady(company)) {
            throw new BusinessException(
                    "データベース '" + company.databaseName + "' には、もうテーブルがあります。\n" +
                    "作り直すと、その会社の業務データは消えます。");
        }

        // スクリプトは master に繋いで流す (CREATE DATABASE を含むため)
        var master = connectionFor(company, "master");

        for (var name : CompanyScripts) {
            if (progress != null) progress.accept(name);
            runScriptFor(master, Path.of(scriptsDirectory, name), company.databaseName);
        }

        if (progress != null) progress.accept("会社コードの記録");
        var target = new Database(connectionFor(company));

        // 会社コードを、その会社のデータベース自身にも書いておく。
        // 画面がどの会社を開いているかを、接続先だけで判断できるようにするため。
        target.execute("""

                MERGE dbo.m_system_config AS t
                USING (SELECT @Key AS ConfigKey) AS s ON t.ConfigKey = s.ConfigKey
                WHEN MATCHED THEN UPDATE SET ConfigValue = @Value, UpdatedAt = SYSDATETIME()
                WHEN NOT MATCHED THEN INSERT (ConfigKey, ConfigValue, Description)
                     VALUES (@Key, @Value, N'この データベースが属する会社コード');""",
                p("@Key", "COMPANY_CODE"), p("@Value", company.companyCode));

        // 自社を指す取引先の行からはグループ会社の印を外す (内部取引の相手にはならない)
        target.execute(
                "UPDATE dbo.m_partner SET GroupCompanyCode = NULL WHERE GroupCompanyCode = @Code;",
                p("@Code", company.companyCode));

        if (progress != null) progress.accept("完了");
    }

    /*================================================================
     * 中身
     *==============================================================*/

    private String connectionFor(Company company) {
        return connectionFor(company, null);
    }

    private String connectionFor(Company company, String database) {
        return ConnectionStrings.forServer(baseConnectionString, company.serverName,
                database != null ? database : company.databaseName);
    }

    /**
     * スクリプトの中の既定のデータベース名を、その会社の名前へ差し替えてから流す。
     * 会社ごとに同じ形のデータベースを作るための仕組み。
     */
    private static void runScriptFor(String connectionString, Path path, String database) {
        String sql;
        try {
            sql = Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        if (sql.startsWith("﻿")) sql = sql.substring(1);
        if (!database.equals(DefaultDatabaseName))
            sql = sql.replace(DefaultDatabaseName, database);

        runSql(connectionString, sql, path.getFileName().toString());
    }

    private static final Pattern GoSplit = Pattern.compile("^\\s*GO\\s*$",
            Pattern.MULTILINE | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS);

    public static void runSql(String connectionString, String sql, String label) {
        runSql(connectionString, sql, label, null);
    }

    /** GO で区切って順に流す。JDBC も GO を知らないため、ここで割る。 */
    public static void runSql(String connectionString, String sql, String label, Consumer<String> message) {
        var batches = Arrays.stream(GoSplit.split(sql))
                .filter(b -> !b.isBlank())
                .toList();

        try (var con = new Database(connectionString).openRawConnection()) {
            var index = 0;
            for (var batch : batches) {
                index++;
                try (var cmd = con.createStatement()) {
                    cmd.setQueryTimeout(300);
                    boolean isResult = cmd.execute(batch);
                    // 後ろの文のエラーを取りこぼさないよう、結果をすべて読み進める (C# の ExecuteNonQuery と同じ)
                    while (true) {
                        if (isResult) {
                            try (var rs = cmd.getResultSet()) { while (rs.next()) { /* 読み捨て */ } }
                        } else if (cmd.getUpdateCount() == -1) {
                            break;
                        }
                        isResult = cmd.getMoreResults();
                    }
                    if (message != null) relayMessages(cmd, message);
                } catch (SQLException ex) {
                    var head = batch.strip();
                    if (head.length() > 200) head = head.substring(0, 200) + " ...";
                    throw new IllegalStateException(
                            label + " のバッチ " + index + " で失敗しました。\n" + ex.getMessage() + "\n--- SQL ---\n" + head, ex);
                }
            }
        } catch (SQLException ex) {
            throw new kikan.core.data.DbException(ex);
        }

        if (message != null) message.accept(batches.size() + " バッチを実行しました。");
    }

    /** PRINT などの情報メッセージ (C# の InfoMessage) を渡す。 */
    private static void relayMessages(Statement cmd, Consumer<String> message) throws SQLException {
        for (SQLWarning w = cmd.getWarnings(); w != null; w = w.getNextWarning()) {
            var text = w.getMessage();
            if (text != null && !text.isBlank()) message.accept(text);
        }
    }
}
