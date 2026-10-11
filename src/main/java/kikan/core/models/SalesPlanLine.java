package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import kikan.core.Fmt;

/** 販売計画の明細 (店舗 × 商品 × 月)。 */
public final class SalesPlanLine {
    public int planLineId;
    public int planId;
    public int lineNo;

    public String storeCode;
    public String storeName;
    public String productCode = "";
    public String productName;

    /** yyyy-MM。 */
    public String targetMonth = Fmt.d(LocalDate.now(), "yyyy-MM");

    public BigDecimal planQty = BigDecimal.ZERO;
    public BigDecimal planPrice = BigDecimal.ZERO;
    public BigDecimal planAmount = BigDecimal.ZERO;
    public BigDecimal releasedQty = BigDecimal.ZERO;
    public String remarks;

    /** 全店ぶんの計画か。 */
    public boolean isAllStores() { return storeCode == null || storeCode.isBlank(); }

    public String storeLabel() { return isAllStores() ? "全店" : (storeName != null ? storeName : storeCode); }

    private static final DateTimeFormatter MONTH_FIRST = DateTimeFormatter.ofPattern("u-M-d");

    /** その月の末日。生産計画の完成希望日に使う。 */
    public LocalDate dueDate() {
        try {
            var d = LocalDate.parse((targetMonth + "-01").strip(), MONTH_FIRST);
            return YearMonth.of(d.getYear(), d.getMonthValue()).atEndOfMonth();
        } catch (DateTimeParseException ex) {
            return LocalDate.now();
        }
    }

    @Override
    public String toString() {
        return storeLabel() + " " + (productName != null ? productName : productCode) + " " + targetMonth + " " + Fmt.n0(planQty);
    }
}
