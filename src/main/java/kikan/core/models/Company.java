package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;

/*====================================================================
 * グループ会社
 *
 * 業務データは会社ごとに別のデータベースへ完全に分離している。
 * このクラスは「どの会社が、どのデータベースを使うか」だけを持つ。
 *==================================================================*/

public final class Company {
    public String companyCode = "";
    public String companyName = "";
    public String shortName = "";

    /** この会社の業務データが入っているデータベース。 */
    public String databaseName = "";

    /** 別のインスタンスに置いている場合の接続先。空なら既定と同じ。 */
    public String serverName;

    public String parentCompanyCode;

    /** 連結の頂点。グループ内で 1 社だけ。 */
    public boolean isParent;

    /** 親から見た議決権比率 (%)。 */
    public BigDecimal ownershipRatio = new BigDecimal("100");

    /** FULL = 全部連結 / EQUITY = 持分法 / NONE = 対象外。 */
    public String consolidationScope = Codes.ConsolFull;

    public String corporateNumber;
    public String invoiceRegNo;
    public int fiscalMonth = 3;
    public String address;
    public String remarks;
    public int displayOrder = 100;
    public boolean isActive = true;
    public byte[] rowVer;

    /** 接続できたかどうか。画面で確かめたときに入れる。 */
    public String connectionError;

    public String scopeName() { return Codes.consolScopeName(consolidationScope); }

    public String displayName() { return companyName + " (" + companyCode + ")"; }

    /** 連結の合算対象に含めるか。 */
    public boolean isConsolidated() { return isActive && !Codes.ConsolNone.equals(consolidationScope); }

    /** 非支配株主に帰属する割合 (%)。 */
    public BigDecimal minorityRatio() {
        return isParent ? BigDecimal.ZERO : Dec.max(BigDecimal.ZERO, Dec.HUNDRED.subtract(ownershipRatio));
    }
}
