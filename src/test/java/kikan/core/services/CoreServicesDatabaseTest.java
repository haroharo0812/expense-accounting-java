package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.models.Codes;
import kikan.core.models.User;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.TreeSet;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 実データベースに対する検証のうち、基盤のサービス (マスタ・認証・機能・監査・採番) に関わるもの。
 * C# 版 DatabaseIntegrationTests.cs から該当部分を移した。書き込みがあるのでテスト用 DB (本番の複製) を使う。
 */
class CoreServicesDatabaseTest {

    static Database db() {
        return TestDb.database();
    }

    static MasterService master() {
        var db = db();
        return new MasterService(db, new AuditService(db));
    }

    static User userOf(String loginId) {
        return master().listUsers().stream().filter(u -> u.loginId.equals(loginId)).findFirst().orElseThrow();
    }

    static EntraSignIn signIn(String oid, String upn) {
        var s = new EntraSignIn();
        s.objectId = oid;
        s.userPrincipalName = upn;
        return s;
    }

    /*================================================================
     * マスタ
     *==============================================================*/

    @Test
    void マスタが初期化されている() {
        var master = master();

        assertFalse(master.listAccounts().isEmpty());
        assertFalse(master.listCategories().isEmpty());
        assertFalse(master.listTaxClasses().isEmpty());
        assertFalse(master.listDepartments().isEmpty());
        assertFalse(master.listApprovalRules().isEmpty());
        assertFalse(master.listInvoiceTransitions().isEmpty());
    }

    @Test
    void 経費費目の勘定科目と税区分がマスタに存在する() {
        var master = master();

        var accounts = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        master.listAccounts(false, true).forEach(a -> accounts.add(a.accountCode));
        var taxes = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        master.listTaxClasses(false).forEach(t -> taxes.add(t.taxCode));

        for (var c : master.listCategories(false)) {
            assertTrue(accounts.contains(c.accountCode), c.accountCode);
            assertTrue(taxes.contains(c.defaultTaxCode), c.defaultTaxCode);
        }
    }

    @Test
    void 経費精算の承認ルートが金額帯を隙間なく覆っている() {
        var rules = master().listApprovalRules(true, "EXPENSE");
        assertFalse(rules.isEmpty());

        for (var amount : List.of(1L, 49_999L, 50_000L, 299_999L, 300_000L, 1_000_000L)) {
            var a = BigDecimal.valueOf(amount);
            var matched = rules.stream().filter(r -> a.compareTo(r.minAmount) >= 0 && a.compareTo(r.maxAmount) <= 0).count();
            assertTrue(matched > 0, amount + " 円に該当する承認ルートがありません。");
        }
    }

    @Test
    void 各部門に部門長が設定されている() {
        var missing = master().listDepartments().stream()
                .filter(d -> !d.deptCode.equals(Codes.DeptCommon) && d.managerUserId == null)
                .map(d -> d.deptName)
                .toList();

        assertTrue(missing.isEmpty(), String.join(", ", missing));
    }

    @Test
    void 指定日の会計期間を引ける() {
        // (Java 版で追加) 会計年度があれば、その初日は 1 期目に入る
        var master = master();
        var years = master.listFiscalYears();
        assumeTrue(!years.isEmpty());
        var y = years.get(years.size() - 1);
        var period = master.findPeriodByDate(y.startDate);
        assertNotNull(period);
        assertEquals(y.year, period.fiscalYear);
        assertEquals(period.periodNo, master.getPeriod(period.fiscalYear, period.periodNo).periodNo);
    }

    /*================================================================
     * 機能
     *==============================================================*/

    @Test
    void 機能マスタが登録されメニューの分類が揃っている() {
        var db = db();
        var features = new FeatureService(db, new AuditService(db)).listFeatures();

        assertFalse(features.isEmpty());
        for (var f : features) {
            assertFalse(f.categoryName == null || f.categoryName.isBlank());
            assertFalse(f.roles().isEmpty());
            // 管理者にはすべての機能が既定で表示される
            assertTrue(f.isDefaultVisibleFor(Codes.RoleAdmin), f.featureKey);
        }
    }

    @Test
    void 有効な業態の機能だけがメニューに出る() {
        var db = db();
        var audit = new AuditService(db);
        var features = new FeatureService(db, audit);

        var enabled = features.getEnabledBusinessTypes();
        var admin = userOf("admin");
        var visible = features.getVisibleKeys(admin);

        for (var f : features.listFeatures().stream().filter(f -> !f.isEnabledFor(enabled)).toList())
            assertFalse(visible.contains(f.featureKey), f.featureKey);

        // 業態が有効なら、その業態の機能が管理者に見えている
        if (enabled.stream().anyMatch(e -> e.equalsIgnoreCase(Codes.BizConstruction)))
            assertTrue(visible.contains(Codes.Features.ConstProject));
        if (enabled.stream().anyMatch(e -> e.equalsIgnoreCase(Codes.BizManufacturing)))
            assertTrue(visible.contains(Codes.Features.MfgLot));
    }

    @Test
    void 個別設定を保存すると既定より優先され既定に戻せる() {
        // (Java 版で追加) saveOverrides / resetToDefault と監査ログ
        var db = db();
        var audit = new AuditService(db);
        var features = new FeatureService(db, audit);
        var admin = userOf("admin");
        var target = userOf("yamada");

        try {
            features.saveOverrides(admin, target.userId, List.of(
                    new FeatureService.FeatureOverride(Codes.Features.Master, true),
                    new FeatureService.FeatureOverride(Codes.Features.Dashboard, false)));

            var ov = features.getOverrides(target.userId);
            assertEquals(Boolean.TRUE, ov.get(Codes.Features.Master));
            assertEquals(Boolean.FALSE, ov.get(Codes.Features.Dashboard.toUpperCase()));   // 大文字小文字を区別しない

            var detail = db.queryFirst(
                    "SELECT TOP 1 Detail FROM dbo.t_audit_log WHERE EventType = N'FEATURE_VISIBILITY_SAVED' ORDER BY LogId DESC;",
                    r -> r.getString(0));
            assertEquals("個別設定 2 件 / 既定に戻し 0 件", detail);

            var visibility = features.getVisibilityList(target).stream()
                    .filter(v -> v.feature.featureKey.equals(Codes.Features.Master)).findFirst().orElseThrow();
            assertTrue(visibility.isBeyondRole());
        } finally {
            features.resetToDefault(admin, target.userId);
        }
        assertTrue(features.getOverrides(target.userId).isEmpty());
    }

    /*================================================================
     * 監査・採番
     *==============================================================*/

    @Test
    void 監査ログを記録して検索できる() {
        var db = db();
        var audit = new AuditService(db);
        var admin = userOf("admin");
        var marker = "JAVA-TEST-" + System.nanoTime();

        audit.log(admin, "JAVA_TEST", "TEST", marker, "x".repeat(1200));
        db.inTransaction(tx -> {
            AuditService.log(tx, admin, "JAVA_TEST", "TEST", marker + "-TX");
        });

        var found = audit.search(LocalDate.now(), LocalDate.now(), "JAVA_TEST", "admin");
        var mine = found.stream().filter(a -> a.targetId != null && a.targetId.startsWith(marker)).toList();
        assertEquals(2, mine.size());
        assertEquals(marker + "-TX", mine.get(0).targetId);         // LogId の降順
        assertEquals(1000, mine.get(1).detail.length());           // 1000 文字で切る
        assertEquals(admin.userId, mine.get(1).userId);
        assertTrue(audit.listEventTypes().contains("JAVA_TEST"));
    }

    @Test
    void 採番は月ごとに連番になる() {
        var db = db();
        var date = LocalDate.of(2099, 12, 1);
        db.execute("DELETE FROM dbo.t_number_sequence WHERE SequenceKey IN (N'JVT-209912', N'JNL-209912');");
        try {
            var a = db.inTransaction((DbTx tx) -> NumberGenerator.nextByPrefix(tx, "JVT", date));
            var b = db.inTransaction((DbTx tx) -> NumberGenerator.nextByPrefix(tx, "JVT", date));
            var j = db.inTransaction((DbTx tx) -> NumberGenerator.nextJournalNo(tx, date));
            assertEquals("JVT-209912-0001", a);
            assertEquals("JVT-209912-0002", b);
            assertEquals("JNL-209912-00001", j);
        } finally {
            db.execute("DELETE FROM dbo.t_number_sequence WHERE SequenceKey IN (N'JVT-209912', N'JNL-209912');");
        }
    }

    /*================================================================
     * 認証
     *==============================================================*/

    @Test
    void デモの利用者はCSharp版と同じパスワードでログインできる() {
        // C# 版の DbSetup が Pass#2026 で作った利用者。ハッシュの互換の確認を兼ねる
        var db = db();
        var auth = new AuthService(db, new AuditService(db));
        var target = userOf("keiri");
        try {
            var result = auth.login("keiri", "Pass#2026");
            assumeTrue(result.success, "keiri のパスワードが変更されているためスキップします: " + result.errorMessage);
            assertEquals(target.userId, result.user.userId);
            assertEquals(Codes.RoleAccounting, result.user.roleCode);
        } finally {
            db.execute("UPDATE dbo.m_user SET FailedLoginCount = 0, LockedUntil = NULL WHERE UserId = @Id;", p("@Id", target.userId));
        }
    }

    @Test
    void パスワードを5回間違えるとロックされる() {
        var db = db();
        var auth = new AuthService(db, new AuditService(db));
        var target = userOf("tanaka");
        try {
            for (int i = 1; i <= 4; i++) {
                var r = auth.login("tanaka", "wrong-password");
                assertFalse(r.success);
                assertEquals("ログインIDまたはパスワードが正しくありません。\n(あと " + (5 - i) + " 回失敗するとロックされます)", r.errorMessage);
            }
            var fifth = auth.login("tanaka", "wrong-password");
            assertEquals("連続して5回失敗したため、アカウントを15分間ロックしました。", fifth.errorMessage);

            var locked = auth.login("tanaka", "Pass#2026");
            assertFalse(locked.success);
            assertTrue(locked.errorMessage.startsWith("連続してログインに失敗したため、アカウントがロックされています。"));

            assertEquals("ログインIDまたはパスワードが正しくありません。", auth.login("no-such-user", "x").errorMessage);
            assertEquals("ログインIDを入力してください。", auth.login(" ", "x").errorMessage);
        } finally {
            auth.unlock(userOf("admin"), target.userId);
        }
        assertEquals(0, Conv.toInt(db.scalar("SELECT FailedLoginCount FROM dbo.m_user WHERE UserId = @Id;", p("@Id", target.userId))));
    }

    @Test
    void Entraのオブジェクトidで利用者を突き合わせられる() {
        var db = db();
        var auth = new AuthService(db, new AuditService(db));
        var target = userOf("keiri");
        final String oid = "00000000-0000-0000-0000-0000000000ff";

        try {
            db.execute("UPDATE dbo.m_user SET EntraObjectId = @Oid WHERE UserId = @Id;",
                    p("@Oid", oid), p("@Id", target.userId));

            var s = signIn(oid, "keiri@example.com");
            s.displayName = "経理 三郎";
            var result = auth.loginWithEntra(s);

            assertTrue(result.success, result.errorMessage);
            assertEquals(target.userId, result.user.userId);
            assertEquals(Codes.RoleAccounting, result.user.roleCode);
        } finally {
            db.execute("UPDATE dbo.m_user SET EntraObjectId = NULL WHERE UserId = @Id;", p("@Id", target.userId));
        }
    }

    @Test
    void 未登録のEntraアカウントは紐づけを求める状態になる() {
        var db = db();
        var auth = new AuthService(db, new AuditService(db));

        var result = auth.loginWithEntra(signIn("ffffffff-ffff-ffff-ffff-fffffffffffe", "nobody@example.com"), false);

        assertFalse(result.success);
        assertTrue(result.needsLink);   // 画面はこれを見て紐づけダイアログを出す
    }

    @Test
    void 本人のパスワードでEntraアカウントを紐づけられる() {
        var db = db();
        var auth = new AuthService(db, new AuditService(db));
        var target = userOf("kobayashi");
        var before = db.queryFirst("SELECT Email FROM dbo.m_user WHERE UserId = @Id;",
                r -> r.isDBNull(0) ? null : r.getString(0), p("@Id", target.userId));

        final String oid = "00000000-0000-0000-0000-0000000000fe";
        final String upn = "kobayashi@contoso.onmicrosoft.com";

        try {
            var linked = auth.linkAndLogin("kobayashi", "Pass#2026", signIn(oid, upn));

            assertTrue(linked.success, linked.errorMessage);
            assertEquals(target.userId, linked.user.userId);

            // 紐づけ後は Entra だけでサインインできる
            var again = auth.loginWithEntra(signIn(oid, upn));
            assertTrue(again.success, again.errorMessage);
            assertEquals(target.userId, again.user.userId);
        } finally {
            db.execute("UPDATE dbo.m_user SET EntraObjectId = NULL, Email = @Mail, FailedLoginCount = 0, LockedUntil = NULL WHERE UserId = @Id;",
                    p("@Mail", before), p("@Id", target.userId));
        }
    }

    @Test
    void パスワードが違えばEntraアカウントは紐づかない() {
        var db = db();
        var auth = new AuthService(db, new AuditService(db));
        var target = userOf("tanaka");

        try {
            var result = auth.linkAndLogin("tanaka", "wrong-password",
                    signIn("00000000-0000-0000-0000-0000000000fd", "tanaka@contoso.onmicrosoft.com"));

            assertFalse(result.success);

            var oid = db.queryFirst("SELECT EntraObjectId FROM dbo.m_user WHERE UserId = @Id;",
                    r -> r.isDBNull(0) ? null : r.getString(0), p("@Id", target.userId));
            assertNull(oid);
        } finally {
            // 失敗回数とロックを戻す
            db.execute("UPDATE dbo.m_user SET FailedLoginCount = 0, LockedUntil = NULL WHERE UserId = @Id;",
                    p("@Id", target.userId));
        }
    }

    @Test
    void 他人に紐づいたEntraアカウントは奪えない() {
        var db = db();
        var auth = new AuthService(db, new AuditService(db));
        var owner = userOf("suzuki");
        final String oid = "00000000-0000-0000-0000-0000000000fc";

        try {
            db.execute("UPDATE dbo.m_user SET EntraObjectId = @Oid WHERE UserId = @Id;",
                    p("@Oid", oid), p("@Id", owner.userId));

            var result = auth.linkAndLogin("ito", "Pass#2026", signIn(oid, "suzuki@contoso.onmicrosoft.com"));

            assertFalse(result.success);
            assertTrue(result.errorMessage.contains("既に"), result.errorMessage);
        } finally {
            db.execute("UPDATE dbo.m_user SET EntraObjectId = NULL WHERE UserId = @Id;", p("@Id", owner.userId));
            db.execute("UPDATE dbo.m_user SET FailedLoginCount = 0, LockedUntil = NULL WHERE LoginId = N'ito';");
        }
    }

    @Test
    void 未登録のEntraアカウントはサインインできない() {
        var db = db();
        var auth = new AuthService(db, new AuditService(db));

        var result = auth.loginWithEntra(signIn("ffffffff-ffff-ffff-ffff-ffffffffffff", "unknown@example.com"), false);

        assertFalse(result.success);
        assertTrue(result.errorMessage.contains("登録されていません"));
    }

    @Test
    void 初回サインインはメールアドレスで自動的に紐づけられる() {
        var db = db();
        var auth = new AuthService(db, new AuditService(db));
        var master = master();

        var target = userOf("yamada");
        assumeTrue(target.email != null && !target.email.isBlank(), "対象の利用者にメールアドレスが設定されていません。");
        assumeTrue(target.entraObjectId == null, "対象の利用者は既に紐づいています。");

        final String oid = "00000000-0000-0000-0000-0000000000ee";
        try {
            var result = auth.loginWithEntra(signIn(oid, target.email), true);

            assertTrue(result.success, result.errorMessage);
            assertEquals(target.userId, result.user.userId);

            // 紐づけが保存され、次回はオブジェクト ID だけで一致する
            assertEquals(oid, master.getUser(target.userId).entraObjectId);
        } finally {
            db.execute("UPDATE dbo.m_user SET EntraObjectId = NULL WHERE UserId = @Id;", p("@Id", target.userId));
        }
    }

    @Test
    void パスワードを変更して元に戻せる() {
        // (Java 版で追加) changePassword / resetPassword の書き込みが C# 版と同じ形 (検証できるハッシュ) になる
        var db = db();
        var auth = new AuthService(db, new AuditService(db));
        var admin = userOf("admin");
        var target = userOf("kbucho");
        record Saved(byte[] hash, byte[] salt) { }
        var saved = db.queryFirst("SELECT PasswordHash, PasswordSalt FROM dbo.m_user WHERE UserId = @Id;",
                r -> new Saved(r.getBytes(0), r.getBytes(1)), p("@Id", target.userId));
        try {
            assertEquals("パスワードは8文字以上にしてください。", auth.resetPassword(admin, target.userId, "short"));
            assertNull(auth.resetPassword(admin, target.userId, "Java#2026x"));
            assertEquals("現在のパスワードが正しくありません。", auth.changePassword(target, "wrong", "Java#2027y"));
            assertNull(auth.changePassword(target, "Java#2026x", "Java#2027y"));
            assertTrue(auth.login("kbucho", "Java#2027y").success);
            assertEquals("権限がありません。", auth.resetPassword(target, admin.userId, "Java#2026x"));
        } finally {
            db.execute("UPDATE dbo.m_user SET PasswordHash = @H, PasswordSalt = @S, FailedLoginCount = 0, LockedUntil = NULL WHERE UserId = @Id;",
                    p("@H", saved.hash()), p("@S", saved.salt()), p("@Id", target.userId));
        }
    }
}
