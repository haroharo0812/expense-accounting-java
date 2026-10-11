package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.Project;
import kikan.core.models.ProjectCostRow;
import kikan.core.models.ProjectFilter;
import kikan.core.models.ProjectJvMember;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;

/**
 * 工事の管理。
 *
 *   工事マスタ → 実行予算 (版管理) → 施工 → 出来高査定 → 完成 → 完成工事振替
 *
 * 原価は仕訳の ProjectId に集める。発注の検収・経費精算・工数の振替・配賦が
 * すべて未成工事支出金に積み上がり、完成したときに完成工事原価へ振り替える。
 * 工事進行基準の工事は、出来高の進捗率に応じて期ごとに収益と原価を計上する。
 */
public final class ProjectService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    public ProjectService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String Select = """

            SELECT p.ProjectId, p.ProjectCode, p.ProjectName, p.ProjectKana, p.PartnerCode, pt.PartnerName,
                   p.DeptCode, d.DeptName, p.ManagerUserId, mu.UserName AS ManagerName, p.SiteAddress,
                   p.ContractAmount, p.ContractDate, p.StartDate, p.EndDate, p.ActualEndDate,
                   p.RecognitionMethod, p.IsJv, p.JvShareRate, p.IsSponsor, p.Status,
                   p.TransferJournalId, j.JournalNo AS TransferJournalNo, p.Remarks, p.IsActive,
                   p.CreatedAt, p.CreatedByUserId, p.UpdatedAt, p.UpdatedByUserId, p.RowVer
            FROM dbo.m_project p
            INNER JOIN dbo.m_partner pt ON pt.PartnerCode = p.PartnerCode
            INNER JOIN dbo.m_department d ON d.DeptCode = p.DeptCode
            LEFT JOIN dbo.m_user mu ON mu.UserId = p.ManagerUserId
            LEFT JOIN dbo.t_journal j ON j.JournalId = p.TransferJournalId""";

    private static Project map(Row r) throws SQLException {
        var p = new Project();
        p.projectId = r.getInt("ProjectId");
        p.projectCode = r.getString("ProjectCode");
        p.projectName = r.getString("ProjectName");
        p.projectKana = r.getStringOrNull("ProjectKana");
        p.partnerCode = r.getString("PartnerCode");
        p.partnerName = r.getStringOrNull("PartnerName");
        p.deptCode = r.getString("DeptCode");
        p.deptName = r.getStringOrNull("DeptName");
        p.managerUserId = r.getIntOrNull("ManagerUserId");
        p.managerName = r.getStringOrNull("ManagerName");
        p.siteAddress = r.getStringOrNull("SiteAddress");
        p.contractAmount = r.getDecimal("ContractAmount");
        p.contractDate = r.getDateOrNull("ContractDate");
        p.startDate = r.getDateOrNull("StartDate");
        p.endDate = r.getDateOrNull("EndDate");
        p.actualEndDate = r.getDateOrNull("ActualEndDate");
        p.recognitionMethod = r.getString("RecognitionMethod");
        p.isJv = r.getBool("IsJv");
        p.jvShareRate = r.getDecimal("JvShareRate");
        p.isSponsor = r.getBool("IsSponsor");
        p.status = r.getString("Status");
        p.transferJournalId = r.getIntOrNull("TransferJournalId");
        p.transferJournalNo = r.getStringOrNull("TransferJournalNo");
        p.remarks = r.getStringOrNull("Remarks");
        p.isActive = r.getBool("IsActive");
        p.createdAt = r.getDateTime("CreatedAt");
        p.createdByUserId = r.getInt("CreatedByUserId");
        p.updatedAt = r.getDateTime("UpdatedAt");
        p.updatedByUserId = r.getInt("UpdatedByUserId");
        p.rowVer = r.getBytes("RowVer");
        return p;
    }

    public Project get(int projectId) {
        return get(projectId, true);
    }

    public Project get(int projectId, boolean withJv) {
        var p = db.queryFirst(Select + " WHERE p.ProjectId = @Id;", ProjectService::map, p("@Id", projectId));
        if (p == null) return null;
        if (withJv) p.jvMembers = listJvMembers(projectId);
        return p;
    }

    public Project getByCode(String projectCode) {
        return db.queryFirst(Select + " WHERE p.ProjectCode = @C;", ProjectService::map, p("@C", projectCode));
    }

    public List<Project> search(ProjectFilter f) {
        return db.query(Select + """

                WHERE (@From IS NULL OR p.StartDate IS NULL OR p.StartDate >= @From)
                  AND (@To IS NULL OR p.StartDate IS NULL OR p.StartDate <= @To)
                  AND (@Status IS NULL OR p.Status = @Status)
                  AND (@Partner IS NULL OR p.PartnerCode = @Partner)
                  AND (@Dept IS NULL OR p.DeptCode = @Dept)
                  AND (@Manager IS NULL OR p.ManagerUserId = @Manager)
                  AND (@ActiveOnly = 0 OR p.IsActive = 1)
                  AND (@Keyword IS NULL OR p.ProjectName LIKE @Keyword OR p.ProjectCode LIKE @Keyword
                       OR p.ProjectKana LIKE @Keyword OR pt.PartnerName LIKE @Keyword)
                ORDER BY p.Status, p.StartDate DESC, p.ProjectCode;""",
                ProjectService::map,
                p("@From", f.from), p("@To", f.to), p("@Status", f.status),
                p("@Partner", f.partnerCode), p("@Dept", f.deptCode), p("@Manager", f.managerUserId),
                p("@ActiveOnly", f.activeOnly),
                p("@Keyword", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword.strip() + "%"));
    }

    /** 原価を計上できる工事 (発注・経費・工数の入力候補)。 */
    public List<Project> listOpenProjects() {
        return db.query(Select + """

                WHERE p.IsActive = 1 AND p.Status IN (N'ORDERED', N'ACTIVE')
                ORDER BY p.ProjectCode;""", ProjectService::map);
    }

    public List<ProjectJvMember> listJvMembers(int projectId) {
        return db.query("""
                SELECT j.ProjectJvId, j.ProjectId, j.PartnerCode, j.MemberName, j.ShareRate,
                       j.IsSelf, j.IsSponsor, j.Remarks
                FROM dbo.m_project_jv j
                WHERE j.ProjectId = @Id
                ORDER BY j.IsSponsor DESC, j.ShareRate DESC, j.ProjectJvId;""",
                r -> {
                    var m = new ProjectJvMember();
                    m.projectJvId = r.getInt("ProjectJvId");
                    m.projectId = r.getInt("ProjectId");
                    m.partnerCode = r.getStringOrNull("PartnerCode");
                    m.memberName = r.getString("MemberName");
                    m.shareRate = r.getDecimal("ShareRate");
                    m.isSelf = r.getBool("IsSelf");
                    m.isSponsor = r.getBool("IsSponsor");
                    m.remarks = r.getStringOrNull("Remarks");
                    return m;
                }, p("@Id", projectId));
    }

    /** 工事ごとの予算・実績・進捗 (工事原価管理の一覧)。 */
    public List<ProjectCostRow> listCost(ProjectFilter f) {
        return db.query("""
                SELECT * FROM dbo.v_project_cost
                WHERE (@Status IS NULL OR Status = @Status)
                  AND (@Partner IS NULL OR PartnerCode = @Partner)
                  AND (@Dept IS NULL OR DeptCode = @Dept)
                  AND (@Keyword IS NULL OR ProjectName LIKE @Keyword OR ProjectCode LIKE @Keyword
                       OR PartnerName LIKE @Keyword)
                ORDER BY Status, ProjectCode;""",
                r -> {
                    var c = new ProjectCostRow();
                    c.projectId = r.getInt("ProjectId");
                    c.projectCode = r.getString("ProjectCode");
                    c.projectName = r.getString("ProjectName");
                    c.partnerCode = r.getString("PartnerCode");
                    c.partnerName = r.getString("PartnerName");
                    c.deptCode = r.getString("DeptCode");
                    c.status = r.getString("Status");
                    c.recognitionMethod = r.getString("RecognitionMethod");
                    c.contractAmount = r.getDecimal("ContractAmount");
                    c.startDate = r.getDateOrNull("StartDate");
                    c.endDate = r.getDateOrNull("EndDate");
                    c.actualEndDate = r.getDateOrNull("ActualEndDate");
                    c.budgetAmount = r.getDecimal("BudgetAmount");
                    c.actualCost = r.getDecimal("ActualCost");
                    c.laborCost = r.getDecimal("LaborCost");
                    c.laborHours = r.getDecimal("LaborHours");
                    c.progressRate = r.getDecimal("ProgressRate");
                    c.assessedAmount = r.getDecimal("AssessedAmount");
                    c.recognizedRevenue = r.getDecimal("RecognizedRevenue");
                    c.recognizedCost = r.getDecimal("RecognizedCost");
                    return c;
                },
                p("@Status", f.status), p("@Partner", f.partnerCode), p("@Dept", f.deptCode),
                p("@Keyword", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword.strip() + "%"));
    }

    /** 1 件分の原価と進捗。 */
    public ProjectCostRow getCost(int projectId) {
        return listCost(new ProjectFilter()).stream().filter(r -> r.projectId == projectId).findFirst().orElse(null);
    }

    /*================================================================
     * 入力チェック
     *==============================================================*/

    public List<ValidationIssue> validate(Project p, boolean isNew) {
        var issues = new ArrayList<ValidationIssue>();

        if (p.projectCode == null || p.projectCode.isBlank())
            issues.add(new ValidationIssue(true, "工事番号", "工事番号を入力してください。"));
        else if (isNew && getByCode(p.projectCode) != null)
            issues.add(new ValidationIssue(true, "工事番号", "工事番号 '" + p.projectCode + "' は既に登録されています。"));

        if (p.projectName == null || p.projectName.isBlank())
            issues.add(new ValidationIssue(true, "工事名", "工事名を入力してください。"));

        if (p.partnerCode == null || p.partnerCode.isBlank())
            issues.add(new ValidationIssue(true, "発注者", "発注者を選択してください。"));

        if (p.deptCode == null || p.deptCode.isBlank())
            issues.add(new ValidationIssue(true, "施工部門", "施工部門を選択してください。"));

        if (p.contractAmount.signum() < 0)
            issues.add(new ValidationIssue(true, "請負金額", "請負金額に負の値は入力できません。"));

        if (p.startDate != null && p.endDate != null && p.endDate.isBefore(p.startDate))
            issues.add(new ValidationIssue(true, "工期", "完成予定日は着工日以降にしてください。"));

        if (p.isJv) {
            if (p.jvMembers.isEmpty()) {
                issues.add(new ValidationIssue(false, "JV",
                        "JV ですが構成員が登録されていません。自社の出資比率だけで計算します。"));
            } else {
                var total = Dec.sum(p.jvMembers, m -> m.shareRate);
                var tolerance = new BigDecimal("0.01");
                if (total.subtract(Dec.HUNDRED).abs().compareTo(tolerance) > 0)
                    issues.add(new ValidationIssue(true, "JV", "構成員の出資比率の合計が " + Fmt.n(total, "0.##") + "% です。100% にしてください。"));

                var self = p.jvMembers.stream().filter(m -> m.isSelf).toList();
                if (self.isEmpty())
                    issues.add(new ValidationIssue(true, "JV", "自社の行を 1 つ含めてください。"));
                else if (self.size() > 1)
                    issues.add(new ValidationIssue(true, "JV", "自社の行は 1 つだけにしてください。"));
                else if (self.get(0).shareRate.subtract(p.jvShareRate).abs().compareTo(tolerance) > 0)
                    issues.add(new ValidationIssue(false, "JV",
                            "自社の出資比率 " + Fmt.n(p.jvShareRate, "0.##") + "% と構成員の行 "
                                    + Fmt.n(self.get(0).shareRate, "0.##") + "% が食い違っています。"));

                if (p.jvMembers.stream().filter(m -> m.isSponsor).count() > 1)
                    issues.add(new ValidationIssue(true, "JV", "幹事会社は 1 社だけにしてください。"));
            }
        }

        if (p.isPercentage() && p.contractAmount.signum() <= 0)
            issues.add(new ValidationIssue(false, "収益認識",
                    "工事進行基準ですが請負金額が 0 円です。収益を計上できません。"));

        return issues;
    }

    /*================================================================
     * 登録・更新
     *==============================================================*/

    public int save(User actor, Project p, boolean isNew) {
        requirePermission(actor);

        var errors = validate(p, isNew).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(errors.stream().map(e -> "[" + e.target + "] " + e.message).collect(Collectors.joining("\n")));

        return db.inTransaction(tx -> {
            var ps = new Database.Param[] {
                p("@Code", p.projectCode), p("@Name", p.projectName), p("@Kana", p.projectKana),
                p("@Partner", p.partnerCode), p("@Dept", p.deptCode), p("@Manager", p.managerUserId),
                p("@Site", p.siteAddress), p("@Amount", p.contractAmount),
                p("@ContractDate", p.contractDate), p("@Start", p.startDate),
                p("@End", p.endDate), p("@ActualEnd", p.actualEndDate),
                p("@Method", p.recognitionMethod), p("@IsJv", p.isJv), p("@JvRate", p.jvShareRate),
                p("@Sponsor", p.isSponsor), p("@Remarks", p.remarks), p("@Active", p.isActive),
                p("@User", actor.userId),
            };

            if (isNew) {
                var id = Database.scalar(tx, """
                        INSERT INTO dbo.m_project
                         (ProjectCode, ProjectName, ProjectKana, PartnerCode, DeptCode, ManagerUserId, SiteAddress,
                          ContractAmount, ContractDate, StartDate, EndDate, ActualEndDate, RecognitionMethod,
                          IsJv, JvShareRate, IsSponsor, Status, Remarks, IsActive, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.ProjectId
                        VALUES (@Code, @Name, @Kana, @Partner, @Dept, @Manager, @Site, @Amount, @ContractDate,
                                @Start, @End, @ActualEnd, @Method, @IsJv, @JvRate, @Sponsor, @Status, @Remarks,
                                @Active, @User, @User);""",
                        concat(ps, p("@Status", p.status)));

                p.projectId = Conv.toInt(id);
                AuditService.log(tx, actor, "PROJECT_CREATED", "PROJECT", String.valueOf(p.projectId),
                        p.projectCode + " " + p.projectName + " 請負 " + Fmt.n0(p.contractAmount) + "円");
            } else {
                record Cur(String status, byte[] rowVer) { }
                var cur = Database.queryFirst(tx,
                        "SELECT Status, RowVer FROM dbo.m_project WITH (UPDLOCK) WHERE ProjectId = @Id;",
                        r -> new Cur(r.getString(0), r.getBytes(1)), p("@Id", p.projectId));
                if (cur == null) throw new BusinessException("対象の工事が見つかりません。");

                if (p.rowVer != null && !Arrays.equals(cur.rowVer(), p.rowVer))
                    throw new BusinessException("他の利用者がこの工事を更新しました。画面を再表示してからやり直してください。");

                if (Codes.PjClosed.equals(cur.status()) || Codes.PjCanceled.equals(cur.status()))
                    throw new BusinessException("ステータスが「" + Codes.projectStatusName(cur.status()) + "」の工事は編集できません。");

                Database.execute(tx, """
                        UPDATE dbo.m_project
                        SET ProjectName = @Name, ProjectKana = @Kana, PartnerCode = @Partner, DeptCode = @Dept,
                            ManagerUserId = @Manager, SiteAddress = @Site, ContractAmount = @Amount,
                            ContractDate = @ContractDate, StartDate = @Start, EndDate = @End, ActualEndDate = @ActualEnd,
                            RecognitionMethod = @Method, IsJv = @IsJv, JvShareRate = @JvRate, IsSponsor = @Sponsor,
                            Remarks = @Remarks, IsActive = @Active, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE ProjectId = @Id;""",
                        concat(ps, p("@Id", p.projectId)));

                Database.execute(tx,
                        "DELETE FROM dbo.m_project_jv WHERE ProjectId = @Id;", p("@Id", p.projectId));

                AuditService.log(tx, actor, "PROJECT_UPDATED", "PROJECT", String.valueOf(p.projectId),
                        p.projectCode + " " + p.projectName);
            }

            for (var m : p.jvMembers) {
                Database.execute(tx, """
                        INSERT INTO dbo.m_project_jv (ProjectId, PartnerCode, MemberName, ShareRate, IsSelf, IsSponsor, Remarks)
                        VALUES (@Id, @Partner, @Name, @Rate, @Self, @Sponsor, @Remarks);""",
                        p("@Id", p.projectId), p("@Partner", nullIfBlank(m.partnerCode)), p("@Name", m.memberName),
                        p("@Rate", m.shareRate), p("@Self", m.isSelf), p("@Sponsor", m.isSponsor),
                        p("@Remarks", m.remarks));
            }

            return p.projectId;
        });
    }

    private static Database.Param[] concat(Database.Param[] a, Database.Param b) {
        var r = Arrays.copyOf(a, a.length + 1);
        r[a.length] = b;
        return r;
    }

    /*================================================================
     * 状態遷移
     *==============================================================*/

    /** 状態を進める (受注 → 施工中 など)。 */
    public void changeStatus(User actor, int projectId, String status, String note) {
        requirePermission(actor);

        db.inTransaction(tx -> {
            var cur = loadForUpdate(tx, projectId);

            if (cur.status.equals(status))
                throw new BusinessException("この工事は既に「" + Codes.projectStatusName(status) + "」です。");

            if (Codes.PjDone.equals(cur.status) && !Codes.PjClosed.equals(status))
                throw new BusinessException("完成した工事は「精算済」にしか進められません。");

            if (Codes.PjDone.equals(status))
                throw new BusinessException("完成にするには「完成工事振替」を実行してください。");

            Database.execute(tx, """
                    UPDATE dbo.m_project
                    SET Status = @Status,
                        StartDate = CASE WHEN @Status = N'ACTIVE' AND StartDate IS NULL THEN CAST(SYSDATETIME() AS DATE) ELSE StartDate END,
                        Remarks = CASE WHEN @Note IS NULL THEN Remarks ELSE @Note END,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE ProjectId = @Id;""",
                    p("@Id", projectId), p("@Status", status), p("@Note", nullIfBlank(note)), p("@User", actor.userId));

            AuditService.log(tx, actor, "PROJECT_STATUS_CHANGED", "PROJECT", String.valueOf(projectId),
                    cur.projectCode + " : " + Codes.projectStatusName(cur.status) + " → " + Codes.projectStatusName(status));
        });
    }

    /**
     * 完成工事振替。
     * 未成工事支出金に積み上がった原価を、完成工事原価へ振り替えて工事を完成にする。
     * 工事進行基準の工事は、既に計上した分を差し引いた残りだけを振り替える。
     */
    public int completeProject(User actor, int projectId, LocalDate completionDate, boolean postJournal) {
        requireAccounting(actor);

        return db.inTransaction(tx -> {
            var project = loadForUpdate(tx, projectId);

            if (Codes.PjDone.equals(project.status) || Codes.PjClosed.equals(project.status))
                throw new BusinessException("この工事は既に完成しています。");
            if (Codes.PjCanceled.equals(project.status))
                throw new BusinessException("中止した工事は完成にできません。");

            var wip = master.getConfig(Codes.CfgAccProjectWip, "1310");
            var cogs = master.getConfig(Codes.CfgAccProjectCogs, "5110");

            // 未成工事支出金の残高 (借方 − 貸方) を求める
            var balance = Conv.toDecimal(Database.scalar(tx, """
                    SELECT ISNULL(SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE -l.Amount END), 0)
                    FROM dbo.t_journal_line l
                    INNER JOIN dbo.t_journal j ON j.JournalId = l.JournalId
                    WHERE l.ProjectId = @Id AND l.AccountCode = @Wip AND j.Status = N'POSTED';""",
                    p("@Id", projectId), p("@Wip", wip)));

            if (balance.signum() <= 0)
                throw new BusinessException(
                        "未成工事支出金の残高がありません (現在 " + Fmt.n0(balance) + " 円)。原価を計上してから振り替えてください。");

            var journal = new Journal();
            journal.journalDate = completionDate;
            journal.journalType = Codes.JnlNormal;
            journal.description = "完成工事振替 " + project.projectCode + " " + project.projectName;
            journal.status = Codes.JnlDraft;

            var l1 = new JournalLine();
            l1.lineNo = 1;
            l1.drCr = Codes.Debit;
            l1.accountCode = cogs;
            l1.deptCode = project.deptCode;
            l1.projectId = projectId;
            l1.amount = balance;
            l1.description = "完成工事原価へ振替";
            journal.lines.add(l1);

            var l2 = new JournalLine();
            l2.lineNo = 2;
            l2.drCr = Codes.Credit;
            l2.accountCode = wip;
            l2.deptCode = project.deptCode;
            l2.projectId = projectId;
            l2.amount = balance;
            l2.description = "未成工事支出金の取崩";
            journal.lines.add(l2);
            journal.recalculate();

            var journalId = JournalService.createInternal(tx, actor, journal);
            if (postJournal) JournalService.postInternal(tx, actor, journalId);

            Database.execute(tx, """
                    UPDATE dbo.m_project
                    SET Status = @Status, ActualEndDate = @Date, TransferJournalId = @JournalId,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE ProjectId = @Id;""",
                    p("@Id", projectId), p("@Status", Codes.PjDone), p("@Date", completionDate),
                    p("@JournalId", journalId), p("@User", actor.userId));

            AuditService.log(tx, actor, "PROJECT_COMPLETED", "PROJECT", String.valueOf(projectId),
                    project.projectCode + " 完成工事振替 " + Fmt.n0(balance) + "円");

            return journalId;
        });
    }

    /** 完成工事振替を取り消す (赤伝を起こして施工中に戻す)。 */
    public void cancelCompletion(User actor, int projectId, String reason) {
        requireAccounting(actor);
        if (reason == null || reason.isBlank())
            throw new BusinessException("取り消す理由を入力してください。");

        db.inTransaction(tx -> {
            var project = loadForUpdate(tx, projectId);

            if (!Codes.PjDone.equals(project.status))
                throw new BusinessException("完成していない工事は取り消せません。");

            if (project.transferJournalId != null) {
                JournalService.reverseInternal(tx, actor, project.transferJournalId, LocalDate.now(),
                        "完成工事振替の取消 : " + reason.strip());
            }

            Database.execute(tx, """
                    UPDATE dbo.m_project
                    SET Status = @Status, ActualEndDate = NULL, TransferJournalId = NULL,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE ProjectId = @Id;""",
                    p("@Id", projectId), p("@Status", Codes.PjActive), p("@User", actor.userId));

            AuditService.log(tx, actor, "PROJECT_COMPLETION_CANCELED", "PROJECT", String.valueOf(projectId),
                    project.projectCode + " : " + reason.strip());
        });
    }

    public void delete(User actor, int projectId) {
        requirePermission(actor);

        db.inTransaction(tx -> {
            var project = loadForUpdate(tx, projectId);

            var used = Conv.toInt(Database.scalar(tx, """
                    SELECT (SELECT COUNT(*) FROM dbo.t_journal_line WHERE ProjectId = @Id)
                         + (SELECT COUNT(*) FROM dbo.t_purchase_order WHERE ProjectId = @Id)
                         + (SELECT COUNT(*) FROM dbo.t_invoice WHERE ProjectId = @Id)
                         + (SELECT COUNT(*) FROM dbo.t_project_labor WHERE ProjectId = @Id);""", p("@Id", projectId)));

            if (used > 0)
                throw new BusinessException(
                        "この工事は取引 " + used + " 件で使われているため削除できません。使わない場合は「無効」にしてください。");

            Database.execute(tx, "DELETE FROM dbo.m_project WHERE ProjectId = @Id;", p("@Id", projectId));
            AuditService.log(tx, actor, "PROJECT_DELETED", "PROJECT", String.valueOf(projectId), project.projectCode);
        });
    }

    /** 新規登録用の工事 (既定値入り)。 */
    public Project createNew(User actor) {
        var p = new Project();
        p.deptCode = actor.deptCode;
        p.managerUserId = actor.userId;
        p.contractDate = LocalDate.now();
        p.startDate = LocalDate.now();
        p.endDate = LocalDate.now().plusMonths(3);
        p.recognitionMethod = Codes.RecogCompleted;
        p.status = Codes.PjPlanned;
        p.jvShareRate = new BigDecimal("100");
        p.isSponsor = true;
        return p;
    }

    /*================================================================
     * 補助
     *==============================================================*/

    private static Project loadForUpdate(DbTx tx, int projectId) {
        var project = Database.queryFirst(tx, """
                SELECT ProjectId, ProjectCode, ProjectName, DeptCode, Status, ContractAmount, TransferJournalId
                FROM dbo.m_project WITH (UPDLOCK) WHERE ProjectId = @Id;""",
                r -> {
                    var p = new Project();
                    p.projectId = r.getInt(0);
                    p.projectCode = r.getString(1);
                    p.projectName = r.getString(2);
                    p.deptCode = r.getString(3);
                    p.status = r.getString(4);
                    p.contractAmount = r.getDecimal(5);
                    p.transferJournalId = r.isDBNull(6) ? null : r.getInt(6);
                    return p;
                }, p("@Id", projectId));
        if (project == null) throw new BusinessException("対象の工事が見つかりません。");
        return project;
    }

    private static Object nullIfBlank(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static void requirePermission(User actor) {
        if (!actor.isAccountingStaff() && !(Codes.RoleManager.equals(actor.roleCode) || Codes.RoleExecutive.equals(actor.roleCode)))
            throw new BusinessException("工事マスタを更新できるのは、部門長・役員・経理・システム管理者だけです。");
    }

    private static void requireAccounting(User actor) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("この操作は経理・システム管理者だけが実行できます。");
    }
}
