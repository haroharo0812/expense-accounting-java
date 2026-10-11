package kikan.core.models;

import java.math.BigDecimal;

/** 連結 BS / PL の 1 行。 */
public final class ConsolStatementRow {
    public String sectionName = "";
    public String consolAccountCode = "";
    public String consolAccountName = "";
    public BigDecimal amount = BigDecimal.ZERO;

    /** 小計・合計の行なら true (科目ではない)。 */
    public boolean isSubtotal;

    public int indent;
}
