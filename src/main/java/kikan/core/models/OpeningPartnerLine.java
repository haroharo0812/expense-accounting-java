package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import kikan.core.Fmt;

/** 売掛金 / 買掛金の取引先別明細 1 行。 */
public final class OpeningPartnerLine {
    public int lineId;
    public int openingId;
    public int lineNo;

    /** AR (売掛金) か AP (買掛金) か。 */
    public String section = Codes.OpeningAr;

    public String partnerCode = "";
    public String partnerName;

    /** 前のシステムでの請求番号 / 仕入番号。 */
    public String documentNo;
    public LocalDate documentDate;
    public LocalDate dueDate;

    public String accountCode = "";
    public String accountName;
    public String deptCode = "";
    public String deptName;
    public BigDecimal amount = BigDecimal.ZERO;
    public String remarks;

    /** 期日を過ぎているか (基準日で見る)。移行直後の督促の手がかりになる。 */
    public boolean isOverdueOn(LocalDate baseDate) { return dueDate != null && dueDate.isBefore(baseDate); }

    @Override
    public String toString() { return (partnerName != null ? partnerName : partnerCode) + " " + Fmt.n0(amount); }
}
