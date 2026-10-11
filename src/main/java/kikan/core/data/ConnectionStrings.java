package kikan.core.data;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 接続文字列の組み替え。
 *
 * appsettings.json には C# 版と同じ ADO.NET 形式の接続文字列
 * (例: {@code Data Source=.\SQLEXPRESS;Initial Catalog=ExpenseAccountingDb;Integrated Security=True})
 * をそのまま置く。設定ファイルを C# 版と共用できるようにするため。
 * JDBC で接続するときだけ {@link #toJdbcUrl(String)} で URL に直す。
 */
public final class ConnectionStrings {
    private ConnectionStrings() { }

    /** 別名を正規の名前にそろえる (SqlConnectionStringBuilder と同じ扱い)。 */
    private static String canonical(String key) {
        var k = key.trim().toLowerCase(Locale.ROOT).replace("  ", " ");
        return switch (k) {
            case "server", "data source", "address", "addr", "network address" -> "Data Source";
            case "database", "initial catalog" -> "Initial Catalog";
            case "integrated security", "trusted_connection" -> "Integrated Security";
            case "user id", "uid", "user" -> "User ID";
            case "password", "pwd" -> "Password";
            case "connect timeout", "connection timeout", "timeout" -> "Connect Timeout";
            case "encrypt" -> "Encrypt";
            case "trustservercertificate", "trust server certificate" -> "Trust Server Certificate";
            case "application name", "app" -> "Application Name";
            default -> key.trim();
        };
    }

    /** 接続文字列を「キー → 値」に分解する。キーは正規名。 */
    public static Map<String, String> parse(String connectionString) {
        var map = new LinkedHashMap<String, String>();
        if (connectionString == null) return map;
        for (var part : splitParts(connectionString)) {
            var eq = part.indexOf('=');
            if (eq <= 0) continue;
            var key = canonical(part.substring(0, eq));
            var value = part.substring(eq + 1).trim();
            if (value.length() >= 2 && (value.startsWith("\"") && value.endsWith("\"")
                    || value.startsWith("'") && value.endsWith("'"))) {
                value = value.substring(1, value.length() - 1);
            }
            map.put(key, value);
        }
        return map;
    }

    private static java.util.List<String> splitParts(String s) {
        var list = new java.util.ArrayList<String>();
        var sb = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
                sb.append(c);
            } else if (c == '"' || c == '\'') {
                quote = c;
                sb.append(c);
            } else if (c == ';') {
                if (!sb.toString().isBlank()) list.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        if (!sb.toString().isBlank()) list.add(sb.toString());
        return list;
    }

    public static String build(Map<String, String> map) {
        var sb = new StringBuilder();
        for (var e : map.entrySet()) {
            var v = e.getValue();
            if (v.contains(";")) v = "\"" + v + "\"";
            sb.append(e.getKey()).append('=').append(v).append(';');
        }
        return sb.toString();
    }

    /** データベース名だけを差し替える。 */
    public static String withDatabase(String connectionString, String database) {
        var m = parse(connectionString);
        m.put("Initial Catalog", database);
        return build(m);
    }

    /** 接続先インスタンスだけを差し替える。 */
    public static String withServer(String connectionString, String server) {
        var m = parse(connectionString);
        m.put("Data Source", server);
        return build(m);
    }

    /** サーバーとデータベースをまとめて差し替える。server が空なら元のまま。 */
    public static String forServer(String connectionString, String server, String database) {
        var m = parse(connectionString);
        m.put("Initial Catalog", database);
        if (server != null && !server.isBlank()) m.put("Data Source", server);
        return build(m);
    }

    public static String databaseOf(String connectionString) {
        return parse(connectionString).getOrDefault("Initial Catalog", "");
    }

    public static String serverOf(String connectionString) {
        return parse(connectionString).getOrDefault("Data Source", "");
    }

    /** 画面やログに出す用の短い説明。資格情報は含めない。 */
    public static String describe(String connectionString) {
        var m = parse(connectionString);
        return m.getOrDefault("Data Source", "") + " / " + m.getOrDefault("Initial Catalog", "");
    }

    private static boolean isTrue(String v) {
        if (v == null) return false;
        var s = v.trim().toLowerCase(Locale.ROOT);
        return s.equals("true") || s.equals("yes") || s.equals("sspi") || s.equals("mandatory") || s.equals("strict");
    }

    /**
     * ADO.NET 形式の接続文字列を JDBC の URL に直す。
     *
     * JDBC は TCP でしか繋がらない (共有メモリ・名前付きパイプは使えない)。
     * 名前付きインスタンス (.\SQLEXPRESS) は SQL Server Browser でポートを引く。
     */
    public static String toJdbcUrl(String connectionString) {
        var m = parse(connectionString);
        var server = m.getOrDefault("Data Source", ".").trim();
        if (server.regionMatches(true, 0, "tcp:", 0, 4)) server = server.substring(4);

        String host = server;
        String instance = null;
        String port = null;
        int comma = host.indexOf(',');
        if (comma >= 0) {
            port = host.substring(comma + 1).trim();
            host = host.substring(0, comma).trim();
        }
        int bs = host.indexOf('\\');
        if (bs >= 0) {
            instance = host.substring(bs + 1).trim();
            host = host.substring(0, bs).trim();
        }
        if (host.isEmpty() || host.equals(".") || host.equalsIgnoreCase("(local)")) host = "localhost";

        var url = new StringBuilder("jdbc:sqlserver://").append(host);
        if (port != null && !port.isEmpty()) url.append(':').append(port);
        url.append(';');
        if (instance != null && !instance.isEmpty() && (port == null || port.isEmpty()))
            url.append("instanceName=").append(instance).append(';');

        var db = m.get("Initial Catalog");
        if (db != null && !db.isEmpty()) url.append("databaseName={").append(db).append("};");

        if (isTrue(m.get("Integrated Security"))) {
            url.append("integratedSecurity=true;");
        } else {
            if (m.containsKey("User ID")) url.append("user={").append(m.get("User ID")).append("};");
            if (m.containsKey("Password")) url.append("password={").append(m.get("Password")).append("};");
        }

        var enc = m.get("Encrypt");
        url.append("encrypt=").append(isTrue(enc) ? "true" : "false").append(';');
        var trust = m.get("Trust Server Certificate");
        url.append("trustServerCertificate=").append(trust == null || isTrue(trust) ? "true" : "false").append(';');

        var timeout = m.getOrDefault("Connect Timeout", "15");
        url.append("loginTimeout=").append(timeout.replaceAll("[^0-9]", "").isEmpty() ? "15" : timeout.replaceAll("[^0-9]", "")).append(';');
        url.append("applicationName={").append(m.getOrDefault("Application Name", "WorkflowKikan.Java")).append("};");
        url.append("sendTimeAsDatetime=false;");
        // 切れた接続で永久に待たないように (問い合わせ自体の上限は 120 秒)
        url.append("socketTimeout=600000;");
        return url.toString();
    }
}
