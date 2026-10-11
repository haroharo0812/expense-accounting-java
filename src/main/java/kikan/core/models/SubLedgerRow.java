package kikan.core.models;

import java.math.BigDecimal;

/** 補助元帳 (部門別 / 取引先別) の1行。 */
public class SubLedgerRow {
    public String keyCode = "";
    public String keyName = "";
    public String accountCode = "";
    public String accountName = "";
    public BigDecimal debitAmount = BigDecimal.ZERO;
    public BigDecimal creditAmount = BigDecimal.ZERO;
    public BigDecimal balance() {
        return debitAmount.subtract(creditAmount);
    }
}
