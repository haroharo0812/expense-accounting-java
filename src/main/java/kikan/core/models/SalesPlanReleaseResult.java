package kikan.core.models;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;

/** 販売計画を生産計画へ展開した結果。 */
public final class SalesPlanReleaseResult {
    public int productionPlanId;
    public String productionPlanNo = "";
    public List<SalesPlanNetLine> lines = new ArrayList<>();

    public int createdLineCount() { return (int) lines.stream().filter(l -> !l.isCovered()).count(); }
    public int skippedLineCount() { return (int) lines.stream().filter(SalesPlanNetLine::isCovered).count(); }
    public BigDecimal totalQty() { return Dec.sum(lines, l -> l.netQty); }
}
