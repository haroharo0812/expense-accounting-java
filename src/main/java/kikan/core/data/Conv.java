package kikan.core.data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Scalar の戻り値などの変換 (C# の Convert.ToInt32 / (int)v / v as string にあたる)。
 */
public final class Conv {
    private Conv() { }

    public static int toInt(Object v) {
        if (v == null) return 0;
        if (v instanceof Number n) return n.intValue();
        if (v instanceof Boolean b) return b ? 1 : 0;
        return Integer.parseInt(v.toString().trim());
    }

    public static Integer toIntOrNull(Object v) {
        return v == null ? null : toInt(v);
    }

    public static long toLong(Object v) {
        if (v == null) return 0L;
        if (v instanceof Number n) return n.longValue();
        return Long.parseLong(v.toString().trim());
    }

    public static Long toLongOrNull(Object v) {
        return v == null ? null : toLong(v);
    }

    public static BigDecimal toDecimal(Object v) {
        if (v == null) return BigDecimal.ZERO;
        if (v instanceof BigDecimal d) return d;
        if (v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte)
            return BigDecimal.valueOf(((Number) v).longValue());
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        return new BigDecimal(v.toString().trim());
    }

    public static BigDecimal toDecimalOrNull(Object v) {
        return v == null ? null : toDecimal(v);
    }

    public static double toDouble(Object v) {
        if (v == null) return 0d;
        if (v instanceof Number n) return n.doubleValue();
        return Double.parseDouble(v.toString().trim());
    }

    public static boolean toBool(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        var s = v.toString().trim();
        return s.equalsIgnoreCase("true") || s.equals("1");
    }

    /** C# の {@code v as string}。文字列でなければ null。 */
    public static String asString(Object v) {
        return v instanceof String s ? s : null;
    }

    /** C# の {@code Convert.ToString(v)}。null は ""。 */
    public static String toStr(Object v) {
        return v == null ? "" : v.toString();
    }

    public static LocalDateTime toDateTime(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDateTime l) return l;
        if (v instanceof LocalDate d) return d.atStartOfDay();
        if (v instanceof java.sql.Timestamp t) return t.toLocalDateTime();
        if (v instanceof java.sql.Date d) return d.toLocalDate().atStartOfDay();
        throw new IllegalArgumentException("日付ではない値です: " + v);
    }

    public static LocalDate toDate(Object v) {
        var d = toDateTime(v);
        return d == null ? null : d.toLocalDate();
    }
}
