package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.models.Codes;
import kikan.core.models.ConstructionDemoPreset;
import kikan.core.models.ConstructionDemoPresets;
import kikan.core.models.DemoTableCount;
import kikan.core.models.User;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.util.Arrays;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * デモデータの切替を実際に流す (テスト用 DB だけ)。
 *
 * C# 版は (1) m_project と t_estimate が参照し合っているため FK_es_project で止まり、
 * (2) 止まらなくても m_partner に無い列 IsCustomer を読んで止まっていた (2026-10-11 に C# の DLL で実測)。
 * Java 版はどちらも直したので、建設業 29 業種のどれにも最後まで切り替わり、記録が残ることを確かめる。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DemoDataSwitchTest {

    /* 始めは TestDb.database() が JVM ごとに本番のバックアップから複製する。 */

    @AfterAll
    static void tearDown() {
        TestDb.reset();   // 伝票を入れ替えたので、後のテストのために戻す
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

    private static int rows(String table) {
        return Conv.toInt(TestDb.database().scalar("SELECT COUNT(*) FROM dbo.[" + table + "];"));
    }

    /** 作る件数 = 工事ごとに (工事 1 + 予算の明細) + 原価 2 件 (1・2 件目) + 出来高 1 件 (1 件目)。 */
    private static int expectedInserted(ConstructionDemoPreset p) {
        return Arrays.stream(p.projects).mapToInt(x -> 1 + x.budget().length).sum() + 2 + 1;
    }

    private static int count(java.util.List<DemoTableCount> counts, String table) {
        return counts.stream().filter(c -> c.tableName.equals(table)).mapToInt(c -> c.rowCount).sum();
    }

    @Test
    @Order(1)
    void 積算と工事が参照し合っていても_建設業のデモに切り替わる() {
        var svc = service();
        /* 件数は先に動いた他のテストで変わるので、切り替える前の値と比べる */
        var before = svc.getState();
        int historyBefore = svc.listHistory().size();
        assertTrue(before.transactionRows > 0);

        var preset = ConstructionDemoPresets.find("08");
        var r = svc.applyConstruction(admin(), "08", "G9b 切替");

        assertEquals(before.transactionRows, r.deletedRows, "伝票データは全部消える");
        assertEquals(expectedInserted(preset), r.insertedRows);
        assertEquals(java.util.List.of("監査ログとデータベース使用状況の記録は残しています。"), r.warnings);
        assertEquals(4, r.created.size());   // 工事 3 件 + 出来高 1 件
        assertTrue(r.created.get(0).startsWith("工事 08-"), r.created.get(0));
        assertEquals(Codes.DemoConstruction, r.mode);
        assertEquals("電気工事", r.constTypeName);

        var st = svc.getState();
        assertEquals("建設業 (業種別) : 電気工事", st.label());
        assertEquals(3, count(st.counts, "m_project"));
        assertEquals(3, count(st.counts, "t_project_budget"));
        assertEquals(Arrays.stream(preset.projects).mapToInt(x -> x.budget().length).sum(), count(st.counts, "t_project_budget_line"));
        assertEquals(2, count(st.counts, "t_journal"));
        assertEquals(4, count(st.counts, "t_journal_line"));
        assertEquals(1, count(st.counts, "t_project_progress"));
        assertEquals(0, count(st.counts, "t_estimate"));
        assertEquals(1, Conv.toInt(TestDb.database().scalar(
                "SELECT IsLicensed FROM dbo.m_construction_type WHERE ConstTypeCode = @C;", p("@C", "08"))));

        var hist = svc.listHistory();
        assertEquals(historyBefore + 1, hist.size());
        assertEquals("投入", hist.get(0).actionName());
        assertEquals("電気工事", hist.get(0).constTypeName);
        assertEquals(before.transactionRows, hist.get(0).deletedRows);
        assertEquals(expectedInserted(preset), hist.get(0).insertedRows);
        assertEquals("G9b 切替", hist.get(0).note);
    }

    @Test
    @Order(2)
    void 建設業29業種のどれにも切り替わり記録が残る() {
        var svc = service();
        int history = svc.listHistory().size();
        for (var preset : ConstructionDemoPresets.All) {
            var r = svc.applyConstruction(admin(), preset.constTypeCode);
            assertEquals(1, r.warnings.size(), preset.constTypeCode + " : " + r.warnings);
            assertEquals(expectedInserted(preset), r.insertedRows, preset.constTypeCode);

            var st = svc.getState();
            assertEquals("建設業 (業種別) : " + preset.constTypeName, st.label());
            assertEquals(3, count(st.counts, "m_project"), preset.constTypeCode);
            assertEquals(2, count(st.counts, "t_journal"), preset.constTypeCode);
            assertEquals(1, count(st.counts, "t_project_progress"), preset.constTypeCode);
            assertEquals(++history, svc.listHistory().size());
        }
    }

    @Test
    @Order(3)
    void データ無しにすると伝票が0行になり記録が残る() {
        var svc = service();

        var wrong = assertThrows(BusinessException.class, () -> svc.clear(admin(), "さくじょ"));
        assertEquals("確認のため「削除」と入力してください。", wrong.getMessage());

        var demoRows = svc.getState().transactionRows;
        assertTrue(demoRows > 0);

        var r = svc.clear(admin(), " 削除 ", "G9b", false);
        assertEquals(demoRows, r.deletedRows);
        assertEquals(java.util.List.of("監査ログとデータベース使用状況の記録は残しています。"), r.warnings);
        assertEquals(Codes.DemoNone, r.mode);

        var st = svc.getState();
        assertEquals("データ無し (本番開始)", st.label());
        assertEquals(0, st.transactionRows);
        assertTrue(st.isEmpty());
        assertEquals("管理 太郎", st.lastAppliedBy);

        var h = svc.listHistory().get(0);
        assertEquals("削除", h.actionName());
        assertEquals("データ無し (本番開始)", h.modeName());
        assertEquals(demoRows, h.deletedRows);
        assertEquals("G9b", h.note);
        // 採番は 0 に戻る
        assertEquals(0, Conv.toInt(TestDb.database().scalar("SELECT ISNULL(SUM(LastNumber), 0) FROM dbo.t_number_sequence;")));

        // データ無しからでも建設業のデモを入れられる
        var again = svc.applyConstruction(admin(), "01");
        assertEquals(0, again.deletedRows);
        assertEquals(expectedInserted(ConstructionDemoPresets.find("01")), again.insertedRows);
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
