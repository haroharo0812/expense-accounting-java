package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;

/** 複合単価 (歩掛)。1 単位あたりの材料・労務・機械の内訳を持つ。 */
public final class CompositePrice {
    public int compositeId;
    public String compositeCode = "";
    public String compositeName = "";
    public String spec;
    public String unitName = "m2";
    public BigDecimal materialCost = BigDecimal.ZERO;
    public BigDecimal laborCost = BigDecimal.ZERO;
    public BigDecimal machineCost = BigDecimal.ZERO;
    public BigDecimal otherCost = BigDecimal.ZERO;
    public BigDecimal totalCost = BigDecimal.ZERO;
    public LocalDate effectiveFrom = LocalDate.of(2020, 4, 1);
    public String remarks;
    public boolean isActive = true;

    public List<CompositeLine> lines = new ArrayList<>();

    public String display() {
        return spec == null || spec.isBlank() ? compositeName : compositeName + " (" + spec + ")";
    }

    /** 明細から 1 単位あたりの原価を求め直す。 */
    public void recalculate() {
        for (var l : lines) l.amount = Dec.roundHalfUp(l.quantity.multiply(l.unitPrice), 0);

        materialCost = Dec.sum(lines.stream().filter(l -> Codes.CostMaterial.equals(l.costType)).toList(), l -> l.amount);
        laborCost = Dec.sum(lines.stream().filter(l -> Codes.CostLabor.equals(l.costType)).toList(), l -> l.amount);
        machineCost = Dec.sum(lines.stream().filter(l -> Codes.CostMachine.equals(l.costType)).toList(), l -> l.amount);
        otherCost = Dec.sum(lines.stream()
            .filter(l -> Codes.CostSubcon.equals(l.costType) || Codes.CostExpense.equals(l.costType)).toList(), l -> l.amount);
        totalCost = materialCost.add(laborCost).add(machineCost).add(otherCost);
    }
}
