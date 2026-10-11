package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 社員ごとの固定支給控除。 */
public class EmployeePay {
    public int employeePayId;
    public int employeeId;
    public String payItemCode = "";
    public String payItemName;
    public String itemType;
    public BigDecimal amount = BigDecimal.ZERO;
    public LocalDate validFrom;
    public LocalDate validTo;
    public String remarks;

    /** 指定した日に有効な設定か。 */
    public boolean isValidOn(LocalDate date) {
        return (validFrom == null || !validFrom.isAfter(date)) &&
            (validTo == null || !validTo.isBefore(date));
    }
}
