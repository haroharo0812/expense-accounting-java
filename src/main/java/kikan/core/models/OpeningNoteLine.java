package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import kikan.core.Fmt;

/** 手形・でんさいの証書別明細 1 行。 */
public final class OpeningNoteLine {
    public int lineId;
    public int openingId;
    public int lineNo;

    public String noteDirection = Codes.NoteReceive;
    public String noteType = "PROMISSORY";
    public String noteNo = "";
    public String partnerCode = "";
    public String partnerName;
    public LocalDate issueDate;
    public LocalDate dueDate = LocalDate.now();
    public String bankName;

    public String accountCode = "";
    public String accountName;
    public String deptCode = "";
    public String deptName;
    public BigDecimal amount = BigDecimal.ZERO;
    public String remarks;

    public String directionName() { return Codes.noteDirectionName(noteDirection); }

    /** 基準日から期日までの日数。資金繰りの見通しに使う。 */
    public int daysToDue(LocalDate baseDate) { return (int) ChronoUnit.DAYS.between(baseDate, dueDate); }

    @Override
    public String toString() {
        return directionName() + " " + noteNo + " " + Fmt.d(dueDate, "yyyy-MM-dd") + " " + Fmt.n0(amount);
    }
}
