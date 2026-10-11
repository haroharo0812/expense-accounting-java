package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Fmt;

/**
 * 科目残高と補助明細の突き合わせ 1 行。
 *
 * 「売掛金 1,000 万円」と入れたのに、取引先別明細の合計が 980 万円なら
 * 20 万円ぶんの請求先が分からないということになる。
 * 確定する前にここで気づけるようにする。
 */
public final class OpeningCheckRow {
    public String section = "";
    public String accountCode = "";
    public String accountName = "";

    /** 科目残高 (借方 − 貸方の絶対値ではなく、その科目の残高の向きで見た額)。 */
    public BigDecimal accountAmount = BigDecimal.ZERO;
    /** 補助明細の合計。 */
    public BigDecimal detailAmount = BigDecimal.ZERO;
    public int detailCount;

    public BigDecimal diff() { return accountAmount.subtract(detailAmount); }

    public String sectionName() { return Codes.openingSectionName(section); }

    /** 許容差の範囲に収まっているか。 */
    public boolean isMatched(BigDecimal tolerance) { return diff().abs().compareTo(tolerance) <= 0; }

    @Override
    public String toString() { return sectionName() + " " + accountName + " 差 " + Fmt.n0(diff()); }
}
