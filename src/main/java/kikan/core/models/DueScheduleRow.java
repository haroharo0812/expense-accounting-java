package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 期日が来る予定の 1 件。
 * 請求書・受取証書 (入金) と、債務・支払証書 (支払) を 1 つに並べたもの。
 * 元はビュー v_due_schedule。
 */
public final class DueScheduleRow {
    public String direction = Codes.DueIn;
    public String sourceType = "";
    public int sourceId;
    public String sourceNo = "";
    public LocalDate dueDate;
    public String partnerCode;
    public String partnerName;
    public String instrumentType = Codes.SettleTransfer;
    public BigDecimal amount = BigDecimal.ZERO;
    public String description;

    public String directionName() { return Codes.dueDirectionName(direction); }

    public String instrumentName() { return Codes.dueInstrumentName(instrumentType); }

    public String sourceTypeName() {
        return switch (sourceType) {
            case "NOTE"    -> "証書";
            case "INVOICE" -> "請求";
            case "PAYABLE" -> "債務";
            case null, default -> sourceType;
        };
    }

    public boolean isIn() { return Codes.DueIn.equals(direction); }

    public boolean isOverdue() { return dueDate != null && dueDate.isBefore(LocalDate.now()); }

    /** 入金なら正、支払なら負。資金の増減として見るときに使う。 */
    public BigDecimal signedAmount() { return isIn() ? amount : amount.negate(); }
}
