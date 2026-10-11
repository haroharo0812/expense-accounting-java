package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 技術職員名簿の 1 人。 */
public final class Engineer {
    public int engineerId;
    public String employeeCode;
    public String engineerName = "";
    public String engineerKana;
    public LocalDate birthDate;
    public LocalDate hireDate;
    public String gradeCode = Codes.GradeL6;
    public String qualificationName;
    public String constTypeCode1;
    public String constTypeCode2;
    public String constTypeName1;
    public String constTypeName2;
    public BigDecimal cpdUnits = BigDecimal.ZERO;
    public boolean isRetired;
    public String remarks;
    public boolean isActive = true;
    public byte[] rowVer;

    public String gradeName() { return Codes.engineerGradeName(gradeCode); }

    public Integer ageAt(LocalDate date) {
        if (birthDate == null) return null;
        var b = birthDate;
        var age = date.getYear() - b.getYear();
        if (date.isBefore(b.plusYears(age))) age--;
        return age;
    }

    /** 審査基準日に若年 (35 歳未満) か。W 点の加点の判定に使う。 */
    public boolean isYoungAt(LocalDate baseDate) {
        var a = ageAt(baseDate);
        return a != null && a < 35;
    }

    /**
     * 審査基準日に評価の対象になるか。
     * 在籍が 6 か月を超えていることが要件。
     */
    public boolean isEligibleAt(LocalDate baseDate) {
        if (isRetired || !isActive) return false;
        if (hireDate == null) return true;
        return !hireDate.plusMonths(6).isAfter(baseDate);
    }

    /** 評価対象の業種 (最大 2 つ)。 */
    public List<String> constTypes() {
        var list = new ArrayList<String>();
        if (constTypeCode1 != null && !constTypeCode1.isBlank()) list.add(constTypeCode1);
        if (constTypeCode2 != null && !constTypeCode2.isBlank()) list.add(constTypeCode2);
        return list;
    }
}
