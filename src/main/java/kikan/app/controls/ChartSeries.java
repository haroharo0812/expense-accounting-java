package kikan.app.controls;

import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * グラフの 1 系列 (C# の ChartSeries)。
 *
 * <pre>
 * C#: new ChartSeries("収益", Ui.Primary, list.Select(x => x.Revenue)) { AsLine = true }
 * Java: var s = new ChartSeries("収益", Ui.Primary, list.stream().map(x -> x.revenue).toList()); s.asLine = true;
 * </pre>
 */
public final class ChartSeries {
    public ChartSeries(String name, Color color, Iterable<? extends BigDecimal> values) {
        this.name = name;
        this.color = color;
        this.values = new ArrayList<>();
        for (var v : values) this.values.add(v == null ? BigDecimal.ZERO : v);
    }

    public ChartSeries(String name, Color color, BigDecimal... values) {
        this(name, color, Arrays.asList(values));
    }

    public final String name;
    public final Color color;
    public final List<BigDecimal> values;

    /** 折れ線として描くか (棒グラフに 1 本だけ線を重ねたいときに使う)。 */
    public boolean asLine;

    /** C# のオブジェクト初期化子 { AsLine = true } の代わり。 */
    public ChartSeries asLine(boolean value) {
        asLine = value;
        return this;
    }
}
