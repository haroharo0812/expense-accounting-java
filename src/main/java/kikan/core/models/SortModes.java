package kikan.core.models;

/** 並べ替え。 */
public final class SortModes {
    private SortModes() { }

    public static final String None = "NONE";
    public static final String Desc = "DESC";
    public static final String Asc = "ASC";

    public static String name(String mode) {
        return switch (mode) {
            case None -> "そのまま";
            case Desc -> "大きい順";
            case Asc -> "小さい順";
            case null, default -> mode;
        };
    }

    public static final String[] All = { None, Desc, Asc };
}
