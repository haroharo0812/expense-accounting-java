package kikan.core.models;

import java.math.BigDecimal;

/** 技術職員の区分別人数。 */
public final class KeishinEngineer {
    public int keishinEngineerId;
    public int keishinId;
    public String constTypeCode = "";
    public String constTypeName;
    public String gradeCode = "";
    public int personCount;
    public BigDecimal unitPoint = BigDecimal.ZERO;
    public BigDecimal totalPoint = BigDecimal.ZERO;

    public String gradeName() { return Codes.engineerGradeName(gradeCode); }
}
