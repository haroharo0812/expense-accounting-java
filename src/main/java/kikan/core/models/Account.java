package kikan.core.models;

public class Account {
    public String accountCode = "";
    public String accountName = "";
    public String accountKana;
    public int accountType;
    public char normalBalance = Codes.Debit;
    public String statementType = Codes.StBs;
    public String bsCategory;
    public String plCategory;
    public int displayOrder;
    public boolean requiresDept;
    public boolean requiresPartner;
    public boolean isTaxAccount;
    public boolean isControl;
    public boolean isActive = true;

    /**
     * 費用の性質。管理会計で限界利益と損益分岐点を出すのに使う。
     * VARIABLE = 売上に比例して動く / FIXED = 売上と関係なく発生する / NONE = 対象外。
     */
    public String costBehavior = Codes.CostNone;

    public String accountTypeName() {
        return switch (accountType) {
            case Codes.TypeAsset     -> "資産";
            case Codes.TypeLiability -> "負債";
            case Codes.TypeEquity    -> "純資産";
            case Codes.TypeRevenue   -> "収益";
            case Codes.TypeExpense   -> "費用";
            default                  -> "";
        };
    }

    /** 借方に計上したときの残高への符号 (+1 なら借方残高が増える方向)。 */
    public int debitSign() {
        return normalBalance == Codes.Debit ? 1 : -1;
    }

    public String costBehaviorName() {
        return Codes.costBehaviorName(costBehavior);
    }
    public boolean isVariableCost() {
        return Codes.CostVariable.equals(costBehavior);
    }
    public boolean isFixedCost() {
        return Codes.CostFixed.equals(costBehavior);
    }

    @Override
    public String toString() {
        return accountCode + " " + accountName;
    }
}
