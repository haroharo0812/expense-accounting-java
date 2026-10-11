package kikan.core.models;

/** BI 画面に出せる指標。増やすときは BiMetricCatalog に足す。 */
public final class BiMetric {
    public String key = "";
    public String name = "";
    public String description = "";

    /** この指標に向いた形。設定画面ではこの中から選ばせる。 */
    public String[] allowedKinds = ChartKinds.All;

    public String defaultKind = ChartKinds.Bar;

    /** 上位 N 件の指定が効くか (区分別の指標だけ意味がある)。 */
    public boolean supportsTopN;

    /** 並べ替えが効くか。月次の推移は並べ替えると意味を失う。 */
    public boolean supportsSort;
}
