package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 申告書 (確定保存)。 */
public class TaxReturn {
    public int taxReturnId;
    public int fiscalYear;
    public String returnType = TaxCodes.ReturnConsumption;
    public String taxMethod;
    public LocalDate periodFrom;
    public LocalDate periodTo;
    public BigDecimal taxableBase = BigDecimal.ZERO;
    public BigDecimal nationalTax = BigDecimal.ZERO;
    public BigDecimal localTax = BigDecimal.ZERO;
    public BigDecimal totalTax = BigDecimal.ZERO;
    public String status = TaxCodes.ReturnDraft;
    public LocalDateTime fixedAt;
    public Integer fixedByUserId;
    public String fixedByName;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;

    public List<TaxReturnLine> lines = new ArrayList<>();

    public String returnTypeName() {
        return TaxCodes.returnTypeName(returnType);
    }
    public String statusName() {
        return TaxCodes.returnStatusName(status);
    }
    public String methodName() {
        return taxMethod == null ? "" : TaxCodes.methodName(taxMethod);
    }
    public boolean isFixed() {
        return TaxCodes.ReturnFixed.equals(status);
    }
}
