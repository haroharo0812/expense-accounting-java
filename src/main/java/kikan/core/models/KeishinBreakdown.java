package kikan.core.models;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 経審の計算結果の内訳 (画面に出す)。 */
public final class KeishinBreakdown {
    public BigDecimal x1 = BigDecimal.ZERO;
    public BigDecimal x2 = BigDecimal.ZERO;
    public BigDecimal y = BigDecimal.ZERO;
    public BigDecimal z = BigDecimal.ZERO;
    public BigDecimal w = BigDecimal.ZERO;
    public BigDecimal p = BigDecimal.ZERO;

    /** 重み 1 つ (C# のタプル (string Key, string Name, decimal Weight))。 */
    public record Weight(String key, String name, BigDecimal weight) { }

    /** 総合評定値の重み。 */
    public static final Weight[] Weights = {
        new Weight("X1", "完成工事高",         new BigDecimal("0.25")),
        new Weight("X2", "自己資本額・利益額", new BigDecimal("0.15")),
        new Weight("Y",  "経営状況",           new BigDecimal("0.20")),
        new Weight("Z",  "技術力",             new BigDecimal("0.25")),
        new Weight("W",  "その他審査項目",     new BigDecimal("0.15")),
    };

    public BigDecimal valueOf(String key) {
        return switch (key) {
            case "X1" -> x1;
            case "X2" -> x2;
            case "Y" -> y;
            case "Z" -> z;
            case "W" -> w;
            case null, default -> BigDecimal.ZERO;
        };
    }

    public final List<String> notes = new ArrayList<>();
}
