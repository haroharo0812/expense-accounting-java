package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;

/** 2 つの記録を比べた結果 (テーブル 1 つぶん)。 */
public final class DbGrowthRow {
    public String tableName = "";
    public String featureName = "";
    public String categoryName = "";
    public String role = "";

    public long fromRows;
    public long toRows;
    public long fromKb;
    public long toKb;

    /** 期間中の読み書き。途中で 0 に戻っていたら後の値をそのまま使う。 */
    public long reads;
    public long writes;

    /** 読み書きの回数が期間の途中で 0 に戻ったか。 */
    public boolean counterReset;

    public long rowDelta() { return toRows - fromRows; }
    public long kbDelta() { return toKb - fromKb; }

    public BigDecimal rowPercent() {
        return fromRows > 0
            ? Dec.round(Dec.div(BigDecimal.valueOf(rowDelta()).multiply(Dec.HUNDRED), fromRows), 1)
            : (toRows > 0 ? Dec.HUNDRED : BigDecimal.ZERO);
    }
}
