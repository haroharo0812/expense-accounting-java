package kikan.core.models;

import java.math.BigDecimal;
import java.util.Objects;
import kikan.core.Dec;
import kikan.core.Fmt;

/** 見積明細。 */
public class QuotationLine {
    public int quotationLineId;
    public int quotationId;
    public int lineNo;

    public String itemName = "";
    public String spec;
    public BigDecimal quantity = BigDecimal.ONE;
    public String unitName;

    /** 税込単価。 */
    public BigDecimal unitPrice = BigDecimal.ZERO;

    /** 税込金額 (数量 × 単価)。 */
    public BigDecimal amount = BigDecimal.ZERO;

    public String taxCode = "";
    public BigDecimal taxAmount = BigDecimal.ZERO;
    public BigDecimal netAmount = BigDecimal.ZERO;
    public String remarks;

    public String quantityText() {
        return Dec.eq(quantity, Dec.floor(quantity))
            ? Fmt.n0(quantity) + Objects.toString(unitName, "")
            : Fmt.n2(quantity) + Objects.toString(unitName, "");
    }
}
