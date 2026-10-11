package kikan.core.models;

import java.time.LocalDate;

public final class AcceptanceFilter {
    public String status;
    public String partnerCode;
    public boolean overdueOnly;
    public LocalDate from;
    public LocalDate to;
}
