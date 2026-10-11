package kikan.core.services;

import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.models.ApprovalTask;
import kikan.core.models.Codes;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static kikan.core.data.Database.p;

/**
 * 承認ルートの組み立て。経費精算と汎用申請 (稟議など) で共通に使う。
 *
 * m_approval_rule を RuleGroup と金額で絞り込み、StepNo 順に承認ステップを展開する。
 * 申請者自身が承認者になるステップは自動的にスキップする。
 */
public final class ApprovalRouteBuilder {
    private ApprovalRouteBuilder() { }

    /** 経費精算の承認ルート系統。 */
    public static final String GroupExpense = "EXPENSE";

    private record Rule(int stepNo, String stepName, String type, String role, Integer userId) { }

    public static List<ApprovalTask> build(
            DbTx tx,
            String ruleGroup, BigDecimal amount, String deptCode, String deptName, int applicantUserId) {
        var rules = Database.query(tx, """

                SELECT StepNo, StepName, ApproverType, ApproverRole, ApproverUserId
                FROM dbo.m_approval_rule
                WHERE IsActive = 1
                  AND RuleGroup = @Group
                  AND @Amount >= MinAmount
                  AND @Amount <= MaxAmount
                ORDER BY StepNo;""", r -> new Rule(
                r.getInt(0),
                r.getString(1),
                r.getString(2),
                r.isDBNull(3) ? null : r.getString(3),
                r.isDBNull(4) ? null : r.getInt(4)),
                p("@Group", ruleGroup), p("@Amount", amount));

        if (rules.isEmpty())
            throw new BusinessException(
                    "承認ルートが定義されていません。(系統 " + ruleGroup + " / 金額 " + Fmt.n0(amount) + " 円)\n承認ルートマスタを確認してください。");

        var managerObj = Database.scalar(tx,
                "SELECT ManagerUserId FROM dbo.m_department WHERE DeptCode = @D;", p("@D", deptCode));
        Integer managerId = managerObj instanceof Integer i ? i : null;

        var tasks = new ArrayList<ApprovalTask>();

        for (var rule : rules) {
            var task = new ApprovalTask();
            task.stepNo = rule.stepNo();
            task.stepName = rule.stepName();
            task.approverType = rule.type();
            task.approverRole = rule.role();
            task.status = Codes.TaskWaiting;

            switch (rule.type()) {
                case Codes.ApproverDeptManager -> {
                    if (managerId == null)
                        throw new BusinessException("部門 '" + deptName + "' に部門長が設定されていません。管理者に連絡してください。");
                    task.approverUserId = managerId;
                }
                case Codes.ApproverUser -> {
                    if (rule.userId() == null)
                        throw new BusinessException("承認ルート「" + rule.stepName() + "」の承認者が設定されていません。");
                    task.approverUserId = rule.userId();
                }
                case Codes.ApproverRole -> {
                    if (rule.role() == null || rule.role().isBlank())
                        throw new BusinessException("承認ルート「" + rule.stepName() + "」のロールが設定されていません。");
                    var count = Conv.toInt(Database.scalar(tx,
                            "SELECT COUNT(*) FROM dbo.m_user WHERE RoleCode = @R AND IsActive = 1 AND UserId <> @Me;",
                            p("@R", rule.role()), p("@Me", applicantUserId)));
                    if (count == 0)
                        throw new BusinessException("承認ルート「" + rule.stepName() + "」を担当できる利用者がいません。管理者に連絡してください。");
                    task.approverUserId = null;
                }
                default -> { }
            }

            // 申請者自身が承認者になるステップは自動的にスキップする
            if (task.approverUserId != null && task.approverUserId == applicantUserId) {
                task.status = Codes.TaskSkipped;
                task.actedByUserId = applicantUserId;
                task.actedAt = LocalDateTime.now();
                task.comment = "申請者本人のため自動スキップ";
            }

            tasks.add(task);
        }

        return tasks;
    }

    /** 指定の利用者がこのステップを承認できるか。 */
    public static boolean canAct(User actor, String approverType, String approverRole, Integer approverUserId) {
        return actor.isAdmin()
                || (approverUserId != null && approverUserId == actor.userId)
                || (Codes.ApproverRole.equals(approverType) && Objects.equals(approverRole, actor.roleCode));
    }
}
