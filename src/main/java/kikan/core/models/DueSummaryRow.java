package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import kikan.core.Fmt;

/** 月別 / 週別のまとめ 1 行。 */
public final class DueSummaryRow {
    public LocalDate bucket;
    public String unit = "MONTH";
    public BigDecimal inAmount = BigDecimal.ZERO;
    public BigDecimal outAmount = BigDecimal.ZERO;
    public int inCount;
    public int outCount;

    /** この期までの累計残高。並べ直したあとに入れる。 */
    public BigDecimal balance = BigDecimal.ZERO;

    public BigDecimal netAmount() { return inAmount.subtract(outAmount); }

    public String bucketName() {
        return "WEEK".equals(unit)
            ? Fmt.d(bucket, "MM/dd") + " の週"
            : Fmt.d(bucket, "yyyy年M月");
    }
}
