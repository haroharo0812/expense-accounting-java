package kikan.core.models;

import java.time.LocalDate;
import java.time.LocalDateTime;
import kikan.core.Fmt;

public class FiscalYear {
    public int year;
    public LocalDate startDate;
    public LocalDate endDate;
    public String status = Codes.YearOpen;
    public LocalDateTime closedAt;
    public Integer closedByUserId;

    public boolean isClosed() {
        return Codes.YearClosed.equals(status);
    }

    @Override
    public String toString() {
        return year + "年度 (" + Fmt.d(startDate, "yyyy/MM/dd") + "〜" + Fmt.d(endDate, "yyyy/MM/dd") + ")";
    }
}
