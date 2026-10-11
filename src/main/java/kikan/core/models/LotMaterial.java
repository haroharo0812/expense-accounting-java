package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/** ロットへの材料投入。 */
public final class LotMaterial {
    public int lotMaterialId;
    public int lotId;
    public int lineNo;
    public String productCode = "";
    public String productName;
    public String unitName;
    public BigDecimal quantity = BigDecimal.ONE;
    public BigDecimal unitCost = BigDecimal.ZERO;
    public BigDecimal amount = BigDecimal.ZERO;
    public LocalDate issuedDate;
    public String remarks;

    /** 在庫から払い出し済みか。 */
    public boolean isIssued() { return issuedDate != null; }
}
