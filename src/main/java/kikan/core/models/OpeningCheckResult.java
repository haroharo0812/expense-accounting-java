package kikan.core.models;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import kikan.core.Fmt;

/** 導入残高の検算結果。 */
public final class OpeningCheckResult {
    public BigDecimal tolerance = BigDecimal.ZERO;
    public boolean strict = true;

    public BigDecimal totalDebit = BigDecimal.ZERO;
    public BigDecimal totalCredit = BigDecimal.ZERO;

    public List<OpeningCheckRow> rows = new ArrayList<>();

    /** 貸借の差。開始残高は必ず貸借が一致していなければならない。 */
    public BigDecimal balanceDiff() { return totalDebit.subtract(totalCredit); }

    public boolean isBalanced() { return balanceDiff().signum() == 0; }

    public List<OpeningCheckRow> mismatched() {
        return rows.stream().filter(r -> !r.isMatched(tolerance)).collect(Collectors.toCollection(ArrayList::new));
    }

    /** 確定してよい状態か。 */
    public boolean canFix() { return isBalanced() && (!strict || mismatched().isEmpty()); }

    /** 画面にそのまま出せる説明。 */
    public String summary() {
        if (!isBalanced()) return "貸借が " + Fmt.n0(balanceDiff().abs()) + " 円ずれています。";
        if (!mismatched().isEmpty())
            return "科目残高と合わない補助明細が " + mismatched().size() + " 件あります。";
        return "貸借も補助明細も一致しています。";
    }
}
