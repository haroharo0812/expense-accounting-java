package kikan.core.models;

import java.time.LocalDate;

/** 汎用申請の検索条件。 */
public class GeneralRequestFilter {
    public LocalDate from;
    public LocalDate to;
    public String status;
    public String requestTypeCode;
    public Integer applicantUserId;
    public String deptCode;
    public String keyword;
}
