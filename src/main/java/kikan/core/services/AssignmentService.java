package kikan.core.services;

import kikan.core.Dec;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Assignment;
import kikan.core.models.AssignmentFilter;
import kikan.core.models.AssignmentWorkload;
import kikan.core.models.Codes;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import static kikan.core.data.Database.p;

/**
 * 人員手配。
 *
 * 工事・製造ロット・作業依頼に対して「いつ・誰を・どれだけ」割り当てるかを決める。
 * 同じ人が同じ日に重ねて手配されていないかを確かめられるように、
 * 稼働率 (1 日の何割をその手配に充てるか) を持たせている。
 *
 * ここで扱うのは予定であり、実際にかかった時間は工数入力 (工事) や
 * 工程実績 (製造) で記録する。
 */
public final class AssignmentService {

    private final Database db;
    private final AuditService audit;

    public AssignmentService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /** 手配の対象の候補 (C# のタプル (Id, Name))。 */
    public record TargetItem(int id, String name) {
        @Override
        public String toString() {
            return name;
        }
    }

    /*================================================================
     * 参照
     *==============================================================*/

    /** 対象の表示名。手配の種別ごとに引く先が違う。 */
    private static final String TargetNameSql = """

                   CASE a.TargetType
                        WHEN N'PROJECT' THEN (SELECT p.ProjectCode + N' ' + p.ProjectName
                                              FROM dbo.m_project p WHERE p.ProjectId = a.TargetId)
                        WHEN N'LOT'     THEN (SELECT l.LotNo + N' ' + pr.ProductName
                                              FROM dbo.t_lot l
                                              INNER JOIN dbo.m_product pr ON pr.ProductCode = l.ProductCode
                                              WHERE l.LotId = a.TargetId)
                        WHEN N'TASK'    THEN (SELECT t.TaskNo + N' ' + t.Title
                                              FROM dbo.t_task t WHERE t.TaskId = a.TargetId)
                        ELSE NULL
                   END AS TargetName""";

    private static final String Select = """

            SELECT a.AssignmentId, a.TargetType, a.TargetId,
            """ + TargetNameSql + """
            ,
                   a.EmployeeId, e.EmployeeNo, e.LastName + N' ' + e.FirstName AS EmployeeName,
                   e.DeptCode, d.DeptName,
                   a.RoleName, a.StartDate, a.EndDate, a.AllocationRate, a.PlannedHours,
                   a.Status, a.Remarks, a.CreatedAt, a.UpdatedAt, a.RowVer
            FROM dbo.t_assignment a
            INNER JOIN dbo.m_employee e ON e.EmployeeId = a.EmployeeId
            INNER JOIN dbo.m_department d ON d.DeptCode = e.DeptCode""";

    private static Assignment map(Row r) throws SQLException {
        var a = new Assignment();
        a.assignmentId = r.getInt("AssignmentId");
        a.targetType = r.getString("TargetType");
        a.targetId = r.getInt("TargetId");
        a.targetName = r.getStringOrNull("TargetName");
        a.employeeId = r.getInt("EmployeeId");
        a.employeeNo = r.getStringOrNull("EmployeeNo");
        a.employeeName = r.getStringOrNull("EmployeeName");
        a.deptCode = r.getStringOrNull("DeptCode");
        a.deptName = r.getStringOrNull("DeptName");
        a.roleName = r.getStringOrNull("RoleName");
        a.startDate = r.getDate("StartDate");
        a.endDate = r.getDate("EndDate");
        a.allocationRate = r.getInt("AllocationRate");
        a.plannedHours = r.getDecimal("PlannedHours");
        a.status = r.getString("Status");
        a.remarks = r.getStringOrNull("Remarks");
        a.createdAt = r.getDateTime("CreatedAt");
        a.updatedAt = r.getDateTime("UpdatedAt");
        a.rowVer = r.getBytes("RowVer");
        return a;
    }

    public List<Assignment> search(AssignmentFilter f) {
        var list = db.query(Select + """

                WHERE (@Type IS NULL OR a.TargetType = @Type)
                  AND (@TargetId IS NULL OR a.TargetId = @TargetId)
                  AND (@EmployeeId IS NULL OR a.EmployeeId = @EmployeeId)
                  AND (@Dept IS NULL OR e.DeptCode = @Dept)
                  AND (@Status IS NULL OR a.Status = @Status)
                  AND (@IncludeCanceled = 1 OR a.Status <> N'CANCELED')
                  AND (@From IS NULL OR a.EndDate >= @From)
                  AND (@To IS NULL OR a.StartDate <= @To)
                ORDER BY a.StartDate, e.EmployeeNo, a.AssignmentId;""",
                AssignmentService::map,
                p("@Type", f.targetType), p("@TargetId", f.targetId), p("@EmployeeId", f.employeeId),
                p("@Dept", f.deptCode), p("@Status", f.status),
                p("@IncludeCanceled", f.includeCanceled),
                p("@From", f.from), p("@To", f.to));

        fillOverlap(list);
        return list;
    }

    public Assignment get(int assignmentId) {
        var a = db.queryFirst(Select + " WHERE a.AssignmentId = @Id;", AssignmentService::map, p("@Id", assignmentId));
        if (a != null) a.overlapRate = maxOverlapRate(a.employeeId, a.startDate, a.endDate, null);
        return a;
    }

    private record Span(int employeeId, LocalDate start, LocalDate end, int rate, BigDecimal hours) { }

    /** 手配ごとに、同じ社員で期間が重なる手配の稼働率の合計 (自分を含む) を入れる。 */
    private void fillOverlap(List<Assignment> list) {
        if (list.isEmpty()) return;

        var employeeIds = list.stream().map(a -> a.employeeId).distinct().toList();
        var from = list.stream().map(a -> a.startDate).min(Comparator.naturalOrder()).orElseThrow();
        var to = list.stream().map(a -> a.endDate).max(Comparator.naturalOrder()).orElseThrow();

        // 対象の社員の手配をまとめて読み、画面側で日ごとに重ね合わせる
        var all = db.query("""

                SELECT EmployeeId, StartDate, EndDate, AllocationRate
                FROM dbo.t_assignment
                WHERE Status IN (N'PLANNED', N'CONFIRMED') AND EndDate >= @From AND StartDate <= @To;""",
                r -> new Span(r.getInt(0), r.getDate(1), r.getDate(2), r.getInt(3), BigDecimal.ZERO),
                p("@From", from), p("@To", to))
                .stream()
                .filter(x -> employeeIds.contains(x.employeeId()))
                .toList();

        for (var a : list) {
            var same = all.stream().filter(x -> x.employeeId() == a.employeeId
                    && !x.start().isAfter(a.endDate) && !x.end().isBefore(a.startDate)).toList();

            // 重なりが最も濃くなる日の合計をとる。手配の開始日は必ず候補に入る
            var days = same.stream().map(x -> x.start().isAfter(a.startDate) ? x.start() : a.startDate).distinct().toList();
            a.overlapRate = days.isEmpty() ? a.allocationRate
                    : days.stream().mapToInt(d -> same.stream()
                            .filter(x -> !x.start().isAfter(d) && !x.end().isBefore(d))
                            .mapToInt(Span::rate).sum()).max().orElse(a.allocationRate);
        }
    }

    /**
     * 指定した社員が、その期間に手配されている稼働率の最大値。
     * 手配を保存する前の重複確認に使う (自分自身は除ける)。
     */
    public int maxOverlapRate(int employeeId, LocalDate from, LocalDate to, Integer excludeAssignmentId) {
        var rows = db.query("""

                SELECT StartDate, EndDate, AllocationRate
                FROM dbo.t_assignment
                WHERE EmployeeId = @E AND Status IN (N'PLANNED', N'CONFIRMED')
                  AND EndDate >= @From AND StartDate <= @To
                  AND (@Exclude IS NULL OR AssignmentId <> @Exclude);""",
                r -> new Span(employeeId, r.getDate(0), r.getDate(1), r.getInt(2), BigDecimal.ZERO),
                p("@E", employeeId), p("@From", from), p("@To", to),
                p("@Exclude", excludeAssignmentId));

        if (rows.isEmpty()) return 0;

        // 手配の開始日だけを見れば、重なりが最も濃くなる日を必ず拾える
        var days = rows.stream().map(x -> x.start().isBefore(from) ? from : x.start()).distinct().toList();
        return days.stream().mapToInt(d -> rows.stream()
                .filter(x -> !x.start().isAfter(d) && !x.end().isBefore(d))
                .mapToInt(Span::rate).sum()).max().getAsInt();
    }

    /** 期間内に手配が重なっている社員の一覧 (画面の注意表示に使う)。 */
    public List<Assignment> listOverBooked(LocalDate from, LocalDate to, int maxRate) {
        var f = new AssignmentFilter();
        f.from = from;
        f.to = to;
        var list = search(f);
        return new ArrayList<>(list.stream().filter(a -> a.isOverBooked(maxRate)).toList());
    }

    /** 社員ごとの手配の状況。空いている人を探すのに使う。 */
    public List<AssignmentWorkload> workload(LocalDate from, LocalDate to, String deptCode, int maxRate) {
        var employees = db.query("""

                SELECT e.EmployeeId, e.EmployeeNo, e.LastName + N' ' + e.FirstName AS Name, d.DeptName
                FROM dbo.m_employee e
                INNER JOIN dbo.m_department d ON d.DeptCode = e.DeptCode
                WHERE e.Status = @Active AND (@Dept IS NULL OR e.DeptCode = @Dept)
                ORDER BY e.EmployeeNo;""",
                r -> {
                    var w = new AssignmentWorkload();
                    w.employeeId = r.getInt(0);
                    w.employeeNo = r.getString(1);
                    w.employeeName = r.getString(2);
                    w.deptName = r.getString(3);
                    return w;
                }, p("@Active", Codes.EmpActive), p("@Dept", deptCode));

        var rows = db.query("""

                SELECT EmployeeId, StartDate, EndDate, AllocationRate, PlannedHours
                FROM dbo.t_assignment
                WHERE Status IN (N'PLANNED', N'CONFIRMED') AND EndDate >= @From AND StartDate <= @To;""",
                r -> new Span(r.getInt(0), r.getDate(1), r.getDate(2), r.getInt(3), r.getDecimal(4)),
                p("@From", from), p("@To", to));

        for (var w : employees) {
            var mine = rows.stream().filter(x -> x.employeeId() == w.employeeId).toList();
            w.count = mine.size();
            w.plannedHours = Dec.sum(mine, Span::hours);

            var over = 0;
            for (var d = from; !d.isAfter(to); d = d.plusDays(1)) {
                final var day = d;
                if (mine.stream().filter(x -> !x.start().isAfter(day) && !x.end().isBefore(day))
                        .mapToInt(Span::rate).sum() > maxRate) over++;
            }
            w.overBookedDays = over;
        }

        return employees;
    }

    /** 手配の対象として選べるもの (工事・ロット・作業依頼)。 */
    public List<TargetItem> listTargets(String targetType) {
        if (targetType == null) return new ArrayList<>();
        return switch (targetType) {
            case Codes.AsgProject -> db.query("""

                    SELECT ProjectId, ProjectCode + N' ' + ProjectName
                    FROM dbo.m_project WHERE Status IN (N'PLANNED', N'ORDERED', N'ACTIVE') ORDER BY ProjectCode;""",
                    r -> new TargetItem(r.getInt(0), r.getString(1)));

            case Codes.AsgLot -> db.query("""

                    SELECT l.LotId, l.LotNo + N' ' + p.ProductName
                    FROM dbo.t_lot l INNER JOIN dbo.m_product p ON p.ProductCode = l.ProductCode
                    WHERE l.Status <> N'CANCELED' ORDER BY l.LotNo;""",
                    r -> new TargetItem(r.getInt(0), r.getString(1)));

            case Codes.AsgTask -> db.query("""

                    SELECT TaskId, TaskNo + N' ' + Title
                    FROM dbo.t_task WHERE Status NOT IN (N'CLOSED', N'CANCELED') ORDER BY TaskNo;""",
                    r -> new TargetItem(r.getInt(0), r.getString(1)));

            default -> new ArrayList<>();
        };
    }

    /*================================================================
     * 登録・更新
     *==============================================================*/

    public List<ValidationIssue> validate(Assignment a, int maxRate, int overlapRate) {
        var issues = new ArrayList<ValidationIssue>();

        if (a.targetId <= 0)
            issues.add(new ValidationIssue(true, "対象", "手配する工事・ロット・作業依頼を選んでください。"));

        if (a.employeeId <= 0)
            issues.add(new ValidationIssue(true, "社員", "手配する社員を選んでください。"));

        if (a.endDate.isBefore(a.startDate))
            issues.add(new ValidationIssue(true, "期間", "終了日は開始日以降にしてください。"));

        if (a.allocationRate < 1 || a.allocationRate > 100)
            issues.add(new ValidationIssue(true, "稼働率", "稼働率は 1〜100% で指定してください。"));

        if (a.plannedHours.signum() < 0)
            issues.add(new ValidationIssue(true, "予定工数", "予定工数にマイナスは指定できません。"));

        // 重複は止めない。応援や短時間の掛け持ちは実務で起こるため、注意にとどめる
        if (a.isActive() && overlapRate + a.allocationRate > maxRate) {
            issues.add(new ValidationIssue(false, "重複",
                    "この期間は他の手配と合わせて " + (overlapRate + a.allocationRate) + "% になります (上限 " + maxRate + "%)。"));
        }

        if (a.plannedHours.signum() == 0 && a.isActive())
            issues.add(new ValidationIssue(false, "予定工数", "予定工数が 0 時間です。"));

        return issues;
    }

    public int save(User actor, Assignment a) {
        var errors = validateForSave(a).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()));

        return db.inTransaction(tx -> {
            requireTargetExists(tx, a);

            var ps = new ArrayList<>(Arrays.asList(
                    p("@Type", a.targetType), p("@TargetId", a.targetId), p("@Employee", a.employeeId),
                    p("@Role", a.roleName == null || a.roleName.isBlank() ? null : a.roleName.strip()),
                    p("@Start", a.startDate), p("@End", a.endDate),
                    p("@Rate", a.allocationRate), p("@Hours", a.plannedHours), p("@Status", a.status),
                    p("@Remarks", a.remarks == null || a.remarks.isBlank() ? null : a.remarks.strip()),
                    p("@User", actor.userId)));

            if (a.assignmentId == 0) {
                var id = Database.scalar(tx, """

                        INSERT INTO dbo.t_assignment
                         (TargetType, TargetId, EmployeeId, RoleName, StartDate, EndDate, AllocationRate,
                          PlannedHours, Status, Remarks, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.AssignmentId
                        VALUES (@Type, @TargetId, @Employee, @Role, @Start, @End, @Rate,
                                @Hours, @Status, @Remarks, @User, @User);""", ps.toArray(Database.Param[]::new));

                a.assignmentId = Conv.toInt(id);
                AuditService.log(tx, actor, "ASSIGNMENT_CREATED", "ASSIGNMENT",
                        Integer.toString(a.assignmentId), a.targetTypeName() + " " + a.periodText());
            } else {
                record Cur(String status, byte[] rowVer) { }
                var cur = Database.queryFirst(tx,
                        "SELECT Status, RowVer FROM dbo.t_assignment WITH (UPDLOCK) WHERE AssignmentId = @Id;",
                        r -> new Cur(r.getString(0), r.getBytes(1)), p("@Id", a.assignmentId));
                if (cur == null) throw new BusinessException("対象の手配が見つかりません。");

                if (Codes.AsgDone.equals(cur.status()))
                    throw new BusinessException("完了した手配は変更できません。");

                if (a.rowVer != null && !Arrays.equals(cur.rowVer(), a.rowVer))
                    throw new BusinessException("他の利用者がこの手配を更新しました。画面を再表示してからやり直してください。");

                ps.add(p("@Id", a.assignmentId));
                Database.execute(tx, """

                        UPDATE dbo.t_assignment
                        SET TargetType = @Type, TargetId = @TargetId, EmployeeId = @Employee, RoleName = @Role,
                            StartDate = @Start, EndDate = @End, AllocationRate = @Rate, PlannedHours = @Hours,
                            Status = @Status, Remarks = @Remarks,
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE AssignmentId = @Id;""",
                        ps.toArray(Database.Param[]::new));

                AuditService.log(tx, actor, "ASSIGNMENT_UPDATED", "ASSIGNMENT",
                        Integer.toString(a.assignmentId), a.targetTypeName() + " " + a.periodText());
            }

            return a.assignmentId;
        });
    }

    /** 保存前の検証。重複の注意は含めるが、保存は止めない。 */
    public List<ValidationIssue> validateForSave(Assignment a) {
        var maxRate = maxRate();
        var overlap = a.employeeId > 0
                ? maxOverlapRate(a.employeeId, a.startDate, a.endDate,
                        a.assignmentId == 0 ? null : a.assignmentId)
                : 0;

        return validate(a, maxRate, overlap);
    }

    /** 手配を確定する。 */
    public void confirm(User actor, int assignmentId) {
        changeStatus(actor, assignmentId, Codes.AsgConfirmed);
    }

    /** 手配を完了にする。 */
    public void complete(User actor, int assignmentId) {
        changeStatus(actor, assignmentId, Codes.AsgDone);
    }

    /** 手配を取り消す。記録は残す。 */
    public void cancel(User actor, int assignmentId) {
        changeStatus(actor, assignmentId, Codes.AsgCanceled);
    }

    private void changeStatus(User actor, int assignmentId, String status) {
        db.inTransaction(tx -> {
            var cur = Database.queryFirst(tx,
                    "SELECT Status FROM dbo.t_assignment WITH (UPDLOCK) WHERE AssignmentId = @Id;",
                    r -> r.getString(0), p("@Id", assignmentId));
            if (cur == null) throw new BusinessException("対象の手配が見つかりません。");

            if (cur.equals(status))
                throw new BusinessException("この手配は既に" + Codes.assignStatusName(status) + "です。");

            Database.execute(tx, """

                    UPDATE dbo.t_assignment
                    SET Status = @Status, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE AssignmentId = @Id;""",
                    p("@Id", assignmentId), p("@Status", status), p("@User", actor.userId));

            AuditService.log(tx, actor, "ASSIGNMENT_STATUS", "ASSIGNMENT", Integer.toString(assignmentId),
                    Codes.assignStatusName(cur) + " → " + Codes.assignStatusName(status));
        });
    }

    public void delete(User actor, int assignmentId) {
        db.inTransaction(tx -> {
            var cur = Database.queryFirst(tx,
                    "SELECT Status FROM dbo.t_assignment WITH (UPDLOCK) WHERE AssignmentId = @Id;",
                    r -> r.getString(0), p("@Id", assignmentId));
            if (cur == null) throw new BusinessException("対象の手配が見つかりません。");

            if (Codes.AsgDone.equals(cur))
                throw new BusinessException("完了した手配は削除できません。記録として残してください。");

            Database.execute(tx, "DELETE FROM dbo.t_assignment WHERE AssignmentId = @Id;",
                    p("@Id", assignmentId));

            AuditService.log(tx, actor, "ASSIGNMENT_DELETED", "ASSIGNMENT", Integer.toString(assignmentId), "");
        });
    }

    /** 手配先が実在するかを確かめる。存在しない ID を握らせない。 */
    private static void requireTargetExists(DbTx tx, Assignment a) {
        String sql;
        if (Codes.AsgProject.equals(a.targetType)) sql = "SELECT COUNT(*) FROM dbo.m_project WHERE ProjectId = @Id;";
        else if (Codes.AsgLot.equals(a.targetType)) sql = "SELECT COUNT(*) FROM dbo.t_lot WHERE LotId = @Id;";
        else if (Codes.AsgTask.equals(a.targetType)) sql = "SELECT COUNT(*) FROM dbo.t_task WHERE TaskId = @Id;";
        else throw new BusinessException("手配の対象の種別が正しくありません。");

        if (Conv.toInt(Database.scalar(tx, sql, p("@Id", a.targetId))) == 0)
            throw new BusinessException("手配の対象の" + Codes.assignTargetName(a.targetType) + "が見つかりません。");
    }

    /** 1 人が同じ日に手配される稼働率の上限(%)。 */
    public int maxRate() {
        var v = new MasterService(db, audit).getConfig(Codes.CfgAssignMaxRate, "100");
        try {
            var i = Integer.parseInt(v == null ? "" : v.strip());
            return i > 0 ? i : 100;
        } catch (NumberFormatException ex) {
            return 100;
        }
    }
}
