package kikan.core.services;

import com.microsoft.sqlserver.jdbc.ISQLServerBulkData;
import com.microsoft.sqlserver.jdbc.SQLServerBulkCopy;
import com.microsoft.sqlserver.jdbc.SQLServerBulkCopyOptions;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.BiSnapshot;
import kikan.core.models.BiSnapshotTable;
import kikan.core.models.BiTarget;
import kikan.core.models.Codes;
import kikan.core.models.User;

import java.sql.Connection;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import static kikan.core.data.Database.p;

/**
 * 分析用データのコピー。
 *
 * 集計を本番のデータベースで回すと、業務の入力と取り合いになる。
 * そこで、分析に要るテーブルとビューを別のインスタンス
 * (または同じインスタンスの別のデータベース) へ写してから集計する。
 *
 *   コピー先を設定から読む → 無ければデータベースを作る
 *     → 対象ごとに、テーブルを作り直して SqlBulkCopy で流し込む
 *     → 何をいつ何行写したかを記録する
 *
 * コピー先は「作り直してよい」前提で扱う。書き戻しはしない。
 */
public final class BiExportService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    /** 接続確認の結果 (C# のタプル (bool Ok, string Message))。 */
    public record TestResult(boolean ok, String message) { }

    public BiExportService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /*================================================================
     * 設定
     *==============================================================*/

    public BiTarget loadTarget() {
        var c = master.loadConfig();

        java.util.function.BiFunction<String, String, String> get = (key, fallback) -> {
            var v = c.get(key);
            return v != null && !v.isBlank() ? v.strip() : fallback;
        };

        var tables = Arrays.stream(get.apply(Codes.CfgBiTargetTables, "").split(","))
                .map(String::strip).filter(s -> !s.isEmpty())
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));

        var t = new BiTarget();
        t.server = get.apply(Codes.CfgBiTargetServer, ".\\SQLEXPRESS");
        t.database = get.apply(Codes.CfgBiTargetDatabase, "ExpenseAccountingBiDb");
        t.auth = get.apply(Codes.CfgBiTargetAuth, "INTEGRATED");
        t.userId = c.get(Codes.CfgBiTargetUser);
        t.password = c.get(Codes.CfgBiTargetPassword);
        t.tables = tables;
        return t;
    }

    /** コピー先につながるかを確かめる。画面の「接続を確認」で使う。 */
    public TestResult testConnection(BiTarget target) {
        try {
            // データベースがまだ無くても確かめられるよう master へつなぐ
            try (var con = new Database(target.connectionString("master")).openRawConnection();
                 var st = con.createStatement();
                 var rs = st.executeQuery("SELECT @@VERSION;")) {
                var version = rs.next() ? Conv.asString(rs.getObject(1)) : "";
                if (version == null) version = "";
                var firstLine = version.split("\n")[0].strip();

                var exists = databaseExists(con, target.database);

                return new TestResult(true, "接続できました。\n" + firstLine + "\n\nコピー先のデータベース : "
                        + (exists ? "既にあります" : "まだありません (コピー時に作成します)"));
            }
        } catch (Exception ex) {
            return new TestResult(false, "接続できませんでした。\n\n" + ex.getMessage());
        }
    }

    private static boolean databaseExists(Connection masterConnection, String database) throws SQLException {
        try (var cmd = masterConnection.prepareStatement("SELECT COUNT(*) FROM sys.databases WHERE name = ?;")) {
            cmd.setNString(1, database);
            try (var rs = cmd.executeQuery()) {
                rs.next();
                return rs.getInt(1) > 0;
            }
        }
    }

    /*================================================================
     * コピー
     *==============================================================*/

    public BiSnapshot export(User actor, BiTarget target, Integer fiscalYear) {
        return export(actor, target, fiscalYear, null);
    }

    /**
     * 設定した対象をコピー先へ写す。
     * 会計年度を指定すると、年度の列を持つ対象だけその年度に絞る。
     */
    public BiSnapshot export(User actor, BiTarget target, Integer fiscalYear, Consumer<String> progress) {
        requirePermission(actor);

        if (target.tables.isEmpty())
            throw new BusinessException("コピーする対象が設定されていません。システム設定の BI_TARGET_TABLES を確認してください。");

        if (target.database.equalsIgnoreCase(currentDatabaseName()) && isSameServer(target.server)) {
            throw new BusinessException("コピー先が業務用のデータベースと同じです。別のデータベースを指定してください。");
        }

        var snapshotId = Conv.toInt(db.scalar("""

                INSERT INTO dbo.t_bi_snapshot (TargetServer, TargetDatabase, FiscalYear, CreatedByUserId)
                OUTPUT INSERTED.SnapshotId
                VALUES (@Server, @Db, @Year, @User);""",
                p("@Server", target.server), p("@Db", target.database),
                p("@Year", fiscalYear), p("@User", actor.userId)));

        long totalRows = 0;
        var tableCount = 0;

        try {
            if (progress != null) progress.accept("コピー先のデータベースを確認しています ...");
            ensureDatabase(target);

            try (var dest = new Database(target.connectionString()).openRawConnection()) {
                for (var name : target.tables) {
                    if (progress != null) progress.accept(name + " をコピーしています ...");

                    var started = System.nanoTime();
                    try {
                        var rows = copyOne(dest, name, fiscalYear);
                        var elapsed = (int) ((System.nanoTime() - started) / 1_000_000);

                        recordTable(snapshotId, name, rows, elapsed, null);
                        totalRows += rows;
                        tableCount++;
                    } catch (Exception ex) {
                        // 1 つ失敗しても残りは続ける。何が落ちたかは記録に残す
                        recordTable(snapshotId, name, 0, (int) ((System.nanoTime() - started) / 1_000_000), messageOf(ex));
                    }
                }
            }

            var failed = Conv.toInt(db.scalar(
                    "SELECT COUNT(*) FROM dbo.t_bi_snapshot_table WHERE SnapshotId = @Id AND ErrorMessage IS NOT NULL;",
                    p("@Id", snapshotId)));

            finish(snapshotId, failed == 0 ? Codes.SnapSuccess : Codes.SnapFailed, tableCount, totalRows,
                    failed == 0 ? null : failed + " 件の対象でエラーが発生しました。");

            audit.log(actor, "BI_EXPORT", "BI", String.valueOf(snapshotId),
                    target.server + "/" + target.database + " " + tableCount + "件 " + Fmt.n0(totalRows) + "行");
        } catch (Exception ex) {
            finish(snapshotId, Codes.SnapFailed, tableCount, totalRows, messageOf(ex));
            throw new BusinessException("コピーに失敗しました。\n\n" + messageOf(ex));
        }

        return getSnapshot(snapshotId);
    }

    private static String messageOf(Exception ex) {
        return ex.getMessage() == null ? ex.toString() : ex.getMessage();
    }

    /** コピー先のデータベースが無ければ作る。 */
    private static void ensureDatabase(BiTarget target) throws SQLException {
        try (var con = new Database(target.connectionString("master")).openRawConnection()) {
            if (databaseExists(con, target.database)) return;

            // データベース名は識別子なのでパラメータにできない。角かっこで囲み、閉じかっこをエスケープする
            var safe = target.database.replace("]", "]]");
            try (var cmd = con.createStatement()) {
                cmd.executeUpdate("CREATE DATABASE [" + safe + "];");

                // SQL Server Express は新しい DB を AUTO_CLOSE ON で作るので、作った直後に OFF にする（使うたびに開き直して遅くなるのを防ぐ）
                cmd.executeUpdate("ALTER DATABASE [" + safe + "] SET AUTO_CLOSE OFF;");
            }
        }
    }

    /*--- C# の DataTable の代わり : 読み込んだ列と行 ---*/

    /** 列の .NET での型 (C# の DataColumn.DataType にあたる)。 */
    private enum Kind { STRING, DECIMAL, INT, LONG, SHORT, BYTE, BOOL, DATETIME, GUID, DOUBLE, BYTES, OTHER }

    private record Column(String name, Kind kind, int maxLength) { }

    private static final class Table {
        final List<Column> columns = new ArrayList<>();
        final List<Object[]> rows = new ArrayList<>();
    }

    private static Kind kindOf(ResultSetMetaData md, int i) throws SQLException {
        var typeName = md.getColumnTypeName(i) == null ? "" : md.getColumnTypeName(i).toLowerCase();
        if (typeName.equals("uniqueidentifier")) return Kind.GUID;
        if (typeName.equals("sql_variant") || typeName.equals("datetimeoffset") || typeName.equals("time")
                || typeName.equals("xml") || typeName.equals("real")) return Kind.OTHER;
        return switch (md.getColumnType(i)) {
            case Types.CHAR, Types.VARCHAR, Types.NCHAR, Types.NVARCHAR, Types.LONGVARCHAR, Types.LONGNVARCHAR,
                 Types.CLOB, Types.NCLOB -> Kind.STRING;
            case Types.DECIMAL, Types.NUMERIC -> Kind.DECIMAL;
            case Types.INTEGER -> Kind.INT;
            case Types.BIGINT -> Kind.LONG;
            case Types.SMALLINT -> Kind.SHORT;
            case Types.TINYINT -> Kind.BYTE;
            case Types.BIT, Types.BOOLEAN -> Kind.BOOL;
            case Types.DATE, Types.TIMESTAMP -> Kind.DATETIME;
            case Types.DOUBLE, Types.FLOAT -> Kind.DOUBLE;
            case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> Kind.BYTES;
            default -> typeName.equals("money") || typeName.equals("smallmoney") ? Kind.DECIMAL
                    : typeName.startsWith("datetime") || typeName.equals("smalldatetime") ? Kind.DATETIME
                    : Kind.OTHER;
        };
    }

    private static Object readValue(java.sql.ResultSet rs, int i, Kind kind) throws SQLException {
        var v = switch (kind) {
            case DATETIME -> rs.getTimestamp(i);
            case BYTES -> rs.getBytes(i);
            case GUID, OTHER, STRING -> rs.getString(i);
            case DECIMAL -> rs.getBigDecimal(i);
            default -> rs.getObject(i);
        };
        return rs.wasNull() ? null : v;
    }

    /**
     * 対象を 1 つコピーする。
     * コピー先は毎回作り直すので、業務側で列が増えても写した先に持ち越さない。
     */
    private long copyOne(Connection dest, String sourceName, Integer fiscalYear) throws SQLException {
        if (!isSafeName(sourceName))
            throw new BusinessException("コピー対象の名前が不正です : " + sourceName);

        // 対象が業務側に実在するか (テーブルでもビューでもよい)
        var exists = Conv.toInt(db.scalar("""

                SELECT COUNT(*) FROM sys.objects
                WHERE name = @Name AND type IN ('U', 'V') AND SCHEMA_NAME(schema_id) = 'dbo';""",
                p("@Name", sourceName)));

        if (exists == 0)
            throw new BusinessException(sourceName + " は業務側に存在しません。");

        var hasYear = Conv.toInt(db.scalar("""

                SELECT COUNT(*) FROM sys.columns
                WHERE object_id = OBJECT_ID('dbo.' + @Name) AND name = 'FiscalYear';""",
                p("@Name", sourceName))) > 0;

        var where = fiscalYear != null && hasYear ? " WHERE FiscalYear = ?" : "";

        var table = new Table();
        try (var con = db.openConnection();
             var cmd = con.connection().prepareStatement("SELECT * FROM dbo.[" + sourceName + "]" + where + ";")) {
            if (!where.isEmpty()) cmd.setInt(1, fiscalYear);
            cmd.setQueryTimeout(300);

            try (var reader = cmd.executeQuery()) {
                var md = reader.getMetaData();
                int n = md.getColumnCount();
                for (int i = 1; i <= n; i++) {
                    var kind = kindOf(md, i);
                    // C# の DataTable.Load と同じく、文字列の列は長さを持つ (MAX は大きな値になる)
                    table.columns.add(new Column(md.getColumnLabel(i), kind, kind == Kind.STRING ? md.getPrecision(i) : -1));
                }
                while (reader.next()) {
                    var row = new Object[n];
                    for (int i = 1; i <= n; i++) row[i - 1] = readValue(reader, i, table.columns.get(i - 1).kind());
                    table.rows.add(row);
                }
            }
        }

        // コピー先を作り直す
        try (var drop = dest.createStatement()) {
            drop.executeUpdate("IF OBJECT_ID(N'dbo.[" + sourceName + "]', 'U') IS NOT NULL DROP TABLE dbo.[" + sourceName + "];");
        }

        try (var create = dest.createStatement()) {
            create.executeUpdate(buildCreateTable(sourceName, table));
        }

        if (table.rows.isEmpty()) return 0;

        try (var bulk = new SQLServerBulkCopy(dest)) {
            var options = new SQLServerBulkCopyOptions();
            options.setBatchSize(5000);
            options.setBulkCopyTimeout(300);
            bulk.setBulkCopyOptions(options);
            bulk.setDestinationTableName("dbo.[" + sourceName + "]");

            for (var c : table.columns)
                bulk.addColumnMapping(c.name(), c.name());

            bulk.writeToServer(new BulkData(table));
        }
        return table.rows.size();
    }

    /** 読み込んだ行を SQLServerBulkCopy へ渡す (C# の WriteToServer(DataTable))。 */
    private static final class BulkData implements ISQLServerBulkData {
        private final Table table;
        private int index = -1;

        BulkData(Table table) {
            this.table = table;
        }

        @Override
        public Set<Integer> getColumnOrdinals() {
            var s = new LinkedHashSet<Integer>();
            for (int i = 1; i <= table.columns.size(); i++) s.add(i);
            return s;
        }

        @Override
        public String getColumnName(int column) {
            return table.columns.get(column - 1).name();
        }

        @Override
        public int getColumnType(int column) {
            return switch (table.columns.get(column - 1).kind()) {
                case STRING, GUID, OTHER -> Types.NVARCHAR;
                case DECIMAL -> Types.DECIMAL;
                case INT -> Types.INTEGER;
                case LONG -> Types.BIGINT;
                case SHORT -> Types.SMALLINT;
                case BYTE -> Types.TINYINT;
                case BOOL -> Types.BIT;
                case DATETIME -> Types.TIMESTAMP;
                case DOUBLE -> Types.DOUBLE;
                case BYTES -> Types.VARBINARY;
            };
        }

        @Override
        public int getPrecision(int column) {
            var c = table.columns.get(column - 1);
            return switch (c.kind()) {
                case STRING -> c.maxLength() > 0 && c.maxLength() <= 4000 ? c.maxLength() : Integer.MAX_VALUE;
                case GUID -> 36;
                case OTHER, BYTES -> Integer.MAX_VALUE;
                case DECIMAL -> 18;
                case DATETIME -> 27;
                default -> 0;
            };
        }

        @Override
        public int getScale(int column) {
            return switch (table.columns.get(column - 1).kind()) {
                case DECIMAL -> 4;
                case DATETIME -> 7;
                default -> 0;
            };
        }

        @Override
        public Object[] getRowData() {
            return table.rows.get(index);
        }

        @Override
        public boolean next() {
            index++;
            return index < table.rows.size();
        }
    }

    /** 読み込んだ内容から、コピー先のテーブル定義を組み立てる。 */
    private static String buildCreateTable(String tableName, Table table) {
        var columns = table.columns.stream()
                .map(c -> "    [" + c.name().replace("]", "]]") + "] " + sqlTypeOf(c) + " NULL")
                .toList();

        return "CREATE TABLE dbo.[" + tableName + "] (\n" + String.join(",\n", columns) + "\n);";
    }

    /** .NET の型から、コピー先で使う SQL Server の型を決める。 */
    private static String sqlTypeOf(Column c) {
        return switch (c.kind()) {
            case STRING -> c.maxLength() > 0 && c.maxLength() <= 4000 ? "NVARCHAR(" + c.maxLength() + ")" : "NVARCHAR(MAX)";
            case DECIMAL -> "DECIMAL(18,4)";
            case INT -> "INT";
            case LONG -> "BIGINT";
            case SHORT -> "SMALLINT";
            case BYTE -> "TINYINT";
            case BOOL -> "BIT";
            case DATETIME -> "DATETIME2(0)";
            case GUID -> "UNIQUEIDENTIFIER";
            case DOUBLE -> "FLOAT";
            case BYTES -> "VARBINARY(MAX)";
            case OTHER -> "NVARCHAR(MAX)";
        };
    }

    /** 対象名に使えるのは英数字とアンダースコアだけ。SQL を組み立てる前に弾く。 */
    private static boolean isSafeName(String name) {
        return name.length() > 0 && name.length() <= 128
                && name.chars().allMatch(ch -> Character.isLetterOrDigit(ch) || ch == '_');
    }

    private void recordTable(int snapshotId, String name, long rows, int elapsedMs, String error) {
        db.execute("""

                INSERT INTO dbo.t_bi_snapshot_table (SnapshotId, TableName, RowCountCopied, ElapsedMs, ErrorMessage)
                VALUES (@Id, @Name, @Rows, @Ms, @Error);""",
                p("@Id", snapshotId), p("@Name", name), p("@Rows", rows), p("@Ms", elapsedMs),
                p("@Error", error == null ? null : truncate(error, 1000)));
    }

    private void finish(int snapshotId, String status, int tableCount, long rows, String error) {
        db.execute("""

                UPDATE dbo.t_bi_snapshot
                SET FinishedAt = SYSDATETIME(), Status = @Status, TableCount = @Tables,
                    RowCountTotal = @Rows, ErrorMessage = @Error
                WHERE SnapshotId = @Id;""",
                p("@Id", snapshotId), p("@Status", status), p("@Tables", tableCount),
                p("@Rows", rows), p("@Error", error == null ? null : truncate(error, 1000)));
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private String currentDatabaseName() {
        var v = Conv.asString(db.scalar("SELECT DB_NAME();"));
        return v == null ? "" : v;
    }

    /** コピー先が業務用と同じサーバーかどうか (書式の揺れを吸収する)。 */
    private boolean isSameServer(String server) {
        var current = Conv.asString(db.scalar("SELECT @@SERVERNAME;"));
        if (current == null) current = "";

        return normalize(current).equals(normalize(server));
    }

    private static String normalize(String s) {
        var machine = machineName();
        return s.replace(".", machine)
                .replaceAll("(?i)\\(local\\)", java.util.regex.Matcher.quoteReplacement(machine))
                .strip().toUpperCase(java.util.Locale.ROOT);
    }

    /** C# の Environment.MachineName。 */
    private static String machineName() {
        var n = System.getenv("COMPUTERNAME");
        if (n != null && !n.isBlank()) return n;
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (Exception ex) {
            return "";
        }
    }

    /*================================================================
     * 実行履歴
     *==============================================================*/

    public List<BiSnapshot> listSnapshots() {
        return listSnapshots(50);
    }

    public List<BiSnapshot> listSnapshots(int limit) {
        return db.query("""

                SELECT TOP %d
                       s.SnapshotId, s.StartedAt, s.FinishedAt, s.TargetServer, s.TargetDatabase,
                       s.FiscalYear, s.TableCount, s.RowCountTotal, s.Status, s.ErrorMessage,
                       s.CreatedByUserId, u.UserName AS CreatedByName
                FROM dbo.t_bi_snapshot s
                INNER JOIN dbo.m_user u ON u.UserId = s.CreatedByUserId
                ORDER BY s.SnapshotId DESC;""".formatted(Math.clamp(limit, 1, 500)), BiExportService::mapSnapshot);
    }

    public BiSnapshot getSnapshot(int snapshotId) {
        var s = db.queryFirst("""

                SELECT s.SnapshotId, s.StartedAt, s.FinishedAt, s.TargetServer, s.TargetDatabase,
                       s.FiscalYear, s.TableCount, s.RowCountTotal, s.Status, s.ErrorMessage,
                       s.CreatedByUserId, u.UserName AS CreatedByName
                FROM dbo.t_bi_snapshot s
                INNER JOIN dbo.m_user u ON u.UserId = s.CreatedByUserId
                WHERE s.SnapshotId = @Id;""", BiExportService::mapSnapshot, p("@Id", snapshotId));

        if (s == null) return null;

        s.tables = db.query("""

                SELECT SnapshotTableId, SnapshotId, TableName, RowCountCopied, ElapsedMs, ErrorMessage
                FROM dbo.t_bi_snapshot_table
                WHERE SnapshotId = @Id
                ORDER BY SnapshotTableId;""",
                r -> {
                    var t = new BiSnapshotTable();
                    t.snapshotTableId = r.getInt("SnapshotTableId");
                    t.snapshotId = r.getInt("SnapshotId");
                    t.tableName = r.getString("TableName");
                    t.rowCountCopied = r.getLong("RowCountCopied");
                    t.elapsedMs = r.getInt("ElapsedMs");
                    t.errorMessage = r.getStringOrNull("ErrorMessage");
                    return t;
                }, p("@Id", snapshotId));

        return s;
    }

    private static BiSnapshot mapSnapshot(kikan.core.data.Row r) throws SQLException {
        var s = new BiSnapshot();
        s.snapshotId = r.getInt("SnapshotId");
        s.startedAt = r.getDateTime("StartedAt");
        s.finishedAt = r.getDateTimeOrNull("FinishedAt");
        s.targetServer = r.getString("TargetServer");
        s.targetDatabase = r.getString("TargetDatabase");
        s.fiscalYear = r.getIntOrNull("FiscalYear");
        s.tableCount = r.getInt("TableCount");
        s.rowCountTotal = r.getLong("RowCountTotal");
        s.status = r.getString("Status");
        s.errorMessage = r.getStringOrNull("ErrorMessage");
        s.createdByUserId = r.getInt("CreatedByUserId");
        s.createdByName = r.getStringOrNull("CreatedByName");
        return s;
    }

    /** コピーは経理・システム管理者だけが実行できる。 */
    public static void requirePermission(User actor) {
        if (canRun(actor)) return;

        throw new BusinessException("分析用データのコピーは経理・システム管理者だけが実行できます。");
    }

    public static boolean canRun(User actor) {
        return Codes.RoleAccounting.equals(actor.roleCode) || Codes.RoleAdmin.equals(actor.roleCode);
    }
}
