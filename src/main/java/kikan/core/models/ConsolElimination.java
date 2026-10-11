package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;

/** 消去仕訳。 */
public final class ConsolElimination {
    public int elimId;
    public int consolidationId;
    public int elimNo;
    public String elimType = Codes.ElimOther;
    public String description = "";
    public boolean isAuto;
    public String companyCodeA;
    public String companyCodeB;
    public BigDecimal totalDebit = BigDecimal.ZERO;
    public BigDecimal totalCredit = BigDecimal.ZERO;
    public LocalDateTime createdAt;
    public int createdByUserId;

    public List<ConsolElimLine> lines = new ArrayList<>();

    public String typeName() { return Codes.elimTypeName(elimType); }
    public boolean isBalanced() { return Dec.eq(totalDebit, totalCredit); }

    public void recalculate() {
        totalDebit = Dec.sum(lines.stream().filter(l -> l.drCr == 'D').toList(), l -> l.amount);
        totalCredit = Dec.sum(lines.stream().filter(l -> l.drCr == 'C').toList(), l -> l.amount);
    }
}
