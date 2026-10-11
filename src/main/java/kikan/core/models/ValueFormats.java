package kikan.core.models;

/** 値の書式。Excel の表示形式と、印刷の文字列化に使う。 */
public final class ValueFormats {
    private ValueFormats() { }

    public static final String Text = "TEXT";
    public static final String Money = "MONEY";
    public static final String Number = "NUMBER";
    public static final String Date = "DATE";
    public static final String Percent = "PERCENT";

    public static String name(String f) {
        return switch (f) {
            case Text -> "文字";
            case Money -> "金額";
            case Number -> "数値";
            case Date -> "日付";
            case Percent -> "率";
            case null, default -> f;
        };
    }

    public static final String[] All = { Text, Money, Number, Date, Percent };

    /** 足し算の対象にできる書式か。 */
    public static boolean isNumeric(String f) {
        return Money.equals(f) || Number.equals(f) || Percent.equals(f);
    }
}
