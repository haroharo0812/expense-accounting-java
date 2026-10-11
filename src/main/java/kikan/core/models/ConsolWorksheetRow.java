package kikan.core.models;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/*====================================================================
 * 精算表と財務諸表
 *==================================================================*/

/** 連結精算表の 1 行。個別合算 → 消去 → 連結の並び。 */
public final class ConsolWorksheetRow {
    public String consolAccountCode = "";
    public String consolAccountName = "";
    public String statementType = "BS";

    /** ASSET / LIABILITY / EQUITY / REVENUE / EXPENSE。 */
    public String accountType = "ASSET";

    public String sectionName = "";
    public char normalBalance = 'D';
    public int displayOrder;

    /** 会社ごとの個別残高 (正常残高側を正とする)。 */
    public Map<String, BigDecimal> byCompany = new LinkedHashMap<>();

    /** 個別合算。 */
    public BigDecimal simple = BigDecimal.ZERO;

    /** 消去仕訳の借方・貸方。 */
    public BigDecimal elimDebit = BigDecimal.ZERO;
    public BigDecimal elimCredit = BigDecimal.ZERO;

    /** 消去の純額 (正常残高側を正とする)。 */
    public BigDecimal elimNet() {
        return normalBalance == 'D' ? elimDebit.subtract(elimCredit) : elimCredit.subtract(elimDebit);
    }

    /** 連結後の残高。 */
    public BigDecimal consolidated() { return simple.add(elimNet()); }

    public boolean hasAnyValue() { return simple.signum() != 0 || elimDebit.signum() != 0 || elimCredit.signum() != 0; }

    /**
     * 財務諸表に載せるときの金額。
     *
     * 資産と費用は借方を正、負債・純資産・収益は貸方を正とする。
     * 減価償却累計額のように、区分と正常残高が逆の科目 (控除科目) は
     * 自動的にマイナスで出るため、区分ごとの合計をそのまま足せる。
     */
    public BigDecimal statementAmount() {
        var debitSide = "ASSET".equals(accountType) || "EXPENSE".equals(accountType);
        var isDebitNormal = normalBalance == 'D';
        return debitSide == isDebitNormal ? consolidated() : consolidated().negate();
    }

    /** 個別合算の段階での、財務諸表に載せる金額。 */
    public BigDecimal simpleStatementAmount() {
        var debitSide = "ASSET".equals(accountType) || "EXPENSE".equals(accountType);
        var isDebitNormal = normalBalance == 'D';
        return debitSide == isDebitNormal ? simple : simple.negate();
    }

    /** 区分と正常残高が逆の科目 (減価償却累計額など)。 */
    public boolean isContraAccount() {
        return ("ASSET".equals(accountType) || "EXPENSE".equals(accountType)) != (normalBalance == 'D');
    }
}
