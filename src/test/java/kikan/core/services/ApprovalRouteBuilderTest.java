package kikan.core.services;

import kikan.TestDb;
import kikan.core.models.Codes;
import kikan.core.models.User;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/** C# 版 FeatureAndRequestTests.cs の ApprovalRouteTests と、ルート展開の確認。 */
class ApprovalRouteBuilderTest {

    static User user(int id, String role) {
        var u = new User();
        u.userId = id;
        u.roleCode = role;
        return u;
    }

    static User employee() { return user(2, Codes.RoleEmployee); }
    static User manager() { return user(3, Codes.RoleManager); }
    static User accounting() { return user(7, Codes.RoleAccounting); }
    static User admin() { return user(1, Codes.RoleAdmin); }

    @Test
    void 指名された利用者は承認できる() {
        assertTrue(ApprovalRouteBuilder.canAct(manager(), Codes.ApproverDeptManager, null, 3));
        assertFalse(ApprovalRouteBuilder.canAct(employee(), Codes.ApproverDeptManager, null, 3));
    }

    @Test
    void ロール指定のステップは同じロールの利用者が承認できる() {
        assertTrue(ApprovalRouteBuilder.canAct(accounting(), Codes.ApproverRole, Codes.RoleAccounting, null));
        assertFalse(ApprovalRouteBuilder.canAct(manager(), Codes.ApproverRole, Codes.RoleAccounting, null));
    }

    @Test
    void 管理者は代行して承認できる() {
        assertTrue(ApprovalRouteBuilder.canAct(admin(), Codes.ApproverDeptManager, null, 3));
        assertTrue(ApprovalRouteBuilder.canAct(admin(), Codes.ApproverRole, Codes.RoleExecutive, null));
    }

    /** (Java 版で追加) 経費精算の承認ルートを実データで展開できる。読むだけ (トランザクションはロールバック)。 */
    @Test
    void 経費精算の承認ルートを展開できる() {
        var db = TestDb.database();
        var master = new MasterService(db, new AuditService(db));
        var applicant = master.listUsers().stream().filter(u -> u.loginId.equals("yamada")).findFirst().orElse(null);
        if (applicant == null) return;

        try (var tx = db.openConnection()) {
            var tasks = ApprovalRouteBuilder.build(tx, ApprovalRouteBuilder.GroupExpense,
                    new BigDecimal("10000"), applicant.deptCode, applicant.deptName, applicant.userId);
            assertFalse(tasks.isEmpty());
            for (int i = 1; i < tasks.size(); i++) assertTrue(tasks.get(i - 1).stepNo < tasks.get(i).stepNo);
        }
    }

    @Test
    void 承認ルートが無い系統はエラーになる() {
        var db = TestDb.database();
        try (var tx = db.openConnection()) {
            var ex = assertThrows(BusinessException.class, () -> ApprovalRouteBuilder.build(tx, "NO_SUCH_GROUP",
                    new BigDecimal("12345"), "*", "共通", 1));
            assertEquals("承認ルートが定義されていません。(系統 NO_SUCH_GROUP / 金額 12,345 円)\n承認ルートマスタを確認してください。",
                    ex.getMessage());
        }
    }
}
