package kikan.core.data;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Map;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/** JDBC ラッパーの動き (C# 版 Database と同じ結果になるか)。 */
class DatabaseTest {

    static Database db() {
        return new Database(AppSettings.load().connectionString);
    }

    @Test
    void 名前付きパラメータを位置に置き換える() {
        var order = new ArrayList<Database.Param>();
        var a = p("@K", "x");
        var sql = Database.rewrite(
                "UPDATE t SET v=@V WHERE k=@k AND s='@K' -- @K\n; IF @@ROWCOUNT=0 INSERT t VALUES(@K,@V,@Other);",
                Map.of("@k", a, "@v", p("@V", 1)), order);
        assertEquals("UPDATE t SET v=? WHERE k=? AND s='@K' -- @K\n; IF @@ROWCOUNT=0 INSERT t VALUES(?,?,@Other);", sql);
        assertEquals(4, order.size());
    }

    @Test
    void 接続文字列をJDBCのURLにする() {
        var url = ConnectionStrings.toJdbcUrl(
                "Data Source=.\\SQLEXPRESS;Initial Catalog=ExpenseAccountingDb;Integrated Security=True;Connect Timeout=15;Encrypt=False;Trust Server Certificate=True");
        assertTrue(url.startsWith("jdbc:sqlserver://localhost;instanceName=SQLEXPRESS;databaseName={ExpenseAccountingDb};integratedSecurity=true;"), url);
        assertEquals("ExpenseAccountingCtlDb",
                ConnectionStrings.databaseOf(ConnectionStrings.withDatabase("Server=.\\SQLEXPRESS;Database=A;", "ExpenseAccountingCtlDb")));
    }

    @Test
    void 実データベースへ接続して読み書きできる() {
        var db = db();
        assertNull(db.testConnection());

        assertEquals(1, Conv.toInt(db.scalar("SELECT 1")));
        var count = Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.m_user WHERE IsActive = @A;", p("@A", true)));
        assertTrue(count > 0);

        // 複数文のバッチ : 一時表への書き込み → SELECT (C# の ExecuteScalar と同じく最初の結果セット)
        var v = db.inTransaction(tx -> {
            tx.execute("CREATE TABLE #t (Id INT IDENTITY PRIMARY KEY, Amount DECIMAL(18,0), D DATE, B VARBINARY(MAX) NULL, S NVARCHAR(20) NULL);");
            var id = Conv.toInt(tx.scalar("""
                    INSERT INTO #t (Amount, D, B, S) VALUES (@A, @D, @B, @S);
                    SELECT CAST(SCOPE_IDENTITY() AS INT);""",
                    p("@A", new BigDecimal("1234")), p("@D", LocalDate.of(2026, 4, 1)),
                    p("@B", new Database.Varbinary(null)), p("@S", null)));
            var updated = tx.execute("""
                    UPDATE #t SET Amount = Amount + 1 WHERE Id = @Id;
                    UPDATE #t SET S = N'日本語' WHERE Id = @Id;""", p("@Id", id));
            assertEquals(2, updated);
            return tx.queryFirst("SELECT Amount, D, S FROM #t WHERE Id = @Id", r ->
                    r.getDecimal("Amount") + "|" + r.getDate("D") + "|" + r.getString(2), p("@Id", id));
        });
        assertEquals("1235|2026-04-01|日本語", v);
    }

    @Test
    void ロールバックされる() {
        var db = db();
        assertThrows(DbException.class, () -> db.inTransaction(tx -> {
            tx.execute("SELECT 1/0;");
        }));
        var ex = assertThrows(DbException.class, () -> db.execute("THROW 50001, N'業務エラー', 1;"));
        assertEquals(50001, ex.getNumber());
        assertTrue(ex.getMessage().contains("業務エラー"));
    }
}
