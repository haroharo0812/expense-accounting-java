package kikan.core.services;

import java.time.LocalDate;

/** 経費申請の検索条件。 */
public final class ExpenseFilter {
    public LocalDate from;
    public LocalDate to;
    public String status;
    public Integer applicantUserId;
    public String deptCode;
    public String keyword;
    /** true の場合、仕訳未起票 (承認済) のものだけを返す。 */
    public boolean approvedOnly;
}
