package kikan.core.models;

import java.math.BigDecimal;

/**
 * 工程マスタ。賃率と製造経費率を持ち、工程を終えた時点の状態を決める。
 * (java.lang.Process と同じ名前。このパッケージの外から使うときは import kikan.core.models.Process を書く)
 */
public final class Process {
    public String processCode = "";
    public String processName = "";
    public String deptCode;
    public String deptName;

    /** 賃率 (円/時)。作業時間を掛けて労務費にする。 */
    public BigDecimal hourlyRate = BigDecimal.ZERO;

    /** 製造経費率 (円/時)。作業時間を掛けて製造経費にする。 */
    public BigDecimal overheadRate = BigDecimal.ZERO;

    /** この工程を終えた時点の状態 (仕掛 / 半製品 / 製品)。 */
    public String outputState = Codes.StockWip;

    public String description;
    public int displayOrder = 100;
    public boolean isActive = true;

    public String outputStateName() { return Codes.stockStateName(outputState); }

    /** 1 時間あたりの加工費 (賃率 + 製造経費率)。 */
    public BigDecimal totalRate() { return hourlyRate.add(overheadRate); }

    @Override
    public String toString() { return processCode + " " + processName; }
}
