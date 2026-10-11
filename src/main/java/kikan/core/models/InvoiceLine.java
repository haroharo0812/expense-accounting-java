package kikan.core.models;

import java.math.BigDecimal;
import java.util.Objects;
import kikan.core.Dec;
import kikan.core.Fmt;

/** 請求明細。 */
public class InvoiceLine {
    public int invoiceLineId;
    public int invoiceId;
    public int lineNo;

    /** 商品マスタから引いた場合の商品コード (物販)。 */
    public String productCode;

    public String itemName = "";
    public String spec;
    public BigDecimal quantity = BigDecimal.ONE;
    public String unitName;

    /** 税込単価。 */
    public BigDecimal unitPrice = BigDecimal.ZERO;

    /** 仕入単価 (税込・物販)。 */
    public BigDecimal costUnitPrice = BigDecimal.ZERO;

    /** 原価 税込金額。 */
    public BigDecimal costAmount = BigDecimal.ZERO;

    /** 原価 税抜金額。 */
    public BigDecimal costNetAmount = BigDecimal.ZERO;

    /** 税込金額 (数量 × 単価)。 */
    public BigDecimal amount = BigDecimal.ZERO;

    /** 売上として貸方に計上する科目。 */
    public String accountCode = "";
    public String accountName;

    public String deptCode = "";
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
