package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.DbException;
import kikan.core.models.Codes;
import kikan.core.models.User;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import static org.junit.jupiter.api.Assertions.*;

/**
 * デモデータの切替を実際に流す (テスト用 DB だけ)。
 *
 * 期待値は、C# 版の DemoDataService (ExpenseAccounting.Core.dll) を同じバックアップから
 * 複製した DB で動かして実測したもの (2026-10-11、G9b)。
 *   1. そのまま「建設業 08」を入れる → 外部キー FK_es_project で止まり、何も消えない (伝票 1,719 行のまま)
 *   2. 積算 (t_estimate) を先に片づけてから「建設業 08」を入れる
 *      → 伝票の削除までは進むが、工事の取引先を探す SQL が m_partner.IsCustomer (無い列) を読んで失敗する。
 *        伝票は 0 行、モードは「総合デモ」のまま、切替の記録は増えない
 *   3. その後「データ無し」にする → 削除 0 行・注意 1 件、モードは「データ無し (本番開始)」、記録 1 件
 * Java 版も同じ動きになること (C# の不具合も含めて同じ) を確かめる。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DemoDataSwitchTest {

    /** 他のテストの書き込みに左右されないよう、本番の複製から作り直して始める。 */
    @org.junit.jupiter.api.BeforeAll
    static void 新しいテスト用DBで始める() {
        kikan.TestDb.fresh();
    }


    /* 始めは TestDb.database() が JVM ごとに本番のバックアップから複製する (C# の突き合わせと同じ出発点)。
       G9b の他のテストは伝票の表を増減させない (監査ログ・使用状況の記録・マスタだけ) ので件数は変わらない */

    @AfterAll
    static void tearDown() {
        TestDb.reset();   // 伝票を消したので、後のテストのために戻す
    }

    private static DemoDataService service() {
        var db = TestDb.database();
        return new DemoDataService(db, new AuditService(db));
    }

    private static User admin() {
        var db = TestDb.database();
        return new MasterService(db, new AuditService(db)).listUsers(false).stream()
                .filter(u -> u.loginId.equals("admin")).findFirst().orElseThrow();
    }

    @Test
    @Order(1)
    void 積算と工事が参照し合っていると_Cと同じく外部キーで止まり何も消えない() {
        var svc = service();
        var before = svc.getState();
        assertEquals(Codes.DemoStandard, before.mode);
        assertEquals(1719, before.transactionRows);   // C# 実測

        var ex = assertThrows(DbException.class, () -> svc.applyConstruction(admin(), "08", "G9b 突き合わせ"));
        assertTrue(ex.getMessage().contains("FK_es_project"), ex.getMessage());

        var after = svc.getState();
        assertEquals("総合デモ", after.label());
        assertEquals(1719, after.transactionRows);
        assertTrue(svc.listHistory().isEmpty());
    }

    @Test
    @Order(2)
    void 積算を片づけてから建設業のデモを入れると_Cと同じく取引先の列で止まる() {
        var db = TestDb.database();
        db.execute("UPDATE dbo.m_project SET EstimateId = NULL; DELETE FROM dbo.t_estimate_line; DELETE FROM dbo.t_estimate;");
        var svc = service();
        assertEquals(1701, svc.getState().transactionRows);   // C# 実測

        var ex = assertThrows(DbException.class, () -> svc.applyConstruction(admin(), "08", "G9b 突き合わせ"));
        assertTrue(ex.getMessage().contains("IsCustomer"), ex.getMessage());

        var after = svc.getState();
        assertEquals("総合デモ", after.label());
        assertEquals(0, after.transactionRows);
        assertTrue(after.counts.stream().allMatch(c -> c.rowCount == 0));
        assertTrue(svc.listHistory().isEmpty());
        // 採番は 0 に戻る
        assertEquals(0, kikan.core.data.Conv.toInt(db.scalar("SELECT ISNULL(SUM(LastNumber), 0) FROM dbo.t_number_sequence;")));
    }

    @Test
    @Order(3)
    void データ無しにすると_Cと同じ結果と記録になる() {
        var svc = service();

        var wrong = assertThrows(BusinessException.class, () -> svc.clear(admin(), "さくじょ"));
        assertEquals("確認のため「削除」と入力してください。", wrong.getMessage());

        var r = svc.clear(admin(), " 削除 ", "G9b", false);
        assertEquals(0, r.deletedRows);
        assertEquals(1, r.warnings.size());
        assertEquals("監査ログとデータベース使用状況の記録は残しています。", r.warnings.get(0));
        assertEquals(Codes.DemoNone, r.mode);
        assertEquals("削除 0 行 / 投入 0 行", r.summary());

        var st = svc.getState();
        assertEquals("データ無し (本番開始)", st.label());
        assertEquals(0, st.transactionRows);
        assertTrue(st.isEmpty());
        assertNotNull(st.lastAppliedAt);
        assertEquals("管理 太郎", st.lastAppliedBy);

        var hist = svc.listHistory();
        assertEquals(1, hist.size());
        assertEquals("削除", hist.get(0).actionName());
        assertEquals("データ無し (本番開始)", hist.get(0).modeName());
        assertEquals(0, hist.get(0).deletedRows);
        assertEquals(0, hist.get(0).insertedRows);
        assertEquals("G9b", hist.get(0).note);
    }

    @Test
    @Order(4)
    void 管理者でなければ切り替えられない() {
        var db = TestDb.database();
        var keiri = new MasterService(db, new AuditService(db)).listUsers(false).stream()
                .filter(u -> u.loginId.equals("keiri")).findFirst().orElseThrow();
        var ex = assertThrows(BusinessException.class, () -> service().clear(keiri, "削除"));
        assertEquals("デモデータの切替はシステム管理者だけが行えます。", ex.getMessage());
        var ex2 = assertThrows(BusinessException.class, () -> service().applyConstruction(admin(), "99"));
        assertEquals("業種コード '99' のデモは用意されていません。", ex2.getMessage());
    }
}
