package kikan.core.services;

import kikan.core.Fmt;
import kikan.core.models.EbCodes;
import kikan.core.models.EbField;
import kikan.core.models.EbFormat;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * EB データ (銀行の入出金明細) の読み取り。
 *
 * 形式 (固定長 / CSV)、文字コード、レコード区分、項目の位置は
 * {@link EbFormat} の設定に従う。業務的な判断はここではしない。
 *
 * 固定長は<b>バイト数で数える</b>のが既定。全銀の桁はバイトで決まっており、
 * 半角カナ 1 文字 = 1 バイトだが、摘要に全角が混じると文字数とずれるため。
 */
public final class EbFileReader {
    private EbFileReader() { }

    /** Shift_JIS は C# のコードページ 932 (= windows-31j)、それ以外は BOM なしの UTF-8。 */
    public static Charset resolveEncoding(String name) {
        return NetParse.resolveEncoding(name);
    }

    public static EbReadResult readFile(String path, EbFormat format) {
        var encoding = resolveEncoding(format.fileEncoding);
        return read(NetParse.readAllLines(Path.of(path), encoding), format);
    }

    /** 行の配列から読む。テストと見本の生成で、ファイルを作らずに使う。 */
    public static EbReadResult read(List<String> allLines, EbFormat format) {
        var lines = new ArrayList<>(allLines);

        // 末尾の空行は読み飛ばしの対象外にする (ファイル末尾の改行対策)
        while (!lines.isEmpty() && NetParse.isBlank(lines.get(lines.size() - 1))) lines.remove(lines.size() - 1);

        var result = new EbReadResult();

        var skipTop = format.skipLines + (format.hasHeaderLine && !format.isFixedLength() ? 1 : 0);
        var skipBottom = format.skipFooterLines;

        for (var i = 0; i < lines.size(); i++) {
            if (i < skipTop) continue;
            if (i >= lines.size() - skipBottom) continue;

            var line = lines.get(i);
            if (NetParse.isBlank(line)) continue;

            var kind = kindOf(line, format);

            if (kind == LineKind.HEADER) {
                /* ヘッダーは 1 つだけ覚える。2 つ以上ある (口座が複数入っている)
                   ファイルは、口座ごとに分けて取り込んでもらう */
                if (result.header == null) result.header = parse(line, i + 1, format, true);
                else result.warnings.add((i + 1) + " 行目 : ヘッダーが 2 つ以上あります。最初のものだけを使います。");
                continue;
            }

            if (kind == LineKind.OTHER) {
                result.skippedCount++;
                continue;
            }

            result.records.add(parse(line, i + 1, format, false));
        }

        return result;
    }

    /** C# の Read(IEnumerable&lt;string&gt;) に配列を渡す書き方。 */
    public static EbReadResult read(String[] allLines, EbFormat format) {
        return read(List.of(allLines), format);
    }

    private enum LineKind { DATA, HEADER, OTHER }

    private static LineKind kindOf(String line, EbFormat format) {
        if (!format.usesRecordType()) return LineKind.DATA;

        var sliced = slice(line, format.recordTypePos, format.recordTypeLen, format);
        var value = sliced == null ? null : NetParse.trim(sliced);

        if (Objects.equals(value, format.dataRecordValue)) return LineKind.DATA;
        if (format.headerRecordValue != null && !format.headerRecordValue.isEmpty() && Objects.equals(value, format.headerRecordValue))
            return LineKind.HEADER;

        return LineKind.OTHER;
    }

    /*================================================================
     * 1 行を割り付ける
     *==============================================================*/

    private static EbRecord parse(String line, int lineNo, EbFormat format, boolean isHeader) {
        var record = new EbRecord(lineNo, line, isHeader);
        var columns = format.isFixedLength()
                ? null
                : splitDelimited(line, format.effectiveDelimiter(), format.effectiveQuote());

        var fields = isHeader ? format.headerFields() : format.dataFields();

        for (var f : fields) {
            String raw = format.isFixedLength()
                    ? slice(line, f.startPos != null ? f.startPos : 0, f.fieldLength != null ? f.fieldLength : 0, format)
                    : column(columns, f.columnIndex);

            raw = raw == null ? null : NetParse.trim(raw);

            if ((raw == null || raw.isEmpty()) && f.defaultValue != null && !f.defaultValue.isEmpty())
                raw = f.defaultValue;

            if (raw == null || raw.isEmpty()) {
                if (f.isRequired) record.errors.add(f.fieldName + " が空です。");
                record.values.put(f.targetField, null);
                continue;
            }

            record.values.put(f.targetField, convert(raw, f, format, record));
        }

        return record;
    }

    private static String column(List<String> columns, Integer index) {
        return index != null && index >= 0 && index < columns.size() ? columns.get(index) : null;
    }

    /** 項目の型に合わせて正規化する。読めないものはそのまま残し、注記だけ付ける。 */
    private static String convert(String raw, EbField f, EbFormat format, EbRecord record) {
        switch (f.dataType == null ? "" : f.dataType) {
            case EbCodes.TypeNumber, EbCodes.TypeAmount -> {
                var sb = new StringBuilder();
                for (int i = 0; i < raw.length(); i++) {
                    char c = raw.charAt(i);
                    if ((c >= '0' && c <= '9') || c == '-' || c == '.') sb.append(c);
                }
                var text = sb.toString();
                if (text.isEmpty()) text = "0";

                var d = NetParse.tryDecimal(text);
                if (d == null) {
                    record.errors.add(f.fieldName + " を数として読めません : " + raw);
                    return raw;
                }
                return NetParse.decimalToString(d);
            }

            case EbCodes.TypeDate -> {
                var pattern = NetParse.isBlank(f.fieldFormat) ? format.dateFormat : f.fieldFormat;
                var date = parseDate(raw, pattern, format.centuryPivot);

                if (date == null) {
                    record.errors.add(f.fieldName + " を日付として読めません : " + raw);
                    return raw;
                }
                return Fmt.d(date, "yyyy-MM-dd");
            }

            case EbCodes.TypeKana -> {
                // カナは見たままを残す。突き合わせるときに正規化する
                return raw;
            }

            default -> {
                return raw;
            }
        }
    }

    /**
     * 日付を読む。年 2 桁の書式 (yyMMdd) は、基準年で 19xx / 20xx を決める。
     */
    public static LocalDate parseDate(String raw, String pattern, int centuryPivot) {
        var text = NetParse.trim(raw);

        var exact = NetParse.tryParseExact(text, pattern);
        if (exact != null) {
            return adjustCentury(exact, pattern, centuryPivot);
        }

        // 書式が合わなくても、よくある形なら読めるようにしておく
        for (var alt : new String[] { "yyyyMMdd", "yyyy/MM/dd", "yyyy-MM-dd", "yyMMdd", "yy/MM/dd" }) {
            var d = NetParse.tryParseExact(text, alt);
            if (d != null) {
                return adjustCentury(d, alt, centuryPivot);
            }
        }

        var any = NetParse.tryParse(text);
        return any != null ? any.toLocalDate() : null;
    }

    /**
     * 年 2 桁のとき、.NET の既定 (1930〜2029) ではなく設定した基準で分ける。
     * 基準 80 なら 00〜79 → 2000 年代、80〜99 → 1900 年代。
     */
    private static LocalDate adjustCentury(LocalDateTime value, String pattern, int centuryPivot) {
        if (pattern == null) pattern = "";
        if (!pattern.contains("yyyy") && pattern.contains("yy")) {
            var two = value.getYear() % 100;
            var year = two < centuryPivot ? 2000 + two : 1900 + two;
            return LocalDate.of(year, value.getMonthValue(), value.getDayOfMonth());
        }
        return value.toLocalDate();
    }

    /*================================================================
     * 桁の切り出し
     *==============================================================*/

    /**
     * 固定長から 1 項目を切り出す。
     * 既定はバイト数で数える (全銀の桁はバイトで決まっているため)。
     */
    public static String slice(String line, int startPos, int length, EbFormat format) {
        if (startPos <= 0 || length <= 0) return null;

        if (!format.isByteLength()) {
            var from = startPos - 1;
            if (from >= line.length()) return null;
            return line.substring(from, from + Math.min(length, line.length() - from));
        }

        var encoding = resolveEncoding(format.fileEncoding);
        var bytes = encode(line, encoding);

        var offset = startPos - 1;
        if (offset >= bytes.length) return null;

        var take = Math.min(length, bytes.length - offset);
        return NetParse.decode(bytes, offset, take, encoding);
    }

    /** C# の Encoding.GetBytes。表せない文字は '?' にする (C# のコードページと同じ)。 */
    private static byte[] encode(String line, Charset encoding) {
        return line.getBytes(encoding);
    }

    /** 区切り文字で分ける。囲み文字の中の区切りは分けない。 */
    public static List<String> splitDelimited(String line, String delimiter, char quote) {
        var values = new ArrayList<String>();
        var sb = new StringBuilder();
        var inQuote = false;
        var i = 0;

        while (i < line.length()) {
            var c = line.charAt(i);

            if (inQuote) {
                if (c == quote) {
                    // 囲みの中の囲み文字は 2 つ並べて表す
                    if (i + 1 < line.length() && line.charAt(i + 1) == quote) {
                        sb.append(quote);
                        i += 2;
                        continue;
                    }
                    inQuote = false;
                    i++;
                    continue;
                }
                sb.append(c);
                i++;
                continue;
            }

            if (c == quote) {
                inQuote = true;
                i++;
                continue;
            }

            if (line.startsWith(delimiter, i)) {
                values.add(sb.toString());
                sb.setLength(0);
                i += delimiter.length();
                continue;
            }

            sb.append(c);
            i++;
        }

        values.add(sb.toString());
        return values;
    }
}
