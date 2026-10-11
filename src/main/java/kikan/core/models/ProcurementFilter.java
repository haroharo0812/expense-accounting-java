package kikan.core.models;

import java.time.LocalDate;

/** 見積・発注の検索条件。 */
public class ProcurementFilter {
    public LocalDate from;
    public LocalDate to;
    public String status;
    public String partnerCode;
    public Integer requestId;
    public String keyword;

    /** 自分が作成したものだけに絞る。 */
    public Integer createdByUserId;
}
