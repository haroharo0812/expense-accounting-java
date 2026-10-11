package kikan.core.models;

import java.time.LocalDate;

/** 製造・在庫の検索条件。 */
public final class ManufacturingFilter {
    public LocalDate from;
    public LocalDate to;
    public String status;
    public String productCode;
    public String stockState;
    public String deptCode;
    public String keyword;
}
