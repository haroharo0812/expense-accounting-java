package kikan;

import kikan.core.data.Conv;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class TestDbTest {
    @Test
    void テスト用DBを本番の複製で作れる() {
        var db = TestDb.database();
        assertTrue(Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.m_user")) > 0);
        assertTrue(db.connectionString().contains("ExpenseAccountingDb_JavaTest"));
    }
}
