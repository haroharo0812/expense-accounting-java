package kikan.core.models;

import java.math.BigDecimal;

/** 損益計算書 / 貸借対照表の1行。 */
public class StatementRow {
    public StatementRow() { }

    public StatementRow(String label, BigDecimal amount, StatementRowKind kind, int indent) {
        this.label = label;
        this.amount = amount;
        this.kind = kind;
        this.indent = indent;
    }

    public StatementRow(String label, BigDecimal amount, StatementRowKind kind) {
        this(label, amount, kind, 0);
    }

    public String accountCode;
    public String label = "";
    public BigDecimal amount = BigDecimal.ZERO;
    public StatementRowKind kind = StatementRowKind.Detail;
    public int indent;

    public boolean isBold() {
        return kind == StatementRowKind.Subtotal || kind == StatementRowKind.Total || kind == StatementRowKind.Section;
    }

    public String indentedLabel() {
        return "\u3000".repeat(indent) + label;
    }
}
