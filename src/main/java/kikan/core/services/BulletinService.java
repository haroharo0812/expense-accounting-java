package kikan.core.services;

import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Bulletin;
import kikan.core.models.BulletinFilter;
import kikan.core.models.BulletinTarget;
import kikan.core.models.Codes;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static kikan.core.data.Database.p;

/**
 * 掲示板。
 *
 * 掲示ごとに宛先 (全社 / 部門 / ロール / 個人) を複数持たせ、
 * そのいずれかに当てはまる利用者にだけ届くようにする。
 * 誰が読んだかを記録し、規程の周知などでは既読率を確認できる。
 */
public final class BulletinService {

    private final Database db;
    private final AuditService audit;

    public BulletinService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /** 既読者 1 人 (C# のタプル (UserName, DeptName, ReadAt))。 */
    public record Reader(String userName, String deptName, LocalDateTime readAt) { }

    /** 未読者 1 人 (C# のタプル (UserName, DeptName))。 */
    public record UnreadUser(String userName, String deptName) { }

    /*================================================================
     * 参照
     *==============================================================*/

    /**
     * 利用者がこの掲示の宛先に含まれるかを判定する条件。
     * 全社 / 自分の部門 / 自分のロール / 自分あて のいずれかに当たれば真。
     */
    private static final String TargetCondition = """

            EXISTS (
                SELECT 1 FROM dbo.t_bulletin_target t
                WHERE t.BulletinId = b.BulletinId
                  AND (t.TargetType = N'ALL'
                    OR (t.TargetType = N'DEPT' AND t.TargetKey = @Dept)
                    OR (t.TargetType = N'ROLE' AND t.TargetKey = @Role)
                    OR (t.TargetType = N'USER' AND t.TargetKey = CONVERT(NVARCHAR(20), @UserId)))
            )""";

    private static final String Select = """

            SELECT b.BulletinId, b.Title, b.Body, b.Category, b.Importance, b.PublishFrom, b.PublishTo,
                   b.IsPinned, b.RequiresAck, b.Status, b.PublishedAt, b.PublishedByUserId,
                   b.CreatedAt, b.CreatedByUserId, cu.UserName AS CreatedByName,
                   b.UpdatedAt, b.UpdatedByUserId, b.RowVer,
                   CASE WHEN r.UserId IS NULL THEN 0 ELSE 1 END AS IsRead,
                   (SELECT COUNT(*) FROM dbo.t_bulletin_read x WHERE x.BulletinId = b.BulletinId) AS ReadCount
            FROM dbo.t_bulletin b
            INNER JOIN dbo.m_user cu ON cu.UserId = b.CreatedByUserId
            LEFT JOIN dbo.t_bulletin_read r ON r.BulletinId = b.BulletinId AND r.UserId = @UserId""";

    private static Bulletin map(Row r) throws SQLException {
        var b = new Bulletin();
        b.bulletinId = r.getInt("BulletinId");
        b.title = r.getString("Title");
        b.body = r.getString("Body");
        b.category = r.getString("Category");
        b.importance = r.getString("Importance");
        b.publishFrom = r.getDate("PublishFrom");
        b.publishTo = r.getDateOrNull("PublishTo");
        b.isPinned = r.getBool("IsPinned");
        b.requiresAck = r.getBool("RequiresAck");
        b.status = r.getString("Status");
        b.publishedAt = r.getDateTimeOrNull("PublishedAt");
        b.publishedByUserId = r.getIntOrNull("PublishedByUserId");
        b.createdAt = r.getDateTime("CreatedAt");
        b.createdByUserId = r.getInt("CreatedByUserId");
        b.createdByName = r.getStringOrNull("CreatedByName");
        b.updatedAt = r.getDateTime("UpdatedAt");
        b.updatedByUserId = r.getInt("UpdatedByUserId");
        b.rowVer = r.getBytes("RowVer");
        b.isRead = r.getInt("IsRead") == 1;
        b.readCount = r.getInt("ReadCount");
        return b;
    }

    /** 利用者に見せる掲示の一覧。 */
    public List<Bulletin> search(User user, BulletinFilter f) {
        var list = db.query(Select + """

                WHERE (@MineOnly = 0 OR""" + " " + TargetCondition + """
                )
                  AND (@Status IS NULL OR b.Status = @Status)
                  AND (@Category IS NULL OR b.Category = @Category)
                  AND (@Importance IS NULL OR b.Importance = @Importance)
                  AND (@UnreadOnly = 0 OR r.UserId IS NULL)
                  AND (@IncludeExpired = 1 OR b.PublishTo IS NULL OR b.PublishTo >= CAST(SYSDATETIME() AS DATE))
                  AND (@Keyword IS NULL OR b.Title LIKE @Keyword OR b.Body LIKE @Keyword)
                ORDER BY b.IsPinned DESC,
                         CASE b.Importance WHEN N'URGENT' THEN 0 WHEN N'HIGH' THEN 1 ELSE 2 END,
                         b.PublishFrom DESC, b.BulletinId DESC;""",
                BulletinService::map,
                p("@UserId", user.userId), p("@Dept", user.deptCode), p("@Role", user.roleCode),
                p("@MineOnly", f.mineOnly), p("@Status", f.status), p("@Category", f.category),
                p("@Importance", f.importance), p("@UnreadOnly", f.unreadOnly),
                p("@IncludeExpired", f.includeExpired),
                p("@Keyword", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword.strip() + "%"));

        for (var b : list) b.targets = listTargets(b.bulletinId);
        return list;
    }

    public Bulletin get(User user, int bulletinId) {
        var b = db.queryFirst(Select + " WHERE b.BulletinId = @Id;", BulletinService::map,
                p("@UserId", user.userId), p("@Id", bulletinId));

        if (b == null) return null;

        b.targets = listTargets(bulletinId);
        b.targetUserCount = countTargetUsers(b.targets);
        return b;
    }

    public List<BulletinTarget> listTargets(int bulletinId) {
        return db.query("""

                SELECT t.BulletinTargetId, t.BulletinId, t.TargetType, t.TargetKey,
                       CASE t.TargetType
                            WHEN N'DEPT' THEN (SELECT DeptName FROM dbo.m_department WHERE DeptCode = t.TargetKey)
                            WHEN N'USER' THEN (SELECT UserName FROM dbo.m_user WHERE UserId = TRY_CONVERT(INT, t.TargetKey))
                            ELSE NULL
                       END AS TargetName
                FROM dbo.t_bulletin_target t
                WHERE t.BulletinId = @Id
                ORDER BY CASE t.TargetType WHEN N'ALL' THEN 0 WHEN N'DEPT' THEN 1 WHEN N'ROLE' THEN 2 ELSE 3 END,
                         t.TargetKey;""",
                r -> {
                    var t = new BulletinTarget();
                    t.bulletinTargetId = r.getInt("BulletinTargetId");
                    t.bulletinId = r.getInt("BulletinId");
                    t.targetType = r.getString("TargetType");
                    t.targetKey = r.getStringOrNull("TargetKey");
                    t.targetName = r.getStringOrNull("TargetName");

                    // ロールはマスタを持たないので、コードから名前を引く
                    if (Codes.TargetRole.equals(t.targetType) && t.targetKey != null)
                        t.targetName = Codes.roleName(t.targetKey);

                    return t;
                }, p("@Id", bulletinId));
    }

    /** 未読の件数 (ダッシュボードの表示に使う)。 */
    public int countUnread(User user) {
        return Conv.toInt(db.scalar("""

                SELECT COUNT(*)
                FROM dbo.t_bulletin b
                LEFT JOIN dbo.t_bulletin_read r ON r.BulletinId = b.BulletinId AND r.UserId = @UserId
                WHERE b.Status = N'PUBLISHED'
                  AND b.PublishFrom <= CAST(SYSDATETIME() AS DATE)
                  AND (b.PublishTo IS NULL OR b.PublishTo >= CAST(SYSDATETIME() AS DATE))
                  AND r.UserId IS NULL
                  AND""" + " " + TargetCondition + ";",
                p("@UserId", user.userId), p("@Dept", user.deptCode), p("@Role", user.roleCode)));
    }

    private record UserKey(int userId, String dept, String role) { }

    /** 宛先に含まれる利用者の数。既読率の分母に使う。 */
    public int countTargetUsers(List<BulletinTarget> targets) {
        if (targets.isEmpty()) return 0;

        if (targets.stream().anyMatch(t -> Codes.TargetAll.equals(t.targetType)))
            return Conv.toInt(db.scalar("SELECT COUNT(*) FROM dbo.m_user WHERE IsActive = 1;"));

        var depts = targets.stream().filter(t -> Codes.TargetDept.equals(t.targetType)).map(t -> t.targetKey).toList();
        var roles = targets.stream().filter(t -> Codes.TargetRole.equals(t.targetType)).map(t -> t.targetKey).toList();
        var users = targets.stream().filter(t -> Codes.TargetUser.equals(t.targetType))
                .map(t -> tryParseInt(t.targetKey))
                .filter(id -> id > 0).toList();

        var all = db.query("SELECT UserId, DeptCode, RoleCode FROM dbo.m_user WHERE IsActive = 1;",
                r -> new UserKey(r.getInt(0), r.getString(1), r.getString(2)));

        return (int) all.stream().filter(u ->
                containsIgnoreCase(depts, u.dept()) ||
                containsIgnoreCase(roles, u.role()) ||
                users.contains(u.userId())).count();
    }

    /*================================================================
     * 登録・更新
     *==============================================================*/

    public List<ValidationIssue> validate(Bulletin b) {
        var issues = new ArrayList<ValidationIssue>();

        if (b.title == null || b.title.isBlank())
            issues.add(new ValidationIssue(true, "件名", "件名を入力してください。"));

        if (b.body == null || b.body.isBlank())
            issues.add(new ValidationIssue(true, "本文", "本文を入力してください。"));

        if (b.targets.isEmpty())
            issues.add(new ValidationIssue(true, "宛先", "宛先を 1 つ以上指定してください (全社も選べます)。"));

        if (b.publishTo != null && b.publishFrom != null && b.publishTo.isBefore(b.publishFrom))
            issues.add(new ValidationIssue(true, "掲載期間", "掲載終了日は開始日以降にしてください。"));

        if (b.targets.stream().anyMatch(t -> Codes.TargetAll.equals(t.targetType)) && b.targets.size() > 1)
            issues.add(new ValidationIssue(false, "宛先", "全社が含まれているため、他の宛先は効果がありません。"));

        if (Codes.ImpUrgent.equals(b.importance) && !b.isPinned)
            issues.add(new ValidationIssue(false, "重要度", "緊急の掲示です。先頭に固定することを検討してください。"));

        return issues;
    }

    public int save(User actor, Bulletin b) {
        requirePermission(actor);

        var errors = validate(b).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()));

        return db.inTransaction(tx -> {
            var ps = new ArrayList<>(Arrays.asList(
                    p("@Title", b.title), p("@Body", b.body), p("@Category", b.category),
                    p("@Importance", b.importance), p("@From", b.publishFrom), p("@To", b.publishTo),
                    p("@Pinned", b.isPinned), p("@Ack", b.requiresAck), p("@User", actor.userId)));

            if (b.bulletinId == 0) {
                ps.add(p("@Status", Codes.BoardDraft));
                var id = Database.scalar(tx, """

                        INSERT INTO dbo.t_bulletin
                         (Title, Body, Category, Importance, PublishFrom, PublishTo, IsPinned, RequiresAck,
                          Status, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.BulletinId
                        VALUES (@Title, @Body, @Category, @Importance, @From, @To, @Pinned, @Ack,
                                @Status, @User, @User);""",
                        ps.toArray(Database.Param[]::new));

                b.bulletinId = Conv.toInt(id);
                AuditService.log(tx, actor, "BULLETIN_CREATED", "BULLETIN", Integer.toString(b.bulletinId), b.title);
            } else {
                record Cur(String status, byte[] rowVer) { }
                var cur = Database.queryFirst(tx,
                        "SELECT Status, RowVer FROM dbo.t_bulletin WITH (UPDLOCK) WHERE BulletinId = @Id;",
                        r -> new Cur(r.getString(0), r.getBytes(1)), p("@Id", b.bulletinId));
                if (cur == null) throw new BusinessException("対象の掲示が見つかりません。");

                if (Codes.BoardClosed.equals(cur.status()))
                    throw new BusinessException("掲載を終了した掲示は編集できません。");

                if (b.rowVer != null && !Arrays.equals(cur.rowVer(), b.rowVer))
                    throw new BusinessException("他の利用者がこの掲示を更新しました。画面を再表示してからやり直してください。");

                ps.add(p("@Id", b.bulletinId));
                Database.execute(tx, """

                        UPDATE dbo.t_bulletin
                        SET Title = @Title, Body = @Body, Category = @Category, Importance = @Importance,
                            PublishFrom = @From, PublishTo = @To, IsPinned = @Pinned, RequiresAck = @Ack,
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE BulletinId = @Id;""",
                        ps.toArray(Database.Param[]::new));

                Database.execute(tx,
                        "DELETE FROM dbo.t_bulletin_target WHERE BulletinId = @Id;", p("@Id", b.bulletinId));

                AuditService.log(tx, actor, "BULLETIN_UPDATED", "BULLETIN", Integer.toString(b.bulletinId), b.title);
            }

            for (var t : b.targets) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_bulletin_target (BulletinId, TargetType, TargetKey)
                        VALUES (@Id, @Type, @Key);""",
                        p("@Id", b.bulletinId), p("@Type", t.targetType),
                        p("@Key", Codes.TargetAll.equals(t.targetType) ? null : t.targetKey));
            }

            return b.bulletinId;
        });
    }

    /** 掲示を公開する。 */
    public void publish(User actor, int bulletinId) {
        requirePermission(actor);

        db.inTransaction(tx -> {
            var b = loadForUpdate(tx, bulletinId);

            if (Codes.BoardPublished.equals(b.status))
                throw new BusinessException("この掲示は既に掲載中です。");

            var targets = Conv.toInt(Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_bulletin_target WHERE BulletinId = @Id;", p("@Id", bulletinId)));

            if (targets == 0)
                throw new BusinessException("宛先のない掲示は公開できません。");

            Database.execute(tx, """

                    UPDATE dbo.t_bulletin
                    SET Status = @Status, PublishedAt = SYSDATETIME(), PublishedByUserId = @User,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE BulletinId = @Id;""",
                    p("@Id", bulletinId), p("@Status", Codes.BoardPublished), p("@User", actor.userId));

            AuditService.log(tx, actor, "BULLETIN_PUBLISHED", "BULLETIN", Integer.toString(bulletinId), b.title);
        });
    }

    /** 掲載を終了する (データは残す)。 */
    public void close(User actor, int bulletinId) {
        requirePermission(actor);

        db.inTransaction(tx -> {
            var b = loadForUpdate(tx, bulletinId);

            if (Codes.BoardClosed.equals(b.status))
                throw new BusinessException("この掲示は既に掲載終了です。");

            Database.execute(tx, """

                    UPDATE dbo.t_bulletin SET Status = @Status, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE BulletinId = @Id;""",
                    p("@Id", bulletinId), p("@Status", Codes.BoardClosed), p("@User", actor.userId));

            AuditService.log(tx, actor, "BULLETIN_CLOSED", "BULLETIN", Integer.toString(bulletinId), b.title);
        });
    }

    /** 下書きに戻す。 */
    public void unpublish(User actor, int bulletinId) {
        requirePermission(actor);

        db.execute("""

                UPDATE dbo.t_bulletin
                SET Status = @Status, PublishedAt = NULL, PublishedByUserId = NULL,
                    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE BulletinId = @Id;""",
                p("@Id", bulletinId), p("@Status", Codes.BoardDraft), p("@User", actor.userId));

        audit.log(actor, "BULLETIN_UNPUBLISHED", "BULLETIN", Integer.toString(bulletinId), null);
    }

    public void delete(User actor, int bulletinId) {
        requirePermission(actor);

        db.inTransaction(tx -> {
            var b = loadForUpdate(tx, bulletinId);

            Database.execute(tx, "DELETE FROM dbo.t_bulletin WHERE BulletinId = @Id;", p("@Id", bulletinId));
            AuditService.log(tx, actor, "BULLETIN_DELETED", "BULLETIN", Integer.toString(bulletinId), b.title);
        });
    }

    /*================================================================
     * 既読
     *==============================================================*/

    /** 既読にする。二重に登録しても 1 件のまま。 */
    public void markRead(User user, int bulletinId) {
        db.execute("""

                MERGE dbo.t_bulletin_read WITH (HOLDLOCK) AS t
                USING (SELECT @Id AS BulletinId, @User AS UserId) AS s
                    ON t.BulletinId = s.BulletinId AND t.UserId = s.UserId
                WHEN NOT MATCHED THEN
                    INSERT (BulletinId, UserId) VALUES (@Id, @User);""",
                p("@Id", bulletinId), p("@User", user.userId));
    }

    /** 既読者の一覧 (既読の確認を求める掲示で使う)。 */
    public List<Reader> listReaders(int bulletinId) {
        return db.query("""

                SELECT u.UserName, d.DeptName, r.ReadAt
                FROM dbo.t_bulletin_read r
                INNER JOIN dbo.m_user u ON u.UserId = r.UserId
                INNER JOIN dbo.m_department d ON d.DeptCode = u.DeptCode
                WHERE r.BulletinId = @Id
                ORDER BY r.ReadAt DESC;""",
                r -> new Reader(r.getString(0), r.getString(1), r.getDateTime(2)), p("@Id", bulletinId));
    }

    private record UnreadRow(int userId, String userName, String deptName, String deptCode, String roleCode) { }

    /** まだ読んでいない人 (宛先に含まれる人のうち)。 */
    public List<UnreadUser> listUnreadUsers(int bulletinId) {
        var targets = listTargets(bulletinId);
        if (targets.isEmpty()) return new ArrayList<>();

        var isAll = targets.stream().anyMatch(t -> Codes.TargetAll.equals(t.targetType));
        var depts = targets.stream().filter(t -> Codes.TargetDept.equals(t.targetType))
                .map(t -> t.targetKey == null ? "" : t.targetKey).toList();
        var roles = targets.stream().filter(t -> Codes.TargetRole.equals(t.targetType))
                .map(t -> t.targetKey == null ? "" : t.targetKey).toList();
        var users = targets.stream().filter(t -> Codes.TargetUser.equals(t.targetType))
                .map(t -> tryParseInt(t.targetKey)).toList();

        return new ArrayList<>(db.query("""

                SELECT u.UserId, u.UserName, d.DeptName, u.DeptCode, u.RoleCode
                FROM dbo.m_user u
                INNER JOIN dbo.m_department d ON d.DeptCode = u.DeptCode
                WHERE u.IsActive = 1
                  AND NOT EXISTS (SELECT 1 FROM dbo.t_bulletin_read r
                                  WHERE r.BulletinId = @Id AND r.UserId = u.UserId)
                ORDER BY d.DisplayOrder, u.UserName;""",
                r -> new UnreadRow(r.getInt(0), r.getString(1), r.getString(2), r.getString(3), r.getString(4)),
                p("@Id", bulletinId))
                .stream()
                .filter(u -> isAll
                        || containsIgnoreCase(depts, u.deptCode())
                        || containsIgnoreCase(roles, u.roleCode())
                        || users.contains(u.userId()))
                .map(u -> new UnreadUser(u.userName(), u.deptName()))
                .toList());
    }

    /*================================================================
     * 補助
     *==============================================================*/

    private static Bulletin loadForUpdate(DbTx tx, int bulletinId) {
        var b = Database.queryFirst(tx,
                "SELECT BulletinId, Title, Status FROM dbo.t_bulletin WITH (UPDLOCK) WHERE BulletinId = @Id;",
                r -> {
                    var x = new Bulletin();
                    x.bulletinId = r.getInt(0);
                    x.title = r.getString(1);
                    x.status = r.getString(2);
                    return x;
                }, p("@Id", bulletinId));
        if (b == null) throw new BusinessException("対象の掲示が見つかりません。");
        return b;
    }

    /** 掲示を作れるのは部門長以上。一般社員は閲覧のみ。 */
    private static void requirePermission(User actor) {
        if (!actor.isAccountingStaff() &&
                !(Codes.RoleManager.equals(actor.roleCode) || Codes.RoleExecutive.equals(actor.roleCode))) {
            throw new BusinessException("掲示を登録・変更できるのは、部門長・役員・経理・システム管理者だけです。");
        }
    }

    /** 新規作成用の掲示 (既定値入り)。 */
    public static Bulletin createNew() {
        var b = new Bulletin();
        b.category = Codes.BoardNotice;
        b.importance = Codes.ImpNormal;
        b.publishFrom = LocalDate.now();
        b.status = Codes.BoardDraft;
        var t = new BulletinTarget();
        t.targetType = Codes.TargetAll;
        b.targets.add(t);
        return b;
    }

    private static int tryParseInt(String s) {
        if (s == null) return 0;
        try {
            return Integer.parseInt(s.strip());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static boolean containsIgnoreCase(List<String> list, String value) {
        for (var s : list) {
            if (s == null ? value == null : s.equalsIgnoreCase(value)) return true;
        }
        return false;
    }
}
