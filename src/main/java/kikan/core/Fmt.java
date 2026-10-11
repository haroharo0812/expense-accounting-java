package kikan.core;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 表示用の書式 (C# の ToString("N0") / $"{x:yyyy/MM/dd}" にあたる)。
 *
 * C# 版は日本語の Windows (ja-JP) で動くので、同じ見え方になるよう日本語ロケールで書式化する。
 * 数値の丸めは .NET の書式化と同じく四捨五入 (0.5 は 0 から遠い方)。
 */
public final class Fmt {
    private Fmt() { }

    private static final ConcurrentHashMap<String, DateTimeFormatter> DATE_FORMATS = new ConcurrentHashMap<>();

    /** C# の日付の書式文字列をそのまま使える (yyyy/MM/dd, M/d, HH:mm, ddd (曜日) など)。 */
    public static DateTimeFormatter dateFormat(String pattern) {
        return DATE_FORMATS.computeIfAbsent(pattern, p -> DateTimeFormatter.ofPattern(convertDatePattern(p), Locale.JAPAN));
    }

    /** C# → Java の日付書式の違いを吸収する (ddd → E、dddd → EEEE、tt → a、fff → SSS)。 */
    static String convertDatePattern(String p) {
        var sb = new StringBuilder();
        int i = 0;
        while (i < p.length()) {
            char c = p.charAt(i);
            if (c == '\'' || c == '"') {
                int j = p.indexOf(c, i + 1);
                if (j < 0) j = p.length() - 1;
                sb.append('\'').append(p, i + 1, j).append('\'');
                i = j + 1;
                continue;
            }
            if (c == '\\' && i + 1 < p.length()) {
                sb.append('\'').append(p.charAt(i + 1)).append('\'');
                i += 2;
                continue;
            }
            int j = i;
            while (j < p.length() && p.charAt(j) == c) j++;
            int n = j - i;
            switch (c) {
                case 'd' -> sb.append(n >= 4 ? "EEEE" : n == 3 ? "E" : "d".repeat(n));
                case 't' -> sb.append("a");
                case 'f', 'F' -> sb.append("S".repeat(n));
                case 'y', 'M', 'H', 'h', 'm', 's' -> sb.append(String.valueOf(c).repeat(n));
                case 'g' -> sb.append("G");
                case 'z' -> sb.append("xxx");
                default -> {
                    if (Character.isLetter(c)) sb.append('\'').append(String.valueOf(c).repeat(n)).append('\'');
                    else sb.append(String.valueOf(c).repeat(n));
                }
            }
            i = j;
        }
        return sb.toString().replace("''", "");
    }

    /** 日付・日時を C# の書式で文字列にする。null は ""。 */
    public static String d(TemporalAccessor value, String pattern) {
        if (value == null) return "";
        return dateFormat(pattern).format(value);
    }

    /** yyyy/MM/dd。null は ""。 */
    public static String date(TemporalAccessor value) {
        return d(value, "yyyy/MM/dd");
    }

    /** yyyy/MM/dd HH:mm。null は ""。 */
    public static String dateTime(TemporalAccessor value) {
        return d(value, "yyyy/MM/dd HH:mm");
    }

    /** yyyy/MM/dd HH:mm:ss。null は ""。 */
    public static String dateTimeSec(TemporalAccessor value) {
        return d(value, "yyyy/MM/dd HH:mm:ss");
    }

    /** C# の DateTime.ToString() (ja-JP) と同じ "yyyy/MM/dd H:mm:ss"。 */
    public static String general(LocalDateTime value) {
        return value == null ? "" : d(value, "yyyy/MM/dd H:mm:ss");
    }

    /** C# の DateTime.ToShortDateString() (ja-JP)。 */
    public static String general(LocalDate value) {
        return date(value);
    }

    /*--- 数値 ---*/

    private static final ConcurrentHashMap<String, ThreadLocal<DecimalFormat>> NUMBER_FORMATS = new ConcurrentHashMap<>();

    /** C# の数値のカスタム書式 ("#,##0", "#,##0;△#,##0", "0.0", "0.00%") をそのまま使う。 */
    public static String n(Object value, String pattern) {
        if (value == null) return "";
        var tl = NUMBER_FORMATS.computeIfAbsent(pattern, p -> ThreadLocal.withInitial(() -> {
            var f = new DecimalFormat(p, DecimalFormatSymbols.getInstance(Locale.JAPAN));
            f.setRoundingMode(RoundingMode.HALF_UP);
            return f;
        }));
        var f = tl.get();
        if (value instanceof BigDecimal b) return f.format(b);
        if (value instanceof Number num) {
            if (value instanceof Double || value instanceof Float) return f.format(BigDecimal.valueOf(num.doubleValue()));
            return f.format(num.longValue());
        }
        return value.toString();
    }

    /** C# の ToString("N0")。3 桁区切り、小数なし。 */
    public static String n0(Object value) {
        return n(value, "#,##0");
    }

    /** C# の ToString("N1")。 */
    public static String n1(Object value) {
        return n(value, "#,##0.0");
    }

    /** C# の ToString("N2")。 */
    public static String n2(Object value) {
        return n(value, "#,##0.00");
    }

    /** C# の ToString("N" + digits)。 */
    public static String nd(Object value, int digits) {
        return digits <= 0 ? n0(value) : n(value, "#,##0." + "0".repeat(digits));
    }

    /** C# の ToString("F" + digits) (区切りなし)。 */
    public static String f(Object value, int digits) {
        return digits <= 0 ? n(value, "0") : n(value, "0." + "0".repeat(digits));
    }

    /** C# の ToString("P" + digits) (ja-JP では "12.3%")。値は割合 (0.123)。 */
    public static String p(Object value, int digits) {
        if (value == null) return "";
        var pattern = digits <= 0 ? "#,##0%" : "#,##0." + "0".repeat(digits) + "%";
        return n(value, pattern);
    }

    /** 金額の表示 (負数は △)。C# の Ui.Yen。 */
    public static String yen(BigDecimal value) {
        if (value == null) return "";
        return value.signum() < 0 ? "△" + n0(value.abs()) : n0(value);
    }

    /** 金額列の書式 "#,##0;△#,##0"。 */
    public static String money(Object value) {
        return n(value, "#,##0;△#,##0");
    }
}
