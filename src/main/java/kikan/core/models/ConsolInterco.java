package kikan.core.models;

import java.math.BigDecimal;

/** 内部取引の照合結果。 */
public final class ConsolInterco {
    public int intercoId;
    public int consolidationId;
    public String companyCode = "";
    public String counterCompanyCode = "";
    public String intercoType = Codes.IcSales;
    public String consolAccountCode = "";
    public String consolAccountName;
    public BigDecimal amount = BigDecimal.ZERO;
    public BigDecimal counterAmount = BigDecimal.ZERO;
    public BigDecimal difference = BigDecimal.ZERO;
    public boolean isEliminated;
    public String remarks;

    public String typeName() { return Codes.intercoTypeName(intercoType); }

    /** 相手側と食い違っていて、消去する前に調べたほうがよい。 */
    public boolean needsCheck() { return difference.abs().compareTo(BigDecimal.ONE) >= 0; }
}
