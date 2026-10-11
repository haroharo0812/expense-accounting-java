package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 明細検索の結果。 */
public final class DetailResult {
    public List<DetailRow> rows = new ArrayList<>();
    public int count() { return rows.size(); }

    /** 上限に当たって、まだ先があるか。 */
    public boolean hasMore;

    public int limit;
    public BigDecimal totalAmount = BigDecimal.ZERO;

    /** 実際に探した日付の範囲。期間から直したときに入る。 */
    public LocalDate rangeFrom;
    public LocalDate rangeTo;
}
