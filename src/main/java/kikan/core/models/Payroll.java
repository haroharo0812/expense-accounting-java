package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Fmt;

/** 給与計算 (年月ごとに 1 件)。 */
public class Payroll {
    public int payrollId;

    /** 対象年月 (yyyyMM)。 */
    public String periodYm = Fmt.d(LocalDate.now(), "yyyyMM");

    public LocalDate payDate = LocalDate.now();
    public String title = "";
    public String status = Codes.PayrollDraft;
    public BigDecimal totalEarning = BigDecimal.ZERO;
    public BigDecimal totalDeduction = BigDecimal.ZERO;
    public BigDecimal totalNet = BigDecimal.ZERO;
    public int employeeCount;
    public Integer journalId;
    public String journalNo;
    public LocalDateTime fixedAt;
    public Integer fixedByUserId;
    public String remarks;
    public LocalDateTime createdAt;
    public LocalDateTime updatedAt;
    public byte[] rowVer;

    public List<PayrollDetail> details = new ArrayList<>();

    public String statusName() {
        return Codes.payrollStatusName(status);
    }
    public boolean isFixed() {
        return Codes.PayrollFixed.equals(status);
    }

    /** 確定した給与は再計算しない。 */
    public boolean isEditable() {
        return !isFixed();
    }

    /** 「2026年9月分」のような表記。 */
    public String periodText() {
        return periodYm.length() == 6 ? periodYm.substring(0, 4) + "年" + Integer.parseInt(periodYm.substring(4)) + "月分" : periodYm;
    }

    /** 年月の 1 日。集計の基準日に使う。 */
    public LocalDate periodStart() {
        if (periodYm.length() != 6) return LocalDate.now();
        int y, m;
        try {
            y = Integer.parseInt(periodYm.substring(0, 4));
            m = Integer.parseInt(periodYm.substring(4));
        } catch (NumberFormatException ex) {
            return LocalDate.now();
        }
        return LocalDate.of(y, m, 1);
    }
}
