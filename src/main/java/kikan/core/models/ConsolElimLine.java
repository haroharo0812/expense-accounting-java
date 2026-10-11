package kikan.core.models;

import java.math.BigDecimal;

public final class ConsolElimLine {
    public int elimLineId;
    public int elimId;
    public int lineNo;
    public char drCr = 'D';
    public String consolAccountCode = "";
    public String consolAccountName;
    public BigDecimal amount = BigDecimal.ZERO;
    public String description;

    public boolean isDebit() { return drCr == 'D'; }
    public String drCrName() { return isDebit() ? "借方" : "貸方"; }
    public BigDecimal debitAmount() { return isDebit() ? amount : BigDecimal.ZERO; }
    public BigDecimal creditAmount() { return isDebit() ? BigDecimal.ZERO : amount; }
}
