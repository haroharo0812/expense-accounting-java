package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import kikan.core.Dec;

/** 作業区の負荷 (山積み) 1 行。 */
public final class WorkcenterLoad {
    public int loadId;
    public int planId;
    public String workcenterCode = "";
    public String workcenterName;
    public LocalDate loadDate;
    public BigDecimal capacityHours = BigDecimal.ZERO;
    public BigDecimal loadHours = BigDecimal.ZERO;
    public BigDecimal loadRate = BigDecimal.ZERO;
    public boolean isOverload;

    public BigDecimal freeHours() { return Dec.max(BigDecimal.ZERO, capacityHours.subtract(loadHours)); }
    public BigDecimal shortHours() { return Dec.max(BigDecimal.ZERO, loadHours.subtract(capacityHours)); }
}
