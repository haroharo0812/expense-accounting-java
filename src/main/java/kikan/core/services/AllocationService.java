package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.Allocation;
import kikan.core.models.AllocationLine;
import kikan.core.models.AllocationRule;
import kikan.core.models.Codes;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

import static kikan.core.data.Database.p;

/**
 * 配賦。現場共通費や間接労務費など、特定の工事に直課できない費用を
 * 一定の基準で各工事へ配る。
 *
 *   配賦元の科目の当月発生額 × (工事の基準値 ÷ 基準値の合計) = その工事への配賦額
 *
 * 端数は最も基準値の大きい工事に寄せ、配賦額の合計が発生額と必ず一致するようにする。
 */
public final class AllocationService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    public AllocationService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /*================================================================
     * 配賦基準
     *==============================================================*/

    private static AllocationRule mapRule(Row r) throws SQLException {
        var x = new AllocationRule();
        x.ruleCode = r.getString("RuleCode");
        x.ruleName = r.getString("RuleName");
        x.sourceAccount = r.getString("SourceAccount");
        x.sourceAccountName = r.getStringOrNull("SourceAccountName");
        x.targetAccount = r.getString("TargetAccount");
        x.targetAccountName = r.getStringOrNull("TargetAccountName");
        x.basisType = r.getString("BasisType");
        x.targetStatus = r.getStringOrNull("TargetStatus");
        x.description = r.getStringOrNull("Description");
        x.displayOrder = r.getInt("DisplayOrder");
        x.isActive = r.getBool("IsActive");
        return x;
    }

    public List<AllocationRule> listRules() {
        return listRules(true);
    }

    public List<AllocationRule> listRules(boolean activeOnly) {
        return db.query("""
                SELECT r.RuleCode, r.RuleName, r.SourceAccount, sa.AccountName AS SourceAccountName,
                       r.TargetAccount, ta.AccountName AS TargetAccountName, r.BasisType, r.TargetStatus,
                       r.Description, r.DisplayOrder, r.IsActive
                FROM dbo.m_allocation_rule r
                INNER JOIN dbo.m_account sa ON sa.AccountCode = r.SourceAccount
                INNER JOIN dbo.m_account ta ON ta.AccountCode = r.TargetAccount
                WHERE (@ActiveOnly = 0 OR r.IsActive = 1)
                ORDER BY r.DisplayOrder, r.RuleCode;""", AllocationService::mapRule, p("@ActiveOnly", activeOnly));
    }

    public AllocationRule getRule(String ruleCode) {
        return listRules(false).stream()
                .filter(r -> r.ruleCode != null && r.ruleCode.equalsIgnoreCase(ruleCode))
                .findFirst().orElse(null);
    }

    /*================================================================
     * 配賦の計算
     *==============================================================*/

    /** 工事別の基準値 (C# のタプル (ProjectId, Code, Name, Basis))。 */
    private record Basis(int projectId, String code, String name, BigDecimal basis) { }

    /**
     * 指定した年月の配賦を計算する (登録はしない)。
     * 配賦元の発生額と、対象工事ごとの基準値・配賦額を返す。
     */
    public Allocation calculate(String ruleCode, String periodYm) {
        var rule = getRule(ruleCode);
        if (rule == null) throw new BusinessException("配賦基準 '" + ruleCode + "' が見つかりません。");

        var range = monthRange(periodYm);
        var from = range[0];
        var to = range[1];

        // 配賦元 : その月に発生した共通費 (工事が付いていないもの)
        var source = db.queryFirst("""
                SELECT ISNULL(SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE -l.Amount END), 0)
                FROM dbo.t_journal_line l
                INNER JOIN dbo.t_journal j ON j.JournalId = l.JournalId
                WHERE l.AccountCode = @Account AND l.ProjectId IS NULL
                  AND j.Status = N'POSTED' AND j.JournalDate BETWEEN @From AND @To;""",
                r -> r.getDecimal(0),
                p("@Account", rule.sourceAccount), p("@From", from), p("@To", to));
        if (source == null) source = BigDecimal.ZERO;

        var result = new Allocation();
        result.ruleCode = rule.ruleCode;
        result.ruleName = rule.ruleName;
        result.periodYm = periodYm;
        result.sourceAmount = source;
        result.status = Codes.AllocDraft;

        var targets = loadBasis(rule, from, to);
        result.projectCount = targets.size();

        if (source.signum() <= 0 || targets.isEmpty()) return result;

        var totalBasis = Dec.sum(targets, Basis::basis);

        // 基準値がすべて 0 のときは均等に配る
        if (totalBasis.signum() <= 0) {
            totalBasis = BigDecimal.valueOf(targets.size());
            targets = targets.stream().map(t -> new Basis(t.projectId(), t.code(), t.name(), BigDecimal.ONE)).toList();
        }

        var assigned = BigDecimal.ZERO;
        for (var t : targets) {
            var ratio = Dec.div(t.basis(), totalBasis);
            var amount = Dec.roundHalfUp(source.multiply(ratio), 0);

            var line = new AllocationLine();
            line.projectId = t.projectId();
            line.projectCode = t.code();
            line.projectName = t.name();
            line.basisValue = t.basis();
            line.ratio = ratio;
            line.amount = amount;
            result.lines.add(line);
            assigned = assigned.add(amount);
        }

        // 端数は基準値が最大の工事に寄せて、合計を発生額に一致させる
        var diff = source.subtract(assigned);
        if (diff.signum() != 0 && !result.lines.isEmpty()) {
            var target = result.lines.stream()
                    .sorted(Comparator.comparing((AllocationLine l) -> l.basisValue).reversed()
                            .thenComparingInt(l -> l.projectId))
                    .findFirst().orElseThrow();
            target.amount = target.amount.add(diff);
        }

        return result;
    }

    /** 配賦基準ごとの、工事別の基準値。 */
    private List<Basis> loadBasis(AllocationRule rule, LocalDate from, LocalDate to) {
        var status = rule.targetStatus == null || rule.targetStatus.isBlank() ? Codes.PjActive : rule.targetStatus;
        Database.RowMapper<Basis> map = r -> new Basis(r.getInt(0), r.getString(1), r.getString(2), r.getDecimal(3));

        return switch (rule.basisType) {
            case Codes.BasisLabor -> db.query("""
                    SELECT p.ProjectId, p.ProjectCode, p.ProjectName, ISNULL(SUM(l.Hours), 0) AS Basis
                    FROM dbo.m_project p
                    LEFT JOIN dbo.t_project_labor l ON l.ProjectId = p.ProjectId AND l.WorkDate BETWEEN @From AND @To
                    WHERE p.Status = @Status AND p.IsActive = 1
                    GROUP BY p.ProjectId, p.ProjectCode, p.ProjectName
                    ORDER BY p.ProjectCode;""",
                    map, p("@From", from), p("@To", to), p("@Status", status));

            case Codes.BasisBudget -> db.query("""
                    SELECT p.ProjectId, p.ProjectCode, p.ProjectName, ISNULL(b.NetAmount, 0) AS Basis
                    FROM dbo.m_project p
                    LEFT JOIN dbo.t_project_budget b ON b.ProjectId = p.ProjectId AND b.IsCurrent = 1
                    WHERE p.Status = @Status AND p.IsActive = 1
                    ORDER BY p.ProjectCode;""",
                    map, p("@Status", status));

            case Codes.BasisEqual -> db.query("""
                    SELECT p.ProjectId, p.ProjectCode, p.ProjectName, CAST(1 AS DECIMAL(18,2)) AS Basis
                    FROM dbo.m_project p
                    WHERE p.Status = @Status AND p.IsActive = 1
                    ORDER BY p.ProjectCode;""",
                    map, p("@Status", status));

            // 既定 : 直接原価の比
            case null, default -> db.query("""
                    SELECT p.ProjectId, p.ProjectCode, p.ProjectName,
                           ISNULL(SUM(CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE -l.Amount END), 0) AS Basis
                    FROM dbo.m_project p
                    LEFT JOIN dbo.t_journal_line l ON l.ProjectId = p.ProjectId
                    LEFT JOIN dbo.t_journal j ON j.JournalId = l.JournalId AND j.Status = N'POSTED'
                        AND j.JournalDate BETWEEN @From AND @To
                    LEFT JOIN dbo.m_account a ON a.AccountCode = l.AccountCode AND a.IsProjectCost = 1
                    WHERE p.Status = @Status AND p.IsActive = 1
                    GROUP BY p.ProjectId, p.ProjectCode, p.ProjectName
                    ORDER BY p.ProjectCode;""",
                    map, p("@From", from), p("@To", to), p("@Status", status));
        };
    }

    /*================================================================
     * 配賦の実行
     *==============================================================*/

    /**
     * 配賦を確定して仕訳を起こす。
     *   借) 未成工事支出金 (工事別) / 貸) 配賦元の共通費
     */
    public int execute(User actor, Allocation allocation, LocalDate journalDate, boolean postJournal) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("配賦の実行は経理・システム管理者だけが実行できます。");

        if (allocation.lines.isEmpty())
            throw new BusinessException("配賦先の工事がありません。");
        if (allocation.sourceAmount.signum() <= 0)
            throw new BusinessException("配賦する金額がありません。");

        var rule = getRule(allocation.ruleCode);
        if (rule == null) throw new BusinessException("配賦基準 '" + allocation.ruleCode + "' が見つかりません。");

        return db.inTransaction(tx -> {
            var duplicated = Database.scalar(tx, """
                    SELECT 1 FROM dbo.t_allocation WHERE RuleCode = @Rule AND PeriodYm = @Period AND Status <> @Canceled;""",
                    p("@Rule", allocation.ruleCode), p("@Period", allocation.periodYm),
                    p("@Canceled", Codes.AllocCanceled));

            if (duplicated != null)
                throw new BusinessException(
                        allocation.periodText() + " の「" + rule.ruleName + "」は既に配賦済みです。取り消してからやり直してください。");

            var journal = new Journal();
            journal.journalDate = journalDate;
            journal.journalType = Codes.JnlTransfer;
            journal.description = "配賦 " + rule.ruleName + " (" + allocation.periodText() + ")";
            journal.status = Codes.JnlDraft;

            var no = 1;
            for (var line : allocation.lines.stream().filter(l -> l.amount.signum() != 0).toList()) {
                var dept = Database.queryFirst(tx,
                        "SELECT DeptCode FROM dbo.m_project WHERE ProjectId = @Id;",
                        r -> r.getString(0), p("@Id", line.projectId));
                if (dept == null) dept = Codes.DeptCommon;

                var jl = new JournalLine();
                jl.lineNo = no++;
                jl.drCr = Codes.Debit;
                jl.accountCode = rule.targetAccount;
                jl.deptCode = dept;
                jl.projectId = line.projectId;
                jl.amount = line.amount;
                jl.description = line.projectCode + " へ配賦 (" + Fmt.n(line.ratioPercent(), "0.##") + "%)";
                journal.lines.add(jl);
            }

            var credit = new JournalLine();
            credit.lineNo = no;
            credit.drCr = Codes.Credit;
            credit.accountCode = rule.sourceAccount;
            credit.deptCode = Codes.DeptCommon;
            credit.amount = allocation.sourceAmount;
            credit.description = rule.ruleName;
            journal.lines.add(credit);

            journal.recalculate();

            var journalId = JournalService.createInternal(tx, actor, journal);
            if (postJournal) JournalService.postInternal(tx, actor, journalId);

            // C# 版の不具合を修正: t_allocation には (RuleCode, PeriodYm) の一意制約 UQ_t_allocation があるため、
            // 取り消した月に同じ配賦基準で再実行すると INSERT が一意制約違反で失敗していた。
            // スキーマは変えずに、取り消し済みの行があればその行を新しい内容で使い直す
            // (取り消した仕訳と赤伝は t_journal に残り、監査ログにも記録する)。
            var canceledId = Database.queryFirst(tx, """
                    SELECT AllocationId FROM dbo.t_allocation WITH (UPDLOCK)
                    WHERE RuleCode = @Rule AND PeriodYm = @Period AND Status = @Canceled;""",
                    r -> r.getInt(0),
                    p("@Rule", allocation.ruleCode), p("@Period", allocation.periodYm),
                    p("@Canceled", Codes.AllocCanceled));

            Object id;
            if (canceledId != null) {
                Database.execute(tx, "DELETE FROM dbo.t_allocation_line WHERE AllocationId = @Id;", p("@Id", canceledId));
                Database.execute(tx, """
                        UPDATE dbo.t_allocation
                        SET SourceAmount = @Amount, ProjectCount = @Count, JournalId = @Journal, Status = @Status,
                            CreatedAt = SYSDATETIME(), CreatedByUserId = @User
                        WHERE AllocationId = @Id;""",
                        p("@Id", canceledId), p("@Amount", allocation.sourceAmount), p("@Count", allocation.lines.size()),
                        p("@Journal", journalId), p("@Status", Codes.AllocPosted), p("@User", actor.userId));
                AuditService.log(tx, actor, "ALLOCATION_REEXECUTED", "ALLOCATION", String.valueOf(canceledId),
                        rule.ruleName + " " + allocation.periodText() + " : 取消済みの配賦を使い直して再実行");
                id = canceledId;
            } else {
                id = Database.scalar(tx, """
                        INSERT INTO dbo.t_allocation (RuleCode, PeriodYm, SourceAmount, ProjectCount, JournalId, Status, CreatedByUserId)
                        OUTPUT INSERTED.AllocationId
                        VALUES (@Rule, @Period, @Amount, @Count, @Journal, @Status, @User);""",
                        p("@Rule", allocation.ruleCode), p("@Period", allocation.periodYm),
                        p("@Amount", allocation.sourceAmount), p("@Count", allocation.lines.size()),
                        p("@Journal", journalId), p("@Status", Codes.AllocPosted), p("@User", actor.userId));
            }

            allocation.allocationId = Conv.toInt(id);
            allocation.journalId = journalId;
            allocation.status = Codes.AllocPosted;

            for (var line : allocation.lines) {
                Database.execute(tx, """
                        INSERT INTO dbo.t_allocation_line (AllocationId, ProjectId, BasisValue, Ratio, Amount)
                        VALUES (@Id, @Project, @Basis, @Ratio, @Amount);""",
                        p("@Id", allocation.allocationId), p("@Project", line.projectId),
                        p("@Basis", line.basisValue), p("@Ratio", line.ratio), p("@Amount", line.amount));
            }

            AuditService.log(tx, actor, "ALLOCATION_EXECUTED", "ALLOCATION",
                    String.valueOf(allocation.allocationId),
                    rule.ruleName + " " + allocation.periodText() + " " + Fmt.n0(allocation.sourceAmount) + "円 → "
                            + allocation.lines.size() + "件");

            return allocation.allocationId;
        });
    }

    /** 配賦を取り消す (赤伝を起こす)。 */
    public void cancel(User actor, int allocationId, String reason) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("配賦の取消は経理・システム管理者だけが実行できます。");
        if (reason == null || reason.isBlank())
            throw new BusinessException("取り消す理由を入力してください。");

        db.inTransaction(tx -> {
            record A(String rule, String period, String status, Integer journalId) { }
            var a = Database.queryFirst(tx,
                    "SELECT RuleCode, PeriodYm, Status, JournalId FROM dbo.t_allocation WITH (UPDLOCK) WHERE AllocationId = @Id;",
                    r -> new A(r.getString(0), r.getString(1), r.getString(2), r.isDBNull(3) ? null : r.getInt(3)),
                    p("@Id", allocationId));
            if (a == null) throw new BusinessException("対象の配賦が見つかりません。");

            if (Codes.AllocCanceled.equals(a.status()))
                throw new BusinessException("この配賦は既に取り消されています。");

            if (a.journalId() != null) {
                JournalService.reverseInternal(tx, actor, a.journalId(), LocalDate.now(),
                        "配賦の取消 : " + reason.strip());
            }

            Database.execute(tx,
                    "UPDATE dbo.t_allocation SET Status = @Status WHERE AllocationId = @Id;",
                    p("@Id", allocationId), p("@Status", Codes.AllocCanceled));

            AuditService.log(tx, actor, "ALLOCATION_CANCELED", "ALLOCATION", String.valueOf(allocationId),
                    a.rule() + " " + a.period() + " : " + reason.strip());
        });
    }

    /** 配賦の実行履歴。 */
    public List<Allocation> listHistory(String periodYm) {
        return db.query("""
                SELECT a.AllocationId, a.RuleCode, r.RuleName, a.PeriodYm, a.SourceAmount, a.ProjectCount,
                       a.JournalId, j.JournalNo, a.Status, a.CreatedAt, a.CreatedByUserId
                FROM dbo.t_allocation a
                INNER JOIN dbo.m_allocation_rule r ON r.RuleCode = a.RuleCode
                LEFT JOIN dbo.t_journal j ON j.JournalId = a.JournalId
                WHERE (@Period IS NULL OR a.PeriodYm = @Period)
                ORDER BY a.PeriodYm DESC, r.DisplayOrder;""",
                r -> {
                    var a = new Allocation();
                    a.allocationId = r.getInt("AllocationId");
                    a.ruleCode = r.getString("RuleCode");
                    a.ruleName = r.getStringOrNull("RuleName");
                    a.periodYm = r.getString("PeriodYm");
                    a.sourceAmount = r.getDecimal("SourceAmount");
                    a.projectCount = r.getInt("ProjectCount");
                    a.journalId = r.getIntOrNull("JournalId");
                    a.journalNo = r.getStringOrNull("JournalNo");
                    a.status = r.getString("Status");
                    a.createdAt = r.getDateTime("CreatedAt");
                    a.createdByUserId = r.getInt("CreatedByUserId");
                    return a;
                }, p("@Period", periodYm));
    }

    public List<AllocationLine> listLines(int allocationId) {
        return db.query("""
                SELECT l.AllocationLineId, l.AllocationId, l.ProjectId, p.ProjectCode, p.ProjectName,
                       l.BasisValue, l.Ratio, l.Amount
                FROM dbo.t_allocation_line l
                INNER JOIN dbo.m_project p ON p.ProjectId = l.ProjectId
                WHERE l.AllocationId = @Id
                ORDER BY l.Amount DESC;""",
                r -> {
                    var l = new AllocationLine();
                    l.allocationLineId = r.getInt("AllocationLineId");
                    l.allocationId = r.getInt("AllocationId");
                    l.projectId = r.getInt("ProjectId");
                    l.projectCode = r.getStringOrNull("ProjectCode");
                    l.projectName = r.getStringOrNull("ProjectName");
                    l.basisValue = r.getDecimal("BasisValue");
                    l.ratio = r.getDecimal("Ratio");
                    l.amount = r.getDecimal("Amount");
                    return l;
                }, p("@Id", allocationId));
    }

    /** 年月 (yyyyMM) の初日と末日。 */
    private static LocalDate[] monthRange(String periodYm) {
        int year;
        int month;
        try {
            if (periodYm == null || periodYm.length() != 6) throw new NumberFormatException();
            year = Integer.parseInt(periodYm.substring(0, 4));
            month = Integer.parseInt(periodYm.substring(4));
        } catch (NumberFormatException ex) {
            throw new BusinessException("年月の指定が正しくありません : " + periodYm);
        }

        try {
            var from = LocalDate.of(year, month, 1);
            return new LocalDate[] {from, from.plusMonths(1).minusDays(1)};
        } catch (java.time.DateTimeException ex) {
            // C# の new DateTime(...) は ArgumentOutOfRangeException
            throw new IllegalArgumentException(ex.getMessage(), ex);
        }
    }
}
