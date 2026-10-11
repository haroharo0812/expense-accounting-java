package kikan.core.models;

import java.math.BigDecimal;

/*====================================================================
 * 連結決算
 *
 * 各社の残高はそれぞれのデータベースから読み出して t_consol_balance に
 * 写す。そのうえで消去仕訳を足し、精算表を組む。
 *==================================================================*/

/** 連結で使う共通の勘定科目。 */
public final class ConsolAccount {
    public String consolAccountCode = "";
    public String consolAccountName = "";

    /** BS / PL。 */
    public String statementType = "BS";

    /** ASSET / LIABILITY / EQUITY / REVENUE / EXPENSE。 */
    public String accountType = "ASSET";

    public String sectionName = "";

    /** 正常残高。D = 借方 / C = 貸方。 */
    public char normalBalance = 'D';

    /** 消去仕訳でしか動かない科目 (のれん・非支配株主持分など)。 */
    public boolean isEliminationOnly;

    public int displayOrder;
    public boolean isActive = true;

    public boolean isBs() { return "BS".equals(statementType); }
    public boolean isPl() { return "PL".equals(statementType); }
    public boolean isDebitNormal() { return normalBalance == 'D'; }

    /** 借方・貸方から、正常残高側を正とした金額を求める。 */
    public BigDecimal signedBalance(BigDecimal debit, BigDecimal credit) {
        return isDebitNormal() ? debit.subtract(credit) : credit.subtract(debit);
    }
}
