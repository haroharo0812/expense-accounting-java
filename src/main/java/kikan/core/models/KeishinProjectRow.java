package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 工事経歴書の 1 行。 */
public final class KeishinProjectRow {
    public String projectCode = "";
    public String projectName = "";
    public String partnerName;
    public String constTypeCode;
    public String constTypeName;
    public String orderType = Codes.OrderPrime;
    public boolean isPublicWork;
    public boolean isJv;
    public String siteAddress;
    public LocalDate startDate;
    public LocalDate actualEndDate;
    public BigDecimal contractAmount = BigDecimal.ZERO;
    public Integer completionFiscalYear;
    public String chiefEngineerName;
    public String engineerRole;

    public String orderTypeName() { return Codes.orderTypeName(orderType); }
    public String publicText() { return isPublicWork ? "公共" : "民間"; }
    public String jvText() { return isJv ? "JV" : "単独"; }
    public String engineerRoleName() {
        return switch (engineerRole) {
            case "SUPER" -> "監理技術者";
            case "CHIEF" -> "主任技術者";
            case null, default -> "";
        };
    }
}
