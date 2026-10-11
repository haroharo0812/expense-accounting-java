package kikan.core.models;

import java.math.BigDecimal;

/*====================================================================
 * 連結税務 (グループ通算の試算)
 *==================================================================*/

/** グループ通算の 1 社分。 */
public final class GroupTaxRow {
    public String companyCode = "";
    public String companyName = "";

    /** 税引前当期純利益。 */
    public BigDecimal pretaxProfit = BigDecimal.ZERO;

    /** 加算・減算した後の所得金額 (欠損は負)。 */
    public BigDecimal taxableIncome = BigDecimal.ZERO;

    /** 繰越欠損金の残高 (期首)。 */
    public BigDecimal carriedLoss = BigDecimal.ZERO;

    /** 通算で他社へ渡した (もらった) 損金。 */
    public BigDecimal allocatedLoss = BigDecimal.ZERO;

    /** 通算後の課税所得。 */
    public BigDecimal adjustedIncome = BigDecimal.ZERO;

    /** 法人税額 (試算)。 */
    public BigDecimal corporateTax = BigDecimal.ZERO;

    public String error;

    public boolean isLoss() { return taxableIncome.signum() < 0; }
}
