package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 全銀協 総合振込フォーマット (種別コード 21) の生成。
 *
 * レコードはすべて 120 バイト固定長 (Shift_JIS)。
 *   ヘッダ (1) → データ (2) × n → トレーラ (8) → エンド (9)
 */
public final class ZenginWriter {
    private ZenginWriter() { }

    private static final int RecordLength = 120;

    /** Shift_JIS (C# のコードページ 932 と同じ windows-31j)。 */
    public static Charset shiftJis() {
        return Charset.forName("windows-31j");
    }

    /** ファイルを書き出す。改行は CR+LF。 */
    public static void writeFile(String path, ZenginHeader header, List<ZenginRecord> records) {
        var text = build(header, records);
        try {
            Files.write(Path.of(path), text.getBytes(shiftJis()));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public static String build(ZenginHeader header, List<ZenginRecord> records) {
        var sb = new StringBuilder();
        sb.append(buildHeader(header)).append("\r\n");

        for (var r : records)
            sb.append(buildData(r)).append("\r\n");

        sb.append(buildTrailer(records.size(), Dec.sum(records, r -> r.amount))).append("\r\n");
        sb.append(buildEnd()).append("\r\n");
        return sb.toString();
    }

    private static String buildHeader(ZenginHeader h) {
        var sb = new StringBuilder();
        sb.append('1');                                   // データ区分
        sb.append("21");                                  // 種別コード (総合振込)
        sb.append('0');                                   // コード区分 (0=JIS)
        sb.append(num(h.requestorCode, 10));              // 委託者コード
        sb.append(kana(h.requestorName, 40));             // 委託者名
        sb.append(Fmt.d(h.transferDate, "MMdd"));         // 取組日
        sb.append(num(h.bankCode, 4));                    // 仕向銀行番号
        sb.append(kana(h.bankName, 15));                  // 仕向銀行名
        sb.append(num(h.branchCode, 3));                  // 仕向支店番号
        sb.append(kana(h.branchName, 15));                // 仕向支店名
        sb.append(num(h.accountType, 1));                 // 預金種目
        sb.append(num(h.accountNo, 7));                   // 口座番号
        sb.append(" ".repeat(17));                        // ダミー
        return fit(sb.toString());
    }

    private static String buildData(ZenginRecord r) {
        var sb = new StringBuilder();
        sb.append('2');                                   // データ区分
        sb.append(num(r.bankCode, 4));                    // 被仕向銀行番号
        sb.append(kana(r.bankName, 15));                  // 被仕向銀行名
        sb.append(num(r.branchCode, 3));                  // 被仕向支店番号
        sb.append(kana(r.branchName, 15));                // 被仕向支店名
        sb.append(" ".repeat(4));                         // 手形交換所番号
        sb.append(num(r.accountType, 1));                 // 預金種目
        sb.append(num(r.accountNo, 7));                   // 口座番号
        sb.append(kana(r.payeeName, 30));                 // 受取人名
        sb.append(num(Long.toString(r.amount.longValue()), 10));  // 振込金額
        sb.append('0');                                   // 新規コード
        sb.append(kana(r.customerCode1, 10));             // 顧客コード1
        sb.append(kana(r.customerCode2, 10));             // 顧客コード2
        sb.append('7');                                   // 振込指定区分 (7=テレ振込)
        sb.append(' ');                                   // 識別表示
        sb.append(" ".repeat(7));                         // ダミー
        return fit(sb.toString());
    }

    private static String buildTrailer(int count, BigDecimal total) {
        var sb = new StringBuilder();
        sb.append('8');
        sb.append(num(Integer.toString(count), 6));
        sb.append(num(Long.toString(total.longValue()), 12));
        sb.append(" ".repeat(101));
        return fit(sb.toString());
    }

    private static String buildEnd() {
        return fit("9" + " ".repeat(119));
    }

    private static String fit(String s) {
        return s.length() >= RecordLength ? s.substring(0, RecordLength) : padRight(s, RecordLength);
    }

    private static String padRight(String s, int length) {
        return s.length() >= length ? s : s + " ".repeat(length - s.length());
    }

    /** 数字項目 : 右詰めゼロ埋め。 */
    private static String num(String value, int length) {
        var sb = new StringBuilder();
        for (var c : (value == null ? "" : value).toCharArray()) {
            if (c >= '0' && c <= '9') sb.append(c);
        }
        var s = sb.toString();
        if (s.length() > length) s = s.substring(s.length() - length);
        return s.length() >= length ? s : "0".repeat(length - s.length()) + s;
    }

    /** カナ項目 : 半角カナへ変換し左詰めスペース埋め。 */
    public static String kana(String value, int length) {
        var s = toHalfWidthKana(value == null ? "" : value);
        if (s.length() > length) s = s.substring(0, length);
        return padRight(s, length);
    }

    private static final Map<Character, String> FullToHalf = buildMap();

    /** 全角カナ・英数を半角に変換し、全銀で使用できない文字は空白にする。 */
    public static String toHalfWidthKana(String input) {
        var sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            var mapped = FullToHalf.get(ch);
            if (mapped != null) {
                sb.append(mapped);
                continue;
            }

            char c = ch;
            // 全角英数字・記号 → 半角
            if (c >= '！' && c <= '～') c = (char) (c - 0xFEE0);
            if (c == '　') c = ' ';

            c = Character.toUpperCase(c);

            if (isAllowed(c)) sb.append(c);
            else sb.append(' ');
        }

        return sb.toString();
    }

    /** 全銀フォーマットで使用できる文字か。 */
    private static boolean isAllowed(char c) {
        if (c >= 'A' && c <= 'Z') return true;
        if (c >= '0' && c <= '9') return true;
        if (c == ' ' || c == '.' || c == '-' || c == '/' || c == '(' || c == ')' || c == '\\' || c == ',') return true;
        // 半角カナ (U+FF61 - U+FF9F)
        return c >= '｡' && c <= 'ﾟ';
    }

    private static Map<Character, String> buildMap() {
        var map = new HashMap<Character, String>();

        final String full = "ァアィイゥウェエォオカガキギクグケゲコゴサザシジスズセゼソゾタダチヂッツヅテデトドナニヌネノハバパヒビピフブプヘベペホボポマミムメモャヤュユョヨラリルレロヮワヰヱヲンヴー、。「」・゛゜";
        String[] half = {
            "ｱ","ｱ","ｲ","ｲ","ｳ","ｳ","ｴ","ｴ","ｵ","ｵ",
            "ｶ","ｶﾞ","ｷ","ｷﾞ","ｸ","ｸﾞ","ｹ","ｹﾞ","ｺ","ｺﾞ",
            "ｻ","ｻﾞ","ｼ","ｼﾞ","ｽ","ｽﾞ","ｾ","ｾﾞ","ｿ","ｿﾞ",
            "ﾀ","ﾀﾞ","ﾁ","ﾁﾞ","ﾂ","ﾂ","ﾂﾞ","ﾃ","ﾃﾞ","ﾄ","ﾄﾞ",
            "ﾅ","ﾆ","ﾇ","ﾈ","ﾉ",
            "ﾊ","ﾊﾞ","ﾊﾟ","ﾋ","ﾋﾞ","ﾋﾟ","ﾌ","ﾌﾞ","ﾌﾟ","ﾍ","ﾍﾞ","ﾍﾟ","ﾎ","ﾎﾞ","ﾎﾟ",
            "ﾏ","ﾐ","ﾑ","ﾒ","ﾓ",
            "ﾔ","ﾔ","ﾕ","ﾕ","ﾖ","ﾖ",
            "ﾗ","ﾘ","ﾙ","ﾚ","ﾛ",
            "ﾜ","ﾜ","ｲ","ｴ","ｦ","ﾝ","ｳﾞ","-",
            "､","｡","｢","｣","･","ﾞ","ﾟ",
        };

        for (int i = 0; i < full.length() && i < half.length; i++)
            map.put(full.charAt(i), half[i]);

        // ひらがなはカタカナ経由で変換する
        for (char c = 'ぁ'; c <= 'ん'; c++) {
            char kata = (char) (c + 0x60);
            var h = map.get(kata);
            if (h != null) map.put(c, h);
        }

        return map;
    }
}
