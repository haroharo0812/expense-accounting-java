package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Fmt;

/** 商品ごとの仕入先。同じ商品を複数社から引けるようにするための情報。 */
public final class ProductSupplier {
    public int productSupplierId;
    public String productCode = "";
    public String partnerCode = "";
    public String partnerName;
    public String supplierItemNo;

    /** 仕入単価 (税込)。 */
    public BigDecimal purchasePrice = BigDecimal.ZERO;

    public BigDecimal minOrderQty = BigDecimal.ONE;
    public int leadTimeDays;
    public int priority = 100;
    public boolean isPrimary;
    public String remarks;
    public boolean isActive = true;

    public String leadTimeText() { return leadTimeDays == 0 ? "即日" : leadTimeDays + "日"; }

    @Override
    public String toString() {
        return (partnerName != null ? partnerName : partnerCode) + " " + Fmt.n0(purchasePrice) + "円 (" + leadTimeText() + ")";
    }
}
