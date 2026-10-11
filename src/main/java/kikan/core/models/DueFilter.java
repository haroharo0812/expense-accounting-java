package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 期日の絞り込み条件。集計と明細で同じものを使う。 */
public final class DueFilter {
    public LocalDate from;
    public LocalDate to;

    /** IN / OUT。null なら両方。 */
    public String direction;

    public String partnerCode;
    public String instrumentType;

    /** MONTH または WEEK。 */
    public String unit = "MONTH";

    /** 残高の推移を出すときの、始まりの残高。 */
    public BigDecimal openingBalance = BigDecimal.ZERO;
}
