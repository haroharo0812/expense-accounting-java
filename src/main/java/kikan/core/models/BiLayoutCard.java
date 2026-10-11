package kikan.core.models;

/** BI 画面のカード 1 枚。 */
public final class BiLayoutCard {
    public int cardNo;
    public String metricKey = "";

    /** 見出し。空なら指標の名前をそのまま使う。 */
    public String title;

    public String chartKind = ChartKinds.Bar;

    /** 上位何件までにするか。0 = すべて。 */
    public int topN;

    /** 横に何列ぶんを占めるか。 */
    public int columnSpan = 1;

    public boolean showLegend = true;
    public boolean showValue;
    public String sortMode = SortModes.None;
    public int displayOrder;
    public boolean isVisible = true;

    /** 設定画面で見出しが空のときに出す名前。 */
    public String effectiveTitle() {
        if (title == null || title.isBlank()) {
            var m = BiMetricCatalog.find(metricKey);
            return m != null && m.name != null ? m.name : metricKey;
        }
        return title;
    }

    /** C# の MemberwiseClone() と同じく、全フィールドを写した複製を返す。 */
    @Override
    public BiLayoutCard clone() {
        var c = new BiLayoutCard();
        c.cardNo = cardNo;
        c.metricKey = metricKey;
        c.title = title;
        c.chartKind = chartKind;
        c.topN = topN;
        c.columnSpan = columnSpan;
        c.showLegend = showLegend;
        c.showValue = showValue;
        c.sortMode = sortMode;
        c.displayOrder = displayOrder;
        c.isVisible = isVisible;
        return c;
    }
}
