package kikan.core.data;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * JDBC の薄いラッパー (C# 版 Database クラスと同じ使い方)。
 *
 * パラメータ化クエリのみを提供し、文字列連結による SQL 組み立ては行わない。
 * SQL は C# 版と同じ「@名前」のパラメータで書ける。実行直前に「?」へ置き換えて位置で渡す。
 * 渡したパラメータに無い @名前 (DECLARE した変数や @@ROWCOUNT) はそのまま残す。
 *
 * C# の SqlClient は接続をプールするので、同じ動きになるよう HikariCP で接続を使い回す。
 */
public final class Database {

    /** SQL に渡すパラメータ (C# の ("@Name", value) にあたる)。 */
    public record Param(String name, Object value) { }

    /** パラメータを作る。{@code p("@Id", id)} */
    public static Param p(String name, Object value) {
        return new Param(name, value);
    }

    /** 1 行を 1 つの値に写す関数。 */
    @FunctionalInterface
    public interface RowMapper<T> {
        T map(Row r) throws SQLException;
    }

    public static final int COMMAND_TIMEOUT_SECONDS = 120;

    private static final Map<String, HikariDataSource> POOLS = new ConcurrentHashMap<>();

    private final String connectionString;
    private final String jdbcUrl;

    public Database(String connectionString) {
        if (connectionString == null) throw new IllegalArgumentException("connectionString");
        this.connectionString = connectionString;
        this.jdbcUrl = ConnectionStrings.toJdbcUrl(connectionString);
    }

    public String connectionString() {
        return connectionString;
    }

    public String jdbcUrl() {
        return jdbcUrl;
    }

    private HikariDataSource pool() {
        return POOLS.computeIfAbsent(jdbcUrl, url -> {
            var cfg = new HikariConfig();
            cfg.setJdbcUrl(url);
            cfg.setMaximumPoolSize(16);
            cfg.setMinimumIdle(0);
            cfg.setIdleTimeout(60_000);
            cfg.setConnectionTimeout(30_000);
            cfg.setInitializationFailTimeout(-1);
            cfg.setPoolName("kikan-" + POOLS.size());
            return new HikariDataSource(cfg);
        });
    }

    /**
     * プールしている接続をすべて閉じる (C# の SqlConnection.ClearAllPools)。
     * データベースを削除・作り直す前に呼ぶ。開いたままの接続があると DROP DATABASE が失敗するため。
     */
    public static void clearAllPools() {
        for (var key : new ArrayList<>(POOLS.keySet())) {
            var ds = POOLS.remove(key);
            if (ds != null) ds.close();
        }
    }

    /** この接続文字列のプールだけを閉じる (C# の SqlConnection.ClearPool)。 */
    public void clearPool() {
        var ds = POOLS.remove(jdbcUrl);
        if (ds != null) ds.close();
    }

    /** 接続を開く。使い終わったら close する (try-with-resources)。自動コミット。 */
    public DbTx openConnection() {
        try {
            var con = pool().getConnection();
            con.setAutoCommit(true);
            // C# の SqlClient はプールへ返すときに接続の状態を戻す (sp_reset_connection)。
            // JDBC のプールは戻さないので、前の利用者が SET NOCOUNT ON などを残していても
            // 影響しないよう、取り出すたびに既定へ戻す (残っていると DELETE の件数が 0 になる)。
            try (var st = con.createStatement()) {
                st.execute("SET NOCOUNT OFF; SET XACT_ABORT OFF;");
            }
            return new DbTx(con, false);
        } catch (SQLException ex) {
            throw new DbException(ex);
        }
    }

    /** プールを通さずに接続する。接続確認と、作成直後のデータベース向け。 */
    public Connection openRawConnection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl);
    }

    /** 接続確認。失敗時は例外メッセージを返す。 */
    public String testConnection() {
        try (var con = DriverManager.getConnection(jdbcUrl);
             var st = con.createStatement()) {
            st.setQueryTimeout(30);
            st.execute("SELECT 1");
            return null;
        } catch (Throwable ex) {
            return ex.getMessage() == null ? ex.toString() : ex.getMessage();
        }
    }

    /*----------------------------------------------------------------
     * 接続を内部で開閉する簡易 API
     *--------------------------------------------------------------*/

    public <T> List<T> query(String sql, RowMapper<T> map, Param... parameters) {
        try (var con = openConnection()) {
            return query(con, sql, map, parameters);
        }
    }

    /** 先頭の 1 行。無ければ null。 */
    public <T> T queryFirst(String sql, RowMapper<T> map, Param... parameters) {
        try (var con = openConnection()) {
            return queryFirst(con, sql, map, parameters);
        }
    }

    public int execute(String sql, Param... parameters) {
        try (var con = openConnection()) {
            return execute(con, sql, parameters);
        }
    }

    /** 先頭の結果セットの先頭の列。無い・NULL なら null。 */
    public Object scalar(String sql, Param... parameters) {
        try (var con = openConnection()) {
            return scalar(con, sql, parameters);
        }
    }

    /*----------------------------------------------------------------
     * 既存の接続 / トランザクションを使う API
     * (C# の Database.Query(con, tx, ...) は Database.query(tx, ...) になる)
     *--------------------------------------------------------------*/

    public static <T> List<T> query(DbTx tx, String sql, RowMapper<T> map, Param... parameters) {
        var list = new ArrayList<T>();
        try (var cmd = prepare(tx.connection(), sql, parameters)) {
            boolean isResult = cmd.execute();
            while (true) {
                if (isResult) {
                    try (var rs = cmd.getResultSet()) {
                        var row = new Row(rs);
                        while (rs.next()) list.add(map.map(row));
                    }
                    drain(cmd);
                    return list;
                }
                if (cmd.getUpdateCount() == -1) return list;
                isResult = cmd.getMoreResults();
            }
        } catch (SQLException ex) {
            throw new DbException(ex);
        }
    }

    public static <T> T queryFirst(DbTx tx, String sql, RowMapper<T> map, Param... parameters) {
        try (var cmd = prepare(tx.connection(), sql, parameters)) {
            boolean isResult = cmd.execute();
            while (true) {
                if (isResult) {
                    T value = null;
                    try (var rs = cmd.getResultSet()) {
                        if (rs.next()) value = map.map(new Row(rs));
                    }
                    drain(cmd);
                    return value;
                }
                if (cmd.getUpdateCount() == -1) return null;
                isResult = cmd.getMoreResults();
            }
        } catch (SQLException ex) {
            throw new DbException(ex);
        }
    }

    /** 影響した行数の合計 (C# の ExecuteNonQuery と同じく、バッチ内の全文の合計)。 */
    public static int execute(DbTx tx, String sql, Param... parameters) {
        try (var cmd = prepare(tx.connection(), sql, parameters)) {
            boolean isResult = cmd.execute();
            int total = 0;
            boolean any = false;
            while (true) {
                if (isResult) {
                    try (var rs = cmd.getResultSet()) { while (rs.next()) { /* 読み捨て */ } }
                } else {
                    int count = cmd.getUpdateCount();
                    if (count == -1) break;
                    total += count;
                    any = true;
                }
                isResult = cmd.getMoreResults();
            }
            return any ? total : -1;
        } catch (SQLException ex) {
            throw new DbException(ex);
        }
    }

    public static Object scalar(DbTx tx, String sql, Param... parameters) {
        try (var cmd = prepare(tx.connection(), sql, parameters)) {
            boolean isResult = cmd.execute();
            while (true) {
                if (isResult) {
                    Object value = null;
                    try (var rs = cmd.getResultSet()) {
                        if (rs.next()) value = Row.normalize(rs.getObject(1));
                    }
                    drain(cmd);
                    return value;
                }
                if (cmd.getUpdateCount() == -1) return null;
                isResult = cmd.getMoreResults();
            }
        } catch (SQLException ex) {
            throw new DbException(ex);
        }
    }

    /** 残りの結果を読み進める。後ろの文で起きたエラー (THROW など) を取りこぼさないため。 */
    private static void drain(Cmd cmd) throws SQLException {
        while (true) {
            boolean isResult = cmd.getMoreResults();
            if (isResult) {
                try (var rs = cmd.getResultSet()) { while (rs.next()) { /* 読み捨て */ } }
            } else if (cmd.getUpdateCount() == -1) {
                return;
            }
        }
    }

    /*----------------------------------------------------------------
     * トランザクション
     *--------------------------------------------------------------*/

    public void inTransaction(Consumer<DbTx> body) {
        inTransaction(tx -> {
            body.accept(tx);
            return null;
        });
    }

    public <T> T inTransaction(Function<DbTx, T> body) {
        try (var tx = openConnection()) {
            var con = tx.connection();
            try {
                con.setAutoCommit(false);
                con.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            } catch (SQLException ex) {
                throw new DbException(ex);
            }
            var inTx = new DbTx(con, true);
            try {
                var result = body.apply(inTx);
                con.commit();
                return result;
            } catch (Throwable ex) {
                try { con.rollback(); } catch (SQLException ignored) { /* 既にロールバック済み */ }
                if (ex instanceof SQLException sql) throw new DbException(sql);
                if (ex instanceof RuntimeException re) throw re;
                if (ex instanceof Error er) throw er;
                throw new RuntimeException(ex);
            } finally {
                try { con.setAutoCommit(true); } catch (SQLException ignored) { /* 返却時に戻る */ }
            }
        }
    }

    /*----------------------------------------------------------------
     * SQL の準備 : @名前 → ? の置き換えと値の設定
     *--------------------------------------------------------------*/

    /**
     * 文を準備する。パラメータがあれば PreparedStatement (sp_executesql と同じ)、
     * 無ければ素のバッチとして流す Statement にする。
     * C# の SqlCommand も同じ動きで、パラメータ無しの文で作った一時表 (#t) は接続の間残る。
     */
    public static Cmd prepare(Connection con, String sql, Param... parameters) throws SQLException {
        var byName = new HashMap<String, Param>();
        if (parameters != null) {
            for (var prm : parameters) {
                var n = prm.name().startsWith("@") ? prm.name() : "@" + prm.name();
                byName.put(n.toLowerCase(Locale.ROOT), prm);
            }
        }
        var order = new ArrayList<Param>();
        var text = byName.isEmpty() ? sql : rewrite(sql, byName, order);
        if (order.isEmpty()) {
            var st = con.createStatement();
            st.setQueryTimeout(COMMAND_TIMEOUT_SECONDS);
            return new Cmd(st, sql);
        }
        var cmd = con.prepareStatement(text);
        cmd.setQueryTimeout(COMMAND_TIMEOUT_SECONDS);
        for (int i = 0; i < order.size(); i++) bind(cmd, i + 1, order.get(i).value());
        return new Cmd(cmd, null);
    }

    /** 準備した文。sql が null なら PreparedStatement、あれば素のバッチ。 */
    public record Cmd(Statement statement, String sql) implements AutoCloseable {
        public boolean execute() throws SQLException {
            return sql == null ? ((PreparedStatement) statement).execute() : statement.execute(sql);
        }
        public java.sql.ResultSet getResultSet() throws SQLException { return statement.getResultSet(); }
        public int getUpdateCount() throws SQLException { return statement.getUpdateCount(); }
        public boolean getMoreResults() throws SQLException { return statement.getMoreResults(); }
        @Override public void close() throws SQLException { statement.close(); }
    }

    /** 文字列リテラル・コメント・[識別子] の中は触らずに、渡された @名前 だけを ? にする。 */
    static String rewrite(String sql, Map<String, Param> byName, List<Param> order) {
        var sb = new StringBuilder(sql.length());
        int n = sql.length();
        int i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '\'') {
                int j = i + 1;
                while (j < n) {
                    if (sql.charAt(j) == '\'') {
                        if (j + 1 < n && sql.charAt(j + 1) == '\'') { j += 2; continue; }
                        break;
                    }
                    j++;
                }
                sb.append(sql, i, Math.min(j + 1, n));
                i = j + 1;
            } else if (c == '[') {
                int j = sql.indexOf(']', i + 1);
                if (j < 0) j = n - 1;
                sb.append(sql, i, j + 1);
                i = j + 1;
            } else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                int j = sql.indexOf('\n', i);
                if (j < 0) j = n;
                sb.append(sql, i, j);
                i = j;
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int j = sql.indexOf("*/", i + 2);
                j = j < 0 ? n : j + 2;
                sb.append(sql, i, j);
                i = j;
            } else if (c == '@') {
                if (i + 1 < n && sql.charAt(i + 1) == '@') {
                    int j = i + 2;
                    while (j < n && isIdent(sql.charAt(j))) j++;
                    sb.append(sql, i, j);
                    i = j;
                    continue;
                }
                int j = i + 1;
                while (j < n && isIdent(sql.charAt(j))) j++;
                var name = sql.substring(i, j);
                var prm = byName.get(name.toLowerCase(Locale.ROOT));
                if (prm != null && j > i + 1) {
                    sb.append('?');
                    order.add(prm);
                } else {
                    sb.append(name);
                }
                i = j;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private static boolean isIdent(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '#' || c == '$';
    }

    static void bind(PreparedStatement cmd, int index, Object value) throws SQLException {
        if (value == null) {
            cmd.setNull(index, Types.NVARCHAR);
        } else if (value instanceof String s) {
            cmd.setNString(index, s);
        } else if (value instanceof Character ch) {
            cmd.setNString(index, String.valueOf(ch));
        } else if (value instanceof Integer v) {
            cmd.setInt(index, v);
        } else if (value instanceof Long v) {
            cmd.setLong(index, v);
        } else if (value instanceof Short v) {
            cmd.setShort(index, v);
        } else if (value instanceof Byte v) {
            cmd.setShort(index, (short) (v & 0xFF));
        } else if (value instanceof BigDecimal v) {
            cmd.setBigDecimal(index, v);
        } else if (value instanceof Double v) {
            cmd.setDouble(index, v);
        } else if (value instanceof Float v) {
            cmd.setDouble(index, v);
        } else if (value instanceof Boolean v) {
            cmd.setBoolean(index, v);
        } else if (value instanceof LocalDate v) {
            cmd.setObject(index, v, Types.DATE);
        } else if (value instanceof LocalDateTime v) {
            cmd.setTimestamp(index, Timestamp.valueOf(v));
        } else if (value instanceof LocalTime v) {
            cmd.setObject(index, v, Types.TIME);
        } else if (value instanceof java.util.Date v) {
            cmd.setTimestamp(index, new Timestamp(v.getTime()));
        } else if (value instanceof byte[] v) {
            cmd.setBytes(index, v);
        } else if (value instanceof java.util.UUID v) {
            cmd.setString(index, v.toString());
        } else if (value instanceof Enum<?> e) {
            cmd.setNString(index, e.name());
        } else if (value instanceof Varbinary vb) {
            if (vb.bytes() == null) cmd.setNull(index, Types.VARBINARY);
            else cmd.setBytes(index, vb.bytes());
        } else {
            cmd.setObject(index, value);
        }
    }

    /** 型付きの NULL を渡したいとき (varbinary の列に NULL を入れる等) に使う。 */
    public record Varbinary(byte[] bytes) { }
}
