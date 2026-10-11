package kikan.core.models;

/*====================================================================
 * 表示レイアウト
 *
 * 画面の見た目を、プログラムを直さずに変えるための設定。
 *
 *   BiLayout      : BI 画面に、どのカードを、どの形で、何枚並べるか
 *   ReportLayout  : 帳票に、どの列を、どの順・幅・書式で出すか (＋用紙)
 *
 * 「選べるもの」の一覧 (指標・列) はプログラムが持ち (BiMetricCatalog /
 * ReportCatalog)、データベースには利用者が既定から変えた分だけを入れる。
 * こうしておくと、あとから指標や列が増えても設定表を作り直さずに済む。
 *==================================================================*/

/*--------------------------------------------------------------------
 * BI 画面
 *------------------------------------------------------------------*/

/** グラフの形。 */
public final class ChartKinds {
    private ChartKinds() { }

    public static final String Bar = "BAR";
    public static final String Line = "LINE";
    public static final String HorizontalBar = "HBAR";
    public static final String Pie = "PIE";
    public static final String Table = "TABLE";

    public static String name(String kind) {
        return switch (kind) {
            case Bar -> "棒グラフ";
            case Line -> "折れ線";
            case HorizontalBar -> "横棒";
            case Pie -> "円グラフ";
            case Table -> "表";
            case null, default -> kind;
        };
    }

    public static final String[] All = { Bar, Line, HorizontalBar, Pie, Table };
}
