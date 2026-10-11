package kikan.core.services;

import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.models.AuditLog;
import kikan.core.models.User;

import java.time.temporal.TemporalAccessor;
import java.util.List;

import static kikan.core.data.Database.p;

/** 監査ログの記録と参照。 */
public final class AuditService {

    private final Database db;

    public AuditService(Database db) {
        this.db = db;
    }

    private static final String InsertSql = """

            INSERT INTO dbo.t_audit_log (UserId, LoginId, EventType, TargetType, TargetId, Detail)
            VALUES (@UserId, @LoginId, @EventType, @TargetType, @TargetId, @Detail);""";

    public void log(User user, String eventType) {
        log(user, eventType, null, null, null);
    }

    public void log(User user, String eventType, String targetType) {
        log(user, eventType, targetType, null, null);
    }

    public void log(User user, String eventType, String targetType, String targetId) {
        log(user, eventType, targetType, targetId, null);
    }

    public void log(User user, String eventType, String targetType, String targetId, String detail) {
        try {
            db.execute(InsertSql,
                    p("@UserId", user != null ? user.userId : null),
                    p("@LoginId", user != null ? user.loginId : null),
                    p("@EventType", eventType),
                    p("@TargetType", targetType),
                    p("@TargetId", targetId),
                    p("@Detail", truncate(detail, 1000)));
        } catch (Exception ex) {
            /* 監査ログの失敗で業務処理を止めない */
        }
    }

    /** トランザクション内で記録する (業務処理と同時にコミット/ロールバックする)。 */
    public static void log(DbTx tx, User user, String eventType) {
        log(tx, user, eventType, null, null, null);
    }

    public static void log(DbTx tx, User user, String eventType, String targetType) {
        log(tx, user, eventType, targetType, null, null);
    }

    public static void log(DbTx tx, User user, String eventType, String targetType, String targetId) {
        log(tx, user, eventType, targetType, targetId, null);
    }

    public static void log(DbTx tx, User user, String eventType,
                           String targetType, String targetId, String detail) {
        Database.execute(tx, InsertSql,
                p("@UserId", user != null ? user.userId : null),
                p("@LoginId", user != null ? user.loginId : null),
                p("@EventType", eventType),
                p("@TargetType", targetType),
                p("@TargetId", targetId),
                p("@Detail", truncate(detail, 1000)));
    }

    /** ログイン失敗など、利用者が特定できない場合の記録。 */
    public void logAnonymous(String loginId, String eventType) {
        logAnonymous(loginId, eventType, null);
    }

    public void logAnonymous(String loginId, String eventType, String detail) {
        try {
            db.execute(InsertSql,
                    p("@UserId", null),
                    p("@LoginId", loginId),
                    p("@EventType", eventType),
                    p("@TargetType", null),
                    p("@TargetId", null),
                    p("@Detail", truncate(detail, 1000)));
        } catch (Exception ex) {
            /* 記録失敗は無視 */
        }
    }

    public List<AuditLog> search(TemporalAccessor from, TemporalAccessor to, String eventType, String loginId) {
        return search(from, to, eventType, loginId, 2000);
    }

    /** from / to は LocalDate でも LocalDateTime でもよい (日付部分だけを使う)。 */
    public List<AuditLog> search(TemporalAccessor from, TemporalAccessor to, String eventType, String loginId, int maxRows) {
        var sql = """

                SELECT TOP (@Max) LogId, LoggedAt, UserId, LoginId, EventType, TargetType, TargetId, Detail
                FROM dbo.t_audit_log
                WHERE LoggedAt >= @From AND LoggedAt < @To
                  AND (@EventType IS NULL OR EventType = @EventType)
                  AND (@LoginId IS NULL OR LoginId = @LoginId)
                ORDER BY LogId DESC;""";

        var fromDate = java.time.LocalDate.from(from);
        var toDate = java.time.LocalDate.from(to);

        return db.query(sql, r -> {
            var x = new AuditLog();
            x.logId = r.getLong("LogId");
            x.loggedAt = r.getDateTime("LoggedAt");
            x.userId = r.getIntOrNull("UserId");
            x.loginId = r.getStringOrNull("LoginId");
            x.eventType = r.getString("EventType");
            x.targetType = r.getStringOrNull("TargetType");
            x.targetId = r.getStringOrNull("TargetId");
            x.detail = r.getStringOrNull("Detail");
            return x;
        },
        p("@Max", maxRows),
        p("@From", fromDate),
        p("@To", toDate.plusDays(1)),
        p("@EventType", eventType == null || eventType.isBlank() ? null : eventType),
        p("@LoginId", loginId == null || loginId.isBlank() ? null : loginId));
    }

    public List<String> listEventTypes() {
        return db.query(
                "SELECT DISTINCT EventType FROM dbo.t_audit_log ORDER BY EventType;",
                r -> r.getString(0));
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
