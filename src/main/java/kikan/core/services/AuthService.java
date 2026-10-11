package kikan.core.services;

import kikan.core.Fmt;
import kikan.core.data.Database;
import kikan.core.models.User;

import java.time.Duration;
import java.time.LocalDateTime;

import static kikan.core.data.Database.p;

/** 認証。連続失敗によるロックを含む。 */
public final class AuthService {
    private static final int MaxFailedAttempts = 5;
    private static final Duration LockDuration = Duration.ofMinutes(15);

    private final Database db;
    private final AuditService audit;

    public AuthService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    private record LoginRow(User user, byte[] hash, byte[] salt, int failed, LocalDateTime lockedUntil) { }

    public LoginResult login(String loginId, String password) {
        if (loginId == null || loginId.isBlank())
            return LoginResult.fail("ログインIDを入力してください。");

        final String sql = """

                SELECT u.UserId, u.LoginId, u.UserName, u.PasswordHash, u.PasswordSalt, u.RoleCode,
                       u.DeptCode, d.DeptName, u.Email, u.BankCode, u.BranchCode, u.BankAccountType,
                       u.BankAccountNo, u.BankAccountKana, u.IsActive, u.FailedLoginCount, u.LockedUntil
                FROM dbo.m_user u
                INNER JOIN dbo.m_department d ON d.DeptCode = u.DeptCode
                WHERE u.LoginId = @LoginId;""";

        var row = db.queryFirst(sql, r -> {
            var u = new User();
            u.userId = r.getInt("UserId");
            u.loginId = r.getString("LoginId");
            u.userName = r.getString("UserName");
            u.roleCode = r.getString("RoleCode");
            u.deptCode = r.getString("DeptCode");
            u.deptName = r.getStringOrNull("DeptName");
            u.email = r.getStringOrNull("Email");
            u.bankCode = r.getStringOrNull("BankCode");
            u.branchCode = r.getStringOrNull("BranchCode");
            u.bankAccountType = r.getStringOrNull("BankAccountType");
            u.bankAccountNo = r.getStringOrNull("BankAccountNo");
            u.bankAccountKana = r.getStringOrNull("BankAccountKana");
            u.isActive = r.getBool("IsActive");
            return new LoginRow(u,
                    r.getBytes("PasswordHash"),
                    r.getBytes("PasswordSalt"),
                    r.getInt("FailedLoginCount"),
                    r.getDateTimeOrNull("LockedUntil"));
        }, p("@LoginId", loginId.strip()));

        // 利用者が存在しない場合も、存在する場合と同じ所要時間・同じ文言にする
        if (row == null) {
            PasswordHasher.derive(password == null ? "" : password, new byte[PasswordHasher.SaltSize]);
            audit.logAnonymous(loginId, "LOGIN_FAILED", "利用者が存在しません");
            return LoginResult.fail("ログインIDまたはパスワードが正しくありません。");
        }

        if (!row.user().isActive) {
            audit.logAnonymous(loginId, "LOGIN_FAILED", "無効な利用者");
            return LoginResult.fail("このアカウントは無効です。システム管理者に連絡してください。");
        }

        if (row.lockedUntil() != null && row.lockedUntil().isAfter(LocalDateTime.now())) {
            var until = row.lockedUntil();
            audit.logAnonymous(loginId, "LOGIN_LOCKED", "ロック中 (解除 " + Fmt.dateTime(until) + ")");
            return LoginResult.fail("連続してログインに失敗したため、アカウントがロックされています。\n" + Fmt.dateTime(until) + " 以降に再試行してください。");
        }

        if (!PasswordHasher.verify(password == null ? "" : password, row.hash(), row.salt())) {
            var failed = row.failed() + 1;
            LocalDateTime lockUntil = failed >= MaxFailedAttempts ? LocalDateTime.now().plus(LockDuration) : null;

            db.execute(
                    "UPDATE dbo.m_user SET FailedLoginCount = @F, LockedUntil = @L WHERE UserId = @Id;",
                    p("@F", failed), p("@L", lockUntil), p("@Id", row.user().userId));

            audit.logAnonymous(loginId, "LOGIN_FAILED", "パスワード不一致 (" + failed + "回目)");

            return lockUntil == null
                    ? LoginResult.fail("ログインIDまたはパスワードが正しくありません。\n(あと " + (MaxFailedAttempts - failed) + " 回失敗するとロックされます)")
                    : LoginResult.fail("連続して" + MaxFailedAttempts + "回失敗したため、アカウントを" + LockDuration.toMinutes() + "分間ロックしました。");
        }

        db.execute(
                "UPDATE dbo.m_user SET FailedLoginCount = 0, LockedUntil = NULL WHERE UserId = @Id;",
                p("@Id", row.user().userId));

        audit.log(row.user(), "LOGIN", "USER", Integer.toString(row.user().userId));
        return LoginResult.ok(row.user());
    }

    /*================================================================
     * Microsoft Entra ID によるサインイン
     *==============================================================*/

    public LoginResult loginWithEntra(EntraSignIn signIn) {
        return loginWithEntra(signIn, true);
    }

    /**
     * Entra ID でサインインした利用者を、本システムの利用者に突き合わせる。
     *
     * 1. m_user.EntraObjectId が一致する利用者を探す
     * 2. 見つからない場合、autoLinkByEmail が true なら
     *    Email が UPN と一致する利用者に初回のみ紐づける
     *
     * パスワードは検証しないため、連続失敗によるロックの対象外とする
     * (認証そのものは Entra ID 側で完了している)。
     */
    public LoginResult loginWithEntra(EntraSignIn signIn, boolean autoLinkByEmail) {
        if (signIn.objectId == null || signIn.objectId.isBlank())
            return LoginResult.fail("Entra ID から利用者を識別できませんでした。");

        var upn = signIn.userPrincipalName != null ? signIn.userPrincipalName.strip() : "";

        var found = findUser("SELECT " + UserColumns + " FROM dbo.m_user u"
                + " INNER JOIN dbo.m_department d ON d.DeptCode = u.DeptCode"
                + " WHERE u.EntraObjectId = @Key;", p("@Key", signIn.objectId));

        var linked = false;
        if (found == null && autoLinkByEmail && !upn.isEmpty()) {
            found = findUser("SELECT " + UserColumns + " FROM dbo.m_user u"
                    + " INNER JOIN dbo.m_department d ON d.DeptCode = u.DeptCode"
                    + " WHERE u.Email = @Key AND u.EntraObjectId IS NULL;", p("@Key", upn));
            linked = found != null;
        }

        if (found == null) {
            audit.logAnonymous(upn, "LOGIN_FAILED", "Entra ID : 対応する利用者が登録されていません");
            return LoginResult.linkRequired(
                    "サインインした " + upn + " に対応する利用者が登録されていません。\n"
                    + "この画面から、ログインIDとパスワードで既存の利用者に紐づけられます。");
        }

        if (!found.isActive) {
            audit.logAnonymous(upn, "LOGIN_FAILED", "Entra ID : 無効な利用者");
            return LoginResult.fail("このアカウントは無効です。システム管理者に連絡してください。");
        }

        if (linked) {
            db.execute("UPDATE dbo.m_user SET EntraObjectId = @Oid WHERE UserId = @Id;",
                    p("@Oid", signIn.objectId), p("@Id", found.userId));
            audit.log(found, "ENTRA_LINKED", "USER", Integer.toString(found.userId), "UPN " + upn + " を紐づけ");
        }

        db.execute("UPDATE dbo.m_user SET FailedLoginCount = 0, LockedUntil = NULL WHERE UserId = @Id;",
                p("@Id", found.userId));

        audit.log(found, "LOGIN_ENTRA", "USER", Integer.toString(found.userId), upn);
        return LoginResult.ok(found);
    }

    /**
     * Entra ID でサインインした本人が、ログインID とパスワードを示して
     * 既存の利用者に自分のアカウントを紐づける。
     *
     * 管理者を待たずに復旧できるようにするための入口で、
     * パスワードを検証してから紐づけるため、他人のアカウントには紐づけられない。
     */
    public LoginResult linkAndLogin(String loginId, String password, EntraSignIn signIn) {
        if (signIn.objectId == null || signIn.objectId.isBlank())
            return LoginResult.fail("Entra ID から利用者を識別できませんでした。");

        // パスワード認証をそのまま使う (ロック・無効・失敗回数の扱いを共通にする)
        var result = login(loginId, password);
        if (!result.success || result.user == null) return result;

        var user = result.user;
        var upn = signIn.userPrincipalName != null ? signIn.userPrincipalName.strip() : "";

        var owner = db.queryFirst(
                "SELECT LoginId FROM dbo.m_user WHERE EntraObjectId = @Oid AND UserId <> @Id;",
                r -> r.getString(0), p("@Oid", signIn.objectId), p("@Id", user.userId));

        if (owner != null) {
            audit.logAnonymous(upn, "ENTRA_LINK_FAILED", "既に " + owner + " に紐づいています");
            return LoginResult.fail(
                    "このアカウントは既に利用者 " + owner + " に紐づいています。\n"
                    + "システム管理者に確認してください。");
        }

        db.execute("""

                UPDATE dbo.m_user
                SET EntraObjectId = @Oid,
                    Email = CASE WHEN @Upn = N'' THEN Email ELSE @Upn END
                WHERE UserId = @Id;""",
                p("@Oid", signIn.objectId), p("@Upn", upn), p("@Id", user.userId));

        audit.log(user, "ENTRA_LINKED", "USER", Integer.toString(user.userId),
                "本人操作で " + upn + " を紐づけ");

        return LoginResult.ok(user);
    }

    /** 管理者による Entra ID の紐づけ / 解除。 */
    public void setEntraObjectId(User admin, int targetUserId, String objectId) {
        if (!admin.isAdmin())
            throw new BusinessException("Entra ID の紐づけを変更する権限がありません。");

        var value = objectId == null || objectId.isBlank() ? null : objectId.strip();

        if (value != null) {
            var dup = db.queryFirst(
                    "SELECT UserName FROM dbo.m_user WHERE EntraObjectId = @Oid AND UserId <> @Id;",
                    r -> r.getString(0), p("@Oid", value), p("@Id", targetUserId));
            if (dup != null)
                throw new BusinessException("このオブジェクト ID は既に " + dup + " に紐づいています。");
        }

        db.execute("UPDATE dbo.m_user SET EntraObjectId = @Oid WHERE UserId = @Id;",
                p("@Oid", value), p("@Id", targetUserId));

        audit.log(admin, value == null ? "ENTRA_UNLINKED" : "ENTRA_LINKED",
                "USER", Integer.toString(targetUserId), value != null ? value : "");
    }

    private static final String UserColumns = """

            u.UserId, u.LoginId, u.UserName, u.RoleCode, u.DeptCode, d.DeptName, u.Email,
            u.EntraObjectId, u.BankCode, u.BranchCode, u.BankAccountType, u.BankAccountNo,
            u.BankAccountKana, u.IsActive""";

    private User findUser(String sql, Database.Param... parameters) {
        return db.queryFirst(sql, r -> {
            var u = new User();
            u.userId = r.getInt("UserId");
            u.loginId = r.getString("LoginId");
            u.userName = r.getString("UserName");
            u.roleCode = r.getString("RoleCode");
            u.deptCode = r.getString("DeptCode");
            u.deptName = r.getStringOrNull("DeptName");
            u.email = r.getStringOrNull("Email");
            u.entraObjectId = r.getStringOrNull("EntraObjectId");
            u.bankCode = r.getStringOrNull("BankCode");
            u.branchCode = r.getStringOrNull("BranchCode");
            u.bankAccountType = r.getStringOrNull("BankAccountType");
            u.bankAccountNo = r.getStringOrNull("BankAccountNo");
            u.bankAccountKana = r.getStringOrNull("BankAccountKana");
            u.isActive = r.getBool("IsActive");
            return u;
        }, parameters);
    }

    public void logout(User user) {
        audit.log(user, "LOGOUT", "USER", Integer.toString(user.userId));
    }

    private record HashRow(byte[] hash, byte[] salt) { }

    /** パスワード変更。成功時は null、失敗時はエラーメッセージを返す。 */
    public String changePassword(User user, String currentPassword, String newPassword) {
        var strength = PasswordHasher.validateStrength(newPassword);
        if (strength != null) return strength;

        if (java.util.Objects.equals(currentPassword, newPassword))
            return "現在のパスワードと異なるものを設定してください。";

        var row = db.queryFirst(
                "SELECT PasswordHash, PasswordSalt FROM dbo.m_user WHERE UserId = @Id;",
                r -> new HashRow(r.getBytes("PasswordHash"), r.getBytes("PasswordSalt")),
                p("@Id", user.userId));

        if (row == null || row.hash() == null) return "利用者が見つかりません。";
        if (!PasswordHasher.verify(currentPassword, row.hash(), row.salt())) {
            audit.log(user, "PASSWORD_CHANGE_FAILED", "USER", Integer.toString(user.userId));
            return "現在のパスワードが正しくありません。";
        }

        var hs = PasswordHasher.create(newPassword);
        db.execute(
                "UPDATE dbo.m_user SET PasswordHash = @H, PasswordSalt = @S WHERE UserId = @Id;",
                p("@H", hs.hash()), p("@S", hs.salt()), p("@Id", user.userId));

        audit.log(user, "PASSWORD_CHANGED", "USER", Integer.toString(user.userId));
        return null;
    }

    /** 管理者によるパスワード初期化。 */
    public String resetPassword(User admin, int targetUserId, String newPassword) {
        if (!admin.isAdmin()) return "権限がありません。";

        var strength = PasswordHasher.validateStrength(newPassword);
        if (strength != null) return strength;

        var hs = PasswordHasher.create(newPassword);
        var n = db.execute(
                "UPDATE dbo.m_user SET PasswordHash = @H, PasswordSalt = @S, FailedLoginCount = 0, LockedUntil = NULL WHERE UserId = @Id;",
                p("@H", hs.hash()), p("@S", hs.salt()), p("@Id", targetUserId));

        if (n == 0) return "対象の利用者が見つかりません。";

        audit.log(admin, "PASSWORD_RESET", "USER", Integer.toString(targetUserId));
        return null;
    }

    /** アカウントロックの解除。 */
    public void unlock(User admin, int targetUserId) {
        db.execute(
                "UPDATE dbo.m_user SET FailedLoginCount = 0, LockedUntil = NULL WHERE UserId = @Id;",
                p("@Id", targetUserId));
        audit.log(admin, "ACCOUNT_UNLOCKED", "USER", Integer.toString(targetUserId));
    }
}
