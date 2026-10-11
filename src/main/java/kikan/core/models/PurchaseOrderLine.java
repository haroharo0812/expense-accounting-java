package kikan.core.models;

import java.math.BigDecimal;
import java.util.Objects;
import kikan.core.Dec;
import kikan.core.Fmt;

/** 発注明細。 */
public class PurchaseOrderLine {
    public int orderLineId;
    public int purchaseOrderId;
    public int lineNo;

    /** 商品マスタから引いた場合の商品コード (物販)。 */
    public String productCode;

    public String itemName = "";
    public String spec;
    public BigDecimal quantity = BigDecimal.ONE;
    public String unitName;

    /** 税込単価。 */
    public BigDecimal unitPrice = BigDecimal.ZERO;

    /** 税込金額 (数量 × 単価)。 */
    public BigDecimal amount = BigDecimal.ZERO;

    /** 検収時に借方へ計上する科目。 */
    public String accountCode = "";
    public String accountName;

    public String deptCode = "";
    public String taxCode = "";
    public BigDecimal taxAmount = BigDecimal.ZERO;
    public BigDecimal netAmount = BigDecimal.ZERO;
    public BigDecimal deductibleTax = BigDecimal.ZERO;
    public BigDecimal nonDeductibleTax = BigDecimal.ZERO;
    public String remarks;

    /** この明細を費用計上する額。 */
    public BigDecimal expenseCharge() {
        return netAmount.add(nonDeductibleTax);
    }

    public String quantityText() {
        return Dec.eq(quantity, Dec.floor(quantity))
            ? Fmt.n0(quantity) + Objects.toString(unitName, "")
            : Fmt.n2(quantity) + Objects.toString(unitName, "");
    }
}
