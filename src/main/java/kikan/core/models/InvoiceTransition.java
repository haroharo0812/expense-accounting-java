package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

public class InvoiceTransition {
    public int transitionId;
    public LocalDate startDate;
    public LocalDate endDate;
    public BigDecimal deductionRate = BigDecimal.ZERO;
    public String description;
}
