package kikan.core.models;

import java.time.LocalDate;

public final class SubcontractFilter {
    public String status;
    public String partnerCode;
    public boolean overdueOnly;
    public LocalDate from;
    public LocalDate to;
}
