package kikan.core.models;

import java.math.BigDecimal;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;

/** 2 つの記録を比べた結果。 */
public final class DbGrowthResult {
    public DbSnapshot from = new DbSnapshot();
    public DbSnapshot to = new DbSnapshot();
    public List<DbGrowthRow> rows = new ArrayList<>();

    /** 期間の日数。同じ日なら 0。 */
    public int days() {
        if (to.takenAt == null || from.takenAt == null) return 0;
        return (int) Math.max(0, ChronoUnit.DAYS.between(from.takenAt.toLocalDate(), to.takenAt.toLocalDate()));
    }

    public long rowDelta() { return to.totalRows - from.totalRows; }
    public long kbDelta() { return to.totalKb - from.totalKb; }

    /** 1 日あたりの増え方 (KB)。期間が 0 日なら null。 */
    public BigDecimal kbPerDay() {
        return days() > 0 ? Dec.round(Dec.div(BigDecimal.valueOf(kbDelta()), days()), 1) : null;
    }

    /**
     * いまの増え方が続いたとき、データファイルの空きを使い切るまでの日数。
     * 増えていない (または減っている) ときは null。
     */
    public Integer daysUntilFull() {
        var perDay = kbPerDay();
        if (perDay == null || perDay.signum() <= 0) return null;
        return Dec.floor(Dec.div(BigDecimal.valueOf(to.dataFreeKb()), perDay)).intValue();
    }
}
