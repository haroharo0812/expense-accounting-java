package kikan.core.models;

/*--------------------------------------------------------------------
 * 帳票
 *------------------------------------------------------------------*/

/** 列の寄せ。 */
public final class ColumnAligns {
    private ColumnAligns() { }

    public static final String Left = "LEFT";
    public static final String Center = "CENTER";
    public static final String Right = "RIGHT";

    public static String name(String a) {
        return switch (a) {
            case Left -> "左";
            case Center -> "中央";
            case Right -> "右";
            case null, default -> a;
        };
    }

    public static final String[] All = { Left, Center, Right };
}
