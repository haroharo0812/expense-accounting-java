package kikan.core.models;

import java.math.BigDecimal;

/** 標準報酬月額の等級。 */
public class InsuranceGrade {
    public int gradeNo;
    public Integer pensionGradeNo;
    public BigDecimal standardAmount = BigDecimal.ZERO;
    public BigDecimal lowerAmount = BigDecimal.ZERO;
    public BigDecimal upperAmount;

    /** 報酬月額がこの等級に当たるか (下限以上・上限未満)。 */
    public boolean matches(BigDecimal monthly) {
        return monthly.compareTo(lowerAmount) >= 0 && (upperAmount == null || monthly.compareTo(upperAmount) < 0);
    }

    /** 厚生年金の対象等級か。上下限の外側は対象外になる。 */
    public boolean hasPension() {
        return pensionGradeNo != null;
    }
}
