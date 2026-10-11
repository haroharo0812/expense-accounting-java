package kikan.core.services;

import kikan.core.Dec;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Budget;
import kikan.core.models.BudgetLine;
import kikan.core.models.Codes;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.TreeMap;

import static kikan.core.data.Database.p;

/**
 * 予算。
 *
 * 年度 × 部門で 1 件持ち、明細は勘定科目ごとに 12 か月分を横に並べる。
 * 月を縦に持つと 1 科目 12 行になり、画面もクエリも扱いにくいため、
 * M01〜M12 の列に展開している。
 *
 * 確定すると編集できなくなる。組み替えるときは解除してから直す。
 */
public final class BudgetService {
    private final Database db;
    private final AuditService audit;

    public BudgetService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String Select = """

            SELECT b.BudgetId, b.FiscalYear, b.DeptCode, d.DeptName, b.Title, b.Status,
                   b.TotalAmount, b.Remarks, b.FixedAt, b.FixedByUserId,
                   b.CreatedAt, b.UpdatedAt, b.RowVer
            FROM dbo.t_budget b
            INNER JOIN dbo.m_department d ON d.DeptCode = b.DeptCode""";

    private static Budget map(Row r) throws SQLException {
        var b = new Budget();
        b.budgetId = r.getInt("BudgetId");
        b.fiscalYear = r.getInt("FiscalYear");
        b.deptCode = r.getString("DeptCode");
        b.deptName = r.getStringOrNull("DeptName");
        b.title = r.getString("Title");
        b.status = r.getString("Status");
        b.totalAmount = r.getDecimal("TotalAmount");
        b.remarks = r.getStringOrNull("Remarks");
        b.fixedAt = r.getDateTimeOrNull("FixedAt");
        b.fixedByUserId = r.getIntOrNull("FixedByUserId");
        b.createdAt = r.getDateTime("CreatedAt");
        b.updatedAt = r.getDateTime("UpdatedAt");
        b.rowVer = r.getBytes("RowVer");
        return b;
    }

    public List<Budget> listBudgets() {
        return listBudgets(null);
    }

    public List<Budget> listBudgets(Integer fiscalYear) {
        return db.query(Select + """

                WHERE (@Year IS NULL OR b.FiscalYear = @Year)
                ORDER BY b.FiscalYear DESC, d.DisplayOrder, b.DeptCode;""",
                BudgetService::map, p("@Year", fiscalYear));
    }

    public Budget get(int budgetId) {
        var b = db.queryFirst(Select + " WHERE b.BudgetId = @Id;", BudgetService::map, p("@Id", budgetId));
        if (b == null) return null;

        b.lines = listLines(budgetId);
        return b;
    }

    public Budget find(int fiscalYear, String deptCode) {
        var b = db.queryFirst(Select + " WHERE b.FiscalYear = @Y AND b.DeptCode = @D;",
                BudgetService::map, p("@Y", fiscalYear), p("@D", deptCode));

        if (b == null) return null;

        b.lines = listLines(b.budgetId);
        return b;
    }

    public List<BudgetLine> listLines(int budgetId) {
        return db.query("""

                SELECT l.BudgetLineId, l.BudgetId, l.AccountCode, a.AccountName, a.AccountType, a.CostBehavior,
                       l.M01, l.M02, l.M03, l.M04, l.M05, l.M06, l.M07, l.M08, l.M09, l.M10, l.M11, l.M12,
                       l.TotalAmount, l.Remarks
                FROM dbo.t_budget_line l
                INNER JOIN dbo.m_account a ON a.AccountCode = l.AccountCode
                WHERE l.BudgetId = @Id
                ORDER BY a.DisplayOrder, l.AccountCode;""",
                r -> {
                    var line = new BudgetLine();
                    line.budgetLineId = r.getInt("BudgetLineId");
                    line.budgetId = r.getInt("BudgetId");
                    line.accountCode = r.getString("AccountCode");
                    line.accountName = r.getStringOrNull("AccountName");
                    line.accountType = r.getByte("AccountType");
                    line.costBehavior = r.getStringOrNull("CostBehavior");
                    line.totalAmount = r.getDecimal("TotalAmount");
                    line.remarks = r.getStringOrNull("Remarks");

                    for (int i = 0; i < 12; i++)
                        line.months[i] = r.getDecimal(String.format("M%02d", i + 1));

                    return line;
                }, p("@Id", budgetId));
    }

    /*================================================================
     * 登録・更新
     *==============================================================*/

    public List<ValidationIssue> validate(Budget b) {
        var issues = new ArrayList<ValidationIssue>();

        if (b.title == null || b.title.isBlank())
            issues.add(new ValidationIssue(true, "名称", "予算の名称を入力してください。"));

        if (b.deptCode == null || b.deptCode.isBlank())
            issues.add(new ValidationIssue(true, "部門", "部門を選んでください。"));

        // 大文字小文字を区別せずに数え、最初に出たキーの形で返す (C# の GroupBy(OrdinalIgnoreCase))
        var counts = new TreeMap<String, Integer>(String.CASE_INSENSITIVE_ORDER);
        var firstKey = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        var order = new LinkedHashMap<String, Boolean>();
        for (var l : b.lines) {
            counts.merge(l.accountCode, 1, Integer::sum);
            firstKey.putIfAbsent(l.accountCode, l.accountCode);
            order.putIfAbsent(firstKey.get(l.accountCode), true);
        }
        var dup = order.keySet().stream().filter(k -> counts.get(k) > 1).toList();

        if (!dup.isEmpty())
            issues.add(new ValidationIssue(true, "明細", "同じ勘定科目が重複しています : " + String.join(", ", dup)));

        if (b.lines.stream().anyMatch(l -> Arrays.stream(l.months).anyMatch(m -> m.signum() < 0)))
            issues.add(new ValidationIssue(true, "金額", "予算にマイナスは入力できません。"));

        if (b.lines.isEmpty())
            issues.add(new ValidationIssue(false, "明細", "明細が 1 行もありません。"));

        if (b.lines.stream().anyMatch(l -> Dec.sum(Arrays.asList(l.months)).signum() == 0))
            issues.add(new ValidationIssue(false, "明細", "金額がすべて 0 円の行があります。"));

        return issues;
    }

    public int save(User actor, Budget b) {
        requirePermission(actor);

        var errors = validate(b).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()));

        for (var l : b.lines) l.recalculate();
        b.totalAmount = Dec.sum(b.lines, l -> l.totalAmount);

        return db.inTransaction((DbTx tx) -> {
            var ps = new Database.Param[] {
                p("@Year", b.fiscalYear), p("@Dept", b.deptCode), p("@Title", b.title.strip()),
                p("@Total", b.totalAmount),
                p("@Remarks", b.remarks == null || b.remarks.isBlank() ? null : b.remarks.strip()),
                p("@User", actor.userId),
            };

            if (b.budgetId == 0) {
                var dup = Conv.toInt(Database.scalar(tx,
                        "SELECT COUNT(*) FROM dbo.t_budget WHERE FiscalYear = @Year AND DeptCode = @Dept;",
                        p("@Year", b.fiscalYear), p("@Dept", b.deptCode)));

                if (dup > 0)
                    throw new BusinessException(b.fiscalYear + "年度のこの部門の予算は既に作られています。");

                var id = Database.scalar(tx, """

                        INSERT INTO dbo.t_budget
                         (FiscalYear, DeptCode, Title, Status, TotalAmount, Remarks, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.BudgetId
                        VALUES (@Year, @Dept, @Title, @Status, @Total, @Remarks, @User, @User);""",
                        concat(ps, p("@Status", Codes.BudgetDraft)));

                b.budgetId = Conv.toInt(id);
                AuditService.log(tx, actor, "BUDGET_CREATED", "BUDGET", String.valueOf(b.budgetId), b.title);
            } else {
                record Cur(String status, byte[] rowVer) { }
                var cur = Database.queryFirst(tx,
                        "SELECT Status, RowVer FROM dbo.t_budget WITH (UPDLOCK) WHERE BudgetId = @Id;",
                        r -> new Cur(r.getString(0), r.getBytes(1)), p("@Id", b.budgetId));
                if (cur == null) throw new BusinessException("対象の予算が見つかりません。");

                if (Codes.BudgetFixed.equals(cur.status()))
                    throw new BusinessException("確定した予算は編集できません。先に確定を解除してください。");

                if (b.rowVer != null && !Arrays.equals(cur.rowVer(), b.rowVer))
                    throw new BusinessException("他の利用者がこの予算を更新しました。画面を再表示してからやり直してください。");

                Database.execute(tx, """

                        UPDATE dbo.t_budget
                        SET FiscalYear = @Year, DeptCode = @Dept, Title = @Title, TotalAmount = @Total, Remarks = @Remarks,
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE BudgetId = @Id;""",
                        concat(ps, p("@Id", b.budgetId)));

                Database.execute(tx,
                        "DELETE FROM dbo.t_budget_line WHERE BudgetId = @Id;", p("@Id", b.budgetId));

                AuditService.log(tx, actor, "BUDGET_UPDATED", "BUDGET", String.valueOf(b.budgetId), b.title);
            }

            for (var l : b.lines) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_budget_line
                         (BudgetId, AccountCode, M01, M02, M03, M04, M05, M06, M07, M08, M09, M10, M11, M12,
                          TotalAmount, Remarks)
                        VALUES (@Id, @Code, @M01, @M02, @M03, @M04, @M05, @M06, @M07, @M08, @M09, @M10, @M11, @M12,
                                @Total, @Remarks);""",
                        p("@Id", b.budgetId), p("@Code", l.accountCode),
                        p("@M01", l.months[0]), p("@M02", l.months[1]), p("@M03", l.months[2]),
                        p("@M04", l.months[3]), p("@M05", l.months[4]), p("@M06", l.months[5]),
                        p("@M07", l.months[6]), p("@M08", l.months[7]), p("@M09", l.months[8]),
                        p("@M10", l.months[9]), p("@M11", l.months[10]), p("@M12", l.months[11]),
                        p("@Total", l.totalAmount),
                        p("@Remarks", l.remarks == null || l.remarks.isBlank() ? null : l.remarks.strip()));
            }

            return b.budgetId;
        });
    }

    private static Database.Param[] concat(Database.Param[] a, Database.Param extra) {
        var r = Arrays.copyOf(a, a.length + 1);
        r[a.length] = extra;
        return r;
    }

    /** 予算を確定する。以後は編集できない。 */
    public void fix(User actor, int budgetId) {
        requirePermission(actor);

        db.inTransaction((DbTx tx) -> {
            var cur = loadForUpdate(tx, budgetId);

            if (cur.isFixed())
                throw new BusinessException("この予算は既に確定しています。");

            var lines = Conv.toInt(Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_budget_line WHERE BudgetId = @Id;", p("@Id", budgetId)));

            if (lines == 0)
                throw new BusinessException("明細のない予算は確定できません。");

            Database.execute(tx, """

                    UPDATE dbo.t_budget
                    SET Status = @Status, FixedAt = SYSDATETIME(), FixedByUserId = @User,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE BudgetId = @Id;""",
                    p("@Id", budgetId), p("@Status", Codes.BudgetFixed), p("@User", actor.userId));

            AuditService.log(tx, actor, "BUDGET_FIXED", "BUDGET", String.valueOf(budgetId), cur.title);
        });
    }

    /** 確定を解除する。組み替えの記録が残るよう理由を必須にする。 */
    public void unfix(User actor, int budgetId, String reason) {
        requirePermission(actor);

        if (reason == null || reason.isBlank())
            throw new BusinessException("確定を解除する理由を入力してください。");

        db.inTransaction((DbTx tx) -> {
            var cur = loadForUpdate(tx, budgetId);

            if (!cur.isFixed())
                throw new BusinessException("この予算は確定していません。");

            Database.execute(tx, """

                    UPDATE dbo.t_budget
                    SET Status = @Status, FixedAt = NULL, FixedByUserId = NULL,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE BudgetId = @Id;""",
                    p("@Id", budgetId), p("@Status", Codes.BudgetDraft), p("@User", actor.userId));

            AuditService.log(tx, actor, "BUDGET_UNFIXED", "BUDGET", String.valueOf(budgetId),
                    cur.title + " 理由: " + reason.strip());
        });
    }

    public void delete(User actor, int budgetId) {
        requirePermission(actor);

        db.inTransaction((DbTx tx) -> {
            var cur = loadForUpdate(tx, budgetId);

            if (cur.isFixed())
                throw new BusinessException("確定した予算は削除できません。先に確定を解除してください。");

            Database.execute(tx, "DELETE FROM dbo.t_budget WHERE BudgetId = @Id;", p("@Id", budgetId));
            AuditService.log(tx, actor, "BUDGET_DELETED", "BUDGET", String.valueOf(budgetId), cur.title);
        });
    }

    /**
     * 前年度の予算を複製して、指定した年度の予算を作る。
     * 増減率 (%) を渡すと、その分だけ金額を増減させる。
     */
    public int copyFrom(User actor, int sourceBudgetId, int newFiscalYear, BigDecimal changeRate) {
        requirePermission(actor);

        var source = get(sourceBudgetId);
        if (source == null) throw new BusinessException("複製元の予算が見つかりません。");

        var factor = BigDecimal.ONE.add(Dec.div(changeRate, 100));
        if (factor.signum() < 0)
            throw new BusinessException("増減率が小さすぎます (金額がマイナスになります)。");

        var copy = new Budget();
        copy.fiscalYear = newFiscalYear;
        copy.deptCode = source.deptCode;
        copy.title = newFiscalYear + "年度 " + source.deptName + "予算";
        copy.remarks = source.fiscalYear + "年度の予算から複製 (増減 " + rateText(changeRate) + "%)";

        for (var l : source.lines) {
            var line = new BudgetLine();
            line.accountCode = l.accountCode;
            line.accountName = l.accountName;
            line.accountType = l.accountType;
            line.costBehavior = l.costBehavior;
            line.remarks = l.remarks;

            // 月ごとの形 (季節性) はそのまま残し、金額だけを増減させる
            for (int i = 0; i < 12; i++)
                line.months[i] = Dec.floor(l.months[i].multiply(factor));

            line.recalculate();
            copy.lines.add(line);
        }

        return save(actor, copy);
    }

    /** C# の changeRate.ToString("+0.#;-0.#;0")。 */
    static String rateText(BigDecimal rate) {
        var r = rate.setScale(1, java.math.RoundingMode.HALF_UP);
        if (r.signum() == 0) return "0";
        var abs = kikan.core.Fmt.n(r.abs(), "0.#");
        return (r.signum() > 0 ? "+" : "-") + abs;
    }

    private static Budget loadForUpdate(DbTx tx, int budgetId) {
        var b = Database.queryFirst(tx,
                "SELECT Title, Status FROM dbo.t_budget WITH (UPDLOCK) WHERE BudgetId = @Id;",
                r -> {
                    var x = new Budget();
                    x.title = r.getString(0);
                    x.status = r.getString(1);
                    return x;
                }, p("@Id", budgetId));
        if (b == null) throw new BusinessException("対象の予算が見つかりません。");
        return b;
    }

    /** 予算は部門長・経理・役員・管理者が扱える。 */
    public static void requirePermission(User actor) {
        if (canEdit(actor)) return;

        throw new BusinessException("予算の登録・変更は部門長・経理・役員・システム管理者だけが行えます。");
    }

    public static boolean canEdit(User actor) {
        var r = actor.roleCode;
        return Codes.RoleManager.equals(r) || Codes.RoleAccounting.equals(r)
                || Codes.RoleExecutive.equals(r) || Codes.RoleAdmin.equals(r);
    }
}
