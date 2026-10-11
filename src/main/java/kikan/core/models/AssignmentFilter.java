package kikan.core.models;

import java.time.LocalDate;

/** 人員手配の絞り込み条件。 */
public class AssignmentFilter {
    public String targetType;
    public Integer targetId;
    public Integer employeeId;
    public String deptCode;
    public String status;

    /** この期間に重なる手配だけを対象にする。 */
    public LocalDate from;
    public LocalDate to;

    /** 取消した手配を含めるか。 */
    public boolean includeCanceled;
}
