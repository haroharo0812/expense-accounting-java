package kikan.core.data;

import java.sql.SQLException;

/**
 * SQL Server のエラー (C# の SqlException にあたる)。検査例外にしないため包む。
 * {@link #getNumber()} は SQL Server のエラー番号 (C# の SqlException.Number)。
 */
public class DbException extends RuntimeException {
    private final int number;

    public DbException(SQLException cause) {
        super(cause.getMessage(), cause);
        this.number = cause.getErrorCode();
    }

    public DbException(String message, int number) {
        super(message);
        this.number = number;
    }

    /** SQL Server のエラー番号 (2627 = 一意制約違反、547 = 外部キー違反、1205 = デッドロック など)。 */
    public int getNumber() {
        return number;
    }

    public SQLException sqlException() {
        return getCause() instanceof SQLException s ? s : null;
    }
}
