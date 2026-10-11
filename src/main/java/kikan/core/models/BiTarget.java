package kikan.core.models;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/*====================================================================
 * 分析用データのコピー
 *==================================================================*/

/** 分析用データのコピー先。 */
public class BiTarget {
    public String server = ".\\SQLEXPRESS";
    public String database = "ExpenseAccountingBiDb";

    /** INTEGRATED = Windows 認証 / SQL = SQL Server 認証。 */
    public String auth = "INTEGRATED";

    public String userId;
    public String password;

    /** コピーする対象 (テーブル名・ビュー名)。 */
    public List<String> tables = new ArrayList<>();

    public boolean isIntegrated() {
        return !"SQL".equalsIgnoreCase(auth);
    }

    /** コピー先の接続文字列。データベース名を差し替えられるようにしている。 */
    public String connectionString(String database) {
        var db = database != null ? database : this.database;
        var auth = isIntegrated()
            ? "Integrated Security=True;"
            : "User ID=" + Objects.toString(userId, "") + ";Password=" + Objects.toString(password, "") + ";";

        return "Server=" + server + ";Database=" + db + ";" + auth + "TrustServerCertificate=True;Encrypt=False;";
    }

    public String connectionString() {
        return connectionString(null);
    }

    public String description() {
        return server + " / " + database + " (" + (isIntegrated() ? "Windows 認証" : "SQL Server 認証") + ")";
    }
}
