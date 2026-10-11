package kikan.core.models;

import java.time.LocalDate;

/** 販売見積・粗利の検索条件。 */
public final class SalesFilter {
    public LocalDate from;
    public LocalDate to;
    public String status;
    public String partnerCode;
    public String deptCode;
    public Integer createdByUserId;
    public String keyword;
}
