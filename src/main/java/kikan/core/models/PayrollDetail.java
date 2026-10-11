package kikan.core.models;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 社員ごとの給与計算の結果。給与明細書 1 枚に当たる。 */
public class PayrollDetail {
    public int payrollDetailId;
    public int payrollId;
    public int employeeId;
    public String employeeNo;
    public String employeeName;
    public String deptCode;
    public String deptName;

    public BigDecimal workDays = BigDecimal.ZERO;
    public BigDecimal overtimeHours = BigDecimal.ZERO;
    public BigDecimal totalEarning = BigDecimal.ZERO;
    public BigDecimal taxableEarning = BigDecimal.ZERO;
    public BigDecimal insuranceBase = BigDecimal.ZERO;
    public BigDecimal healthInsurance = BigDecimal.ZERO;
    public BigDecimal pensionInsurance = BigDecimal.ZERO;
    public BigDecimal employmentInsurance = BigDecimal.ZERO;
    public BigDecimal incomeTax = BigDecimal.ZERO;
    public BigDecimal residentTax = BigDecimal.ZERO;
    public BigDecimal totalDeduction = BigDecimal.ZERO;
    public BigDecimal netPay = BigDecimal.ZERO;
    public String remarks;

    public List<PayrollLine> lines = new ArrayList<>();

    /** 社会保険料の合計 (源泉徴収票の「社会保険料等の金額」に当たる)。 */
    public BigDecimal socialInsurance() {
        return healthInsurance.add(pensionInsurance).add(employmentInsurance);
    }

    /** 支給のうち非課税の分 (通勤手当など)。 */
    public BigDecimal nonTaxableEarning() {
        return totalEarning.subtract(taxableEarning);
    }

    public List<PayrollLine> earnings() {
        return new ArrayList<>(lines.stream()
            .filter(l -> Codes.PayEarning.equals(l.itemType))
            .sorted(Comparator.comparingInt(l -> l.displayOrder))
            .toList());
    }

    public List<PayrollLine> deductions() {
        return new ArrayList<>(lines.stream()
            .filter(l -> Codes.PayDeduction.equals(l.itemType))
            .sorted(Comparator.comparingInt(l -> l.displayOrder))
            .toList());
    }
}
