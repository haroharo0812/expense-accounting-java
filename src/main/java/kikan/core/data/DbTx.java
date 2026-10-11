package kikan.core.data;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * 開いている接続 (とトランザクション)。
 *
 * C# 版の (SqlConnection con, SqlTransaction? tx) の組をこれ 1 つで表す。
 * C# で {@code Database.Query(con, tx, sql, ...)} と書いていたところは
 * {@code Database.query(tx, sql, ...)} または {@code tx.query(sql, ...)} になる。
 * C# で tx に null を渡していた (トランザクション無し) 場合も、同じくこれを渡す。
 */
public final class DbTx implements AutoCloseable {
    private final Connection connection;
    private final boolean transactional;

    DbTx(Connection connection, boolean transactional) {
        this.connection = connection;
        this.transactional = transactional;
    }

    /** 既に開いている JDBC の接続を包む (自動コミットのまま使う)。閉じるのは呼び出し側。 */
    public static DbTx wrap(Connection connection) {
        return new DbTx(connection, true);
    }

    public Connection connection() {
        return connection;
    }

    /** トランザクションの中か。 */
    public boolean isTransactional() {
        return transactional;
    }

    public <T> List<T> query(String sql, Database.RowMapper<T> map, Database.Param... parameters) {
        return Database.query(this, sql, map, parameters);
    }

    public <T> T queryFirst(String sql, Database.RowMapper<T> map, Database.Param... parameters) {
        return Database.queryFirst(this, sql, map, parameters);
    }

    public int execute(String sql, Database.Param... parameters) {
        return Database.execute(this, sql, parameters);
    }

    public Object scalar(String sql, Database.Param... parameters) {
        return Database.scalar(this, sql, parameters);
    }

    /** トランザクションの中で開いたもの (inTransaction) は閉じない。外側が閉じる。 */
    @Override
    public void close() {
        if (transactional) return;
        try {
            connection.close();
        } catch (SQLException ex) {
            throw new DbException(ex);
        }
    }
}
