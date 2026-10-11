package kikan.core.navigation;

import kikan.core.models.Codes;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * メニュー構成 (MenuLayout。WinForms 版・ASP.NET 版と共有の定義を移したもの)。
 * C# 版 MenuLayoutTests の移植。
 */
class MenuLayoutTest {

    private static List<String> allFeatureKeys() {
        return Arrays.stream(Codes.Features.class.getFields())
                .filter(f -> Modifier.isStatic(f.getModifiers()) && f.getType() == String.class)
                .map(f -> {
                    try {
                        return (String) f.get(null);
                    } catch (IllegalAccessException ex) {
                        throw new IllegalStateException(ex);
                    }
                })
                .toList();
    }

    private static List<String> layoutKeys() {
        return MenuLayout.groups().stream().flatMap(g -> g.items().stream()).map(MenuItemDef::key).toList();
    }

    private static MenuGroup single(java.util.function.Predicate<MenuGroup> p) {
        var list = MenuLayout.groups().stream().filter(p).toList();
        assertEquals(1, list.size());
        return list.get(0);
    }

    private static List<String> keysOf(MenuGroup g) {
        return g.items().stream().map(MenuItemDef::key).toList();
    }

    @Test
    void 全ての機能がメニューにちょうど1回ずつ載っている() {
        var keys = layoutKeys();

        var duplicated = keys.stream()
                .collect(Collectors.groupingBy(Function.identity(), LinkedHashMap::new, Collectors.counting()))
                .entrySet().stream().filter(e -> e.getValue() > 1).map(e -> e.getKey()).toList();
        assertTrue(duplicated.isEmpty(), "2 回載っている機能: " + String.join(", ", duplicated));

        var missing = new ArrayList<>(allFeatureKeys());
        missing.removeAll(keys);
        assertTrue(missing.isEmpty(), "メニューに載っていない機能: " + String.join(", ", missing));
    }

    @Test
    void メニューにある機能キーは実在する() {
        var known = new HashSet<>(allFeatureKeys());
        known.add(MenuLayout.HomeKey);
        var unknown = layoutKeys().stream().filter(k -> !known.contains(k)).toList();
        assertTrue(unknown.isEmpty(), "存在しない機能キー: " + String.join(", ", unknown));
    }

    @Test
    void 経理財務と人事総務は1つの区分にまとまっている() {
        var group = single(g -> g.title().equals("経理財務・人事総務"));
        var keys = keysOf(group);

        assertTrue(keys.contains(Codes.Features.AccJournal));
        assertTrue(keys.contains(Codes.Features.Closing));
        assertTrue(keys.contains(Codes.Features.FinNote));
        assertTrue(keys.contains(Codes.Features.HrEmployee));
        assertTrue(keys.contains(Codes.Features.HrPayroll));
        assertEquals(group, MenuLayout.groupOf(Codes.Features.HrPayroll));
    }

    @Test
    void 検索系とBI分析系は1つの区分にまとまっている() {
        var group = single(g -> g.title().equals("検索・BI分析"));
        var keys = keysOf(group);

        assertTrue(keys.contains(Codes.Features.RepDetail));
        assertTrue(keys.contains(Codes.Features.RepLedger));
        assertTrue(keys.contains(Codes.Features.BiDashboard));
        assertTrue(keys.contains(Codes.Features.BiBudget));
    }

    private static List<String> lane(MenuGroup g, String title) {
        var lanes = g.lanes().stream().filter(l -> l.title().equals(title)).toList();
        assertEquals(1, lanes.size());
        return lanes.get(0).items().stream().map(MenuItemDef::key).toList();
    }

    @Test
    void 業種別業務は業種ごとに業務の流れの順で並ぶ() {
        var group = single(g -> g.id().equals("industry"));
        assertEquals(List.of("購買・販売", "工事", "製造", "製造小売"), group.lanes().stream().map(MenuLane::title).toList());

        // 見積 → 発注 → 請求 → 入金 の順
        var sales = lane(group, "購買・販売");
        assertTrue(sales.indexOf(Codes.Features.SalesQuote) < sales.indexOf(Codes.Features.ProcOrder));
        assertTrue(sales.indexOf(Codes.Features.ProcOrder) < sales.indexOf(Codes.Features.ArInvoice));
        assertTrue(sales.indexOf(Codes.Features.ArInvoice) < sales.indexOf(Codes.Features.ArReceipt));

        // 工事登録 → 積算 → 工数 → 出来高 → 原価
        var cons = lane(group, "工事");
        assertEquals(Codes.Features.ConstProject, cons.get(0));
        assertTrue(cons.indexOf(Codes.Features.ConstEstimate) < cons.indexOf(Codes.Features.ConstLabor));
        assertTrue(cons.indexOf(Codes.Features.ConstProgress) < cons.indexOf(Codes.Features.ConstCost));

        // 計画 → 所要量 → ロット → 在庫
        var mfg = lane(group, "製造");
        assertTrue(mfg.indexOf(Codes.Features.MfgPlan) < mfg.indexOf(Codes.Features.MfgMrp));
        assertTrue(mfg.indexOf(Codes.Features.MfgMrp) < mfg.indexOf(Codes.Features.MfgLot));
        assertEquals(Codes.Features.MfgInventory, mfg.get(mfg.size() - 1));

        for (var l : group.lanes()) assertEquals(LaneFlow.Steps, l.flow());
    }

    @Test
    void 経理は記帳から決算と申告の順() {
        var keys = lane(single(g -> g.id().equals("corporate")), "経理");
        assertTrue(keys.indexOf(Codes.Features.AccJournalize) < keys.indexOf(Codes.Features.AccJournal));
        assertTrue(keys.indexOf(Codes.Features.AccPayable) < keys.indexOf(Codes.Features.Closing));
        assertEquals(Codes.Features.TaxReturn, keys.get(keys.size() - 1));
    }

    @Test
    void 管理とシステムとグループは従来どおり別の区分() {
        assertEquals("管理", MenuLayout.groupOf(Codes.Features.Master).title());
        assertEquals("システム", MenuLayout.groupOf(Codes.Features.SysDbLoad).title());
        assertEquals("グループ", MenuLayout.groupOf(Codes.Features.ConsolPackage).title());
    }

    @Test
    void 表示できない機能は落とし_空になった流れと区分も出さない() {
        var visible = List.of(Codes.Features.ExpenseNew, Codes.Features.ExpenseList, Codes.Features.ConstProject);
        var groups = MenuLayout.resolve(visible);

        assertEquals(List.of("home", "request", "industry"), groups.stream().map(MenuGroup::id).toList());
        assertEquals(List.of(MenuLayout.HomeKey), keysOf(groups.get(0)));
        assertEquals(1, groups.get(1).lanes().size());
        assertEquals(1, groups.get(2).lanes().size());
        assertEquals("工事", groups.get(2).lanes().get(0).title());
        assertTrue(groups.stream().noneMatch(g -> g.id().equals("group")));
    }

    @Test
    void 業務メニューを含めない指定ができる() {
        var groups = MenuLayout.resolve(List.of(Codes.Features.Dashboard), false);
        assertEquals(List.of(Codes.Features.Dashboard),
                groups.stream().flatMap(g -> g.items().stream()).map(MenuItemDef::key).toList());
    }

    @Test
    void メニューに無い機能はその他に出て消えない() {
        var groups = MenuLayout.resolve(List.of(Codes.Features.Master, "future.feature"));

        var other = groups.get(groups.size() - 1);
        assertEquals(MenuLayout.OtherGroupId, other.id());
        assertEquals(1, other.items().size());
        assertEquals("future.feature", other.items().get(0).key());
        assertNull(MenuLayout.groupOf("future.feature"));
        assertEquals(MenuLayout.Glyphs.Page, MenuLayout.glyphOf("future.feature"));
    }

    @Test
    void どの機能にもアイコンがある() {
        for (var i : MenuLayout.groups().stream().flatMap(g -> g.items().stream()).toList()) {
            assertEquals(1, i.glyph().length());
            var c = i.glyph().charAt(0);
            assertTrue(c >= '' && c <= '', "私用領域 (Segoe Fluent Icons) でない: " + i.key());
        }
    }
}
