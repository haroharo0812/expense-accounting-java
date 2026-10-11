package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Fmt;

/** 製品ごとの標準工順。 */
public final class ProductProcess {
    public int productProcessId;
    public String productCode = "";
    public int lineNo;
    public String processCode = "";
    public String processName;
    public BigDecimal standardHours = BigDecimal.ZERO;
    public String remarks;

    @Override
    public String toString() {
        return lineNo + ". " + (processName != null ? processName : processCode) + " " + Fmt.n(standardHours, "0.##") + "h";
    }
}
