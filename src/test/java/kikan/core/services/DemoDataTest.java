package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.Codes;
import kikan.core.models.ConstructionDemoPresets;
import kikan.core.models.DemoHistory;
import kikan.core.models.DemoState;
import kikan.core.models.DemoSwitchResult;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** C# の DemoDataTests.cs (ConstructionDemoPresetTests / DemoDeleteOrderTests / DemoStateTests / DemoDataDatabaseTests)。 */
class DemoDataTest {

    /**
     * 建設業 29 業種のデモの内容の検証。
     *
     * デモは「見せる相手に中身を信用してもらう」ためのもの。
     * とび・土工の工事に内装の予算が並んでいると、
     * その時点で機能の説明まで疑われる。
     */
    @Nested
    class ConstructionDemoPresetTests {
        @Test
        void 建設業法の許可業種と同じ_29業種そろっている() {
            // 一式 2 (土木一式・建築一式) と専門 27 で 29
            assertEquals(29, ConstructionDemoPresets.All.size());
        }

        @Test
        void 業種コードは_01から29まで重複なく並んでいる() {
            var codes = ConstructionDemoPresets.All.stream().map(p -> p.constTypeCode).toList();

            assertEquals(codes.size(), codes.stream().distinct().count());
            assertEquals(IntStream.rangeClosed(1, 29).mapToObj(i -> String.format("%02d", i)).toList(), codes);
        }

        @Test
        void すべての業種に_工事が3件ずつある() {
            for (var p : ConstructionDemoPresets.All) assertEquals(3, p.projects.length);
        }

        @Test
        void すべての工事に_名前と受注金額と予算がある() {
            for (var p : ConstructionDemoPresets.All) {
                for (var project : p.projects) {
                    assertFalse(project.name() == null || project.name().isBlank(), p.constTypeCode + " に名前の無い工事");
                    assertTrue(project.contract().signum() > 0, project.name() + " の受注金額が 0");
                    assertTrue(project.budget().length > 0);
                }
            }
        }

        @Test
        void 実行予算の原価区分は_使える値だけ() {
            var allowed = List.of(Codes.CostMaterial, Codes.CostLabor, Codes.CostSubcon, Codes.CostExpense);

            for (var p : ConstructionDemoPresets.All) {
                for (var project : p.projects) {
                    for (var b : project.budget()) {
                        assertTrue(allowed.contains(b.category()));
                        assertFalse(b.item() == null || b.item().isBlank(), project.name() + " に名前の無い予算行");
                        assertFalse(b.unit() == null || b.unit().isBlank(), b.item() + " に単位が無い");
                        assertTrue(b.qty().signum() > 0, b.item() + " の数量が 0");
                        assertTrue(b.price().signum() > 0, b.item() + " の単価が 0");
                    }
                }
            }
        }

        @Test
        void 実行予算は_受注金額より小さい() {
            /* 予算が受注金額を超えているデモは、最初から赤字の工事になる。
               原価管理の画面が「全件が赤」で埋まって、何も伝わらない */
            for (var p : ConstructionDemoPresets.All) {
                for (var project : p.projects) {
                    assertTrue(project.budgetTotal().compareTo(project.contract()) < 0,
                            p.constTypeName + " / " + project.name() + " : 予算 " + project.budgetTotal() + " ≧ 受注 " + project.contract());
                }
            }
        }

        @Test
        void 粗利率は_建設業として現実的な範囲に収まっている() {
            // 極端に儲かる / 儲からないデモを見せても参考にならない
            for (var p : ConstructionDemoPresets.All) {
                for (var project : p.projects) {
                    var m = project.marginRate();
                    assertTrue(m.compareTo(new BigDecimal("5")) >= 0 && m.compareTo(new BigDecimal("45")) <= 0, project.name() + " " + m);
                }
            }
        }

        @Test
        void 業種コードから_探せる() {
            assertEquals("電気工事", ConstructionDemoPresets.find("08").constTypeName);
            assertEquals("解体工事", ConstructionDemoPresets.find("29").constTypeName);
            assertNull(ConstructionDemoPresets.find("99"));
            assertNull(ConstructionDemoPresets.find(null));
            assertNull(ConstructionDemoPresets.find(""));
        }

        @Test
        void 工事名は_業種の中で重複していない() {
            for (var p : ConstructionDemoPresets.All) {
                var names = Arrays.stream(p.projects).map(x -> x.name()).toList();
                assertEquals(names.size(), names.stream().distinct().count());
            }
        }
    }

    /** 消す順番の決め方の検証。 */
    @Nested
    class DemoDeleteOrderTests {
        private static DemoDataService.ForeignKey fk(String child, String parent) {
            return new DemoDataService.ForeignKey(child, parent);
        }

        @Test
        void 参照している側を_先に消す() {
            var order = DemoDataService.orderForDelete(List.of("t_parent", "t_child"), List.of(fk("t_child", "t_parent")));

            assertEquals(List.of("t_child", "t_parent"), order);
        }

        @Test
        void 三段の親子でも_葉から順に消す() {
            var order = DemoDataService.orderForDelete(List.of("t_a", "t_b", "t_c"),
                    List.of(fk("t_c", "t_b"), fk("t_b", "t_a")));

            assertEquals(List.of("t_c", "t_b", "t_a"), order);
        }

        @Test
        void 対象外の表への参照は_順番に影響しない() {
            // マスタ (消さない表) を参照していても、消す順番は決められる
            assertEquals(List.of("t_x"), DemoDataService.orderForDelete(List.of("t_x"), List.of(fk("t_x", "m_partner"))));
        }

        @Test
        void 自分自身への参照は_順番を決められなくしない() {
            // 承認ルートのように、同じ表の中で親子になっているものがある
            assertEquals(List.of("t_tree"), DemoDataService.orderForDelete(List.of("t_tree"), List.of(fk("t_tree", "t_tree"))));
        }

        @Test
        void 環になっていても_全部の表を返す() {
            /* お互いに参照し合う組があると並べきれない。
               そこで止めるのではなく、残りを後ろに付けて返す。
               呼ぶ側が「消せなかった」と気づけるほうが、
               黙って一部だけ消えるより良い */
            var order = DemoDataService.orderForDelete(List.of("t_a", "t_b"), List.of(fk("t_a", "t_b"), fk("t_b", "t_a")));

            assertEquals(2, order.size());
            assertTrue(order.contains("t_a"));
            assertTrue(order.contains("t_b"));
        }

        private static DemoDataService.ForeignKeyDetail fkd(String name, String child, String parent, boolean nullable) {
            return new DemoDataService.ForeignKeyDetail(name, child, parent, List.of(parent + "Id"), nullable);
        }

        @Test
        void 環は_NULLにできる参照を先に外してほどく() {
            /* m_project.EstimateId → t_estimate と t_estimate.ProjectId → m_project のような環。
               C# 版は名前順に消して FK_es_project で止まっていた */
            var tables = List.of("m_project", "t_estimate", "t_estimate_line");
            var fks = List.of(
                    fkd("FK_pj_estimate", "m_project", "t_estimate", true),
                    fkd("FK_es_project", "t_estimate", "m_project", true),
                    fkd("FK_esl_head", "t_estimate_line", "t_estimate", false));

            var plan = DemoDataService.planForDelete(tables, fks);

            assertEquals(2, plan.nullFirst().size());
            assertTrue(plan.order().indexOf("t_estimate_line") < plan.order().indexOf("t_estimate"));
            assertTrue(plan.order().containsAll(tables));
        }

        @Test
        void 環で片方だけNULLにできるなら_そちらを外して親子の順に消す() {
            var tables = List.of("t_a", "t_b");
            var fks = List.of(fkd("FK_a_b", "t_a", "t_b", true), fkd("FK_b_a", "t_b", "t_a", false));

            var plan = DemoDataService.planForDelete(tables, fks);

            assertEquals(List.of("FK_a_b"), plan.nullFirst().stream().map(DemoDataService.ForeignKeyDetail::name).toList());
            assertEquals(List.of("t_b", "t_a"), plan.order());   // t_b が t_a を参照しているので t_b が先
        }

        @Test
        void 環が無ければ_何もNULLにしない() {
            var plan = DemoDataService.planForDelete(List.of("t_parent", "t_child"),
                    List.of(fkd("FK_c_p", "t_child", "t_parent", true)));
            assertTrue(plan.nullFirst().isEmpty());
            assertEquals(List.of("t_child", "t_parent"), plan.order());
        }

        @Test
        void 消す対象は_伝票の表と_業務データを持つ表だけ() {
            /* 科目・部門・取引先のような設定は消さない。
               消してしまうと、次にデモを入れることも本番を始めることもできない */
            for (var t : DemoDataService.transactionTables()) {
                assertTrue(t.startsWith("t_") || Arrays.asList(DemoDataService.ExtraTransactionTables).contains(t),
                        t + " が消す対象に入っています。");
            }
        }

        @Test
        void 工事は_名前がマスタ風でも消す対象に入る() {
            // m_project は「この会社が請けた 1 本の工事」で、設定ではない。
            // 残すと、デモの工事名が本番の工事一覧に並ぶ
            assertTrue(DemoDataService.transactionTables().contains("m_project"));
            assertTrue(DemoDataService.transactionTables().contains("m_project_jv"));
        }

        @Test
        void 科目や部門は_消す対象に入らない() {
            for (var t : List.of("m_account", "m_department", "m_partner", "m_user",
                    "m_product", "m_construction_type", "m_store")) {
                assertFalse(DemoDataService.transactionTables().contains(t));
            }
        }

        @Test
        void 採番と記録の表は_消す対象に入らない() {
            /* 採番を消すと次の番号が前の続きになり、
               記録を消すと「いつ誰が消したか」が分からなくなる */
            for (var keep : DemoDataService.KeepTables) {
                assertFalse(DemoDataService.transactionTables().contains(keep));
            }
        }

        @Test
        void 主な伝票の表は_消す対象に入っている() {
            for (var t : List.of("t_journal", "t_expense_request", "m_project", "t_lot",
                    "t_store_move", "t_opening_batch")) {
                assertTrue(DemoDataService.transactionTables().contains(t), t);
            }
        }
    }

    /** デモの状態の表し方の検証。 */
    @Nested
    class DemoStateTests {
        @Test
        void 伝票が1行も無ければ_本番を始められる状態とする() {
            var a = new DemoState();
            a.transactionRows = 0;
            assertTrue(a.isEmpty());
            var b = new DemoState();
            b.transactionRows = 1;
            assertFalse(b.isEmpty());
        }

        @Test
        void 建設業のデモは_業種名まで出す() {
            var state = new DemoState();
            state.mode = Codes.DemoConstruction;
            state.constTypeCode = "08";
            state.constTypeName = "電気工事";

            assertEquals("建設業 (業種別) : 電気工事", state.label());
        }

        @Test
        void 業種を選んでいなければ_モードの名前だけ出す() {
            var a = new DemoState();
            a.mode = Codes.DemoNone;
            assertEquals("データ無し (本番開始)", a.label());
            var b = new DemoState();
            b.mode = Codes.DemoStandard;
            assertEquals("総合デモ", b.label());
        }

        @Test
        void 切替の記録は_操作の名前を持つ() {
            var a = new DemoHistory();
            a.action = Codes.DemoActionClear;
            assertEquals("削除", a.actionName());
            var b = new DemoHistory();
            b.action = Codes.DemoActionApply;
            assertEquals("投入", b.actionName());
        }

        @Test
        void 結果のまとめは_削除と投入の両方を出す() {
            var result = new DemoSwitchResult();
            result.deletedRows = 12_345;
            result.insertedRows = 67;

            assertEquals("削除 12,345 行 / 投入 67 行", result.summary());
        }
    }

    /** 実データベースに対する検証 (読むだけなので本番)。 */
    @Nested
    class DemoDataDatabaseTests {
        private Database db() {
            var db = TestDb.production();
            assumeTrue(db.testConnection() == null, "データベースに接続できないためスキップします。");
            return db;
        }

        private DemoDataService service() {
            var db = db();
            return new DemoDataService(db, new AuditService(db));
        }

        @Test
        void 切替の記録の表が_作られている() {
            assertEquals(1, Conv.toInt(db().scalar("SELECT COUNT(*) FROM sys.tables WHERE name = N't_demo_history';")));
        }

        @Test
        void 消す対象の表は_すべて実在する() {
            var actual = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            actual.addAll(db().query("SELECT name FROM sys.tables;", r -> r.getString(0)));

            var missing = DemoDataService.transactionTables().stream().filter(t -> !actual.contains(t)).toList();

            assertTrue(missing.isEmpty(), "実在しない表 : " + String.join(", ", missing));
        }

        @Test
        void 業種の一覧は_マスタと全部対応している() {
            var list = service().listConstructionTypes();

            assertEquals(29, list.size());
            for (var x : list) {
                assertTrue(x.hasMaster(), x.preset().constTypeCode + " " + x.preset().constTypeName + " が m_construction_type にありません");
            }
        }

        @Test
        void 業種名が_マスタと一致している() {
            Map<String, String> master = db().query(
                    "SELECT ConstTypeCode, ConstTypeName FROM dbo.m_construction_type;",
                    r -> new String[] {r.getString(0), r.getString(1)})
                    .stream().collect(Collectors.toMap(x -> x[0], x -> x[1], (a, b) -> a,
                            () -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER)));

            for (var p : ConstructionDemoPresets.All) {
                assertTrue(master.containsKey(p.constTypeCode), p.constTypeCode + " がマスタにありません");
                assertEquals(master.get(p.constTypeCode), p.constTypeName);
            }
        }

        @Test
        void いまの状態が_例外なく読める() {
            var state = service().getState();

            assertNotNull(state.counts);
            assertTrue(state.transactionRows >= 0);
            assertFalse(state.label().isEmpty());
        }

        @Test
        void 件数の表示には_機能名が付く() {
            /* 画面にテーブル名だけ出しても、経理の担当者には何のことか分からない。
               機能名 (メニューに出ている名前) に読み替える */
            var counts = service().countRows();
            assumeTrue(!counts.isEmpty(), "対象の表が無いためスキップします。");

            for (var c : counts) {
                assertFalse(c.featureName == null || c.featureName.isBlank());
                assertNotEquals(c.tableName, c.featureName);
            }
        }
    }
}
