package kikan.core.models;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;

/** 作業区ごとの負荷のまとめ (画面の見出し用)。 */
public final class WorkcenterLoadSummary {
    public String workcenterCode = "";
    public String workcenterName = "";
    public boolean isSubcontract;
    public BigDecimal totalCapacity = BigDecimal.ZERO;
    public BigDecimal totalLoad = BigDecimal.ZERO;
    public int overloadDays;
    public List<WorkcenterLoad> days = new ArrayList<>();

    public BigDecimal averageRate() {
        return totalCapacity.signum() == 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(totalLoad.multiply(Dec.HUNDRED), totalCapacity), 1);
    }

    public String kindName() { return isSubcontract ? "委託" : "自社"; }
}
