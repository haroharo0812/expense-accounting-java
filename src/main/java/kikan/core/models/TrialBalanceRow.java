package kikan.core.models;

import java.math.BigDecimal;

/** 合計残高試算表の1行。 */
public class TrialBalanceRow {
    public String accountCode = "";
    public String accountName = "";
    public int accountType;
    public char normalBalance;
    public String statementType = "";
    public String bsCategory;
    public String plCategory;
    public int displayOrder;

    public BigDecimal openingDebit = BigDecimal.ZERO;
    public BigDecimal openingCredit = BigDecimal.ZERO;
    public BigDecimal periodDebit = BigDecimal.ZERO;
    public BigDecimal periodCredit = BigDecimal.ZERO;

    /** 期首を含む借方累計。 */
    public BigDecimal totalDebit() {
        return openingDebit.add(periodDebit);
    }
    public BigDecimal totalCredit() {
        return openingCredit.add(periodCredit);
    }

    /** 期首残高 (借方残ならプラス)。 */
    public BigDecimal openingBalance() {
        return openingDebit.subtract(openingCredit);
    }

    /** 差引残高 (借方 − 貸方)。 */
    public BigDecimal rawBalance() {
        return totalDebit().subtract(totalCredit());
    }

    /** 借方に表示する残高。 */
    public BigDecimal balanceDebit() {
        var raw = rawBalance();
        return raw.signum() > 0 ? raw : BigDecimal.ZERO;
    }

    /** 貸方に表示する残高。 */
    public BigDecimal balanceCredit() {
        var raw = rawBalance();
        return raw.signum() < 0 ? raw.negate() : BigDecimal.ZERO;
    }

    /** 科目の正常残高側で見た残高 (貸方科目なら符号反転)。 */
    public BigDecimal naturalBalance() {
        var raw = rawBalance();
        return normalBalance == Codes.Debit ? raw : raw.negate();
    }

    public boolean hasActivity() {
        return openingDebit.signum() != 0 || openingCredit.signum() != 0 || periodDebit.signum() != 0 || periodCredit.signum() != 0;
    }
}
