package kikan.core.models;

import java.math.BigDecimal;

/** 決済手段ごとのまとめ 1 行。振込と手形の比率を見る。 */
public final class DueInstrumentRow {
    public String direction = Codes.DueIn;
    public String instrumentType = "";
    public BigDecimal amount = BigDecimal.ZERO;
    public int count;

    public String directionName() { return Codes.dueDirectionName(direction); }

    public String instrumentName() { return Codes.dueInstrumentName(instrumentType); }
}
