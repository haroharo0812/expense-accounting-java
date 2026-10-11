package kikan.app.controls;

/**
 * グラフの種類 (C# の ChartKind)。
 * 定数名は C# と同じ (ChartKind.Bar / Line / Pie / HorizontalBar)。
 */
public enum ChartKind {
    /** 縦棒。系列が複数あれば横に並べる。 */
    Bar,

    /** 折れ線。 */
    Line,

    /** 円。系列は 1 つだけ使う。 */
    Pie,

    /** 横棒。項目名が長いときに読みやすい。 */
    HorizontalBar,
}
