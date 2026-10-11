package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 社員。利用者マスタ (ログインと承認に使う) とは別に、
 * 人事と給与のための情報をまとめて持つ。
 * ログインしない社員も登録できるよう、UserId は任意にしている。
 */
public class Employee {
    public int employeeId;
    public String employeeNo = "";
    public Integer userId;
    public String userLoginId;

    public String lastName = "";
    public String firstName = "";
    public String lastNameKana;
    public String firstNameKana;
    public String gender;
    public LocalDate birthDate;

    public String deptCode = "";
    public String deptName;
    public String positionCode;
    public String positionName;

    /** 役職手当の月額 (役職マスタから引く)。 */
    public BigDecimal positionAllowance = BigDecimal.ZERO;

    /** 管理監督者か (役職マスタから引く)。時間外手当を付けない。 */
    public boolean isManagerPosition;

    public String employmentType = Codes.EmpRegular;
    public String status = Codes.EmpActive;
    public LocalDate hireDate = LocalDate.now();
    public LocalDate retireDate;

    public String postalCode;
    public String address;
    public String phone;
    public String emergencyName;
    public String emergencyPhone;

    public BigDecimal basicSalary = BigDecimal.ZERO;
    public BigDecimal commuteAllowance = BigDecimal.ZERO;
    public int dependentCount;
    public boolean hasSpouse;

    public boolean healthInsured = true;
    public boolean pensionInsured = true;
    public boolean employmentInsured = true;
    public BigDecimal residentTax = BigDecimal.ZERO;

    public String remarks;
    public LocalDateTime createdAt;
    public LocalDateTime updatedAt;
    public byte[] rowVer;

    /** 社員ごとの固定手当 (資格手当・家族手当など)。 */
    public List<EmployeePay> fixedPays = new ArrayList<>();

    public String fullName() {
        return lastName + " " + firstName;
    }

    public String fullNameKana() {
        return (lastNameKana == null || lastNameKana.isBlank()) && (firstNameKana == null || firstNameKana.isBlank())
            ? "" : (Objects.toString(lastNameKana, "") + " " + Objects.toString(firstNameKana, "")).strip();
    }

    /** 一覧やコンボボックスに出す表記。 */
    public String displayName() {
        return employeeNo + " " + fullName();
    }

    public String employmentTypeName() {
        return Codes.employmentTypeName(employmentType);
    }
    public String statusName() {
        return Codes.employeeStatusName(status);
    }
    public String genderName() {
        return Codes.genderName(gender);
    }

    public boolean isActive() {
        return Codes.EmpActive.equals(status);
    }

    /** 給与計算の対象か。休職・退職は対象にしない。 */
    public boolean isPayrollTarget() {
        return Codes.EmpActive.equals(status);
    }

    /** 基準日時点の年齢。介護保険の加算の判定に使う。 */
    public Integer ageAt(LocalDate baseDate) {
        if (birthDate == null) return null;
        var b = birthDate;

        int age = baseDate.getYear() - b.getYear();
        if (baseDate.getMonthValue() < b.getMonthValue()
            || (baseDate.getMonthValue() == b.getMonthValue() && baseDate.getDayOfMonth() < b.getDayOfMonth())) age--;
        return age;
    }

    public Integer age() {
        return ageAt(LocalDate.now());
    }

    /** 基準日時点の勤続年数 (満年数)。 */
    public int serviceYearsAt(LocalDate baseDate) {
        var end = retireDate != null && retireDate.isBefore(baseDate) ? retireDate : baseDate;
        int years = end.getYear() - hireDate.getYear();
        if (end.getMonthValue() < hireDate.getMonthValue()
            || (end.getMonthValue() == hireDate.getMonthValue() && end.getDayOfMonth() < hireDate.getDayOfMonth())) years--;
        return Math.max(0, years);
    }

    public int serviceYears() {
        return serviceYearsAt(LocalDate.now());
    }

    /** 扶養親族等の数 (配偶者を含む)。源泉所得税の計算に使う。 */
    public int dependentTotal() {
        return dependentCount + (hasSpouse ? 1 : 0);
    }

    @Override
    public String toString() {
        return displayName();
    }
}
