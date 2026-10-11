package kikan.core.models;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/*--------------------------------------------------------------------
 * 出力する中身
 *------------------------------------------------------------------*/

/**
 * Excel と印刷に渡す、出来上がった表。
 *
 * 値は文字列にせず、そのままの型 (BigDecimal / LocalDate / String) で持つ。
 * Excel では数値を数値のまま書き込みたいため。
 */
public final class ReportTable {
    public String title = "";
    public String subtitle;

    /** 実際に出す列。ReportLayout.visibleColumns() と同じ並び。 */
    public List<ReportLayoutColumn> columns = new ArrayList<>();

    /** 1 行ぶんの値。columns と同じ長さ・同じ並び。 */
    public List<Object[]> rows = new ArrayList<>();

    public int rowCount() { return rows.size(); }

    /** 合計行。足し上げる列だけ値が入り、ほかは null。 */
    public Object[] buildTotalRow() {
        if (columns.stream().noneMatch(c -> c.isTotal)) return null;

        var total = new Object[columns.size()];
        for (var i = 0; i < columns.size(); i++) {
            if (!columns.get(i).isTotal) continue;

            var sum = BigDecimal.ZERO;
            var v = new BigDecimal[1];
            for (var row : rows) {
                if (i < row.length && row[i] != null && tryDecimal(row[i], v)) sum = sum.add(v[0]);
            }
            total[i] = sum;
        }
        return total;
    }

    /**
     * 数値として足せるか。文字列で入っていても、数字なら拾う。
     * (C# の out decimal result は、1 要素の配列 result[0] に入れて返す)
     */
    public static boolean tryDecimal(Object value, BigDecimal[] result) {
        switch (value) {
            case null -> {
                result[0] = BigDecimal.ZERO;
                return false;
            }
            case BigDecimal d -> {
                result[0] = d;
                return true;
            }
            case Integer i -> {
                result[0] = BigDecimal.valueOf(i);
                return true;
            }
            case Long l -> {
                result[0] = BigDecimal.valueOf(l);
                return true;
            }
            case Double dbl -> {
                result[0] = BigDecimal.valueOf(dbl);
                return true;
            }
            default -> {
                var s = value.toString().replace(",", "").replace("△", "-").strip();
                result[0] = BigDecimal.ZERO;
                // decimal.TryParse は指数表記を受け付けない
                if (s.isEmpty() || s.indexOf('e') >= 0 || s.indexOf('E') >= 0) return false;
                try {
                    result[0] = new BigDecimal(s);
                    return true;
                } catch (NumberFormatException ex) {
                    return false;
                }
            }
        }
    }
}
