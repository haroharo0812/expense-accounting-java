package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import kikan.core.Dec;

/** 源泉徴収票。1 年分の給与を社員ごとに集計したもの。 */
public class WithholdingSlip {
    public int slipId;
    public int targetYear = LocalDate.now().getYear();
    public int employeeId;
    public String employeeNo;
    public String employeeName;
    public String employeeKana;
    public String address;
    public String positionName;

    /** 支払金額 (課税対象の支給の年間合計)。 */
    public BigDecimal paymentAmount = BigDecimal.ZERO;

    /** 給与所得控除額。 */
    public BigDecimal employmentDeduction = BigDecimal.ZERO;

    /** 給与所得控除後の金額。 */
    public BigDecimal incomeAfterDeduction = BigDecimal.ZERO;

    /** 社会保険料等の金額。 */
    public BigDecimal socialInsurance = BigDecimal.ZERO;

    /** 所得控除の額の合計額。 */
    public BigDecimal deductionTotal = BigDecimal.ZERO;

    /** 源泉徴収税額。 */
    public BigDecimal withholdingTax = BigDecimal.ZERO;

    public int dependentCount;
    public boolean hasSpouse;
    public String status = Codes.SlipDraft;
    public String remarks;
    public LocalDateTime createdAt;

    public String statusName() {
        return Codes.SlipFixed.equals(status) ? "確定" : "作成中";
    }

    /** 課税される所得金額。所得控除を引いた残り (マイナスにはしない)。 */
    public BigDecimal taxableIncome() {
        return Dec.max(BigDecimal.ZERO, incomeAfterDeduction.subtract(deductionTotal));
    }
}
