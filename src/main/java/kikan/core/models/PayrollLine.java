package kikan.core.models;

import java.math.BigDecimal;

/** 給与明細の 1 行 (項目ごとの金額)。 */
public class PayrollLine {
    public int payrollLineId;
    public int payrollDetailId;
    public String payItemCode = "";
    public String payItemName;
    public String itemType;
    public int displayOrder = 100;
    public BigDecimal amount = BigDecimal.ZERO;
}
