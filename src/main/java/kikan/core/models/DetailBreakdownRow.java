package kikan.core.models;

import java.math.BigDecimal;

/** 種類ごとの件数と金額。絞り込みの目安に使う。 */
public final class DetailBreakdownRow {
    public String sourceType = "";
    public int count;
    public BigDecimal totalAmount = BigDecimal.ZERO;

    /** (C# では [JsonIgnore]) */
    public String sourceTypeName() { return Codes.detailSourceName(sourceType); }
}
