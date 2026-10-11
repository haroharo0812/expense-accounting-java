package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.ProjectLabor;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;

/**
 * 工数の登録と労務費の振替。
 *
 * 日々「誰がどの工事に何時間かかったか」を入力し、時間単価を掛けて労務費にする。
 * 月末にまとめて仕訳へ振り替えると、給料手当から未成工事支出金へ移り、
 * 工事別の原価に労務費が乗る。
 */
public final class ProjectLaborService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    public ProjectLaborService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /** 未振替の工数の工事別合計 (C# のタプル (ProjectId, ProjectCode, ProjectName, Hours, Amount))。 */
    public record PendingTransfer(int projectId, String projectCode, String projectName, BigDecimal hours, BigDecimal amount) { }

    private static final String Select = """

            SELECT l.LaborId, l.ProjectId, p.ProjectCode, p.ProjectName, l.UserId, u.UserName,
                   l.WorkDate, l.Hours, l.HourlyRate, l.Amount, l.WorkType, l.Description,
                   l.JournalId, l.CreatedAt, l.CreatedByUserId
            FROM dbo.t_project_labor l
            INNER JOIN dbo.m_project p ON p.ProjectId = l.ProjectId
            INNER JOIN dbo.m_user u ON u.UserId = l.UserId""";

    private static ProjectLabor map(Row r) throws SQLException {
        var l = new ProjectLabor();
        l.laborId = r.getInt("LaborId");
        l.projectId = r.getInt("ProjectId");
        l.projectCode = r.getStringOrNull("ProjectCode");
        l.projectName = r.getStringOrNull("ProjectName");
        l.userId = r.getInt("UserId");
        l.userName = r.getStringOrNull("UserName");
        l.workDate = r.getDate("WorkDate");
        l.hours = r.getDecimal("Hours");
        l.hourlyRate = r.getDecimal("HourlyRate");
        l.amount = r.getDecimal("Amount");
        l.workType = r.getStringOrNull("WorkType");
        l.description = r.getStringOrNull("Description");
        l.journalId = r.getIntOrNull("JournalId");
        l.createdAt = r.getDateTime("CreatedAt");
        l.createdByUserId = r.getInt("CreatedByUserId");
        return l;
    }

    public List<ProjectLabor> search(LocalDate from, LocalDate to, Integer projectId, Integer userId) {
        return db.query(Select + """

                WHERE l.WorkDate BETWEEN @From AND @To
                  AND (@Project IS NULL OR l.ProjectId = @Project)
                  AND (@User IS NULL OR l.UserId = @User)
                ORDER BY l.WorkDate DESC, u.UserName, p.ProjectCode;""",
                ProjectLaborService::map, p("@From", from), p("@To", to), p("@Project", projectId), p("@User", userId));
    }

    public ProjectLabor get(int laborId) {
        return db.queryFirst(Select + " WHERE l.LaborId = @Id;", ProjectLaborService::map, p("@Id", laborId));
    }

    /** 利用者ごとの既定の時間単価。設定が無ければシステム設定の値を使う。 */
    public BigDecimal defaultHourlyRate() {
        try {
            return new BigDecimal(master.getConfig(Codes.CfgProjectDefaultRate, "3500").strip());
        } catch (RuntimeException ex) {
            return new BigDecimal("3500");
        }
    }

    public List<ValidationIssue> validate(ProjectLabor l) {
        var issues = new ArrayList<ValidationIssue>();
        var max = BigDecimal.valueOf(24);

        if (l.projectId <= 0)
            issues.add(new ValidationIssue(true, "工事", "工事を選択してください。"));
        if (l.userId <= 0)
            issues.add(new ValidationIssue(true, "作業者", "作業者を選択してください。"));
        if (l.hours.signum() <= 0 || l.hours.compareTo(max) > 0)
            issues.add(new ValidationIssue(true, "作業時間", "作業時間は 0 より大きく 24 時間以内で入力してください。"));
        if (l.hourlyRate.signum() < 0)
            issues.add(new ValidationIssue(true, "時間単価", "時間単価に負の値は入力できません。"));
        if (l.workDate.isAfter(LocalDate.now()))
            issues.add(new ValidationIssue(false, "作業日", "未来の日付が入力されています。"));

        // 同じ人・同じ日で 24 時間を超えていないか
        var already = db.queryFirst("""
                SELECT ISNULL(SUM(Hours), 0) FROM dbo.t_project_labor
                WHERE UserId = @User AND WorkDate = @Date AND LaborId <> @Id;""",
                r -> r.getDecimal(0), p("@User", l.userId), p("@Date", l.workDate), p("@Id", l.laborId));

        if (already != null && already.add(l.hours).compareTo(max) > 0) {
            issues.add(new ValidationIssue(false, "作業時間",
                    "同じ日の合計が " + Fmt.n(already.add(l.hours), "0.##") + " 時間になります。入力内容を確認してください。"));
        }

        return issues;
    }

    public int save(User actor, ProjectLabor l) {
        var errors = validate(l).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(errors.stream().map(e -> "[" + e.target + "] " + e.message).collect(Collectors.joining("\n")));

        l.amount = Dec.roundHalfUp(l.hours.multiply(l.hourlyRate), 0);

        return db.inTransaction(tx -> {
            var status = Database.queryFirst(tx,
                    "SELECT Status FROM dbo.m_project WHERE ProjectId = @Id;",
                    r -> r.getString(0), p("@Id", l.projectId));
            if (status == null) throw new BusinessException("対象の工事が見つかりません。");

            if (Codes.PjClosed.equals(status) || Codes.PjCanceled.equals(status))
                throw new BusinessException("ステータスが「" + Codes.projectStatusName(status) + "」の工事には工数を入力できません。");

            if (l.laborId == 0) {
                var id = Database.scalar(tx, """
                        INSERT INTO dbo.t_project_labor
                         (ProjectId, UserId, WorkDate, Hours, HourlyRate, Amount, WorkType, Description, CreatedByUserId)
                        OUTPUT INSERTED.LaborId
                        VALUES (@Project, @User, @Date, @Hours, @Rate, @Amount, @Type, @Desc, @Actor);""",
                        p("@Project", l.projectId), p("@User", l.userId), p("@Date", l.workDate),
                        p("@Hours", l.hours), p("@Rate", l.hourlyRate), p("@Amount", l.amount),
                        p("@Type", l.workType), p("@Desc", l.description), p("@Actor", actor.userId));

                l.laborId = Conv.toInt(id);
                AuditService.log(tx, actor, "LABOR_CREATED", "LABOR", String.valueOf(l.laborId),
                        Fmt.d(l.workDate, "yyyy/MM/dd") + " " + Fmt.n(l.hours, "0.##") + "h " + Fmt.n0(l.amount) + "円");
            } else {
                var journalId = Database.queryFirst(tx,
                        "SELECT JournalId FROM dbo.t_project_labor WITH (UPDLOCK) WHERE LaborId = @Id;",
                        r -> java.util.Optional.ofNullable(r.isDBNull(0) ? null : r.getInt(0)), p("@Id", l.laborId));

                if (journalId != null && journalId.isPresent())
                    throw new BusinessException("労務費として振替済みの工数は編集できません。");

                Database.execute(tx, """
                        UPDATE dbo.t_project_labor
                        SET ProjectId = @Project, UserId = @User, WorkDate = @Date, Hours = @Hours,
                            HourlyRate = @Rate, Amount = @Amount, WorkType = @Type, Description = @Desc
                        WHERE LaborId = @Id;""",
                        p("@Id", l.laborId), p("@Project", l.projectId), p("@User", l.userId),
                        p("@Date", l.workDate), p("@Hours", l.hours), p("@Rate", l.hourlyRate),
                        p("@Amount", l.amount), p("@Type", l.workType), p("@Desc", l.description));

                AuditService.log(tx, actor, "LABOR_UPDATED", "LABOR", String.valueOf(l.laborId),
                        Fmt.d(l.workDate, "yyyy/MM/dd") + " " + Fmt.n(l.hours, "0.##") + "h");
            }

            return l.laborId;
        });
    }

    public void delete(User actor, int laborId) {
        db.inTransaction(tx -> {
            var journalId = Database.queryFirst(tx,
                    "SELECT JournalId FROM dbo.t_project_labor WITH (UPDLOCK) WHERE LaborId = @Id;",
                    r -> java.util.Optional.ofNullable(r.isDBNull(0) ? null : r.getInt(0)), p("@Id", laborId));

            if (journalId != null && journalId.isPresent())
                throw new BusinessException("労務費として振替済みの工数は削除できません。");

            Database.execute(tx, "DELETE FROM dbo.t_project_labor WHERE LaborId = @Id;", p("@Id", laborId));
            AuditService.log(tx, actor, "LABOR_DELETED", "LABOR", String.valueOf(laborId), null);
        });
    }

    /*================================================================
     * 労務費の振替
     *==============================================================*/

    /** 指定した年月で、まだ振り替えていない工数の合計 (工事ごと)。 */
    public List<PendingTransfer> pendingTransfers(String periodYm) {
        return db.query("""
                SELECT l.ProjectId, p.ProjectCode, p.ProjectName, SUM(l.Hours) AS Hours, SUM(l.Amount) AS Amount
                FROM dbo.t_project_labor l
                INNER JOIN dbo.m_project p ON p.ProjectId = l.ProjectId
                WHERE l.JournalId IS NULL AND FORMAT(l.WorkDate, 'yyyyMM') = @Period
                GROUP BY l.ProjectId, p.ProjectCode, p.ProjectName
                ORDER BY p.ProjectCode;""",
                r -> new PendingTransfer(r.getInt(0), r.getString(1), r.getString(2), r.getDecimal(3), r.getDecimal(4)),
                p("@Period", periodYm));
    }

    /**
     * 工数を労務費として振り替える。
     *   借) 未成工事支出金 (工事別) / 貸) 給料手当
     * 給与そのものは別途計上されている前提で、工事へ配分する振替として起票する。
     */
    public int transferLabor(User actor, String periodYm, LocalDate journalDate, boolean postJournal) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("労務費の振替は経理・システム管理者だけが実行できます。");

        var pending = pendingTransfers(periodYm);
        if (pending.isEmpty())
            throw new BusinessException(periodYm + " に振り替える工数がありません。");

        var wip = master.getConfig(Codes.CfgAccProjectWip, "1310");
        var source = master.getConfig(Codes.CfgAccLaborTransfer, "6120");

        return db.inTransaction(tx -> {
            var journal = new Journal();
            journal.journalDate = journalDate;
            journal.journalType = Codes.JnlTransfer;
            journal.description = "労務費の工事振替 (" + periodYm.substring(0, 4) + "年" + periodYm.substring(4) + "月)";
            journal.status = Codes.JnlDraft;

            var no = 1;
            var total = BigDecimal.ZERO;

            for (var t : pending) {
                if (t.amount().signum() <= 0) continue;

                var dept = Database.queryFirst(tx,
                        "SELECT DeptCode FROM dbo.m_project WHERE ProjectId = @Id;",
                        r -> r.getString(0), p("@Id", t.projectId()));
                if (dept == null) dept = Codes.DeptCommon;

                var line = new JournalLine();
                line.lineNo = no++;
                line.drCr = Codes.Debit;
                line.accountCode = wip;
                line.deptCode = dept;
                line.projectId = t.projectId();
                line.amount = t.amount();
                line.description = t.projectCode() + " 労務費 " + Fmt.n(t.hours(), "0.##") + "h";
                journal.lines.add(line);
                total = total.add(t.amount());
            }

            if (total.signum() <= 0)
                throw new BusinessException("振り替える金額がありません。");

            var credit = new JournalLine();
            credit.lineNo = no;
            credit.drCr = Codes.Credit;
            credit.accountCode = source;
            credit.deptCode = Codes.DeptCommon;
            credit.amount = total;
            credit.description = "労務費の振替";
            journal.lines.add(credit);

            journal.recalculate();

            var journalId = JournalService.createInternal(tx, actor, journal);
            if (postJournal) JournalService.postInternal(tx, actor, journalId);

            var updated = Database.execute(tx, """
                    UPDATE dbo.t_project_labor SET JournalId = @Journal
                    WHERE JournalId IS NULL AND FORMAT(WorkDate, 'yyyyMM') = @Period;""",
                    p("@Journal", journalId), p("@Period", periodYm));

            AuditService.log(tx, actor, "LABOR_TRANSFERRED", "LABOR", null,
                    periodYm + " " + updated + " 件 / " + Fmt.n0(total) + "円 を振替");

            return journalId;
        });
    }
}
