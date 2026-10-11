package kikan.core.models;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/** 統合 BI の月次推移 (グループ合計)。 */
public final class GroupMonthlyRow {
    public int fiscalYear;
    public int month;
    public String label() { return month + "月"; }
    public Map<String, BigDecimal> salesByCompany = new LinkedHashMap<>();
    public BigDecimal totalSales = BigDecimal.ZERO;
    public BigDecimal totalProfit = BigDecimal.ZERO;
}
