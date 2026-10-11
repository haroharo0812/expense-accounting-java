package kikan.core.services;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** ファイル 1 行を、形式に従って論理項目に割り付けた結果。 */
public final class EbRecord {
    public EbRecord(int lineNo, String rawLine, boolean isHeader) {
        this.lineNo = lineNo;
        this.rawLine = rawLine;
        this.isHeader = isHeader;
    }

    public final int lineNo;
    public final String rawLine;
    public final boolean isHeader;

    /** 論理項目名 → 値 (日付は yyyy-MM-dd、金額は数字だけに正規化済み)。 */
    public final Map<String, String> values = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    public final List<String> errors = new ArrayList<>();

    public String text(String target) {
        var v = values.get(target);
        return !NetParse.isBlank(v) ? NetParse.trim(v) : null;
    }

    public BigDecimal money(String target) {
        var d = NetParse.tryDecimal(text(target));
        return d != null ? d : BigDecimal.ZERO;
    }

    public LocalDate date(String target) {
        var d = NetParse.tryParse(text(target));
        return d == null ? null : d.toLocalDate();
    }
}
