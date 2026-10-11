package kikan.core.models;

import java.math.BigDecimal;

public class ExpenseCategory {
    public String categoryCode = "";
    public String categoryName = "";
    public String accountCode = "";
    public String accountName;
    public String defaultTaxCode = "";
    public BigDecimal limitPerLine;
    public BigDecimal receiptRequiredOver = BigDecimal.ZERO;
    public boolean requiresPartner;
    public boolean requiresAttendees;
    public String description;
    public int displayOrder;
    public boolean isActive = true;

    @Override
    public String toString() {
        return categoryCode + " " + categoryName;
    }
}
