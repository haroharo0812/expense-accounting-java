package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.ProjectBudget;
import kikan.core.models.ProjectBudgetLine;
import kikan.core.models.ProjectProgress;
import kikan.core.models.ProjectRevenue;
import kikan.core.models.TaxClass;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;

/**
 * 実行予算・出来高査定・工事進行基準の収益計上。
 *
 * 実行予算は版で管理し、確定した版が 1 つだけ「有効」になる。
 * 出来高査定は月次で累計の進捗率を確定し、工事進行基準の工事では
 * その進捗率に応じて期ごとの収益と原価を計上する。
 */
public final class ProjectBudgetService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    public ProjectBudgetService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /*================================================================
     * 実行予算
     *==============================================================*/

    private static final String BudgetSelect = """

            SELECT b.BudgetId, b.ProjectId, p.ProjectCode, p.ProjectName, b.Version, b.Title, b.BudgetDate,
                   b.TotalAmount, b.NetAmount, b.Status, b.IsCurrent, b.FixedAt, b.FixedByUserId,
                   fu.UserName AS FixedByName, b.Remarks,
                   b.CreatedAt, b.CreatedByUserId, b.UpdatedAt, b.UpdatedByUserId, b.RowVer
            FROM dbo.t_project_budget b
            INNER JOIN dbo.m_project p ON p.ProjectId = b.ProjectId
            LEFT JOIN dbo.m_user fu ON fu.UserId = b.FixedByUserId""";

    private static ProjectBudget mapBudget(Row r) throws SQLException {
        var b = new ProjectBudget();
        b.budgetId = r.getInt("BudgetId");
        b.projectId = r.getInt("ProjectId");
        b.projectCode = r.getStringOrNull("ProjectCode");
        b.projectName = r.getStringOrNull("ProjectName");
        b.version = r.getInt("Version");
        b.title = r.getString("Title");
        b.budgetDate = r.getDate("BudgetDate");
        b.totalAmount = r.getDecimal("TotalAmount");
        b.netAmount = r.getDecimal("NetAmount");
        b.status = r.getString("Status");
        b.isCurrent = r.getBool("IsCurrent");
        b.fixedAt = r.getDateTimeOrNull("FixedAt");
        b.fixedByUserId = r.getIntOrNull("FixedByUserId");
        b.fixedByName = r.getStringOrNull("FixedByName");
        b.remarks = r.getStringOrNull("Remarks");
        b.createdAt = r.getDateTime("CreatedAt");
        b.createdByUserId = r.getInt("CreatedByUserId");
        b.updatedAt = r.getDateTime("UpdatedAt");
        b.updatedByUserId = r.getInt("UpdatedByUserId");
        b.rowVer = r.getBytes("RowVer");
        return b;
    }

    private static ProjectBudgetLine mapBudgetLine(Row r) throws SQLException {
        var l = new ProjectBudgetLine();
        l.budgetLineId = r.getInt("BudgetLineId");
        l.budgetId = r.getInt("BudgetId");
        l.lineNo = r.getInt("LineNo");
        l.costCategory = r.getString("CostCategory");
        l.itemName = r.getString("ItemName");
        l.spec = r.getStringOrNull("Spec");
        l.quantity = r.getDecimal("Quantity");
        l.unitName = r.getStringOrNull("UnitName");
        l.unitPrice = r.getDecimal("UnitPrice");
        l.amount = r.getDecimal("Amount");
        l.remarks = r.getStringOrNull("Remarks");
        return l;
    }

    public List<ProjectBudget> listBudgets(int projectId) {
        return db.query(BudgetSelect + " WHERE b.ProjectId = @Id ORDER BY b.Version DESC;",
                ProjectBudgetService::mapBudget, p("@Id", projectId));
    }

    public ProjectBudget getBudget(int budgetId) {
        return getBudget(budgetId, true);
    }

    public ProjectBudget getBudget(int budgetId, boolean withLines) {
        var b = db.queryFirst(BudgetSelect + " WHERE b.BudgetId = @Id;", ProjectBudgetService::mapBudget, p("@Id", budgetId));
        if (b == null) return null;
        if (withLines) b.lines = listBudgetLines(budgetId);
        return b;
    }

    /** 有効な (確定した最新の) 実行予算。 */
    public ProjectBudget getCurrentBudget(int projectId) {
        return getCurrentBudget(projectId, true);
    }

    public ProjectBudget getCurrentBudget(int projectId, boolean withLines) {
        var b = db.queryFirst(BudgetSelect + " WHERE b.ProjectId = @Id AND b.IsCurrent = 1;",
                ProjectBudgetService::mapBudget, p("@Id", projectId));
        if (b == null) return null;
        if (withLines) b.lines = listBudgetLines(b.budgetId);
        return b;
    }

    public List<ProjectBudgetLine> listBudgetLines(int budgetId) {
        return db.query("""
                SELECT BudgetLineId, BudgetId, [LineNo], CostCategory, ItemName, Spec, Quantity,
                       UnitName, UnitPrice, Amount, Remarks
                FROM dbo.t_project_budget_line WHERE BudgetId = @Id ORDER BY [LineNo];""",
                ProjectBudgetService::mapBudgetLine, p("@Id", budgetId));
    }

    /** 税区分を大文字小文字を区別せずに引けるようにする (C# の ToDictionary(..., OrdinalIgnoreCase))。 */
    private Map<String, TaxClass> taxMap() {
        var taxes = new TreeMap<String, TaxClass>(String.CASE_INSENSITIVE_ORDER);
        for (var t : master.listTaxClasses(false)) {
            if (taxes.containsKey(t.taxCode)) throw new IllegalArgumentException("同じキーの項目が既に追加されています: " + t.taxCode);
            taxes.put(t.taxCode, t);
        }
        return taxes;
    }

    /** 明細から合計を計算し直す。 */
    public void recalculate(ProjectBudget b) {
        var no = 1;
        for (var l : b.lines) {
            l.lineNo = no++;
            l.amount = Dec.roundHalfUp(l.quantity.multiply(l.unitPrice), 0);
        }

        b.totalAmount = Dec.sum(b.lines, l -> l.amount);

        // 実行予算は税込で入力し、原価の比較用に税抜も持つ
        var taxes = taxMap();
        var mode = TaxCalculator.parseRounding(master.getConfig(Codes.CfgTaxRounding, "FLOOR"));
        var purchaseTax = master.getConfig(Codes.CfgProductPurchaseTax, "T10");

        var tax = taxes.get(purchaseTax);
        if (tax != null) {
            var r = TaxCalculator.calculate(b.totalAmount, tax, true, BigDecimal.ONE, mode);
            b.netAmount = r.netAmount();
        } else {
            b.netAmount = b.totalAmount;
        }
    }

    public List<ValidationIssue> validateBudget(ProjectBudget b) {
        var issues = new ArrayList<ValidationIssue>();

        if (b.title == null || b.title.isBlank())
            issues.add(new ValidationIssue(true, "件名", "予算の件名を入力してください。"));

        if (b.lines.isEmpty())
            issues.add(new ValidationIssue(true, "明細", "予算明細を1件以上入力してください。"));

        for (var l : b.lines) {
            if (l.itemName == null || l.itemName.isBlank())
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "名称を入力してください。"));
            if (l.quantity.signum() <= 0)
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "数量は 0 より大きい値にしてください。"));
            if (l.unitPrice.signum() < 0)
                issues.add(new ValidationIssue(true, "明細" + l.lineNo, "単価に負の値は入力できません。"));
        }

        var contract = db.queryFirst("SELECT ContractAmount FROM dbo.m_project WHERE ProjectId = @Id;",
                r -> r.getDecimal(0), p("@Id", b.projectId));

        if (contract != null && contract.signum() > 0 && b.totalAmount.compareTo(contract) > 0) {
            issues.add(new ValidationIssue(false, "予算",
                    "実行予算 " + Fmt.n0(b.totalAmount) + " 円が請負金額 " + Fmt.n0(contract) + " 円を上回っています (赤字の見込み)。"));
        }

        return issues;
    }

    public int saveBudget(User actor, ProjectBudget b) {
        recalculate(b);

        var errors = validateBudget(b).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(errors.stream().map(e -> "[" + e.target + "] " + e.message).collect(Collectors.joining("\n")));

        return db.inTransaction(tx -> {
            if (b.budgetId == 0) {
                // 版番号は既存の最大 + 1
                var next = Conv.toInt(Database.scalar(tx,
                        "SELECT ISNULL(MAX(Version), 0) + 1 FROM dbo.t_project_budget WHERE ProjectId = @Id;",
                        p("@Id", b.projectId)));
                b.version = next;

                var id = Database.scalar(tx, """
                        INSERT INTO dbo.t_project_budget
                         (ProjectId, Version, Title, BudgetDate, TotalAmount, NetAmount, Status, IsCurrent,
                          Remarks, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.BudgetId
                        VALUES (@Project, @Version, @Title, @Date, @Total, @Net, @Status, 0, @Remarks, @User, @User);""",
                        p("@Project", b.projectId), p("@Version", b.version), p("@Title", b.title),
                        p("@Date", b.budgetDate), p("@Total", b.totalAmount), p("@Net", b.netAmount),
                        p("@Status", Codes.BudgetDraft), p("@Remarks", b.remarks), p("@User", actor.userId));

                b.budgetId = Conv.toInt(id);
                AuditService.log(tx, actor, "BUDGET_CREATED", "BUDGET", String.valueOf(b.budgetId),
                        "第" + b.version + "版 " + b.title + " " + Fmt.n0(b.totalAmount) + "円");
            } else {
                record Cur(String status, byte[] rowVer) { }
                var cur = Database.queryFirst(tx,
                        "SELECT Status, RowVer FROM dbo.t_project_budget WITH (UPDLOCK) WHERE BudgetId = @Id;",
                        r -> new Cur(r.getString(0), r.getBytes(1)), p("@Id", b.budgetId));
                if (cur == null) throw new BusinessException("対象の実行予算が見つかりません。");

                if (Codes.BudgetFixed.equals(cur.status()))
                    throw new BusinessException("確定した実行予算は編集できません。新しい版を作成してください。");

                if (b.rowVer != null && !Arrays.equals(cur.rowVer(), b.rowVer))
                    throw new BusinessException("他の利用者がこの予算を更新しました。画面を再表示してからやり直してください。");

                Database.execute(tx, """
                        UPDATE dbo.t_project_budget
                        SET Title = @Title, BudgetDate = @Date, TotalAmount = @Total, NetAmount = @Net,
                            Remarks = @Remarks, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE BudgetId = @Id;""",
                        p("@Id", b.budgetId), p("@Title", b.title), p("@Date", b.budgetDate),
                        p("@Total", b.totalAmount), p("@Net", b.netAmount), p("@Remarks", b.remarks),
                        p("@User", actor.userId));

                Database.execute(tx,
                        "DELETE FROM dbo.t_project_budget_line WHERE BudgetId = @Id;", p("@Id", b.budgetId));

                AuditService.log(tx, actor, "BUDGET_UPDATED", "BUDGET", String.valueOf(b.budgetId), b.title);
            }

            for (var l : b.lines) {
                Database.execute(tx, """
                        INSERT INTO dbo.t_project_budget_line
                         (BudgetId, [LineNo], CostCategory, ItemName, Spec, Quantity, UnitName, UnitPrice, Amount, Remarks)
                        VALUES (@Id, @No, @Cat, @Item, @Spec, @Qty, @Unit, @Price, @Amount, @Remarks);""",
                        p("@Id", b.budgetId), p("@No", l.lineNo), p("@Cat", l.costCategory),
                        p("@Item", l.itemName), p("@Spec", l.spec), p("@Qty", l.quantity),
                        p("@Unit", l.unitName), p("@Price", l.unitPrice), p("@Amount", l.amount),
                        p("@Remarks", l.remarks));
            }

            return b.budgetId;
        });
    }

    /** 実行予算を確定し、有効な版にする。前の有効版は自動的に外れる。 */
    public void fixBudget(User actor, int budgetId) {
        db.inTransaction(tx -> {
            record B(int projectId, int version, String title, String status) { }
            var b = Database.queryFirst(tx,
                    "SELECT ProjectId, Version, Title, Status FROM dbo.t_project_budget WITH (UPDLOCK) WHERE BudgetId = @Id;",
                    r -> new B(r.getInt(0), r.getInt(1), r.getString(2), r.getString(3)),
                    p("@Id", budgetId));
            if (b == null) throw new BusinessException("対象の実行予算が見つかりません。");

            if (Codes.BudgetFixed.equals(b.status()))
                throw new BusinessException("この実行予算は既に確定しています。");

            var lines = Conv.toInt(Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_project_budget_line WHERE BudgetId = @Id;", p("@Id", budgetId)));
            if (lines == 0)
                throw new BusinessException("明細のない実行予算は確定できません。");

            // 有効な版は 1 つだけ
            Database.execute(tx,
                    "UPDATE dbo.t_project_budget SET IsCurrent = 0 WHERE ProjectId = @P AND IsCurrent = 1;",
                    p("@P", b.projectId()));

            Database.execute(tx, """
                    UPDATE dbo.t_project_budget
                    SET Status = @Status, IsCurrent = 1, FixedAt = SYSDATETIME(), FixedByUserId = @User,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE BudgetId = @Id;""",
                    p("@Id", budgetId), p("@Status", Codes.BudgetFixed), p("@User", actor.userId));

            AuditService.log(tx, actor, "BUDGET_FIXED", "BUDGET", String.valueOf(budgetId),
                    "第" + b.version() + "版 " + b.title() + " を有効化");
        });
    }

    public void deleteBudget(User actor, int budgetId) {
        db.inTransaction(tx -> {
            var status = Database.queryFirst(tx,
                    "SELECT Status FROM dbo.t_project_budget WITH (UPDLOCK) WHERE BudgetId = @Id;",
                    r -> r.getString(0), p("@Id", budgetId));
            if (status == null) throw new BusinessException("対象の実行予算が見つかりません。");

            if (Codes.BudgetFixed.equals(status))
                throw new BusinessException("確定した実行予算は削除できません。");

            Database.execute(tx, "DELETE FROM dbo.t_project_budget WHERE BudgetId = @Id;", p("@Id", budgetId));
            AuditService.log(tx, actor, "BUDGET_DELETED", "BUDGET", String.valueOf(budgetId), null);
        });
    }

    /** 新しい版を、直前の版の内容を引き継いで作る。 */
    public ProjectBudget createNextVersion(int projectId) {
        var all = listBudgets(projectId);
        var latest = all.isEmpty() ? null : all.get(0);

        var budget = new ProjectBudget();
        budget.projectId = projectId;
        budget.version = (latest == null ? 0 : latest.version) + 1;
        budget.title = latest == null ? "当初予算" : "第" + latest.version + "回変更";
        budget.budgetDate = LocalDate.now();
        budget.status = Codes.BudgetDraft;

        if (latest != null) {
            for (var l : listBudgetLines(latest.budgetId)) {
                var n = new ProjectBudgetLine();
                n.costCategory = l.costCategory;
                n.itemName = l.itemName;
                n.spec = l.spec;
                n.quantity = l.quantity;
                n.unitName = l.unitName;
                n.unitPrice = l.unitPrice;
                n.remarks = l.remarks;
                budget.lines.add(n);
            }
        }

        return budget;
    }

    /*================================================================
     * 出来高査定
     *==============================================================*/

    private static final String ProgressSelect = """

            SELECT g.ProgressId, g.ProjectId, p.ProjectCode, p.ProjectName, g.PeriodYm, g.AssessmentDate,
                   g.ProgressRate, g.AssessedAmount, g.PreviousAmount, g.Status,
                   g.AssessedByUserId, au.UserName AS AssessedByName, g.Remarks,
                   g.CreatedAt, g.CreatedByUserId, g.UpdatedAt, g.UpdatedByUserId, g.RowVer
            FROM dbo.t_project_progress g
            INNER JOIN dbo.m_project p ON p.ProjectId = g.ProjectId
            LEFT JOIN dbo.m_user au ON au.UserId = g.AssessedByUserId""";

    private static ProjectProgress mapProgress(Row r) throws SQLException {
        var g = new ProjectProgress();
        g.progressId = r.getInt("ProgressId");
        g.projectId = r.getInt("ProjectId");
        g.projectCode = r.getStringOrNull("ProjectCode");
        g.projectName = r.getStringOrNull("ProjectName");
        g.periodYm = r.getString("PeriodYm");
        g.assessmentDate = r.getDate("AssessmentDate");
        g.progressRate = r.getDecimal("ProgressRate");
        g.assessedAmount = r.getDecimal("AssessedAmount");
        g.previousAmount = r.getDecimal("PreviousAmount");
        g.status = r.getString("Status");
        g.assessedByUserId = r.getIntOrNull("AssessedByUserId");
        g.assessedByName = r.getStringOrNull("AssessedByName");
        g.remarks = r.getStringOrNull("Remarks");
        g.createdAt = r.getDateTime("CreatedAt");
        g.createdByUserId = r.getInt("CreatedByUserId");
        g.updatedAt = r.getDateTime("UpdatedAt");
        g.updatedByUserId = r.getInt("UpdatedByUserId");
        g.rowVer = r.getBytes("RowVer");
        return g;
    }

    public List<ProjectProgress> listProgress(Integer projectId, String periodYm) {
        return db.query(ProgressSelect + """

                WHERE (@Project IS NULL OR g.ProjectId = @Project)
                  AND (@Period IS NULL OR g.PeriodYm = @Period)
                ORDER BY g.PeriodYm DESC, p.ProjectCode;""",
                ProjectBudgetService::mapProgress, p("@Project", projectId), p("@Period", periodYm));
    }

    public ProjectProgress getProgress(int progressId) {
        return db.queryFirst(ProgressSelect + " WHERE g.ProgressId = @Id;", ProjectBudgetService::mapProgress, p("@Id", progressId));
    }

    /**
     * 査定を作る。前回までの累計を引き継ぎ、当月分の増加が分かるようにする。
     */
    public ProjectProgress createProgress(int projectId, String periodYm) {
        record Prev(BigDecimal amount, BigDecimal rate) { }
        var previous = db.queryFirst("""
                SELECT TOP 1 AssessedAmount, ProgressRate FROM dbo.t_project_progress
                WHERE ProjectId = @Id AND PeriodYm < @Period AND Status = @Fixed
                ORDER BY PeriodYm DESC;""",
                r -> new Prev(r.getDecimal(0), r.getDecimal(1)),
                p("@Id", projectId), p("@Period", periodYm), p("@Fixed", Codes.BudgetFixed));

        var g = new ProjectProgress();
        g.projectId = projectId;
        g.periodYm = periodYm;
        g.assessmentDate = LocalDate.now();
        g.previousAmount = previous == null ? BigDecimal.ZERO : previous.amount();
        g.progressRate = previous == null ? BigDecimal.ZERO : previous.rate();
        g.assessedAmount = previous == null ? BigDecimal.ZERO : previous.amount();
        g.status = Codes.BudgetDraft;
        return g;
    }

    public int saveProgress(User actor, ProjectProgress g) {
        if (g.progressRate.signum() < 0 || g.progressRate.compareTo(Dec.HUNDRED) > 0)
            throw new BusinessException("出来高率は 0〜100% の範囲で入力してください。");
        if (g.assessedAmount.compareTo(g.previousAmount) < 0)
            throw new BusinessException(
                    "累計出来高 " + Fmt.n0(g.assessedAmount) + " 円が前回の累計 " + Fmt.n0(g.previousAmount) + " 円を下回っています。");

        return db.inTransaction(tx -> {
            if (g.progressId == 0) {
                var id = Database.scalar(tx, """
                        INSERT INTO dbo.t_project_progress
                         (ProjectId, PeriodYm, AssessmentDate, ProgressRate, AssessedAmount, PreviousAmount,
                          Status, AssessedByUserId, Remarks, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.ProgressId
                        VALUES (@Project, @Period, @Date, @Rate, @Amount, @Prev, @Status, @User, @Remarks, @User, @User);""",
                        p("@Project", g.projectId), p("@Period", g.periodYm), p("@Date", g.assessmentDate),
                        p("@Rate", g.progressRate), p("@Amount", g.assessedAmount), p("@Prev", g.previousAmount),
                        p("@Status", Codes.BudgetDraft), p("@User", actor.userId), p("@Remarks", g.remarks));

                g.progressId = Conv.toInt(id);
                AuditService.log(tx, actor, "PROGRESS_CREATED", "PROGRESS", String.valueOf(g.progressId),
                        g.periodText() + " 出来高 " + Fmt.n(g.progressRate, "0.##") + "%");
            } else {
                var status = Database.queryFirst(tx,
                        "SELECT Status FROM dbo.t_project_progress WITH (UPDLOCK) WHERE ProgressId = @Id;",
                        r -> r.getString(0), p("@Id", g.progressId));
                if (status == null) throw new BusinessException("対象の査定が見つかりません。");

                if (Codes.BudgetFixed.equals(status))
                    throw new BusinessException("確定した査定は編集できません。");

                Database.execute(tx, """
                        UPDATE dbo.t_project_progress
                        SET AssessmentDate = @Date, ProgressRate = @Rate, AssessedAmount = @Amount,
                            Remarks = @Remarks, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE ProgressId = @Id;""",
                        p("@Id", g.progressId), p("@Date", g.assessmentDate), p("@Rate", g.progressRate),
                        p("@Amount", g.assessedAmount), p("@Remarks", g.remarks), p("@User", actor.userId));

                AuditService.log(tx, actor, "PROGRESS_UPDATED", "PROGRESS", String.valueOf(g.progressId),
                        g.periodText() + " " + Fmt.n(g.progressRate, "0.##") + "%");
            }

            return g.progressId;
        });
    }

    /** 査定を確定する。以後この月の出来高は変更できない。 */
    public void fixProgress(User actor, int progressId) {
        db.inTransaction(tx -> {
            record G(String period, String status, BigDecimal rate) { }
            var g = Database.queryFirst(tx,
                    "SELECT PeriodYm, Status, ProgressRate FROM dbo.t_project_progress WITH (UPDLOCK) WHERE ProgressId = @Id;",
                    r -> new G(r.getString(0), r.getString(1), r.getDecimal(2)),
                    p("@Id", progressId));
            if (g == null) throw new BusinessException("対象の査定が見つかりません。");

            if (Codes.BudgetFixed.equals(g.status()))
                throw new BusinessException("この査定は既に確定しています。");

            Database.execute(tx, """
                    UPDATE dbo.t_project_progress
                    SET Status = @Status, AssessedByUserId = @User, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE ProgressId = @Id;""",
                    p("@Id", progressId), p("@Status", Codes.BudgetFixed), p("@User", actor.userId));

            AuditService.log(tx, actor, "PROGRESS_FIXED", "PROGRESS", String.valueOf(progressId),
                    g.period() + " " + Fmt.n(g.rate(), "0.##") + "% を確定");
        });
    }

    public void deleteProgress(User actor, int progressId) {
        db.inTransaction(tx -> {
            var status = Database.queryFirst(tx,
                    "SELECT Status FROM dbo.t_project_progress WITH (UPDLOCK) WHERE ProgressId = @Id;",
                    r -> r.getString(0), p("@Id", progressId));
            if (status == null) throw new BusinessException("対象の査定が見つかりません。");

            if (Codes.BudgetFixed.equals(status))
                throw new BusinessException("確定した査定は削除できません。");

            Database.execute(tx, "DELETE FROM dbo.t_project_progress WHERE ProgressId = @Id;",
                    p("@Id", progressId));
            AuditService.log(tx, actor, "PROGRESS_DELETED", "PROGRESS", String.valueOf(progressId), null);
        });
    }

    /*================================================================
     * 工事進行基準の収益計上
     *==============================================================*/

    public List<ProjectRevenue> listRevenue(Integer projectId, Integer fiscalYear) {
        return db.query("""
                SELECT r.ProjectRevenueId, r.ProjectId, p.ProjectCode, p.ProjectName, r.FiscalYear, r.PeriodNo,
                       r.RecognizedRate, r.RevenueAmount, r.CostAmount, r.JournalId, j.JournalNo, r.Status,
                       r.Remarks, r.CreatedAt, r.CreatedByUserId
                FROM dbo.t_project_revenue r
                INNER JOIN dbo.m_project p ON p.ProjectId = r.ProjectId
                LEFT JOIN dbo.t_journal j ON j.JournalId = r.JournalId
                WHERE (@Project IS NULL OR r.ProjectId = @Project)
                  AND (@Year IS NULL OR r.FiscalYear = @Year)
                ORDER BY r.FiscalYear DESC, r.PeriodNo DESC, p.ProjectCode;""",
                r -> {
                    var v = new ProjectRevenue();
                    v.projectRevenueId = r.getInt("ProjectRevenueId");
                    v.projectId = r.getInt("ProjectId");
                    v.projectCode = r.getStringOrNull("ProjectCode");
                    v.projectName = r.getStringOrNull("ProjectName");
                    v.fiscalYear = r.getInt("FiscalYear");
                    v.periodNo = r.getInt("PeriodNo");
                    v.recognizedRate = r.getDecimal("RecognizedRate");
                    v.revenueAmount = r.getDecimal("RevenueAmount");
                    v.costAmount = r.getDecimal("CostAmount");
                    v.journalId = r.getIntOrNull("JournalId");
                    v.journalNo = r.getStringOrNull("JournalNo");
                    v.status = r.getString("Status");
                    v.remarks = r.getStringOrNull("Remarks");
                    v.createdAt = r.getDateTime("CreatedAt");
                    v.createdByUserId = r.getInt("CreatedByUserId");
                    return v;
                },
                p("@Project", projectId), p("@Year", fiscalYear));
    }

    /**
     * 工事進行基準で当期に計上する収益と原価を計算する。
     *
     *   累計収益 = 請負金額 (税抜) × 進捗率
     *   累計原価 = 実行予算 (税抜) × 進捗率
     *   当期の計上額 = 累計 − 前期までの計上済み
     */
    public ProjectRevenue calculateRevenue(int projectId, int fiscalYear, int periodNo, BigDecimal progressRate) {
        record P(BigDecimal contract, String method) { }
        var project = db.queryFirst(
                "SELECT ContractAmount, RecognitionMethod FROM dbo.m_project WHERE ProjectId = @Id;",
                r -> new P(r.getDecimal(0), r.getString(1)), p("@Id", projectId));
        if (project == null) throw new BusinessException("対象の工事が見つかりません。");

        if (!Codes.RecogPercentage.equals(project.method()))
            throw new BusinessException("この工事は工事完成基準です。工事進行基準の工事を選んでください。");

        var budget = getCurrentBudget(projectId, false);
        if (budget == null)
            throw new BusinessException("有効な実行予算がありません。先に実行予算を確定してください。");

        // 請負金額は税込で持っているため、収益は税抜に直して計上する
        var taxes = taxMap();
        var mode = TaxCalculator.parseRounding(master.getConfig(Codes.CfgTaxRounding, "FLOOR"));
        var salesTax = master.getConfig(Codes.CfgProductSalesTax, "T10S");

        var t = taxes.get(salesTax);
        var contractNet = t != null
                ? TaxCalculator.calculate(project.contract(), t, true, BigDecimal.ONE, mode).netAmount()
                : project.contract();

        record Already(BigDecimal revenue, BigDecimal cost) { }
        var already = db.queryFirst("""
                SELECT ISNULL(SUM(RevenueAmount), 0), ISNULL(SUM(CostAmount), 0)
                FROM dbo.t_project_revenue
                WHERE ProjectId = @Id AND Status = @Posted;""",
                r -> new Already(r.getDecimal(0), r.getDecimal(1)),
                p("@Id", projectId), p("@Posted", Codes.AllocPosted));
        if (already == null) already = new Already(BigDecimal.ZERO, BigDecimal.ZERO);

        var rate = Dec.div(progressRate, Dec.HUNDRED);
        var cumulativeRevenue = Dec.roundHalfUp(contractNet.multiply(rate), 0);
        var cumulativeCost = Dec.roundHalfUp(budget.netAmount.multiply(rate), 0);

        var rev = new ProjectRevenue();
        rev.projectId = projectId;
        rev.fiscalYear = fiscalYear;
        rev.periodNo = periodNo;
        rev.recognizedRate = progressRate;
        rev.revenueAmount = cumulativeRevenue.subtract(already.revenue());
        rev.costAmount = cumulativeCost.subtract(already.cost());
        rev.status = Codes.BudgetDraft;
        return rev;
    }

    /**
     * 工事進行基準の収益・原価を計上する。
     *   借) 完成工事未収入金 / 貸) 完成工事高
     *   借) 完成工事原価     / 貸) 未成工事支出金
     */
    public int postRevenue(User actor, ProjectRevenue rev, LocalDate journalDate, boolean postJournal) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("収益の計上は経理・システム管理者だけが実行できます。");

        if (rev.revenueAmount.signum() <= 0 && rev.costAmount.signum() <= 0)
            throw new BusinessException("計上する金額がありません。進捗率を確認してください。");

        return db.inTransaction(tx -> {
            record P(String code, String name, String dept, String partner) { }
            var project = Database.queryFirst(tx,
                    "SELECT ProjectCode, ProjectName, DeptCode, PartnerCode FROM dbo.m_project WHERE ProjectId = @Id;",
                    r -> new P(r.getString(0), r.getString(1), r.getString(2), r.getString(3)),
                    p("@Id", rev.projectId));
            if (project == null) throw new BusinessException("対象の工事が見つかりません。");

            var duplicated = Database.scalar(tx, """
                    SELECT 1 FROM dbo.t_project_revenue
                    WHERE ProjectId = @Id AND FiscalYear = @Y AND PeriodNo = @P;""",
                    p("@Id", rev.projectId), p("@Y", rev.fiscalYear), p("@P", rev.periodNo));

            if (duplicated != null)
                throw new BusinessException(rev.fiscalYear + "年度 第" + rev.periodNo + "期は既に計上されています。");

            var receivable = master.getConfig("ACC_RECEIVABLE_PROJECT", "1150");
            var sales = master.getConfig(Codes.CfgAccProjectSales, "4110");
            var cogs = master.getConfig(Codes.CfgAccProjectCogs, "5110");
            var wip = master.getConfig(Codes.CfgAccProjectWip, "1310");

            var journal = new Journal();
            journal.journalDate = journalDate;
            journal.journalType = Codes.JnlNormal;
            journal.description = "工事進行基準 " + project.code() + " " + project.name()
                    + " (進捗 " + Fmt.n(rev.recognizedRate, "0.##") + "%)";
            journal.status = Codes.JnlDraft;

            var no = 1;
            if (rev.revenueAmount.signum() > 0) {
                journal.lines.add(line(no++, Codes.Debit, receivable, project.dept(), project.partner(), rev.projectId,
                        rev.revenueAmount, "工事進行基準による売上計上"));
                journal.lines.add(line(no++, Codes.Credit, sales, project.dept(), project.partner(), rev.projectId,
                        rev.revenueAmount, "完成工事高"));
            }

            if (rev.costAmount.signum() > 0) {
                journal.lines.add(line(no++, Codes.Debit, cogs, project.dept(), null, rev.projectId,
                        rev.costAmount, "工事進行基準による原価計上"));
                journal.lines.add(line(no++, Codes.Credit, wip, project.dept(), null, rev.projectId,
                        rev.costAmount, "未成工事支出金の取崩"));
            }

            journal.recalculate();

            var journalId = JournalService.createInternal(tx, actor, journal);
            if (postJournal) JournalService.postInternal(tx, actor, journalId);

            var id = Database.scalar(tx, """
                    INSERT INTO dbo.t_project_revenue
                     (ProjectId, FiscalYear, PeriodNo, RecognizedRate, RevenueAmount, CostAmount,
                      JournalId, Status, Remarks, CreatedByUserId)
                    OUTPUT INSERTED.ProjectRevenueId
                    VALUES (@Project, @Y, @P, @Rate, @Rev, @Cost, @Journal, @Status, @Remarks, @User);""",
                    p("@Project", rev.projectId), p("@Y", rev.fiscalYear), p("@P", rev.periodNo),
                    p("@Rate", rev.recognizedRate), p("@Rev", rev.revenueAmount), p("@Cost", rev.costAmount),
                    p("@Journal", journalId), p("@Status", Codes.AllocPosted), p("@Remarks", rev.remarks),
                    p("@User", actor.userId));

            rev.projectRevenueId = Conv.toInt(id);
            rev.journalId = journalId;
            rev.status = Codes.AllocPosted;

            AuditService.log(tx, actor, "PROJECT_REVENUE_POSTED", "PROJECT", String.valueOf(rev.projectId),
                    project.code() + " " + rev.fiscalYear + "年度第" + rev.periodNo + "期 収益 " + Fmt.n0(rev.revenueAmount)
                            + "円 / 原価 " + Fmt.n0(rev.costAmount) + "円");

            return rev.projectRevenueId;
        });
    }

    private static JournalLine line(int no, char drCr, String account, String dept, String partner,
                                    int projectId, BigDecimal amount, String description) {
        var l = new JournalLine();
        l.lineNo = no;
        l.drCr = drCr;
        l.accountCode = account;
        l.deptCode = dept;
        l.partnerCode = partner;
        l.projectId = projectId;
        l.amount = amount;
        l.description = description;
        return l;
    }
}
