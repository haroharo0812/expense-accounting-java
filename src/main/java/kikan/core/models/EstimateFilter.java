package kikan.core.models;

import java.time.LocalDate;

/** 積算の一覧検索。 */
public final class EstimateFilter {
    public LocalDate from;
    public LocalDate to;
    public String status;
    public Integer projectId;
    public String keyword;
}
