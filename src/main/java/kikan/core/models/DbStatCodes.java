package kikan.core.models;

/*--------------------------------------------------------------------
 * 使用状況の記録
 *------------------------------------------------------------------*/

public final class DbStatCodes {
    private DbStatCodes() { }

    public static final String TakenManual = "MANUAL";
    public static final String TakenAuto = "AUTO";

    public static String takenByName(String value) {
        return TakenAuto.equals(value) ? "自動" : "手動";
    }
}
