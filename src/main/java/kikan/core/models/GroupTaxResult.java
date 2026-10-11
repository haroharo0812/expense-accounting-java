package kikan.core.models;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;

/** グループ通算の試算結果。 */
public final class GroupTaxResult {
    public int fiscalYear;
    public BigDecimal taxRate = BigDecimal.ZERO;
    public List<GroupTaxRow> rows = new ArrayList<>();

    public BigDecimal totalProfitIncome() {
        return Dec.sum(rows.stream().filter(r -> r.taxableIncome.signum() > 0).toList(), r -> r.taxableIncome);
    }
    public BigDecimal totalLossIncome() {
        return Dec.sum(rows.stream().filter(r -> r.taxableIncome.signum() < 0).toList(), r -> r.taxableIncome.negate());
    }
    public BigDecimal totalAdjustedIncome() { return Dec.sum(rows, r -> r.adjustedIncome); }
    public BigDecimal totalTax() { return Dec.sum(rows, r -> r.corporateTax); }

    /** 通算しなかった場合の税額 (黒字会社だけで計算)。 */
    public BigDecimal taxWithoutGrouping() {
        var profit = Dec.sum(rows.stream().filter(r -> r.taxableIncome.signum() > 0).toList(), r -> r.taxableIncome);
        return Dec.roundHalfUp(Dec.div(profit.multiply(taxRate), Dec.HUNDRED), 0);
    }

    /** 通算による差額 (節税になる額)。 */
    public BigDecimal taxSaving() { return taxWithoutGrouping().subtract(totalTax()); }
}
