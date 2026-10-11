package kikan.core.models;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/*====================================================================
 * 「選べるもの」の一覧
 *
 * BI 画面に出せる指標と、帳票が持つ列の定義。
 * データベースではなくプログラムが持つ。理由は 2 つ。
 *
 *   ・指標や列は、集計する処理と一対一で結びついている。
 *     片方だけデータベースで増やしても、出すものが無い。
 *   ・こちらに持っておけば、列が増えても設定表を作り直さずに済む。
 *     利用者が変えた分だけが m_bi_layout / m_report_layout に入る。
 *
 * ブラウザ版の bi-catalog.js / report-catalog.js と同じ内容にすること。
 * 食い違うと、片方で作った設定がもう片方で行方不明になる。
 *==================================================================*/

/** BI 画面に出せる指標。 */
public final class BiMetricCatalog {
    private BiMetricCatalog() { }

    public static final String MonthlyRevenueExpense = "TREND_RE";
    public static final String MonthlyProfit = "TREND_PROFIT";
    public static final String MonthlyRevenueCumulative = "TREND_CUM";
    public static final String BudgetAchievement = "TREND_RATE";
    public static final String DeptRevenue = "DEPT_REVENUE";
    public static final String DeptProfit = "DEPT_PROFIT";
    public static final String DeptMarginRate = "DEPT_MARGIN";
    public static final String ExpenseBreakdown = "EXPENSE_BREAKDOWN";

    public static final BiMetric[] All = {
        metric(MonthlyRevenueExpense,
            "月次の収益と費用",
            "月ごとの収益・費用と、収益の予算を並べます。",
            new String[] { ChartKinds.Bar, ChartKinds.Line, ChartKinds.Table },
            ChartKinds.Bar, false, false),
        metric(MonthlyProfit,
            "月次の利益の推移",
            "月ごとの利益を、実績と予算で並べます。",
            new String[] { ChartKinds.Line, ChartKinds.Bar, ChartKinds.Table },
            ChartKinds.Line, false, false),
        metric(MonthlyRevenueCumulative,
            "売上高の累計",
            "期首からの売上高の積み上がりを、実績と予算で見ます。",
            new String[] { ChartKinds.Line, ChartKinds.Bar, ChartKinds.Table },
            ChartKinds.Line, false, false),
        metric(BudgetAchievement,
            "月次の予算達成率",
            "月ごとの売上高が、その月の予算の何 % かを見ます。",
            new String[] { ChartKinds.Bar, ChartKinds.Line, ChartKinds.Table },
            ChartKinds.Bar, false, false),
        metric(DeptRevenue,
            "部門別の売上高",
            "部門ごとの売上高を比べます。",
            new String[] { ChartKinds.HorizontalBar, ChartKinds.Bar, ChartKinds.Pie, ChartKinds.Table },
            ChartKinds.HorizontalBar, true, true),
        metric(DeptProfit,
            "部門別の営業利益",
            "部門ごとの営業利益を比べます。赤字の部門も分かります。",
            new String[] { ChartKinds.HorizontalBar, ChartKinds.Bar, ChartKinds.Table },
            ChartKinds.HorizontalBar, true, true),
        metric(DeptMarginRate,
            "部門別の限界利益率",
            "売上高に対する限界利益の割合を、部門ごとに比べます。",
            new String[] { ChartKinds.HorizontalBar, ChartKinds.Bar, ChartKinds.Table },
            ChartKinds.HorizontalBar, true, true),
        metric(ExpenseBreakdown,
            "費用の内訳",
            "費用を勘定科目ごとに分けて、大きいものを見ます。",
            new String[] { ChartKinds.Pie, ChartKinds.HorizontalBar, ChartKinds.Table },
            ChartKinds.Pie, true, true),
    };

    /** C# のオブジェクト初期化子 (new() { Key = ..., ... }) の代わり。 */
    private static BiMetric metric(String key, String name, String description, String[] allowedKinds,
        String defaultKind, boolean supportsTopN, boolean supportsSort) {
        var m = new BiMetric();
        m.key = key;
        m.name = name;
        m.description = description;
        m.allowedKinds = allowedKinds;
        m.defaultKind = defaultKind;
        m.supportsTopN = supportsTopN;
        m.supportsSort = supportsSort;
        return m;
    }

    public static BiMetric find(String key) {
        return Arrays.stream(All).filter(m -> Objects.equals(m.key, key)).findFirst().orElse(null);
    }

    public static String nameOf(String key) {
        var m = find(key);
        return m != null && m.name != null ? m.name : key;
    }

    /** 何も設定が無いときに出す並び。今までの画面と同じ 4 枚。 */
    public static List<BiLayoutCard> defaultCards() {
        var cards = new ArrayList<BiLayoutCard>();

        add(cards, MonthlyRevenueExpense, ChartKinds.Bar, 1, 0, SortModes.None);
        add(cards, ExpenseBreakdown, ChartKinds.Pie, 1, 8, SortModes.Desc);
        add(cards, MonthlyProfit, ChartKinds.Line, 1, 0, SortModes.None);
        add(cards, DeptRevenue, ChartKinds.HorizontalBar, 1, 0, SortModes.Desc);

        /* ここから下は既定では隠しておく。設定画面で出せることが分かるよう、
           行そのものは作っておく。 */
        add(cards, MonthlyRevenueCumulative, ChartKinds.Line, 1, 0, SortModes.None);
        add(cards, BudgetAchievement, ChartKinds.Bar, 1, 0, SortModes.None);
        add(cards, DeptProfit, ChartKinds.HorizontalBar, 1, 0, SortModes.Desc);
        add(cards, DeptMarginRate, ChartKinds.HorizontalBar, 1, 0, SortModes.Desc);

        for (var c : cards.subList(Math.min(4, cards.size()), cards.size())) c.isVisible = false;
        return cards;
    }

    /** C# の DefaultCards 内のローカル関数 Add。 */
    private static void add(List<BiLayoutCard> cards, String metric, String kind, int span, int topN, String sort) {
        int no = cards.size() + 1;
        var card = new BiLayoutCard();
        card.cardNo = no;
        card.metricKey = metric;
        card.chartKind = kind;
        card.columnSpan = span;
        card.topN = topN;
        card.sortMode = sort;
        card.displayOrder = no * 10;
        card.isVisible = true;
        /* 横棒と円は 1 本ずつ数字を添えたほうが読みやすい。
           縦棒・折れ線は本数が多く、書くと重なるので添えない */
        card.showValue = ChartKinds.HorizontalBar.equals(kind) || ChartKinds.Pie.equals(kind);
        cards.add(card);
    }
}
