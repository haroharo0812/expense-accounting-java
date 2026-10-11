package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.models.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;

/** 月次締め・決算・繰越処理。 */
public final class ClosingService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;
    private final ReportService report;

    public ClosingService(Database db, AuditService audit, MasterService master, ReportService report) {
        this.db = db;
        this.audit = audit;
        this.master = master;
        this.report = report;
    }

    /** 決算確定の結果 (C# のタプル (TransferJournalId, NextFiscalYear))。 */
    public record CloseResult(int transferJournalId, int nextFiscalYear) { }

    private static String joinInts(List<Integer> list) {
        return list.stream().map(String::valueOf).collect(Collectors.joining("・"));
    }

    /*================================================================
     * 月次締め
     *==============================================================*/

    /** 月次締めの事前チェック。 */
    public List<ClosingCheck> checkMonthlyClosing(int fiscalYear, int periodNo) {
        var checks = new ArrayList<ClosingCheck>();

        var period = master.getPeriod(fiscalYear, periodNo);
        if (period == null) {
            checks.add(new ClosingCheck(true, "会計期間", fiscalYear + "年度 第" + periodNo + "期間が存在しません。"));
            return checks;
        }

        if (period.isClosed())
            checks.add(new ClosingCheck(true, "会計期間", period.displayName() + " は既に締め済みです。"));

        var year = master.getFiscalYear(fiscalYear);
        if (year != null && Codes.YearClosed.equals(year.status))
            checks.add(new ClosingCheck(true, "会計年度", fiscalYear + "年度は決算確定済みです。"));

        var openPrior = db.query("""

                SELECT PeriodNo FROM dbo.m_fiscal_period
                WHERE FiscalYear = @Y AND PeriodNo < @P AND Status = @Open
                ORDER BY PeriodNo;""", r -> r.getInt(0),
                p("@Y", fiscalYear), p("@P", periodNo), p("@Open", Codes.PeriodOpen));

        if (!openPrior.isEmpty())
            checks.add(new ClosingCheck(true, "前月以前の締め",
                    "先に第" + joinInts(openPrior) + "期間を締めてください。"));

        var draftJournals = Conv.toInt(db.scalar("""

                SELECT COUNT(*) FROM dbo.t_journal
                WHERE FiscalYear = @Y AND PeriodNo = @P AND Status = @Draft;""",
                p("@Y", fiscalYear), p("@P", periodNo), p("@Draft", Codes.JnlDraft)));

        if (draftJournals > 0)
            checks.add(new ClosingCheck(true, "未転記の仕訳",
                    "未転記の仕訳が " + draftJournals + " 件あります。転記または削除してください。"));

        var pendingExpense = Conv.toInt(db.scalar("""

                SELECT COUNT(*) FROM dbo.t_expense_request
                WHERE RequestDate BETWEEN @From AND @To AND Status IN (@Pending, @Returned);""",
                p("@From", period.startDate), p("@To", period.endDate),
                p("@Pending", Codes.ReqPending), p("@Returned", Codes.ReqReturned)));

        if (pendingExpense > 0)
            checks.add(new ClosingCheck(false, "承認途中の経費申請",
                    "承認待ち・差戻し中の経費申請が " + pendingExpense + " 件あります。締め後は当月付けで仕訳できません。"));

        var unjournalized = Conv.toInt(db.scalar("""

                SELECT COUNT(*) FROM dbo.t_expense_request
                WHERE RequestDate BETWEEN @From AND @To AND Status = @Approved AND JournalId IS NULL;""",
                p("@From", period.startDate), p("@To", period.endDate), p("@Approved", Codes.ReqApproved)));

        if (unjournalized > 0)
            checks.add(new ClosingCheck(true, "仕訳未起票の経費申請",
                    "承認済みで未起票の経費申請が " + unjournalized + " 件あります。仕訳起票を済ませてください。"));

        var tb = report.getTrialBalance(fiscalYear, 1, periodNo);
        var dr = Dec.sum(tb, TrialBalanceRow::totalDebit);
        var cr = Dec.sum(tb, TrialBalanceRow::totalCredit);
        if (dr.compareTo(cr) != 0)
            checks.add(new ClosingCheck(true, "貸借不一致",
                    "試算表の借方合計 " + Fmt.n0(dr) + " 円と貸方合計 " + Fmt.n0(cr) + " 円が一致していません。"));
        else
            checks.add(new ClosingCheck(false, "貸借一致", "借方・貸方とも " + Fmt.n0(dr) + " 円で一致しています。"));

        return checks;
    }

    private static String blockingMessage(String head, List<ClosingCheck> blocking) {
        return head + "\n\n" + blocking.stream().map(c -> "・" + c.title + " : " + c.detail)
                .collect(Collectors.joining("\n"));
    }

    /** 月次締めを実行する。 */
    public void closeMonthly(User actor, int fiscalYear, int periodNo) {
        requireAccounting(actor);

        var blocking = checkMonthlyClosing(fiscalYear, periodNo).stream().filter(c -> c.isBlocking).toList();
        if (!blocking.isEmpty())
            throw new BusinessException(blockingMessage("月次締めができません。", blocking));

        db.execute("""

                UPDATE dbo.m_fiscal_period
                SET Status = @Closed, ClosedAt = SYSDATETIME(), ClosedByUserId = @User
                WHERE FiscalYear = @Y AND PeriodNo = @P;""",
                p("@Closed", Codes.PeriodClosed), p("@User", actor.userId),
                p("@Y", fiscalYear), p("@P", periodNo));

        audit.log(actor, "PERIOD_CLOSED", "PERIOD", fiscalYear + "-" + periodNo);
    }

    /** 月次締めを取り消す。後続の期間が締まっている場合は不可。 */
    public void reopenMonthly(User actor, int fiscalYear, int periodNo, String reason) {
        requireAccounting(actor);
        if (reason == null || reason.isBlank())
            throw new BusinessException("締め解除の理由を入力してください。");

        var year = master.getFiscalYear(fiscalYear);
        if (year != null && Codes.YearClosed.equals(year.status))
            throw new BusinessException(fiscalYear + "年度は決算確定済みのため、締め解除できません。");

        var laterClosed = db.query("""

                SELECT PeriodNo FROM dbo.m_fiscal_period
                WHERE FiscalYear = @Y AND PeriodNo > @P AND Status = @Closed
                ORDER BY PeriodNo;""", r -> r.getInt(0),
                p("@Y", fiscalYear), p("@P", periodNo), p("@Closed", Codes.PeriodClosed));

        if (!laterClosed.isEmpty())
            throw new BusinessException("第" + joinInts(laterClosed) + "期間が締め済みです。新しい期間から順に解除してください。");

        db.execute("""

                UPDATE dbo.m_fiscal_period
                SET Status = @Open, ClosedAt = NULL, ClosedByUserId = NULL
                WHERE FiscalYear = @Y AND PeriodNo = @P;""",
                p("@Open", Codes.PeriodOpen), p("@Y", fiscalYear), p("@P", periodNo));

        audit.log(actor, "PERIOD_REOPENED", "PERIOD", fiscalYear + "-" + periodNo, reason);
    }

    /*================================================================
     * 決算
     *==============================================================*/

    /** 決算確定の事前チェック。 */
    public List<ClosingCheck> checkYearClosing(int fiscalYear) {
        var checks = new ArrayList<ClosingCheck>();

        var year = master.getFiscalYear(fiscalYear);
        if (year == null) {
            checks.add(new ClosingCheck(true, "会計年度", fiscalYear + "年度が存在しません。"));
            return checks;
        }

        if (Codes.YearClosed.equals(year.status))
            checks.add(new ClosingCheck(true, "会計年度", fiscalYear + "年度は既に決算確定済みです。"));

        var openPeriods = db.query("""

                SELECT PeriodNo FROM dbo.m_fiscal_period
                WHERE FiscalYear = @Y AND PeriodNo <= 12 AND Status = @Open
                ORDER BY PeriodNo;""", r -> r.getInt(0), p("@Y", fiscalYear), p("@Open", Codes.PeriodOpen));

        if (!openPeriods.isEmpty())
            checks.add(new ClosingCheck(true, "月次締め",
                    "第" + joinInts(openPeriods) + "期間が未締めです。すべての月次締めを完了してください。"));

        var draft = Conv.toInt(db.scalar(
                "SELECT COUNT(*) FROM dbo.t_journal WHERE FiscalYear = @Y AND Status = @Draft;",
                p("@Y", fiscalYear), p("@Draft", Codes.JnlDraft)));
        if (draft > 0)
            checks.add(new ClosingCheck(true, "未転記の仕訳", "未転記の仕訳が " + draft + " 件あります。"));

        var alreadyTransferred = Conv.toInt(db.scalar(
                "SELECT COUNT(*) FROM dbo.t_journal WHERE FiscalYear = @Y AND JournalType = @Transfer AND Status = @Posted;",
                p("@Y", fiscalYear), p("@Transfer", Codes.JnlTransfer), p("@Posted", Codes.JnlPosted)));
        if (alreadyTransferred > 0)
            checks.add(new ClosingCheck(true, "損益振替", "損益振替仕訳が既に " + alreadyTransferred + " 件作成されています。"));

        var netIncome = report.getNetIncome(fiscalYear, 13);
        checks.add(new ClosingCheck(false, "当期純利益",
                Fmt.n0(netIncome) + " 円 (" + (netIncome.signum() >= 0 ? "利益" : "損失") + ") を繰越利益剰余金へ振り替えます。"));

        var tb = report.getTrialBalance(fiscalYear, 1, 13);
        var dr = Dec.sum(tb, TrialBalanceRow::totalDebit);
        var cr = Dec.sum(tb, TrialBalanceRow::totalCredit);
        if (dr.compareTo(cr) != 0)
            checks.add(new ClosingCheck(true, "貸借不一致", "借方 " + Fmt.n0(dr) + " 円 / 貸方 " + Fmt.n0(cr) + " 円が一致していません。"));

        var nextYear = master.getFiscalYear(fiscalYear + 1);
        checks.add(new ClosingCheck(false, "次年度",
                nextYear == null
                        ? (fiscalYear + 1) + "年度は未作成です。決算確定時に自動作成します。"
                        : (fiscalYear + 1) + "年度は作成済みです。期首残高を再生成します。"));

        return checks;
    }

    private record PlBalance(String code, String name, int type, BigDecimal raw) { }

    private record CarryBalance(String code, String dept, BigDecimal net) { }

    /**
     * 決算を確定する。
     *  1. 損益振替仕訳 (収益・費用 → 損益 → 繰越利益剰余金) を作成し転記する
     *  2. 次年度を作成し、貸借対照表科目の残高を次年度の期首残高として繰り越す
     *  3. 会計年度を CLOSED にする
     */
    public CloseResult closeFiscalYear(User actor, int fiscalYear) {
        requireAccounting(actor);

        var blocking = checkYearClosing(fiscalYear).stream().filter(c -> c.isBlocking).toList();
        if (!blocking.isEmpty())
            throw new BusinessException(blockingMessage("決算確定ができません。", blocking));

        var year = master.getFiscalYear(fiscalYear);

        return db.inTransaction(tx -> {
            var accIncomeSummary = MasterService.getConfig(tx, Codes.CfgAccIncomeSummary, "9990");
            var accRetained = MasterService.getConfig(tx, Codes.CfgAccRetainedEarn, "3310");

            /*--- 1. 損益振替 ---------------------------------------*/
            var plBalances = Database.query(tx, """

                    SELECT l.AccountCode, a.AccountName, a.AccountType,
                           SUM(l.DebitAmount) - SUM(l.CreditAmount) AS RawBalance
                    FROM dbo.v_journal_line_ext l
                    INNER JOIN dbo.m_account a ON a.AccountCode = l.AccountCode
                    WHERE l.Status = @Posted AND l.FiscalYear = @Y
                      AND l.StatementType = @Pl AND ISNULL(l.PlCategory, N'') <> N'SUMM'
                      AND l.JournalType NOT IN (@Transfer, @Carry)
                    GROUP BY l.AccountCode, a.AccountName, a.AccountType
                    HAVING SUM(l.DebitAmount) - SUM(l.CreditAmount) <> 0;""",
                    r -> new PlBalance(r.getString(0), r.getString(1), r.getByte(2), r.getDecimal(3)),
                    p("@Posted", Codes.JnlPosted), p("@Y", fiscalYear), p("@Pl", Codes.StPl),
                    p("@Transfer", Codes.JnlTransfer), p("@Carry", Codes.JnlCarry));

            var transfer = new Journal();
            transfer.journalDate = year.endDate;
            transfer.journalType = Codes.JnlTransfer;
            transfer.description = fiscalYear + "年度 損益振替";
            transfer.status = Codes.JnlPosted;
            transfer.sourceType = "CLOSING";
            transfer.sourceId = fiscalYear;

            var summaryCredit = BigDecimal.ZERO;   // 損益勘定の貸方 (＝収益)
            var summaryDebit = BigDecimal.ZERO;    // 損益勘定の借方 (＝費用)

            for (var b : plBalances.stream().sorted(Comparator.comparing(PlBalance::code)).toList()) {
                // 残高を反対側に計上して各科目をゼロにする
                if (b.raw().signum() < 0) {
                    // 貸方残 (収益) → 借方に振替
                    transfer.lines.add(line(Codes.Debit, b.code(), b.raw().negate(), b.name() + " 損益振替"));
                    summaryCredit = summaryCredit.add(b.raw().negate());
                } else {
                    // 借方残 (費用) → 貸方に振替
                    transfer.lines.add(line(Codes.Credit, b.code(), b.raw(), b.name() + " 損益振替"));
                    summaryDebit = summaryDebit.add(b.raw());
                }
            }

            if (summaryCredit.signum() > 0) {
                transfer.lines.add(line(Codes.Credit, accIncomeSummary, summaryCredit, "収益 → 損益"));
            }

            if (summaryDebit.signum() > 0) {
                transfer.lines.add(line(Codes.Debit, accIncomeSummary, summaryDebit, "費用 → 損益"));
            }

            // 損益 → 繰越利益剰余金
            var netIncome = summaryCredit.subtract(summaryDebit);
            if (netIncome.signum() > 0) {
                transfer.lines.add(line(Codes.Debit, accIncomeSummary, netIncome, "当期純利益 振替"));
                transfer.lines.add(line(Codes.Credit, accRetained, netIncome, "当期純利益 繰越利益剰余金へ"));
            } else if (netIncome.signum() < 0) {
                transfer.lines.add(line(Codes.Credit, accIncomeSummary, netIncome.negate(), "当期純損失 振替"));
                transfer.lines.add(line(Codes.Debit, accRetained, netIncome.negate(), "当期純損失 繰越利益剰余金へ"));
            }

            if (transfer.lines.size() < 2)
                throw new BusinessException("振り替える損益がありません。仕訳の登録状況を確認してください。");

            transfer.recalculate();
            var transferId = JournalService.createInternal(tx, actor, transfer);
            Database.execute(tx, """

                    UPDATE dbo.t_journal SET Status = @Posted, PostedAt = SYSDATETIME(), PostedByUserId = @User
                    WHERE JournalId = @Id;""",
                    p("@Posted", Codes.JnlPosted), p("@User", actor.userId), p("@Id", transferId));

            /*--- 2. 次年度の作成と期首残高の繰越 --------------------*/
            var nextYear = fiscalYear + 1;
            ensureFiscalYear(tx, nextYear, year.endDate.plusDays(1));

            var carry = Database.query(tx, """

                    SELECT AccountCode, DeptCode, SUM(Dr) - SUM(Cr) AS Net
                    FROM (
                        SELECT AccountCode, DeptCode, DebitAmount AS Dr, CreditAmount AS Cr
                        FROM dbo.t_opening_balance WHERE FiscalYear = @Y
                        UNION ALL
                        SELECT l.AccountCode, l.DeptCode, l.DebitAmount, l.CreditAmount
                        FROM dbo.v_journal_line_ext l
                        WHERE l.Status = @Posted AND l.FiscalYear = @Y
                          AND l.StatementType = @Bs AND l.JournalType <> @Carry
                    ) x
                    GROUP BY AccountCode, DeptCode
                    HAVING SUM(Dr) - SUM(Cr) <> 0;""",
                    r -> new CarryBalance(r.getString(0), r.getString(1), r.getDecimal(2)),
                    p("@Y", fiscalYear), p("@Posted", Codes.JnlPosted),
                    p("@Bs", Codes.StBs), p("@Carry", Codes.JnlCarry));

            Database.execute(tx,
                    "DELETE FROM dbo.t_opening_balance WHERE FiscalYear = @Y;", p("@Y", nextYear));

            for (var c : carry) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_opening_balance (FiscalYear, AccountCode, DeptCode, DebitAmount, CreditAmount)
                        VALUES (@Y, @Acc, @Dept, @Dr, @Cr);""",
                        p("@Y", nextYear), p("@Acc", c.code()), p("@Dept", c.dept()),
                        p("@Dr", c.net().signum() > 0 ? c.net() : BigDecimal.ZERO),
                        p("@Cr", c.net().signum() < 0 ? c.net().negate() : BigDecimal.ZERO));
            }

            var carryDr = Dec.sum(carry.stream().filter(c -> c.net().signum() > 0).toList(), CarryBalance::net);
            var carryCr = Dec.sum(carry.stream().filter(c -> c.net().signum() < 0).toList(), c -> c.net().negate());
            if (carryDr.compareTo(carryCr) != 0)
                throw new BusinessException(
                        "繰越残高の貸借が一致しません (借方 " + Fmt.n0(carryDr) + " 円 / 貸方 " + Fmt.n0(carryCr) + " 円)。処理を中止しました。");

            /*--- 3. 年度・期間のクローズ ----------------------------*/
            Database.execute(tx, """

                    UPDATE dbo.m_fiscal_period
                    SET Status = @Closed, ClosedAt = SYSDATETIME(), ClosedByUserId = @User
                    WHERE FiscalYear = @Y AND Status = @Open;""",
                    p("@Closed", Codes.PeriodClosed), p("@Open", Codes.PeriodOpen),
                    p("@User", actor.userId), p("@Y", fiscalYear));

            Database.execute(tx, """

                    UPDATE dbo.m_fiscal_year
                    SET Status = @Closed, ClosedAt = SYSDATETIME(), ClosedByUserId = @User
                    WHERE FiscalYear = @Y;""",
                    p("@Closed", Codes.YearClosed), p("@User", actor.userId), p("@Y", fiscalYear));

            Database.execute(tx, """

                    UPDATE dbo.m_system_config SET ConfigValue = @V, UpdatedAt = SYSDATETIME()
                    WHERE ConfigKey = @K;""",
                    p("@V", String.valueOf(nextYear)), p("@K", Codes.CfgCurrentFiscalYear));

            AuditService.log(tx, actor, "YEAR_CLOSED", "FISCAL_YEAR", String.valueOf(fiscalYear),
                    "当期純利益 " + Fmt.n0(netIncome) + "円 / 繰越 " + carry.size() + "件 / 振替仕訳ID " + transferId);

            return new CloseResult(transferId, nextYear);
        });
    }

    private static JournalLine line(char drCr, String accountCode, BigDecimal amount, String description) {
        var l = new JournalLine();
        l.drCr = drCr;
        l.accountCode = accountCode;
        l.deptCode = Codes.DeptCommon;
        l.amount = amount;
        l.description = description;
        return l;
    }

    /** 会計年度と12+1期間を作成する (既存ならなにもしない)。 */
    public static void ensureFiscalYear(DbTx tx, int fiscalYear, LocalDate startDate) {
        var exists = Database.scalar(tx,
                "SELECT 1 FROM dbo.m_fiscal_year WHERE FiscalYear = @Y;", p("@Y", fiscalYear));
        if (exists != null) return;

        var endDate = startDate.plusYears(1).plusDays(-1);

        Database.execute(tx, """

                INSERT INTO dbo.m_fiscal_year (FiscalYear, StartDate, EndDate, Status)
                VALUES (@Y, @Start, @End, @Open);""",
                p("@Y", fiscalYear), p("@Start", startDate), p("@End", endDate), p("@Open", Codes.YearOpen));

        for (var pn = 1; pn <= 12; pn++) {
            var ps = startDate.plusMonths(pn - 1);
            var pe = LocalDate.of(ps.getYear(), ps.getMonthValue(), YearMonth.of(ps.getYear(), ps.getMonthValue()).lengthOfMonth());
            Database.execute(tx, """

                    INSERT INTO dbo.m_fiscal_period (FiscalYear, PeriodNo, StartDate, EndDate, Status)
                    VALUES (@Y, @P, @Start, @End, @Open);""",
                    p("@Y", fiscalYear), p("@P", pn), p("@Start", ps), p("@End", pe), p("@Open", Codes.PeriodOpen));
        }

        Database.execute(tx, """

                INSERT INTO dbo.m_fiscal_period (FiscalYear, PeriodNo, StartDate, EndDate, Status)
                VALUES (@Y, 13, @End, @End, @Open);""",
                p("@Y", fiscalYear), p("@End", endDate), p("@Open", Codes.PeriodOpen));
    }

    /** 会計年度を手動で追加する。 */
    public void createFiscalYear(User actor, int fiscalYear, LocalDate startDate) {
        requireAccounting(actor);
        db.inTransaction(tx -> {
            ensureFiscalYear(tx, fiscalYear, startDate);
            AuditService.log(tx, actor, "FISCAL_YEAR_CREATED", "FISCAL_YEAR", String.valueOf(fiscalYear));
        });
    }

    /** 期首残高を手入力で登録・更新する (開始残高の初期設定用)。 */
    public void saveOpeningBalances(User actor, int fiscalYear, List<OpeningBalance> balances) {
        requireAccounting(actor);

        var list = balances.stream().filter(b -> b.debitAmount.signum() != 0 || b.creditAmount.signum() != 0).toList();
        var dr = Dec.sum(list, b -> b.debitAmount);
        var cr = Dec.sum(list, b -> b.creditAmount);
        if (dr.compareTo(cr) != 0)
            throw new BusinessException("期首残高の貸借が一致していません (借方 " + Fmt.n0(dr) + " 円 / 貸方 " + Fmt.n0(cr) + " 円)。");

        var year = master.getFiscalYear(fiscalYear);
        if (year == null) throw new BusinessException(fiscalYear + "年度が存在しません。");
        if (year.isClosed())
            throw new BusinessException(fiscalYear + "年度は決算確定済みのため変更できません。");

        db.inTransaction(tx -> {
            Database.execute(tx, "DELETE FROM dbo.t_opening_balance WHERE FiscalYear = @Y;", p("@Y", fiscalYear));
            for (var b : list) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_opening_balance (FiscalYear, AccountCode, DeptCode, DebitAmount, CreditAmount)
                        VALUES (@Y, @Acc, @Dept, @Dr, @Cr);""",
                        p("@Y", fiscalYear), p("@Acc", b.accountCode),
                        p("@Dept", b.deptCode == null || b.deptCode.isBlank() ? Codes.DeptCommon : b.deptCode),
                        p("@Dr", b.debitAmount), p("@Cr", b.creditAmount));
            }
            AuditService.log(tx, actor, "OPENING_BALANCE_SAVED", "FISCAL_YEAR", String.valueOf(fiscalYear),
                    list.size() + "件 / 借方 " + Fmt.n0(dr) + "円");
        });
    }

    public List<OpeningBalance> getOpeningBalances(int fiscalYear) {
        return db.query("""

                SELECT o.FiscalYear, o.AccountCode, a.AccountName, o.DeptCode, o.DebitAmount, o.CreditAmount
                FROM dbo.t_opening_balance o
                INNER JOIN dbo.m_account a ON a.AccountCode = o.AccountCode
                WHERE o.FiscalYear = @Y
                ORDER BY a.DisplayOrder, o.AccountCode, o.DeptCode;""", r -> {
            var b = new OpeningBalance();
            b.fiscalYear = r.getInt("FiscalYear");
            b.accountCode = r.getString("AccountCode");
            b.accountName = r.getStringOrNull("AccountName");
            b.deptCode = r.getString("DeptCode");
            b.debitAmount = r.getDecimal("DebitAmount");
            b.creditAmount = r.getDecimal("CreditAmount");
            return b;
        }, p("@Y", fiscalYear));
    }

    private static void requireAccounting(User actor) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("締め処理を実行する権限がありません。経理担当者に依頼してください。");
    }
}
