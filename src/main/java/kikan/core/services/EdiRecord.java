package kikan.core.services;

import kikan.core.models.EdiError;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** ファイル 1 行を、レイアウトに従って論理項目に割り付けた結果。 */
public final class EdiRecord {
    public EdiRecord(int lineNo, String rawLine) {
        this.lineNo = lineNo;
        this.rawLine = rawLine;
    }

    /** ファイル内の行番号 (1 起点)。 */
    public final int lineNo;

    public final String rawLine;

    /** 論理項目名 → 値 (文字列のまま)。 */
    public final Map<String, String> values = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    /** この行で見つかった変換エラー。 */
    public final List<EdiError> errors = new ArrayList<>();

    public boolean hasError() {
        return !errors.isEmpty();
    }

    public String text(String target) {
        var v = values.get(target);
        return !NetParse.isBlank(v) ? NetParse.trim(v) : null;
    }

    public BigDecimal decimal(String target, BigDecimal fallback) {
        var t = text(target);
        var d = NetParse.tryDecimal(t == null ? null : t.replace(",", ""));
        return d != null ? d : fallback;
    }

    public BigDecimal decimal(String target) {
        return decimal(target, BigDecimal.ZERO);
    }

    /** 正規化済みの値 (yyyy-MM-dd) を日付として読む。 */
    public LocalDate date(String target) {
        var d = NetParse.tryParse(text(target));
        return d == null ? null : d.toLocalDate();
    }
}
