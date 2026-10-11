package kikan.core.models;

import java.math.BigDecimal;

/** ダッシュボードの集計値。 */
public class DashboardSummary {
    public int myDraftCount;
    public int myPendingCount;
    public int myReturnedCount;
    public int approvalWaitingCount;
    public int generalApprovalWaitingCount;
    public int myGeneralPendingCount;
    public int myGeneralDraftCount;

    /** 経費・汎用をあわせた承認待ち件数。 */
    public int totalApprovalWaitingCount() {
        return approvalWaitingCount + generalApprovalWaitingCount;
    }
    public int unjournalizedCount;
    public BigDecimal unjournalizedAmount = BigDecimal.ZERO;
    public int unpostedJournalCount;
    public int openPayableCount;
    public BigDecimal openPayableAmount = BigDecimal.ZERO;
    public int overduePayableCount;
    public BigDecimal monthExpenseAmount = BigDecimal.ZERO;
    public String currentPeriodLabel = "";
}
