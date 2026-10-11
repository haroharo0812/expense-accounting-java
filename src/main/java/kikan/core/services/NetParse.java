package kikan.core.services;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.format.SignStyle;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * C# (.NET) の解析・入出力の動きを Java で再現する小道具 (EDI / EB の読み取り用)。
 *
 * <ul>
 *   <li>{@code decimal.TryParse(s, NumberStyles.Any, CultureInfo.InvariantCulture, out d)} → {@link #tryDecimal(String)}</li>
 *   <li>{@code DateTime.TryParseExact(s, format, InvariantCulture, None, out d)} → {@link #tryParseExact(String, String)}</li>
 *   <li>{@code DateTime.TryParse(s, InvariantCulture, None, out d)} → {@link #tryParse(String)}</li>
 *   <li>{@code File.ReadAllLines(path, encoding)} → {@link #readAllLines(Path, Charset)}</li>
 *   <li>{@code string.Trim()} / {@code string.IsNullOrWhiteSpace} → {@link #trim(String)} / {@link #isBlank(String)}</li>
 * </ul>
 *
 * C# 版にこのクラスは無い (移植のために足した)。
 */
public final class NetParse {
    private NetParse() { }

    /*================================================================
     * 文字列
     *==============================================================*/

    /** C# の char.IsWhiteSpace。 */
    public static boolean isWhiteSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\u0085';
    }

    /** C# の string.Trim() (Unicode の空白をすべて落とす)。 */
    public static String trim(String s) {
        if (s == null) return null;
        int b = 0, e = s.length();
        while (b < e && isWhiteSpace(s.charAt(b))) b++;
        while (e > b && isWhiteSpace(s.charAt(e - 1))) e--;
        return s.substring(b, e);
    }

    /** C# の string.IsNullOrWhiteSpace。 */
    public static boolean isBlank(String s) {
        if (s == null) return true;
        for (int i = 0; i < s.length(); i++) if (!isWhiteSpace(s.charAt(i))) return false;
        return true;
    }

    /*================================================================
     * 数値
     *==============================================================*/

    private static final Pattern NUMBER_ANY = Pattern.compile(
            "^\\(?([+-])?¤?((?:[0-9][0-9,]*)?(?:\\.[0-9]*)?)(?:[eE]([+-]?[0-9]+))?([+-])?\\)?$");

    /**
     * C# の decimal.TryParse(s, NumberStyles.Any, CultureInfo.InvariantCulture, out d)。
     * 前後の空白・符号 (前後どちらでも)・括弧 (負数)・小数点・桁区切り (,)・指数・通貨記号 (¤) を受け付ける。
     * 読めなければ null。
     */
    public static BigDecimal tryDecimal(String s) {
        if (s == null) return null;
        var text = trim(s).replace(" ", "");
        if (text.isEmpty()) return null;

        boolean paren = text.startsWith("(") || text.endsWith(")");
        if (paren && !(text.startsWith("(") && text.endsWith(")"))) return null;

        var m = NUMBER_ANY.matcher(text);
        if (!m.matches()) return null;

        var lead = m.group(1);
        var body = m.group(2);
        var exp = m.group(3);
        var trail = m.group(4);
        if (lead != null && trail != null) return null;
        if (body == null || body.isEmpty() || !body.matches(".*[0-9].*")) return null;

        body = body.replace(",", "");
        if (body.startsWith(".")) body = "0" + body;
        if (body.endsWith(".")) body = body.substring(0, body.length() - 1);

        try {
            var d = new BigDecimal(body);
            if (exp != null) {
                d = d.scaleByPowerOfTen(Integer.parseInt(exp));
                if (d.scale() < 0) d = d.setScale(0);
            }
            boolean negative = "-".equals(lead) || "-".equals(trail) || paren;
            if (paren && ("-".equals(lead) || "-".equals(trail))) return null;
            if (negative) d = d.negate();
            // decimal の範囲 (約 7.9E28) を超えるものは読めない
            if (d.abs().compareTo(new BigDecimal("79228162514264337593543950335")) > 0) return null;
            return d;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /** C# の decimal.ToString(CultureInfo.InvariantCulture)。指数を使わずに書く。 */
    public static String decimalToString(BigDecimal d) {
        return d.toPlainString();
    }

    /*================================================================
     * 日付
     *==============================================================*/

    private static final ConcurrentHashMap<String, DateTimeFormatter> EXACT = new ConcurrentHashMap<>();

    /**
     * C# の DateTime.TryParseExact(s, format, CultureInfo.InvariantCulture, DateTimeStyles.None, out d)。
     * 年 2 桁 (yy) は .NET と同じく 1930〜2029 の範囲に置く。読めなければ null。
     */
    public static LocalDateTime tryParseExact(String s, String format) {
        if (s == null || format == null || format.isEmpty()) return null;
        DateTimeFormatter f;
        try {
            f = EXACT.computeIfAbsent(format, NetParse::buildExact);
        } catch (IllegalArgumentException ex) {
            return null;
        }
        try {
            var t = f.parse(s);
            var date = LocalDate.of(t.get(ChronoField.YEAR), t.get(ChronoField.MONTH_OF_YEAR), t.get(ChronoField.DAY_OF_MONTH));
            int h = t.isSupported(ChronoField.HOUR_OF_DAY) ? t.get(ChronoField.HOUR_OF_DAY) : 0;
            int mi = t.isSupported(ChronoField.MINUTE_OF_HOUR) ? t.get(ChronoField.MINUTE_OF_HOUR) : 0;
            int se = t.isSupported(ChronoField.SECOND_OF_MINUTE) ? t.get(ChronoField.SECOND_OF_MINUTE) : 0;
            return date.atTime(h, mi, se);
        } catch (java.time.DateTimeException ex) {
            return null;
        }
    }

    /** .NET の日付書式 (yyyy / yy / MM / M / dd / d / HH / H / mm / ss と区切り) から解析用の書式を作る。 */
    private static DateTimeFormatter buildExact(String format) {
        var b = new DateTimeFormatterBuilder().parseStrict();
        boolean hasYear = false, hasMonth = false, hasDay = false;
        int i = 0;
        while (i < format.length()) {
            char c = format.charAt(i);
            if (c == '\'' || c == '"') {
                int j = format.indexOf(c, i + 1);
                if (j < 0) throw new IllegalArgumentException(format);
                b.appendLiteral(format.substring(i + 1, j));
                i = j + 1;
                continue;
            }
            if (c == '\\' && i + 1 < format.length()) {
                b.appendLiteral(format.charAt(i + 1));
                i += 2;
                continue;
            }
            int j = i;
            while (j < format.length() && format.charAt(j) == c) j++;
            int n = j - i;
            switch (c) {
                case 'y' -> {
                    hasYear = true;
                    if (n == 1) b.appendValueReduced(ChronoField.YEAR, 1, 2, 2000);
                    else if (n == 2) b.appendValueReduced(ChronoField.YEAR, 2, 2, 1930);
                    else b.appendValue(ChronoField.YEAR, n, n, SignStyle.NOT_NEGATIVE);
                }
                case 'M' -> {
                    hasMonth = true;
                    if (n == 1) b.appendValue(ChronoField.MONTH_OF_YEAR, 1, 2, SignStyle.NOT_NEGATIVE);
                    else if (n == 2) b.appendValue(ChronoField.MONTH_OF_YEAR, 2);
                    else throw new IllegalArgumentException(format);
                }
                case 'd' -> {
                    hasDay = true;
                    if (n == 1) b.appendValue(ChronoField.DAY_OF_MONTH, 1, 2, SignStyle.NOT_NEGATIVE);
                    else if (n == 2) b.appendValue(ChronoField.DAY_OF_MONTH, 2);
                    else throw new IllegalArgumentException(format);
                }
                case 'H' -> {
                    if (n == 1) b.appendValue(ChronoField.HOUR_OF_DAY, 1, 2, SignStyle.NOT_NEGATIVE);
                    else b.appendValue(ChronoField.HOUR_OF_DAY, 2);
                }
                case 'm' -> {
                    if (n == 1) b.appendValue(ChronoField.MINUTE_OF_HOUR, 1, 2, SignStyle.NOT_NEGATIVE);
                    else b.appendValue(ChronoField.MINUTE_OF_HOUR, 2);
                }
                case 's' -> {
                    if (n == 1) b.appendValue(ChronoField.SECOND_OF_MINUTE, 1, 2, SignStyle.NOT_NEGATIVE);
                    else b.appendValue(ChronoField.SECOND_OF_MINUTE, 2);
                }
                default -> {
                    if (Character.isLetter(c)) throw new IllegalArgumentException(format);
                    b.appendLiteral(format.substring(i, j));
                }
            }
            i = j;
        }
        // 年・月・日の無い書式は、.NET では今日の日付などで補うが、ここでは扱わない
        if (!hasYear || !hasMonth || !hasDay) throw new IllegalArgumentException(format);
        return b.toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)
                .withChronology(java.time.chrono.IsoChronology.INSTANCE);
    }

    private static final Pattern YMD = Pattern.compile(
            "^(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})(?:(?:[ T]+)(\\d{1,2}):(\\d{1,2})(?::(\\d{1,2})(?:\\.\\d+)?)?)?(Z)?$");
    private static final Pattern MDY = Pattern.compile(
            "^(\\d{1,2})[-/.](\\d{1,2})[-/.](\\d{2}|\\d{4})(?:(?: +)(\\d{1,2}):(\\d{1,2})(?::(\\d{1,2}))?)?$");

    /**
     * C# の DateTime.TryParse(s, CultureInfo.InvariantCulture, DateTimeStyles.None, out d)。
     * 不変カルチャでよく使う形 (yyyy-MM-dd / yyyy/MM/dd / MM/dd/yyyy / MM/dd/yy、時刻付き) を受け付ける。
     * 読めなければ null。
     */
    public static LocalDateTime tryParse(String s) {
        if (s == null) return null;
        var text = trim(s);
        if (text.isEmpty()) return null;
        try {
            var m = YMD.matcher(text);
            if (m.matches()) {
                return build(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)),
                        m.group(4), m.group(5), m.group(6));
            }
            m = MDY.matcher(text);
            if (m.matches()) {
                int year = Integer.parseInt(m.group(3));
                if (m.group(3).length() == 2) year += year < 30 ? 2000 : 1900;
                return build(year, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                        m.group(4), m.group(5), m.group(6));
            }
        } catch (java.time.DateTimeException | NumberFormatException ex) {
            return null;
        }
        return null;
    }

    private static LocalDateTime build(int y, int mo, int d, String h, String mi, String se) {
        var date = LocalDate.of(y, mo, d);
        if (h == null) return date.atStartOfDay();
        return date.atTime(Integer.parseInt(h), Integer.parseInt(mi), se == null ? 0 : Integer.parseInt(se));
    }

    /*================================================================
     * ファイル
     *==============================================================*/

    /**
     * C# の Encoding 名の解決 (EdiFileReader / EbFileReader の ResolveEncoding と同じ)。
     * Shift_JIS は C# のコードページ 932 (= windows-31j)、それ以外は UTF-8。
     */
    public static Charset resolveEncoding(String name) {
        var key = name == null ? "" : trim(name).toUpperCase(Locale.ROOT);
        return switch (key) {
            case "SHIFT_JIS", "SHIFT-JIS", "SJIS", "CP932" -> Charset.forName("windows-31j");
            default -> StandardCharsets.UTF_8;
        };
    }

    /**
     * 文字に直す。C# と同じく、読めないバイトはコードページ (Shift_JIS) なら '?'、UTF-8 なら U+FFFD にする。
     */
    public static String decode(byte[] bytes, int offset, int length, Charset cs) {
        CharsetDecoder dec = cs.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        if (!cs.equals(StandardCharsets.UTF_8)) dec = dec.replaceWith("?");
        try {
            return dec.decode(ByteBuffer.wrap(bytes, offset, length)).toString();
        } catch (CharacterCodingException ex) {
            return new String(bytes, offset, length, cs);
        }
    }

    /**
     * C# の File.ReadAllLines(path, encoding)。
     * 先頭の BOM (UTF-8 / UTF-16) があればそちらの文字コードで読む。改行は \r\n / \n / \r のどれでもよい。
     */
    public static List<String> readAllLines(Path path, Charset cs) {
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(path);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        String text;
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            text = decode(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        } else if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            text = new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
        } else if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
            text = new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
        } else {
            text = decode(bytes, 0, bytes.length, cs);
        }
        return splitLines(text);
    }

    /** C# の StreamReader.ReadLine と同じ分け方 (最後の改行の後ろに空行は作らない)。 */
    public static List<String> splitLines(String text) {
        var lines = new ArrayList<String>();
        int start = 0;
        int n = text.length();
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (c == '\r' || c == '\n') {
                lines.add(text.substring(start, i));
                if (c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') i++;
                start = i + 1;
            }
            i++;
        }
        if (start < n) lines.add(text.substring(start));
        return lines;
    }
}
