package kikan.core.services;

import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.TaskComment;
import kikan.core.models.TaskFilter;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;
import kikan.core.models.WorkTask;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import static kikan.core.data.Database.p;

/**
 * 作業依頼。
 *
 * 「誰に何をいつまでに」を登録し、担当者が状態と進捗を更新していく。
 * 承認をもらう申請 (汎用申請) とは目的が違い、日々の作業を割り当てて追いかけるためのもの。
 *
 *   新規 → 担当割当 → 対応中 → 確認待ち → 完了 → 終了
 *
 * 状態・進捗・担当者を変えるたびに履歴を残すので、後から経緯をたどれる。
 */
public final class TaskService {

    private final Database db;
    private final AuditService audit;

    public TaskService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /** 担当者ごとの未完了件数 (C# のタプル (UserName, Open, Overdue))。 */
    public record Workload(String userName, int open, int overdue) { }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String Select = """

            SELECT t.TaskId, t.TaskNo, t.Title, t.Description, t.TaskType, t.Priority, t.Status, t.ProgressRate,
                   t.RequesterUserId, ru.UserName AS RequesterName,
                   t.AssigneeUserId, au.UserName AS AssigneeName,
                   t.DeptCode, d.DeptName, t.ParentTaskId, pt.TaskNo AS ParentTaskNo,
                   t.StartDate, t.DueDate, t.DoneDate, t.EstimatedHours, t.ActualHours,
                   t.RelatedType, t.RelatedId,
                   t.CreatedAt, t.CreatedByUserId, t.UpdatedAt, t.UpdatedByUserId, t.RowVer
            FROM dbo.t_task t
            INNER JOIN dbo.m_user ru ON ru.UserId = t.RequesterUserId
            LEFT JOIN dbo.m_user au ON au.UserId = t.AssigneeUserId
            LEFT JOIN dbo.m_department d ON d.DeptCode = t.DeptCode
            LEFT JOIN dbo.t_task pt ON pt.TaskId = t.ParentTaskId""";

    private static WorkTask map(Row r) throws SQLException {
        var t = new WorkTask();
        t.taskId = r.getInt("TaskId");
        t.taskNo = r.getString("TaskNo");
        t.title = r.getString("Title");
        t.description = r.getStringOrNull("Description");
        t.taskType = r.getString("TaskType");
        t.priority = r.getString("Priority");
        t.status = r.getString("Status");
        t.progressRate = r.getInt("ProgressRate");
        t.requesterUserId = r.getInt("RequesterUserId");
        t.requesterName = r.getStringOrNull("RequesterName");
        t.assigneeUserId = r.getIntOrNull("AssigneeUserId");
        t.assigneeName = r.getStringOrNull("AssigneeName");
        t.deptCode = r.getStringOrNull("DeptCode");
        t.deptName = r.getStringOrNull("DeptName");
        t.parentTaskId = r.getIntOrNull("ParentTaskId");
        t.parentTaskNo = r.getStringOrNull("ParentTaskNo");
        t.startDate = r.getDateOrNull("StartDate");
        t.dueDate = r.getDateOrNull("DueDate");
        t.doneDate = r.getDateOrNull("DoneDate");
        t.estimatedHours = r.getDecimal("EstimatedHours");
        t.actualHours = r.getDecimal("ActualHours");
        t.relatedType = r.getStringOrNull("RelatedType");
        t.relatedId = r.getIntOrNull("RelatedId");
        t.createdAt = r.getDateTime("CreatedAt");
        t.createdByUserId = r.getInt("CreatedByUserId");
        t.updatedAt = r.getDateTime("UpdatedAt");
        t.updatedByUserId = r.getInt("UpdatedByUserId");
        t.rowVer = r.getBytes("RowVer");
        return t;
    }

    public WorkTask get(int taskId) {
        return get(taskId, true);
    }

    public WorkTask get(int taskId, boolean withDetails) {
        var t = db.queryFirst(Select + " WHERE t.TaskId = @Id;", TaskService::map, p("@Id", taskId));
        if (t == null) return null;

        if (withDetails) {
            t.comments = listComments(taskId);
            t.watchers = new ArrayList<>(db.query("SELECT UserId FROM dbo.t_task_watcher WHERE TaskId = @Id;",
                    r -> r.getInt(0), p("@Id", taskId)));
            t.relatedName = resolveRelatedName(t.relatedType, t.relatedId);
        }

        return t;
    }

    public List<WorkTask> search(TaskFilter f) {
        return db.query(Select + """

                WHERE (@Status IS NULL OR t.Status = @Status)
                  AND (@Priority IS NULL OR t.Priority = @Priority)
                  AND (@Assignee IS NULL OR t.AssigneeUserId = @Assignee)
                  AND (@Requester IS NULL OR t.RequesterUserId = @Requester)
                  AND (@Dept IS NULL OR t.DeptCode = @Dept)
                  AND (@RelatedType IS NULL OR (t.RelatedType = @RelatedType AND t.RelatedId = @RelatedId))
                  AND (@OpenOnly = 0 OR t.Status NOT IN (N'DONE', N'CLOSED', N'CANCELED'))
                  AND (@OverdueOnly = 0 OR (t.DueDate < CAST(SYSDATETIME() AS DATE)
                                            AND t.Status NOT IN (N'DONE', N'CLOSED', N'CANCELED')))
                  AND (@Keyword IS NULL OR t.Title LIKE @Keyword OR t.TaskNo LIKE @Keyword OR t.Description LIKE @Keyword)
                ORDER BY CASE t.Priority WHEN N'URGENT' THEN 0 WHEN N'HIGH' THEN 1 WHEN N'NORMAL' THEN 2 ELSE 3 END,
                         CASE WHEN t.DueDate IS NULL THEN 1 ELSE 0 END, t.DueDate, t.TaskId DESC;""",
                TaskService::map,
                p("@Status", f.status), p("@Priority", f.priority), p("@Assignee", f.assigneeUserId),
                p("@Requester", f.requesterUserId), p("@Dept", f.deptCode),
                p("@RelatedType", f.relatedType), p("@RelatedId", f.relatedId),
                p("@OpenOnly", f.openOnly), p("@OverdueOnly", f.overdueOnly),
                p("@Keyword", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword.strip() + "%"));
    }

    public List<TaskComment> listComments(int taskId) {
        return db.query("""

                SELECT c.TaskCommentId, c.TaskId, c.Comment, c.StatusBefore, c.StatusAfter,
                       c.ProgressBefore, c.ProgressAfter, c.AssigneeBefore, bu.UserName AS AssigneeBeforeName,
                       c.AssigneeAfter, au.UserName AS AssigneeAfterName, c.SpentHours,
                       c.CreatedAt, c.CreatedByUserId, u.UserName AS CreatedByName
                FROM dbo.t_task_comment c
                INNER JOIN dbo.m_user u ON u.UserId = c.CreatedByUserId
                LEFT JOIN dbo.m_user bu ON bu.UserId = c.AssigneeBefore
                LEFT JOIN dbo.m_user au ON au.UserId = c.AssigneeAfter
                WHERE c.TaskId = @Id
                ORDER BY c.CreatedAt, c.TaskCommentId;""",
                r -> {
                    var c = new TaskComment();
                    c.taskCommentId = r.getInt("TaskCommentId");
                    c.taskId = r.getInt("TaskId");
                    c.comment = r.getStringOrNull("Comment");
                    c.statusBefore = r.getStringOrNull("StatusBefore");
                    c.statusAfter = r.getStringOrNull("StatusAfter");
                    c.progressBefore = r.getIntOrNull("ProgressBefore");
                    c.progressAfter = r.getIntOrNull("ProgressAfter");
                    c.assigneeBefore = r.getIntOrNull("AssigneeBefore");
                    c.assigneeBeforeName = r.getStringOrNull("AssigneeBeforeName");
                    c.assigneeAfter = r.getIntOrNull("AssigneeAfter");
                    c.assigneeAfterName = r.getStringOrNull("AssigneeAfterName");
                    c.spentHours = r.getDecimal("SpentHours");
                    c.createdAt = r.getDateTime("CreatedAt");
                    c.createdByUserId = r.getInt("CreatedByUserId");
                    c.createdByName = r.getStringOrNull("CreatedByName");
                    return c;
                }, p("@Id", taskId));
    }

    /** 自分が担当している未完了の作業 (ダッシュボード用)。 */
    public List<WorkTask> myOpenTasks(User user) {
        var f = new TaskFilter();
        f.assigneeUserId = user.userId;
        f.openOnly = true;
        return search(f);
    }

    /** 担当者ごとの未完了件数 (負荷の目安)。 */
    public List<Workload> workloadSummary() {
        return db.query("""

                SELECT u.UserName,
                       COUNT(*) AS OpenCount,
                       SUM(CASE WHEN t.DueDate < CAST(SYSDATETIME() AS DATE) THEN 1 ELSE 0 END) AS OverdueCount
                FROM dbo.t_task t
                INNER JOIN dbo.m_user u ON u.UserId = t.AssigneeUserId
                WHERE t.Status NOT IN (N'DONE', N'CLOSED', N'CANCELED')
                GROUP BY u.UserName
                ORDER BY COUNT(*) DESC;""",
                r -> new Workload(r.getString(0), r.getInt(1), r.getInt(2)));
    }

    /*================================================================
     * 登録・更新
     *==============================================================*/

    public List<ValidationIssue> validate(WorkTask t) {
        var issues = new ArrayList<ValidationIssue>();

        if (t.title == null || t.title.isBlank())
            issues.add(new ValidationIssue(true, "件名", "件名を入力してください。"));

        if (t.progressRate < 0 || t.progressRate > 100)
            issues.add(new ValidationIssue(true, "進捗", "進捗は 0〜100% の範囲で入力してください。"));

        if (t.estimatedHours.signum() < 0 || t.actualHours.signum() < 0)
            issues.add(new ValidationIssue(true, "工数", "工数に負の値は入力できません。"));

        if (t.startDate != null && t.dueDate != null && t.dueDate.isBefore(t.startDate))
            issues.add(new ValidationIssue(true, "期限", "期限は開始日以降にしてください。"));

        if (!Codes.WorkNew.equals(t.status) && t.assigneeUserId == null)
            issues.add(new ValidationIssue(true, "担当者", "担当者を決めてから状態を進めてください。"));

        if (Codes.WorkDone.equals(t.status) && t.progressRate != 100)
            issues.add(new ValidationIssue(false, "進捗", "完了にしますが進捗が 100% ではありません。"));

        if (t.isOverdue())
            issues.add(new ValidationIssue(false, "期限", "期限 " + t.dueText() + " を過ぎています。"));

        if (t.isOverEstimate())
            issues.add(new ValidationIssue(false, "工数",
                    "実績 " + Fmt.n(t.actualHours, "0.##") + "h が見積 " + Fmt.n(t.estimatedHours, "0.##") + "h を超えています。"));

        return issues;
    }

    public int save(User actor, WorkTask t) {
        return save(actor, t, null, BigDecimal.ZERO);
    }

    public int save(User actor, WorkTask t, String comment) {
        return save(actor, t, comment, BigDecimal.ZERO);
    }

    /**
     * 作業依頼を登録・更新する。
     * 状態・進捗・担当者が変わった場合は、その差分を履歴に残す。
     */
    public int save(User actor, WorkTask t, String comment, BigDecimal spentHours) {
        var errors = validate(t).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()));

        return db.inTransaction(tx -> {
            String statusBefore = null;
            Integer progressBefore = null;
            Integer assigneeBefore = null;

            var ps = new ArrayList<>(Arrays.asList(
                    p("@Title", t.title), p("@Desc", t.description), p("@Type", t.taskType),
                    p("@Priority", t.priority), p("@Status", t.status), p("@Progress", t.progressRate),
                    p("@Requester", t.requesterUserId), p("@Assignee", t.assigneeUserId),
                    p("@Dept", nullIfBlank(t.deptCode)), p("@Parent", t.parentTaskId),
                    p("@Start", t.startDate), p("@Due", t.dueDate), p("@Done", t.doneDate),
                    p("@Est", t.estimatedHours), p("@Act", t.actualHours),
                    p("@RelType", nullIfBlank(t.relatedType)), p("@RelId", t.relatedId),
                    p("@User", actor.userId)));

            if (t.taskId == 0) {
                t.taskNo = NumberGenerator.nextTaskNo(tx, LocalDate.now());

                ps.add(p("@No", t.taskNo));
                var id = Database.scalar(tx, """

                        INSERT INTO dbo.t_task
                         (TaskNo, Title, Description, TaskType, Priority, Status, ProgressRate,
                          RequesterUserId, AssigneeUserId, DeptCode, ParentTaskId, StartDate, DueDate, DoneDate,
                          EstimatedHours, ActualHours, RelatedType, RelatedId, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.TaskId
                        VALUES (@No, @Title, @Desc, @Type, @Priority, @Status, @Progress,
                                @Requester, @Assignee, @Dept, @Parent, @Start, @Due, @Done,
                                @Est, @Act, @RelType, @RelId, @User, @User);""",
                        ps.toArray(Database.Param[]::new));

                t.taskId = Conv.toInt(id);

                AuditService.log(tx, actor, "TASK_CREATED", "TASK", Integer.toString(t.taskId),
                        t.taskNo + " " + t.title + " (担当 " + (t.assigneeName != null ? t.assigneeName : "未割当") + ")");
            } else {
                record Cur(String status, int progress, Integer assignee, byte[] rowVer) { }
                var cur = Database.queryFirst(tx, """

                        SELECT Status, ProgressRate, AssigneeUserId, RowVer
                        FROM dbo.t_task WITH (UPDLOCK) WHERE TaskId = @Id;""",
                        r -> new Cur(r.getString(0), r.getInt(1), r.isDBNull(2) ? null : r.getInt(2), r.getBytes(3)),
                        p("@Id", t.taskId));
                if (cur == null) throw new BusinessException("対象の作業依頼が見つかりません。");

                if (t.rowVer != null && !Arrays.equals(cur.rowVer(), t.rowVer))
                    throw new BusinessException("他の利用者がこの作業依頼を更新しました。画面を再表示してからやり直してください。");

                statusBefore = cur.status();
                progressBefore = cur.progress();
                assigneeBefore = cur.assignee();

                ps.add(p("@Id", t.taskId));
                Database.execute(tx, """

                        UPDATE dbo.t_task
                        SET Title = @Title, Description = @Desc, TaskType = @Type, Priority = @Priority,
                            Status = @Status, ProgressRate = @Progress, AssigneeUserId = @Assignee, DeptCode = @Dept,
                            ParentTaskId = @Parent, StartDate = @Start, DueDate = @Due, DoneDate = @Done,
                            EstimatedHours = @Est, ActualHours = @Act, RelatedType = @RelType, RelatedId = @RelId,
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE TaskId = @Id;""",
                        ps.toArray(Database.Param[]::new));

                AuditService.log(tx, actor, "TASK_UPDATED", "TASK", Integer.toString(t.taskId),
                        t.taskNo + " " + t.title);
            }

            // 変更かコメントがあれば履歴に残す
            var changed = !Objects.equals(statusBefore, t.status) || !Objects.equals(progressBefore, t.progressRate)
                    || !Objects.equals(assigneeBefore, t.assigneeUserId);

            if (changed || !(comment == null || comment.isBlank()) || spentHours.signum() > 0) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_task_comment
                         (TaskId, Comment, StatusBefore, StatusAfter, ProgressBefore, ProgressAfter,
                          AssigneeBefore, AssigneeAfter, SpentHours, CreatedByUserId)
                        VALUES (@Id, @Comment, @SB, @SA, @PB, @PA, @AB, @AA, @Hours, @User);""",
                        p("@Id", t.taskId), p("@Comment", nullIfBlank(comment)),
                        p("@SB", statusBefore), p("@SA", t.status),
                        p("@PB", progressBefore), p("@PA", t.progressRate),
                        p("@AB", assigneeBefore), p("@AA", t.assigneeUserId),
                        p("@Hours", spentHours), p("@User", actor.userId));
            }

            if (spentHours.signum() > 0) {
                Database.execute(tx,
                        "UPDATE dbo.t_task SET ActualHours = ActualHours + @Hours WHERE TaskId = @Id;",
                        p("@Id", t.taskId), p("@Hours", spentHours));
            }

            // 担当者は自動的にウォッチャーにする (経過が追えるように)
            if (t.assigneeUserId != null) {
                Database.execute(tx, """

                        MERGE dbo.t_task_watcher WITH (HOLDLOCK) AS w
                        USING (SELECT @Id AS TaskId, @User AS UserId) AS s
                            ON w.TaskId = s.TaskId AND w.UserId = s.UserId
                        WHEN NOT MATCHED THEN INSERT (TaskId, UserId) VALUES (@Id, @User);""",
                        p("@Id", t.taskId), p("@User", t.assigneeUserId));
            }

            return t.taskId;
        });
    }

    /**
     * 担当者を割り当てる。状態が「新規」なら「担当割当」に進める。
     */
    public void assign(User actor, int taskId, int assigneeUserId, String comment) {
        var task = get(taskId, false);
        if (task == null) throw new BusinessException("対象の作業依頼が見つかりません。");

        if (!task.isEditable())
            throw new BusinessException("取り消した作業依頼は変更できません。");

        task.assigneeUserId = assigneeUserId;
        if (Codes.WorkNew.equals(task.status)) task.status = Codes.WorkAssigned;

        save(actor, task, comment);
    }

    /**
     * 進捗と状態を更新する。作業時間を足すこともできる。
     * 完了にすると進捗を 100% にし、完了日を入れる。
     */
    public void updateProgress(User actor, int taskId, String status, int progressRate,
                               BigDecimal spentHours, String comment) {
        var task = get(taskId, false);
        if (task == null) throw new BusinessException("対象の作業依頼が見つかりません。");

        if (!task.isEditable())
            throw new BusinessException("取り消した作業依頼は変更できません。");

        task.status = status;
        task.progressRate = progressRate;

        if (Codes.WorkDone.equals(status) || Codes.WorkClosed.equals(status)) {
            task.progressRate = 100;
            if (task.doneDate == null) task.doneDate = LocalDate.now();
        } else if (Codes.WorkInProgress.equals(status) && task.startDate == null) {
            task.startDate = LocalDate.now();
        }

        save(actor, task, comment, spentHours);
    }

    /** コメントだけを追加する。 */
    public void addComment(User actor, int taskId, String comment, BigDecimal spentHours) {
        if ((comment == null || comment.isBlank()) && spentHours.signum() <= 0)
            throw new BusinessException("コメントか作業時間を入力してください。");

        db.inTransaction(tx -> {
            var exists = Database.scalar(tx,
                    "SELECT 1 FROM dbo.t_task WHERE TaskId = @Id;", p("@Id", taskId));
            if (exists == null) throw new BusinessException("対象の作業依頼が見つかりません。");

            Database.execute(tx, """

                    INSERT INTO dbo.t_task_comment (TaskId, Comment, SpentHours, CreatedByUserId)
                    VALUES (@Id, @Comment, @Hours, @User);""",
                    p("@Id", taskId), p("@Comment", nullIfBlank(comment)),
                    p("@Hours", spentHours), p("@User", actor.userId));

            if (spentHours.signum() > 0) {
                Database.execute(tx,
                        "UPDATE dbo.t_task SET ActualHours = ActualHours + @Hours WHERE TaskId = @Id;",
                        p("@Id", taskId), p("@Hours", spentHours));
            }
        });
    }

    public void cancel(User actor, int taskId, String reason) {
        if (reason == null || reason.isBlank())
            throw new BusinessException("取り消す理由を入力してください。");

        var task = get(taskId, false);
        if (task == null) throw new BusinessException("対象の作業依頼が見つかりません。");

        task.status = Codes.WorkCanceled;
        save(actor, task, "取消 : " + reason.strip());
    }

    public void delete(User actor, int taskId) {
        db.inTransaction(tx -> {
            record Cur(String no, String status) { }
            var task = Database.queryFirst(tx,
                    "SELECT TaskNo, Status FROM dbo.t_task WITH (UPDLOCK) WHERE TaskId = @Id;",
                    r -> new Cur(r.getString(0), r.getString(1)), p("@Id", taskId));
            if (task == null) throw new BusinessException("対象の作業依頼が見つかりません。");

            var children = Conv.toInt(Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_task WHERE ParentTaskId = @Id;", p("@Id", taskId)));

            if (children > 0)
                throw new BusinessException("子の作業依頼が " + children + " 件あります。先にそちらを削除してください。");

            Database.execute(tx, "DELETE FROM dbo.t_task WHERE TaskId = @Id;", p("@Id", taskId));
            AuditService.log(tx, actor, "TASK_DELETED", "TASK", Integer.toString(taskId), task.no());
        });
    }

    /*================================================================
     * 補助
     *==============================================================*/

    /** 関連する伝票の表示名。 */
    private String resolveRelatedName(String relatedType, Integer relatedId) {
        if (relatedType == null || relatedId == null) return null;

        return switch (relatedType.toUpperCase(Locale.ROOT)) {
            case "PROJECT" -> db.queryFirst(
                    "SELECT ProjectCode + N' ' + ProjectName FROM dbo.m_project WHERE ProjectId = @Id;",
                    r -> r.getString(0), p("@Id", relatedId));
            case "REQUEST" -> db.queryFirst(
                    "SELECT RequestNo + N' ' + Title FROM dbo.t_general_request WHERE RequestId = @Id;",
                    r -> r.getString(0), p("@Id", relatedId));
            case "ORDER" -> db.queryFirst(
                    "SELECT OrderNo + N' ' + Title FROM dbo.t_purchase_order WHERE PurchaseOrderId = @Id;",
                    r -> r.getString(0), p("@Id", relatedId));
            case "INVOICE" -> db.queryFirst(
                    "SELECT InvoiceNo + N' ' + Title FROM dbo.t_invoice WHERE InvoiceId = @Id;",
                    r -> r.getString(0), p("@Id", relatedId));
            case "LOT" -> db.queryFirst(
                    "SELECT LotNo FROM dbo.t_lot WHERE LotId = @Id;",
                    r -> r.getString(0), p("@Id", relatedId));
            default -> null;
        };
    }

    private static String nullIfBlank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /** 新規作成用の作業依頼 (既定値入り)。 */
    public static WorkTask createNew(User actor) {
        var t = new WorkTask();
        t.requesterUserId = actor.userId;
        t.requesterName = actor.userName;
        t.deptCode = actor.deptCode;
        t.priority = Codes.PrioNormal;
        t.status = Codes.WorkNew;
        t.startDate = LocalDate.now();
        t.dueDate = LocalDate.now().plusDays(7);
        t.taskType = "REQUEST";
        return t;
    }
}
