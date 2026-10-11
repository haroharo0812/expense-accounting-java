package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/** 承認待ち一覧の1行。 */
public class ApprovalInboxItem {
    public int requestId;
    public String requestNo = "";
    public LocalDate requestDate;
    public String applicantName = "";
    public String deptName = "";
    public String title = "";
    public BigDecimal totalAmount = BigDecimal.ZERO;
    public int stepNo;
    public String stepName = "";
    public LocalDateTime submittedAt;

    /** 申請からの経過日数。 */
    public int elapsedDays() {
        return submittedAt == null ? 0 : (int) ChronoUnit.DAYS.between(submittedAt.toLocalDate(), LocalDate.now());
    }
}
