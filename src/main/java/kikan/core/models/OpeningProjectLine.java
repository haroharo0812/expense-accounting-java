package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import kikan.core.Dec;
import kikan.core.Fmt;

/** 進行中の工事 1 件。 */
public final class OpeningProjectLine {
    public int lineId;
    public int openingId;
    public int lineNo;

    public String projectCode = "";
    public String projectName = "";
    public String partnerCode;
    public String partnerName;
    public String constTypeCode;
    public String constTypeName;
    public LocalDate startDate;
    public LocalDate endDate;

    public BigDecimal contractAmount = BigDecimal.ZERO;
    public BigDecimal budgetAmount = BigDecimal.ZERO;
    public BigDecimal costToDate = BigDecimal.ZERO;
    public BigDecimal progressAmount = BigDecimal.ZERO;
    public BigDecimal billedAmount = BigDecimal.ZERO;

    public String accountCode = "";
    public String deptCode = "";
    public String deptName;
    public String remarks;

    /** 原価の消化率 (%)。実行予算に対して、いくら使ったか。 */
    public BigDecimal costRate() {
        return budgetAmount.signum() == 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(costToDate.multiply(Dec.HUNDRED), budgetAmount), 1);
    }

    /** 出来高の進み (%)。受注金額に対して、いくら計上したか。 */
    public BigDecimal progressRate() {
        return contractAmount.signum() == 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(progressAmount.multiply(Dec.HUNDRED), contractAmount), 1);
    }

    /** まだ請求していない出来高。移行直後の請求漏れを防ぐ。 */
    public BigDecimal unbilledAmount() { return progressAmount.subtract(billedAmount); }

    /**
     * 原価の進みが出来高の進みより大きいか。
     * 予算どおりなら 2 つはおおむね揃う。原価だけ先に進んでいると赤字の兆候になる。
     */
    public boolean isCostAhead() {
        return budgetAmount.signum() > 0 && contractAmount.signum() > 0
            && costRate().compareTo(progressRate().add(BigDecimal.TEN)) > 0;
    }

    @Override
    public String toString() { return projectCode + " " + projectName + " 出来高 " + Fmt.n1(progressRate()) + "%"; }
}
