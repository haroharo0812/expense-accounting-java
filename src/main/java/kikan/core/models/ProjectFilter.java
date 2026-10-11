package kikan.core.models;

import java.time.LocalDate;

/** 工事の検索条件。 */
public final class ProjectFilter {
    public LocalDate from;
    public LocalDate to;
    public String status;
    public String partnerCode;
    public String deptCode;
    public Integer managerUserId;
    public String keyword;
    public boolean activeOnly;
}
