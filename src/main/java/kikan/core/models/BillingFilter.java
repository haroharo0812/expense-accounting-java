package kikan.core.models;

import java.time.LocalDate;

/** 請求・入金の検索条件。 */
public class BillingFilter {
    public LocalDate from;
    public LocalDate to;
    public String status;
    public String partnerCode;
    public String keyword;

    /** 未入金 (発行済・一部入金) のみに絞る。 */
    public boolean openOnly;

    /** 入金期日を過ぎたものだけに絞る。 */
    public boolean overdueOnly;
}
