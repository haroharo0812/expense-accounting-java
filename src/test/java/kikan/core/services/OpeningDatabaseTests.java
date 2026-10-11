package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import org.junit.jupiter.api.Test;

import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 導入残高の実データベースに対する検証 (C# 版 OpeningTests.cs の OpeningDatabaseTests)。
 * 読むだけなので本番 DB を使う。接続できなければスキップする。
 */
class OpeningDatabaseTests {

    private static Database db;
    private static Boolean available;

    private static synchronized Database db() {
        if (available == null) {
            var d = TestDb.production();
            available = d.testConnection() == null;
            db = available ? d : null;
        }
        return db;
    }

    private static boolean available() {
        db();
        return available;
    }

    private static OpeningService service() {
        return new OpeningService(db(), new AuditService(db()));
    }

    private static final String SkipMessage = "データベースに接続できないためスキップします。";

    @Test
    void 導入残高の表が_すべて作られている() {
        assumeTrue(available(), SkipMessage);

        var tables = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        tables.addAll(db().query("SELECT name FROM sys.tables;", r -> r.getString(0)));

        for (var t : new String[] { "t_opening_batch", "t_opening_account", "t_opening_ar",
                                    "t_opening_ap", "t_opening_stock", "t_opening_note",
                                    "t_opening_project", "t_opening_lot" }) {
            assertTrue(tables.contains(t), t + " がありません。db/11_opening_schema.sql を流してください。");
        }
    }

    @Test
    void 確定できる登録は_年度ごとに1本だけ() {
        assumeTrue(available(), SkipMessage);

        /* 同じ年度で 2 本確定できてしまうと、どちらが期首残高か決まらない。
           フィルター付きの一意索引で止めている */
        var exists = Conv.toInt(db().scalar("""
                SELECT COUNT(*) FROM sys.indexes
                WHERE name = N'UQ_opb_fixed_year' AND has_filter = 1;"""));

        assertEquals(1, exists);
    }

    @Test
    void 設定の既定値が_読める() {
        assumeTrue(available(), SkipMessage);

        var s = service();

        assertTrue(s.tolerance().signum() >= 0);
        assertTrue(s.strict() || !s.strict());   // 例外なく読めること
    }

    @Test
    void 一覧が_例外なく読める() {
        assumeTrue(available(), SkipMessage);

        assertNotNull(service().listBatches());
    }

    @Test
    void 補助明細は_親を消すと一緒に消える設定になっている() {
        assumeTrue(available(), SkipMessage);

        /* 作りかけの導入残高を消したいのに、明細が残って消せない
           ということが起きないよう、CASCADE を付けてある */
        var notCascade = db().query("""
                SELECT f.name
                FROM sys.foreign_keys f
                WHERE f.referenced_object_id = OBJECT_ID('dbo.t_opening_batch')
                  AND f.delete_referential_action <> 1;""", r -> r.getString(0));

        assertTrue(notCascade.isEmpty(),
                "ON DELETE CASCADE が付いていない外部キー : " + String.join(", ", notCascade));
    }
}
