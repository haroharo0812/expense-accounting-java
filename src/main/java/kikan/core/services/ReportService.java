package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.*;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static kikan.core.data.Database.p;

/**
 * 会計帳票。
 *
 * 集計の考え方
 *  ・期首残高 : t_opening_balance (前期繰越)
 *  ・期中増減 : 転記済み (POSTED) の仕訳明細
 *  ・次期繰越仕訳 (CARRY) は期首残高と二重計上になるため常に除外する
 *  ・損益振替仕訳 (TRANSFER) は損益計算書・貸借対照表からは除外し、
 *    当期純利益を別途 PL から算出して純資産に加算する
 */
public final class ReportService {
    private final Database db;
    private final MasterService master;

    public ReportService(Database db, MasterService master) {
        this.db = db;
        this.master = master;
    }

    /** 費目別・部門別の集計 1 行 (C# のタプル (Code, Name, Amount, Count))。 */
    public record ExpenseTotal(String code, String name, BigDecimal amount, int count) { }

    /** 勘定科目区分から見た表示上の符号 (資産・費用は借方プラス)。 */
    private static BigDecimal signed(int accountType, BigDecimal rawBalance) {
        return accountType == Codes.TypeAsset || accountType == Codes.TypeExpense ? rawBalance : rawBalance.negate();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    /*================================================================
     * 合計残高試算表
     *==============================================================*/

    public List<TrialBalanceRow> getTrialBalance(int fiscalYear, int fromPeriod, int toPeriod) {
        return getTrialBalance(fiscalYear, fromPeriod, toPeriod, null, false);
    }

    public List<TrialBalanceRow> getTrialBalance(int fiscalYear, int fromPeriod, int toPeriod, String deptCode) {
        return getTrialBalance(fiscalYear, fromPeriod, toPeriod, deptCode, false);
    }

    /**
     * 合計残高試算表。
     * 期首列には「会計期首残高 + 開始期間より前の仕訳」を集計する。
     */
    public List<TrialBalanceRow> getTrialBalance(
            int fiscalYear, int fromPeriod, int toPeriod, String deptCode, boolean includeTransfer) {
        final String sql = """

                WITH ob AS (
                    SELECT AccountCode,
                           SUM(DebitAmount)  AS Dr,
                           SUM(CreditAmount) AS Cr
                    FROM dbo.t_opening_balance
                    WHERE FiscalYear = @Fy
                      AND (@Dept IS NULL OR DeptCode = @Dept)
                    GROUP BY AccountCode
                ),
                prior AS (
                    SELECT AccountCode,
                           SUM(DebitAmount)  AS Dr,
                           SUM(CreditAmount) AS Cr
                    FROM dbo.v_journal_line_ext
                    WHERE Status = @Posted
                      AND FiscalYear = @Fy
                      AND PeriodNo < @FromP
                      AND JournalType <> @Carry
                      AND (@IncludeTransfer = 1 OR JournalType <> @Transfer)
                      AND (@Dept IS NULL OR DeptCode = @Dept)
                    GROUP BY AccountCode
                ),
                cur AS (
                    SELECT AccountCode,
                           SUM(DebitAmount)  AS Dr,
                           SUM(CreditAmount) AS Cr
                    FROM dbo.v_journal_line_ext
                    WHERE Status = @Posted
                      AND FiscalYear = @Fy
                      AND PeriodNo BETWEEN @FromP AND @ToP
                      AND JournalType <> @Carry
                      AND (@IncludeTransfer = 1 OR JournalType <> @Transfer)
                      AND (@Dept IS NULL OR DeptCode = @Dept)
                    GROUP BY AccountCode
                )
                SELECT a.AccountCode, a.AccountName, a.AccountType, a.NormalBalance, a.StatementType,
                       a.BsCategory, a.PlCategory, a.DisplayOrder,
                       ISNULL(ob.Dr, 0) + ISNULL(prior.Dr, 0) AS OpeningDebit,
                       ISNULL(ob.Cr, 0) + ISNULL(prior.Cr, 0) AS OpeningCredit,
                       ISNULL(cur.Dr, 0) AS PeriodDebit,
                       ISNULL(cur.Cr, 0) AS PeriodCredit
                FROM dbo.m_account a
                LEFT JOIN ob    ON ob.AccountCode = a.AccountCode
                LEFT JOIN prior ON prior.AccountCode = a.AccountCode
                LEFT JOIN cur   ON cur.AccountCode = a.AccountCode
                ORDER BY a.DisplayOrder, a.AccountCode;""";

        return db.query(sql, r -> {
            var x = new TrialBalanceRow();
            x.accountCode = r.getString("AccountCode");
            x.accountName = r.getString("AccountName");
            x.accountType = r.getByte("AccountType");
            x.normalBalance = r.getChar("NormalBalance");
            x.statementType = r.getString("StatementType");
            x.bsCategory = r.getStringOrNull("BsCategory");
            x.plCategory = r.getStringOrNull("PlCategory");
            x.displayOrder = r.getInt("DisplayOrder");
            x.openingDebit = r.getDecimal("OpeningDebit");
            x.openingCredit = r.getDecimal("OpeningCredit");
            x.periodDebit = r.getDecimal("PeriodDebit");
            x.periodCredit = r.getDecimal("PeriodCredit");
            return x;
        },
                p("@Fy", fiscalYear), p("@FromP", fromPeriod), p("@ToP", toPeriod),
                p("@Dept", blankToNull(deptCode)),
                p("@Posted", Codes.JnlPosted), p("@Carry", Codes.JnlCarry),
                p("@Transfer", Codes.JnlTransfer), p("@IncludeTransfer", includeTransfer));
    }

    /*================================================================
     * 総勘定元帳
     *==============================================================*/

    public List<LedgerRow> getLedger(int fiscalYear, String accountCode, int fromPeriod, int toPeriod) {
        return getLedger(fiscalYear, accountCode, fromPeriod, toPeriod, null);
    }

    /** 総勘定元帳。相手勘定を含む明細と累計残高を返す。 */
    public List<LedgerRow> getLedger(int fiscalYear, String accountCode, int fromPeriod, int toPeriod, String deptCode) {
        var account = master.getAccount(accountCode);
        if (account == null) throw new BusinessException("勘定科目 '" + accountCode + "' が見つかりません。");

        // 期首残高 + 開始期間より前の累計
        final String openingSql = """

                SELECT
                  ISNULL((SELECT SUM(DebitAmount) - SUM(CreditAmount)
                          FROM dbo.t_opening_balance
                          WHERE FiscalYear = @Fy AND AccountCode = @Acc
                            AND (@Dept IS NULL OR DeptCode = @Dept)), 0)
                + ISNULL((SELECT SUM(DebitAmount) - SUM(CreditAmount)
                          FROM dbo.v_journal_line_ext
                          WHERE Status = @Posted AND FiscalYear = @Fy AND AccountCode = @Acc
                            AND PeriodNo < @FromP AND JournalType <> @Carry
                            AND (@Dept IS NULL OR DeptCode = @Dept)), 0) AS Opening;""";

        var openingObj = db.scalar(openingSql,
                p("@Fy", fiscalYear), p("@Acc", accountCode), p("@FromP", fromPeriod),
                p("@Dept", blankToNull(deptCode)),
                p("@Posted", Codes.JnlPosted), p("@Carry", Codes.JnlCarry));
        var opening = openingObj == null ? BigDecimal.ZERO : Conv.toDecimal(openingObj);

        final String sql = """

                SELECT l.JournalDate, l.JournalId, l.JournalNo, l.JournalType, l.[LineNo],
                       ISNULL(NULLIF(l.LineDescription, N''), l.JournalDescription) AS Description,
                       l.DeptCode, d.DeptName, p.PartnerName,
                       l.DebitAmount, l.CreditAmount,
                       ISNULL(STUFF((
                           SELECT N' / ' + a2.AccountName
                           FROM dbo.t_journal_line c
                           INNER JOIN dbo.m_account a2 ON a2.AccountCode = c.AccountCode
                           WHERE c.JournalId = l.JournalId AND c.DrCr <> l.DrCr
                           GROUP BY a2.AccountName
                           FOR XML PATH(N''), TYPE).value(N'.', N'NVARCHAR(MAX)'), 1, 3, N''), N'諸口') AS CounterAccount
                FROM dbo.v_journal_line_ext l
                LEFT JOIN dbo.m_department d ON d.DeptCode = l.DeptCode
                LEFT JOIN dbo.m_partner p ON p.PartnerCode = l.PartnerCode
                WHERE l.Status = @Posted
                  AND l.FiscalYear = @Fy
                  AND l.AccountCode = @Acc
                  AND l.PeriodNo BETWEEN @FromP AND @ToP
                  AND l.JournalType <> @Carry
                  AND (@Dept IS NULL OR l.DeptCode = @Dept)
                ORDER BY l.JournalDate, l.JournalId, l.[LineNo];""";

        var rows = db.query(sql, r -> {
            var x = new LedgerRow();
            x.journalDate = r.getDate("JournalDate");
            x.journalId = r.getInt("JournalId");
            x.journalNo = r.getString("JournalNo");
            x.journalType = r.getString("JournalType");
            x.lineNo = r.getInt("LineNo");
            var desc = r.getStringOrNull("Description");
            x.description = desc == null ? "" : desc;
            x.deptCode = r.getString("DeptCode");
            x.deptName = r.getStringOrNull("DeptName");
            x.partnerName = r.getStringOrNull("PartnerName");
            x.debitAmount = r.getDecimal("DebitAmount");
            x.creditAmount = r.getDecimal("CreditAmount");
            var counter = r.getStringOrNull("CounterAccount");
            x.counterAccount = counter == null ? "諸口" : counter;
            return x;
        },
                p("@Fy", fiscalYear), p("@Acc", accountCode), p("@FromP", fromPeriod), p("@ToP", toPeriod),
                p("@Dept", blankToNull(deptCode)),
                p("@Posted", Codes.JnlPosted), p("@Carry", Codes.JnlCarry));

        // 先頭に前期繰越行を入れて累計残高を計算する
        // (C# の DateTime.MinValue の代わりに、計上日 null を前期繰越行の目印にする)
        var result = new ArrayList<LedgerRow>(rows.size() + 1);
        var first = new LedgerRow();
        first.journalDate = null;
        first.journalNo = "";
        first.description = "前期繰越";
        first.counterAccount = "";
        first.debitAmount = opening.signum() > 0 ? opening : BigDecimal.ZERO;
        first.creditAmount = opening.signum() < 0 ? opening.negate() : BigDecimal.ZERO;
        first.runningBalance = opening;
        first.displayBalance = signed(account.accountType, opening);
        result.add(first);

        var running = opening;
        for (var row : rows) {
            running = running.add(row.debitAmount.subtract(row.creditAmount));
            row.runningBalance = running;
            row.displayBalance = signed(account.accountType, running);
            result.add(row);
        }

        return result;
    }

    /*================================================================
     * 補助元帳 (部門別 / 取引先別)
     *==============================================================*/

    public List<SubLedgerRow> getSubLedgerByDept(int fiscalYear, int fromPeriod, int toPeriod) {
        return getSubLedgerByDept(fiscalYear, fromPeriod, toPeriod, null);
    }

    public List<SubLedgerRow> getSubLedgerByDept(int fiscalYear, int fromPeriod, int toPeriod, String accountCode) {
        final String sql = """

                SELECT l.DeptCode AS KeyCode, ISNULL(d.DeptName, l.DeptCode) AS KeyName,
                       l.AccountCode, l.AccountName,
                       SUM(l.DebitAmount) AS Dr, SUM(l.CreditAmount) AS Cr
                FROM dbo.v_journal_line_ext l
                LEFT JOIN dbo.m_department d ON d.DeptCode = l.DeptCode
                WHERE l.Status = @Posted AND l.FiscalYear = @Fy
                  AND l.PeriodNo BETWEEN @FromP AND @ToP
                  AND l.JournalType NOT IN (@Carry, @Transfer)
                  AND (@Acc IS NULL OR l.AccountCode = @Acc)
                GROUP BY l.DeptCode, d.DeptName, l.AccountCode, l.AccountName
                HAVING SUM(l.DebitAmount) <> 0 OR SUM(l.CreditAmount) <> 0
                ORDER BY l.DeptCode, l.AccountCode;""";

        return db.query(sql, ReportService::mapSubLedger,
                p("@Fy", fiscalYear), p("@FromP", fromPeriod), p("@ToP", toPeriod),
                p("@Acc", blankToNull(accountCode)),
                p("@Posted", Codes.JnlPosted), p("@Carry", Codes.JnlCarry), p("@Transfer", Codes.JnlTransfer));
    }

    public List<SubLedgerRow> getSubLedgerByPartner(int fiscalYear, int fromPeriod, int toPeriod) {
        return getSubLedgerByPartner(fiscalYear, fromPeriod, toPeriod, null);
    }

    public List<SubLedgerRow> getSubLedgerByPartner(int fiscalYear, int fromPeriod, int toPeriod, String accountCode) {
        final String sql = """

                SELECT l.PartnerCode AS KeyCode, ISNULL(p.PartnerName, N'(取引先なし)') AS KeyName,
                       l.AccountCode, l.AccountName,
                       SUM(l.DebitAmount) AS Dr, SUM(l.CreditAmount) AS Cr
                FROM dbo.v_journal_line_ext l
                LEFT JOIN dbo.m_partner p ON p.PartnerCode = l.PartnerCode
                WHERE l.Status = @Posted AND l.FiscalYear = @Fy
                  AND l.PeriodNo BETWEEN @FromP AND @ToP
                  AND l.JournalType NOT IN (@Carry, @Transfer)
                  AND (@Acc IS NULL OR l.AccountCode = @Acc)
                GROUP BY l.PartnerCode, p.PartnerName, l.AccountCode, l.AccountName
                HAVING SUM(l.DebitAmount) <> 0 OR SUM(l.CreditAmount) <> 0
                ORDER BY l.PartnerCode, l.AccountCode;""";

        return db.query(sql, ReportService::mapSubLedger,
                p("@Fy", fiscalYear), p("@FromP", fromPeriod), p("@ToP", toPeriod),
                p("@Acc", blankToNull(accountCode)),
                p("@Posted", Codes.JnlPosted), p("@Carry", Codes.JnlCarry), p("@Transfer", Codes.JnlTransfer));
    }

    private static SubLedgerRow mapSubLedger(Row r) throws SQLException {
        var x = new SubLedgerRow();
        var key = r.getStringOrNull("KeyCode");
        x.keyCode = key == null ? "" : key;
        x.keyName = r.getString("KeyName");
        x.accountCode = r.getString("AccountCode");
        x.accountName = r.getString("AccountName");
        x.debitAmount = r.getDecimal("Dr");
        x.creditAmount = r.getDecimal("Cr");
        return x;
    }

    /*================================================================
     * 損益計算書
     *==============================================================*/

    public List<StatementRow> getProfitAndLoss(int fiscalYear, int toPeriod) {
        return getProfitAndLoss(fiscalYear, toPeriod, null);
    }

    /** 損益計算書。期首から toPeriod までの累計で作成する。 */
    public List<StatementRow> getProfitAndLoss(int fiscalYear, int toPeriod, String deptCode) {
        var tb = getTrialBalance(fiscalYear, 1, toPeriod, deptCode, false).stream()
                .filter(x -> Codes.StPl.equals(x.statementType) && !"SUMM".equals(x.plCategory))
                .toList();

        var rows = new ArrayList<StatementRow>();

        java.util.function.Function<String, BigDecimal> sum = category -> Dec.sum(
                tb.stream().filter(x -> category.equals(x.plCategory)).toList(),
                x -> signed(x.accountType, x.rawBalance()));

        java.util.function.BiConsumer<String, String> addSection = (title, category) -> {
            rows.add(new StatementRow(title, BigDecimal.ZERO, StatementRowKind.Section));
            var details = tb.stream().filter(x -> category.equals(x.plCategory) && x.hasActivity())
                    .sorted(Comparator.comparingInt(x -> x.displayOrder)).toList();
            for (var d : details) {
                var row = new StatementRow(d.accountName, signed(d.accountType, d.rawBalance()), StatementRowKind.Detail, 1);
                row.accountCode = d.accountCode;
                rows.add(row);
            }
            rows.add(new StatementRow(title + " 計", sum.apply(category), StatementRowKind.Subtotal, 1));
            rows.add(new StatementRow("", BigDecimal.ZERO, StatementRowKind.Blank));
        };

        var sales = sum.apply("SALES");
        var cogs = sum.apply("COGS");
        var sga = sum.apply("SGA");
        var noi = sum.apply("NOI");
        var noe = sum.apply("NOE");
        var exi = sum.apply("EXI");
        var exe = sum.apply("EXE");
        var tax = sum.apply("TAX");

        var grossProfit = sales.subtract(cogs);
        var operatingIncome = grossProfit.subtract(sga);
        var ordinaryIncome = operatingIncome.add(noi).subtract(noe);
        var pretaxIncome = ordinaryIncome.add(exi).subtract(exe);
        var netIncome = pretaxIncome.subtract(tax);

        addSection.accept("売上高", "SALES");
        addSection.accept("売上原価", "COGS");
        rows.add(new StatementRow("売上総利益", grossProfit, StatementRowKind.Total));
        rows.add(new StatementRow("", BigDecimal.ZERO, StatementRowKind.Blank));

        addSection.accept("販売費及び一般管理費", "SGA");
        rows.add(new StatementRow("営業利益", operatingIncome, StatementRowKind.Total));
        rows.add(new StatementRow("", BigDecimal.ZERO, StatementRowKind.Blank));

        addSection.accept("営業外収益", "NOI");
        addSection.accept("営業外費用", "NOE");
        rows.add(new StatementRow("経常利益", ordinaryIncome, StatementRowKind.Total));
        rows.add(new StatementRow("", BigDecimal.ZERO, StatementRowKind.Blank));

        addSection.accept("特別利益", "EXI");
        addSection.accept("特別損失", "EXE");
        rows.add(new StatementRow("税引前当期純利益", pretaxIncome, StatementRowKind.Total));
        rows.add(new StatementRow("", BigDecimal.ZERO, StatementRowKind.Blank));

        addSection.accept("法人税、住民税及び事業税", "TAX");
        rows.add(new StatementRow("当期純利益", netIncome, StatementRowKind.Total));

        return rows;
    }

    public BigDecimal getNetIncome(int fiscalYear, int toPeriod) {
        return getNetIncome(fiscalYear, toPeriod, null);
    }

    /** 当期純利益 (貸借対照表の純資産に加算するために使う)。 */
    public BigDecimal getNetIncome(int fiscalYear, int toPeriod, String deptCode) {
        // 収益 (貸方残) − 費用 (借方残) = −Σ(借方 − 貸方)
        return Dec.sum(getTrialBalance(fiscalYear, 1, toPeriod, deptCode, false).stream()
                .filter(x -> Codes.StPl.equals(x.statementType) && !"SUMM".equals(x.plCategory))
                .toList(), TrialBalanceRow::rawBalance).negate();
    }

    /*================================================================
     * 貸借対照表
     *==============================================================*/

    public List<StatementRow> getBalanceSheet(int fiscalYear, int toPeriod) {
        return getBalanceSheet(fiscalYear, toPeriod, null);
    }

    /** 貸借対照表。指定期間末時点で作成する。 */
    public List<StatementRow> getBalanceSheet(int fiscalYear, int toPeriod, String deptCode) {
        var tb = getTrialBalance(fiscalYear, 1, toPeriod, deptCode, false).stream()
                .filter(x -> Codes.StBs.equals(x.statementType))
                .toList();

        var netIncome = getNetIncome(fiscalYear, toPeriod, deptCode);
        var rows = new ArrayList<StatementRow>();

        interface AddCategory {
            BigDecimal apply(String title, String category, int indent);
        }

        AddCategory addCategory = (title, category, indent) -> {
            rows.add(new StatementRow(title, BigDecimal.ZERO, StatementRowKind.Section, indent));
            var details = tb.stream().filter(x -> category.equals(x.bsCategory) && x.hasActivity())
                    .sorted(Comparator.comparingInt(x -> x.displayOrder)).toList();
            var total = BigDecimal.ZERO;
            for (var d : details) {
                var v = signed(d.accountType, d.rawBalance());
                total = total.add(v);
                var row = new StatementRow(d.accountName, v, StatementRowKind.Detail, indent + 1);
                row.accountCode = d.accountCode;
                rows.add(row);
            }
            rows.add(new StatementRow(title + "合計", total, StatementRowKind.Subtotal, indent + 1));
            return total;
        };

        rows.add(new StatementRow("【資産の部】", BigDecimal.ZERO, StatementRowKind.Section));
        var ca = addCategory.apply("流動資産", "CA", 0);
        rows.add(new StatementRow("", BigDecimal.ZERO, StatementRowKind.Blank));
        var fa = addCategory.apply("固定資産", "FA", 0);
        rows.add(new StatementRow("", BigDecimal.ZERO, StatementRowKind.Blank));
        rows.add(new StatementRow("資産合計", ca.add(fa), StatementRowKind.Total));
        rows.add(new StatementRow("", BigDecimal.ZERO, StatementRowKind.Blank));

        rows.add(new StatementRow("【負債の部】", BigDecimal.ZERO, StatementRowKind.Section));
        var cl = addCategory.apply("流動負債", "CL", 0);
        rows.add(new StatementRow("", BigDecimal.ZERO, StatementRowKind.Blank));
        var fl = addCategory.apply("固定負債", "FL", 0);
        rows.add(new StatementRow("", BigDecimal.ZERO, StatementRowKind.Blank));
        rows.add(new StatementRow("負債合計", cl.add(fl), StatementRowKind.Total));
        rows.add(new StatementRow("", BigDecimal.ZERO, StatementRowKind.Blank));

        rows.add(new StatementRow("【純資産の部】", BigDecimal.ZERO, StatementRowKind.Section));
        var na = BigDecimal.ZERO;
        for (var d : tb.stream().filter(x -> "NA".equals(x.bsCategory) && x.hasActivity())
                .sorted(Comparator.comparingInt(x -> x.displayOrder)).toList()) {
            var v = signed(d.accountType, d.rawBalance());
            na = na.add(v);
            var row = new StatementRow(d.accountName, v, StatementRowKind.Detail, 1);
            row.accountCode = d.accountCode;
            rows.add(row);
        }
        rows.add(new StatementRow("当期純利益", netIncome, StatementRowKind.Detail, 1));
        rows.add(new StatementRow("純資産合計", na.add(netIncome), StatementRowKind.Subtotal, 1));
        rows.add(new StatementRow("", BigDecimal.ZERO, StatementRowKind.Blank));
        rows.add(new StatementRow("負債・純資産合計", cl.add(fl).add(na).add(netIncome), StatementRowKind.Total));

        var diff = ca.add(fa).subtract(cl.add(fl).add(na).add(netIncome));
        if (diff.signum() != 0) {
            rows.add(new StatementRow("", BigDecimal.ZERO, StatementRowKind.Blank));
            rows.add(new StatementRow("※ 貸借差額 " + Fmt.n0(diff) + " 円 : 仕訳の整合性を確認してください", diff, StatementRowKind.Total));
        }

        return rows;
    }

    /*================================================================
     * ダッシュボード
     *==============================================================*/

    public DashboardSummary getDashboard(User user) {
        var s = new DashboardSummary();

        var counts = db.queryFirst("""

                SELECT
                  (SELECT COUNT(*) FROM dbo.t_expense_request WHERE ApplicantUserId = @Me AND Status = @Draft)    AS MyDraft,
                  (SELECT COUNT(*) FROM dbo.t_expense_request WHERE ApplicantUserId = @Me AND Status = @Pending)  AS MyPending,
                  (SELECT COUNT(*) FROM dbo.t_expense_request WHERE ApplicantUserId = @Me AND Status = @Returned) AS MyReturned,
                  (SELECT COUNT(*) FROM dbo.t_approval_task t
                     INNER JOIN dbo.t_expense_request r ON r.RequestId = t.RequestId
                   WHERE t.Status = @Waiting AND r.Status = @Pending AND t.StepNo = r.CurrentStepNo
                     AND r.ApplicantUserId <> @Me
                     AND (t.ApproverUserId = @Me OR (t.ApproverType = @RoleType AND t.ApproverRole = @MyRole))) AS ApprovalWaiting,
                  (SELECT COUNT(*) FROM dbo.t_expense_request WHERE Status = @Approved AND JournalId IS NULL)     AS Unjournalized,
                  (SELECT ISNULL(SUM(TotalAmount), 0) FROM dbo.t_expense_request WHERE Status = @Approved AND JournalId IS NULL) AS UnjournalizedAmt,
                  (SELECT COUNT(*) FROM dbo.t_journal WHERE Status = @JnlDraft)                                   AS UnpostedJournal,
                  (SELECT COUNT(*) FROM dbo.t_payable WHERE Status IN (@POpen, @PPartial))                        AS OpenPayable,
                  (SELECT ISNULL(SUM(Amount - PaidAmount), 0) FROM dbo.t_payable WHERE Status IN (@POpen, @PPartial)) AS OpenPayableAmt,
                  (SELECT COUNT(*) FROM dbo.t_payable WHERE Status IN (@POpen, @PPartial) AND DueDate < CAST(GETDATE() AS DATE)) AS OverduePayable,
                  (SELECT COUNT(*) FROM dbo.t_general_approval_task t
                     INNER JOIN dbo.t_general_request r ON r.RequestId = t.RequestId
                   WHERE t.Status = @Waiting AND r.Status = @Pending AND t.StepNo = r.CurrentStepNo
                     AND r.ApplicantUserId <> @Me
                     AND (t.ApproverUserId = @Me OR (t.ApproverType = @RoleType AND t.ApproverRole = @MyRole))) AS GeneralWaiting,
                  (SELECT COUNT(*) FROM dbo.t_general_request WHERE ApplicantUserId = @Me AND Status = @Pending) AS MyGeneralPending,
                  (SELECT COUNT(*) FROM dbo.t_general_request WHERE ApplicantUserId = @Me AND Status = @Draft)   AS MyGeneralDraft;""",
                r -> {
                    var x = new DashboardSummary();
                    x.myDraftCount = r.getInt(0);
                    x.myPendingCount = r.getInt(1);
                    x.myReturnedCount = r.getInt(2);
                    x.approvalWaitingCount = r.getInt(3);
                    x.unjournalizedCount = r.getInt(4);
                    x.unjournalizedAmount = r.getDecimal(5);
                    x.unpostedJournalCount = r.getInt(6);
                    x.openPayableCount = r.getInt(7);
                    x.openPayableAmount = r.getDecimal(8);
                    x.overduePayableCount = r.getInt(9);
                    x.generalApprovalWaitingCount = r.getInt(10);
                    x.myGeneralPendingCount = r.getInt(11);
                    x.myGeneralDraftCount = r.getInt(12);
                    return x;
                },
                p("@Me", user.userId), p("@Draft", Codes.ReqDraft), p("@Pending", Codes.ReqPending),
                p("@Returned", Codes.ReqReturned), p("@Waiting", Codes.TaskWaiting),
                p("@RoleType", Codes.ApproverRole), p("@MyRole", user.roleCode),
                p("@Approved", Codes.ReqApproved), p("@JnlDraft", Codes.JnlDraft),
                p("@POpen", Codes.PayableOpen), p("@PPartial", Codes.PayablePartial));

        if (counts != null) s = counts;

        var period = master.findPeriodByDate(LocalDate.now());
        if (period != null) {
            s.currentPeriodLabel = period.displayName() + (period.isClosed() ? " (締め済)" : " (オープン)");
            var amt = db.scalar("""

                    SELECT ISNULL(SUM(TotalAmount), 0) FROM dbo.t_expense_request
                    WHERE RequestDate BETWEEN @From AND @To AND Status NOT IN (@Rejected, @Canceled, @Draft);""",
                    p("@From", period.startDate), p("@To", period.endDate),
                    p("@Rejected", Codes.ReqRejected), p("@Canceled", Codes.ReqCanceled),
                    p("@Draft", Codes.ReqDraft));
            s.monthExpenseAmount = amt == null ? BigDecimal.ZERO : Conv.toDecimal(amt);
        } else {
            s.currentPeriodLabel = "会計期間が未登録です";
        }

        return s;
    }

    /*================================================================
     * 経費集計 (部門別 / 費目別)
     *==============================================================*/

    public List<ExpenseTotal> getExpenseByCategory(LocalDate from, LocalDate to) {
        return db.query("""

                SELECT c.CategoryCode, c.CategoryName, SUM(l.Amount) AS Amount, COUNT(*) AS Cnt
                FROM dbo.t_expense_line l
                INNER JOIN dbo.t_expense_request r ON r.RequestId = l.RequestId
                INNER JOIN dbo.m_expense_category c ON c.CategoryCode = l.CategoryCode
                WHERE r.RequestDate BETWEEN @From AND @To
                  AND r.Status NOT IN (@Rejected, @Canceled, @Draft)
                GROUP BY c.CategoryCode, c.CategoryName, c.DisplayOrder
                ORDER BY c.DisplayOrder;""",
                r -> new ExpenseTotal(r.getString(0), r.getString(1), r.getDecimal(2), r.getInt(3)),
                p("@From", from), p("@To", to),
                p("@Rejected", Codes.ReqRejected), p("@Canceled", Codes.ReqCanceled), p("@Draft", Codes.ReqDraft));
    }

    public List<ExpenseTotal> getExpenseByDept(LocalDate from, LocalDate to) {
        return db.query("""

                SELECT d.DeptCode, d.DeptName, SUM(l.Amount) AS Amount, COUNT(*) AS Cnt
                FROM dbo.t_expense_line l
                INNER JOIN dbo.t_expense_request r ON r.RequestId = l.RequestId
                INNER JOIN dbo.m_department d ON d.DeptCode = l.DeptCode
                WHERE r.RequestDate BETWEEN @From AND @To
                  AND r.Status NOT IN (@Rejected, @Canceled, @Draft)
                GROUP BY d.DeptCode, d.DeptName, d.DisplayOrder
                ORDER BY d.DisplayOrder;""",
                r -> new ExpenseTotal(r.getString(0), r.getString(1), r.getDecimal(2), r.getInt(3)),
                p("@From", from), p("@To", to),
                p("@Rejected", Codes.ReqRejected), p("@Canceled", Codes.ReqCanceled), p("@Draft", Codes.ReqDraft));
    }
}
