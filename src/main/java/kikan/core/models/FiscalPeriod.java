package kikan.core.models;

import java.time.LocalDate;
import java.time.LocalDateTime;
import kikan.core.Fmt;

public class FiscalPeriod {
    public int fiscalYear;
    public int periodNo;
    public LocalDate startDate;
    public LocalDate endDate;
    public String status = Codes.PeriodOpen;
    public LocalDateTime closedAt;
    public Integer closedByUserId;

    public boolean isClosed() {
        return Codes.PeriodClosed.equals(status);
    }

    public String displayName() {
        return periodNo == 13
            ? fiscalYear + "年度 決算整理"
            : Fmt.d(startDate, "yyyy年MM月") + " (第" + periodNo + "期間)";
    }

    @Override
    public String toString() {
        return displayName();
    }
}
