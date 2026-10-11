package kikan.core.services;

import kikan.core.Fmt;
import kikan.core.models.ReportTable;
import kikan.core.models.ValueFormats;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 帳票の値を文字にする。
 *
 * 印刷・画面・ブラウザ版で同じ見え方にするため、変換はここ 1 か所に置く。
 * Excel だけは数値のまま書き込むので、ここは通らない
 * (表示形式は XlsxWriter が Excel 側の書式で付ける)。
 */
public final class ReportFormatter {
    private ReportFormatter() { }

    /** 金額は会計の慣行に合わせ、負数を △ で書く。 */
    public static final String MoneyPattern = "#,##0;△#,##0";

    public static String text(Object value, String valueFormat) {
        if (value == null) return "";

        var num = new BigDecimal[1];
        var date = new LocalDateTime[1];
        switch (valueFormat == null ? "" : valueFormat) {
            case ValueFormats.Money:
                return ReportTable.tryDecimal(value, num)
                        ? Fmt.n(num[0], MoneyPattern)
                        : XlsxWriter.toText(value);

            case ValueFormats.Number:
                return ReportTable.tryDecimal(value, num)
                        ? Fmt.n(num[0], "#,##0")
                        : XlsxWriter.toText(value);

            case ValueFormats.Percent:
                return ReportTable.tryDecimal(value, num)
                        ? Fmt.n(num[0], "#,##0.0") + "%"
                        : XlsxWriter.toText(value);

            case ValueFormats.Date:
                return XlsxWriter.tryDate(value, date)
                        ? Fmt.d(date[0], "yyyy/MM/dd")
                        : XlsxWriter.toText(value);

            default:
                return XlsxWriter.toText(value);
        }
    }
}
