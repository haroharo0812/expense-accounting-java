package kikan.core.navigation;

import kikan.core.models.Codes;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * WinForms 版・ASP.NET 版 (と Java 版) で共有するメニュー構成。
 *
 * m_feature の CategoryName は Web 版と共有しているため変えず、
 * 画面側はここで<b>業務の流れ</b>に沿って並べ直す。
 *   - 業種別業務 : 購買・販売 / 工事 / 製造 / 製造小売 を、業務を進める順に並べる
 *   - 経理財務・人事総務 : 業種に関係なく会社全体で行う業務をまとめる
 *   - 検索・BI分析 : 帳票 (検索系) と BI をまとめる
 *   - グループ / 管理 / システム : 従来どおり
 * ここに載っていない機能 (あとから m_feature に足したもの) は「その他」に出るので、
 * 載せ忘れても画面から消えることはない。
 */
public final class MenuLayout {
    private MenuLayout() { }

    /** 業務メニュー画面 (ログイン直後に開く)。m_feature には無く、すべての版に共通の画面。 */
    public static final String HomeKey = "home.menu";

    /** 載っていない機能を集める区分の ID。 */
    public static final String OtherGroupId = "other";

    /** Segoe Fluent Icons の文字。 */
    public static final class Glyphs {
        private Glyphs() { }

        public static final String Menu = "\uE700";
        public static final String Home = "\uE80F";
        public static final String Dashboard = "\uF246";
        public static final String Message = "\uE8BD";
        public static final String Add = "\uE710";
        public static final String Card = "\uE8C7";
        public static final String Check = "\uE73A";
        public static final String Folder = "\uE8F4";
        public static final String Document = "\uE8A5";
        public static final String Checklist = "\uE9D5";
        public static final String Tag = "\uE8EC";
        public static final String Calc = "\uE8EF";
        public static final String Clipboard = "\uF0E3";
        public static final String Cart = "\uE7BF";
        public static final String Swap = "\uE8AB";
        public static final String Invoice = "\uE8A1";
        public static final String Bank = "\uE825";
        public static final String Import = "\uE8B5";
        public static final String Pie = "\uEB05";
        public static final String Project = "\uE8B7";
        public static final String Ruler = "\uEB3C";
        public static final String Contract = "\uEADF";
        public static final String Clock = "\uE823";
        public static final String Gauge = "\uEC4A";
        public static final String Report = "\uE9F9";
        public static final String Flag = "\uE7C1";
        public static final String Nodes = "\uEBD2";
        public static final String Calendar = "\uE787";
        public static final String Gears = "\uE9F5";
        public static final String Box = "\uE7B8";
        public static final String Outsource = "\uE8DE";
        public static final String Shelves = "\uE8F1";
        public static final String Shop = "\uE719";
        public static final String Area = "\uE9D2";
        public static final String Database = "\uEE94";
        public static final String Export = "\uE8E5";
        public static final String Book = "\uE82D";
        public static final String List = "\uE8FD";
        public static final String Page = "\uE7C3";
        public static final String DateTime = "\uEC92";
        public static final String Accept = "\uE8FB";
        public static final String Setting = "\uE713";
        public static final String Contact = "\uE77B";
        public static final String People = "\uE716";
        public static final String Search = "\uE721";
        public static final String Grid = "\uE80A";
        public static final String Sliders = "\uE9E9";
        public static final String UpDown = "\uE8CB";
        public static final String Copy = "\uE8C8";
        public static final String Group = "\uE902";
        public static final String History = "\uE81C";
        public static final String Network = "\uE968";
        public static final String Pulse = "\uE9D9";
        public static final String Sync = "\uE895";
        public static final String Key = "\uE8D7";
        public static final String Logout = "\uE7E8";
        public static final String Chevron = "\uE76C";
        public static final String ChevronDn = "\uE70D";
        public static final String Building = "\uE80A";
        public static final String Apps = "\uE71D";
    }

    private static MenuItemDef i(String key, String glyph) {
        return new MenuItemDef(key, glyph);
    }

    private static MenuLane steps(String title, MenuItemDef... items) {
        return new MenuLane(title, LaneFlow.Steps, List.of(items));
    }

    private static MenuLane set(String title, MenuItemDef... items) {
        return new MenuLane(title, LaneFlow.Set, List.of(items));
    }

    private static final List<MenuGroup> _groups = List.of(
        
        new MenuGroup("home", "ホーム", Glyphs.Home, 0xFF174E80,
            "業務メニューとダッシュボード、社内の掲示板。",
        List.of(
            set("ホーム",
                i(HomeKey, Glyphs.Apps),
                i(Codes.Features.Dashboard, Glyphs.Dashboard),
                i(Codes.Features.Board, Glyphs.Message))
        )),

        new MenuGroup("request", "申請・承認", Glyphs.Document, 0xFF00826F,
            "経費精算・稟議などの申請から承認まで。全社員が使う入口。",
        List.of(
            steps("経費精算",
                i(Codes.Features.ExpenseNew, Glyphs.Add),
                i(Codes.Features.ExpenseList, Glyphs.Card),
                i(Codes.Features.Approval, Glyphs.Check)),
            steps("稟議・作業依頼",
                i(Codes.Features.GeneralNew, Glyphs.Folder),
                i(Codes.Features.GeneralList, Glyphs.Document),
                i(Codes.Features.Task, Glyphs.Checklist))
        )),

        new MenuGroup("industry", "業種別業務", Glyphs.Shop, 0xFF2F6FD0,
            "業種ごとの業務を、仕事を進める順に左から並べています。",
        List.of(
            steps("購買・販売",
                i(Codes.Features.SalesProduct, Glyphs.Tag),
                i(Codes.Features.SalesQuote, Glyphs.Calc),
                i(Codes.Features.ProcQuotation, Glyphs.Clipboard),
                i(Codes.Features.ProcOrder, Glyphs.Cart),
                i(Codes.Features.ProcEdi, Glyphs.Swap),
                i(Codes.Features.ArInvoice, Glyphs.Invoice),
                i(Codes.Features.ArReceipt, Glyphs.Bank),
                i(Codes.Features.ArEbImport, Glyphs.Import),
                i(Codes.Features.SalesProfit, Glyphs.Pie)),
            steps("工事",
                i(Codes.Features.ConstProject, Glyphs.Project),
                i(Codes.Features.ConstEstimate, Glyphs.Ruler),
                i(Codes.Features.ConstAcceptance, Glyphs.Contract),
                i(Codes.Features.ConstLabor, Glyphs.Clock),
                i(Codes.Features.ConstProgress, Glyphs.Gauge),
                i(Codes.Features.ConstCost, Glyphs.Report),
                i(Codes.Features.ConstKeishin, Glyphs.Flag)),
            steps("製造",
                i(Codes.Features.MfgProcess, Glyphs.Nodes),
                i(Codes.Features.MfgPlan, Glyphs.Calendar),
                i(Codes.Features.MfgMrp, Glyphs.Calc),
                i(Codes.Features.MfgLoad, Glyphs.Gears),
                i(Codes.Features.MfgLot, Glyphs.Box),
                i(Codes.Features.MfgSubcontract, Glyphs.Outsource),
                i(Codes.Features.MfgInventory, Glyphs.Shelves)),
            steps("製造小売",
                i(Codes.Features.SpaStore, Glyphs.Shop),
                i(Codes.Features.SpaSalesPlan, Glyphs.Area),
                i(Codes.Features.SpaSellThrough, Glyphs.Pie))
        )),

        new MenuGroup("corporate", "経理財務・人事総務", Glyphs.Bank, 0xFF7A4FB8,
            "業種に関係なく会社全体で行う業務。経理は日々の記帳から決算・申告の順。",
        List.of(
            steps("経理",
                i(Codes.Features.AccOpening, Glyphs.Database),
                i(Codes.Features.AccJournalize, Glyphs.Export),
                i(Codes.Features.AccVoucher, Glyphs.Book),
                i(Codes.Features.AccJournal, Glyphs.List),
                i(Codes.Features.AccPayable, Glyphs.Card),
                i(Codes.Features.Closing, Glyphs.Accept),
                i(Codes.Features.TaxReturn, Glyphs.Clipboard)),
            set("財務 (資金・債権)",
                i(Codes.Features.FinNote, Glyphs.Page),
                i(Codes.Features.FinDueSchedule, Glyphs.DateTime),
                i(Codes.Features.ArEbFormat, Glyphs.Setting)),
            steps("人事総務",
                i(Codes.Features.HrEmployee, Glyphs.Contact),
                i(Codes.Features.HrAssignment, Glyphs.People),
                i(Codes.Features.HrPayroll, Glyphs.Calc),
                i(Codes.Features.HrWithholding, Glyphs.Document))
        )),

        new MenuGroup("analysis", "検索・BI分析", Glyphs.Search, 0xFFC2410C,
            "明細の検索・帳票の出力と、予算から経営分析までの BI。",
        List.of(
            set("検索・帳票",
                i(Codes.Features.RepDetail, Glyphs.Search),
                i(Codes.Features.RepLedger, Glyphs.Book),
                i(Codes.Features.RepTrial, Glyphs.Grid),
                i(Codes.Features.RepStatement, Glyphs.Report),
                i(Codes.Features.RepExpense, Glyphs.Pie),
                i(Codes.Features.RepLayout, Glyphs.Sliders)),
            steps("BI分析",
                i(Codes.Features.BiBudget, Glyphs.Calc),
                i(Codes.Features.BiVariance, Glyphs.UpDown),
                i(Codes.Features.BiManagement, Glyphs.Area),
                i(Codes.Features.BiDashboard, Glyphs.Dashboard),
                i(Codes.Features.BiExport, Glyphs.Copy))
        )),

        new MenuGroup("group", "グループ", Glyphs.Group, 0xFF0E7490,
            "グループ会社の登録と連結決算 (親会社でログインしたときだけ表示)。",
        List.of(
            steps("連結",
                i(Codes.Features.GroupCompany, Glyphs.Group),
                i(Codes.Features.ConsolPackage, Glyphs.Box),
                i(Codes.Features.ConsolWorksheet, Glyphs.Grid),
                i(Codes.Features.ConsolBi, Glyphs.Area),
                i(Codes.Features.ConsolTax, Glyphs.Clipboard))
        )),

        new MenuGroup("admin", "管理", Glyphs.Setting, 0xFF4B5563,
            "マスタの保守と監査ログ。",
        List.of(
            set("管理",
                i(Codes.Features.Master, Glyphs.Setting),
                i(Codes.Features.Audit, Glyphs.History))
        )),

        new MenuGroup("system", "システム", Glyphs.Network, 0xFF4B5563,
            "処理の分散・データベースの状態・デモデータ。",
        List.of(
            set("システム",
                i(Codes.Features.ClusterMonitor, Glyphs.Network),
                i(Codes.Features.SysDbLoad, Glyphs.Pulse),
                i(Codes.Features.SysDbUsage, Glyphs.Database),
                i(Codes.Features.SysDemoData, Glyphs.Sync))
        ))
    );

    /** 定義済みの区分 (「その他」は含まない)。 */
    public static List<MenuGroup> groups() {
        return _groups;
    }

    private record Entry(MenuGroup group, MenuLane lane, MenuItemDef item) { }

    private static final Map<String, Entry> _index = buildIndex();

    /** C# の ToDictionary と同じく、同じキーが 2 回あれば失敗させる。 */
    private static Map<String, Entry> buildIndex() {
        var map = new HashMap<String, Entry>();
        for (var g : _groups)
            for (var l : g.lanes())
                for (var it : l.items()) {
                    if (map.putIfAbsent(it.key(), new Entry(g, l, it)) != null)
                        throw new IllegalArgumentException("An item with the same key has already been added. Key: " + it.key());
                }
        return map;
    }

    /** 機能キーが載っている区分。載っていなければ null。 */
    public static MenuGroup groupOf(String key) {
        var x = _index.get(key);
        return x != null ? x.group() : null;
    }

    /** 機能キーのアイコン。載っていなければ汎用のアイコン。 */
    public static String glyphOf(String key) {
        var x = _index.get(key);
        return x != null ? x.item().glyph() : Glyphs.Page;
    }

    public static List<MenuGroup> resolve(Collection<String> visibleKeys) {
        return resolve(visibleKeys, true);
    }

    /**
     * 表示できる機能だけを残した構成を作る。
     * 空になったレーン・区分は落とし、どこにも載っていない機能は末尾の「その他」へ集める。
     *
     * @param visibleKeys 表示してよい機能キー (並びは m_feature の表示順)。
     * @param includeHome 業務メニュー自体を含めるか。
     */
    public static List<MenuGroup> resolve(Collection<String> visibleKeys, boolean includeHome) {
        var visible = new HashSet<String>(visibleKeys);
        if (includeHome) visible.add(HomeKey);

        var result = new ArrayList<MenuGroup>();
        for (var g : _groups) {
            var lanes = g.lanes().stream()
                    .map(l -> l.withItems(l.items().stream().filter(it -> visible.contains(it.key())).toList()))
                    .filter(l -> !l.items().isEmpty())
                    .toList();
            if (!lanes.isEmpty()) result.add(g.withLanes(lanes));
        }

        var others = new ArrayList<MenuItemDef>();
        for (var k : new LinkedHashSet<>(visibleKeys)) {
            if (!_index.containsKey(k)) others.add(new MenuItemDef(k, Glyphs.Page));
        }
        if (!others.isEmpty()) {
            result.add(new MenuGroup(OtherGroupId, "その他", Glyphs.Apps, 0xFF4B5563,
                    "追加された機能。", List.of(set("その他", others.toArray(MenuItemDef[]::new)))));
        }

        return result;
    }
}
