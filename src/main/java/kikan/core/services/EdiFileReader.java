package kikan.core.services;

import kikan.core.models.EdiCodes;
import kikan.core.models.EdiError;
import kikan.core.models.EdiField;
import kikan.core.models.EdiInterface;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * EDI ファイルの読み取り。
 *
 * ファイル形式 (CSV / TSV / 固定長)、文字コード、読み飛ばし行、
 * レイアウト (列位置または開始位置+文字数) の設定に従って、
 * 1 行を論理項目の集合に変換する。業務的な妥当性は呼び出し側で判定する。
 */
public final class EdiFileReader {
    private EdiFileReader() { }

    /** Shift_JIS は C# のコードページ 932 (= windows-31j)、それ以外は BOM なしの UTF-8。 */
    public static Charset resolveEncoding(String name) {
        return NetParse.resolveEncoding(name);
    }

    /** ファイルを読み、レイアウトに従って各行を論理項目に割り付ける。 */
    public static List<EdiRecord> read(String path, EdiInterface def) {
        var encoding = resolveEncoding(def.fileEncoding);
        var lines = new ArrayList<>(NetParse.readAllLines(Path.of(path), encoding));

        // 末尾の空行は読み飛ばしの対象外にする (ファイル末尾の改行対策)
        while (!lines.isEmpty() && NetParse.isBlank(lines.get(lines.size() - 1))) lines.remove(lines.size() - 1);

        var skipTop = def.skipLines + (def.hasHeaderLine && !def.isFixedLength() ? 1 : 0);
        var skipBottom = def.skipFooterLines;

        var records = new ArrayList<EdiRecord>();

        for (var i = 0; i < lines.size(); i++) {
            if (i < skipTop) continue;
            if (i >= lines.size() - skipBottom) continue;

            var line = lines.get(i);
            if (NetParse.isBlank(line)) continue;

            records.add(parse(line, i + 1, def));
        }

        return records;
    }

    private static EdiRecord parse(String line, int lineNo, EdiInterface def) {
        var record = new EdiRecord(lineNo, line);
        var columns = def.isFixedLength() ? null : splitDelimited(line, def.effectiveDelimiter(), def.effectiveQuote());

        var ordered = def.fields.stream()
                .sorted(Comparator.comparingInt((EdiField x) -> x.displayOrder).thenComparingInt(x -> x.fieldNo))
                .toList();

        for (var f : ordered) {
            String raw;

            if (def.isFixedLength()) {
                raw = slice(line, f.startPos, f.fieldLength);
            } else {
                var index = f.columnIndex != null ? f.columnIndex : -1;
                raw = index >= 0 && index < columns.size() ? columns.get(index) : null;
            }

            raw = raw == null ? null : NetParse.trim(raw);

            if ((raw == null || raw.isEmpty()) && f.defaultValue != null && !f.defaultValue.isEmpty())
                raw = f.defaultValue;

            if (raw == null || raw.isEmpty()) {
                if (f.isRequired) {
                    var e = new EdiError();
                    e.lineNo = lineNo;
                    e.fieldName = f.fieldName;
                    e.rawValue = null;
                    e.message = "必須項目が空です。";
                    record.errors.add(e);
                }
                record.values.put(f.targetField, null);
                continue;
            }

            var error = new EdiError[1];
            var converted = convert(raw, f, lineNo, error);
            if (error[0] != null) record.errors.add(error[0]);

            record.values.put(f.targetField, converted);
        }

        return record;
    }

    /** 項目の型に合わせて正規化する。変換できない場合はエラーを返し、値はそのまま残す。 */
    private static String convert(String raw, EdiField f, int lineNo, EdiError[] error) {
        error[0] = null;

        switch (f.dataType == null ? "" : f.dataType) {
            case EdiCodes.TypeNumber, EdiCodes.TypeAmount -> {
                var text = NetParse.trim(raw.replace(",", "").replace("円", ""));
                var d = NetParse.tryDecimal(text);
                if (d == null) {
                    var e = new EdiError();
                    e.lineNo = lineNo;
                    e.fieldName = f.fieldName;
                    e.rawValue = shorten(raw);
                    e.message = "数値として読み取れません。";
                    error[0] = e;
                    return raw;
                }
                return NetParse.decimalToString(d);
            }

            case EdiCodes.TypeDate -> {
                var text = NetParse.trim(raw.replace("/", "").replace("-", "").replace(".", ""));
                var format = NetParse.isBlank(f.fieldFormat) ? "yyyyMMdd" : NetParse.trim(f.fieldFormat);

                // 設定した書式 → yyyyMMdd → 不変カルチャの一般形式、の順で試す。
                // 実行環境のロケールに依存させないため、一般形式も InvariantCulture で判定する。
                var d1 = NetParse.tryParseExact(raw, format);
                if (d1 != null) return kikan.core.Fmt.d(d1, "yyyy-MM-dd");
                var d2 = NetParse.tryParseExact(text, "yyyyMMdd");
                if (d2 != null) return kikan.core.Fmt.d(d2, "yyyy-MM-dd");
                var d3 = NetParse.tryParse(raw);
                if (d3 != null) return kikan.core.Fmt.d(d3, "yyyy-MM-dd");

                var e = new EdiError();
                e.lineNo = lineNo;
                e.fieldName = f.fieldName;
                e.rawValue = shorten(raw);
                e.message = "日付として読み取れません (書式 " + format + ")。";
                error[0] = e;
                return raw;
            }

            default -> {
                return raw;
            }
        }
    }

    /** 固定長の切り出し。行が短い場合は取れる範囲だけ返す。 */
    private static String slice(String line, Integer startPos, Integer length) {
        if (startPos == null || length == null) return null;
        int start = startPos, len = length;

        var from = start - 1;
        if (from < 0 || from >= line.length()) return null;

        var take = Math.min(len, line.length() - from);
        return take <= 0 ? null : line.substring(from, from + take);
    }

    /**
     * 区切り文字で分割する。囲み文字の中の区切り文字と、二重にした囲み文字に対応する。
     */
    public static List<String> splitDelimited(String line, char delimiter, char quote) {
        var result = new ArrayList<String>();
        var sb = new StringBuilder();
        var inQuote = false;

        for (var i = 0; i < line.length(); i++) {
            var c = line.charAt(i);

            if (inQuote) {
                if (c == quote) {
                    if (i + 1 < line.length() && line.charAt(i + 1) == quote) {
                        sb.append(quote);
                        i++;
                    } else {
                        inQuote = false;
                    }
                } else {
                    sb.append(c);
                }
                continue;
            }

            if (c == quote) {
                inQuote = true;
                continue;
            }

            if (c == delimiter) {
                result.add(sb.toString());
                sb.setLength(0);
                continue;
            }

            sb.append(c);
        }

        result.add(sb.toString());
        return result;
    }

    private static String shorten(String s) {
        return s.length() <= 200 ? s : s.substring(0, 200);
    }
}
