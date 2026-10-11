package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;

/*====================================================================
 * 工場型生産管理
 *
 *   生産計画 (MPS) ─→ 所要量計算 (MRP) ─┬─→ 製造ロット   (自社工場)
 *                                       ├─→ 発注         (購買)
 *                                       └─→ 外注加工     (委託)
 *
 *   生産計画 ─→ 工順の展開 ─→ 作業区ごとの負荷 (山積み)
 *==================================================================*/

/** 作業区 (設備・ライン)。自社工場と委託先の両方を表す。 */
public final class Workcenter {
    public String workcenterCode = "";
    public String workcenterName = "";
    public String deptCode;
    public String deptName;

    /** 委託先の作業区か。 */
    public boolean isSubcontract;

    public String partnerCode;
    public String partnerName;
    public BigDecimal dailyHours = new BigDecimal("8");
    public int parallelCount = 1;

    /** 稼働率 (%)。段取り・保全を見込む。 */
    public BigDecimal efficiency = new BigDecimal("85");

    public BigDecimal hourlyRate = BigDecimal.ZERO;
    public String description;
    public int displayOrder;
    public boolean isActive = true;

    /** 1 日あたりに流せる時間 (稼働率を考慮後)。 */
    public BigDecimal dailyCapacity() {
        return Dec.round(Dec.div(dailyHours.multiply(BigDecimal.valueOf(parallelCount)).multiply(efficiency), Dec.HUNDRED), 2);
    }

    public String kindName() { return isSubcontract ? "委託" : "自社"; }
    public String display() { return workcenterName + " (" + kindName() + ")"; }
}
