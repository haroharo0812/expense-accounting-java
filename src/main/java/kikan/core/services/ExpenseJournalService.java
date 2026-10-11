package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.models.Codes;
import kikan.core.models.ExpenseLine;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

import static kikan.core.data.Database.p;

/**
 * 経費精算 → 会計 の連携。承認済みの申請から仕訳と債務を自動起票する。
 *
 * <pre>
 * 仕訳パターン (税抜経理方式)
 *
 *  ■ 立替精算 (REIMBURSE)
 *     借) 各費用科目        税抜額 + 控除対象外消費税
 *     借) 仮払消費税等      控除対象消費税
 *        貸) 未払金 (従業員)  税込合計
 *
 *  ■ 仮払精算 (ADVANCE)
 *     借) 各費用科目 / 仮払消費税等
 *        貸) 仮払金          仮払額
 *     ・精算額 &gt; 仮払額 : 貸) 未払金 (差額)      … 追加支給
 *     ・精算額 &lt; 仮払額 : 借) 未収入金 (差額)    … 返金対象
 *
 *  ■ 法人カード (CARD)
 *     借) 各費用科目 / 仮払消費税等
 *        貸) 未払金 (カード会社)  税込合計
 * </pre>
 */
public final class ExpenseJournalService {
    private final Database db;
    private final AuditService audit;
    private final ExpenseService expense;

    public ExpenseJournalService(Database db, AuditService audit, ExpenseService expense) {
        this.db = db;
        this.audit = audit;
        this.expense = expense;
    }

    /**
     * 承認済みの申請から仕訳 (未転記) と債務を起票する。戻り値は JournalId。
     *
     * @param journalDate 計上日。null なら承認完了日 (なければ申請日)。
     */
    public int journalize(User actor, int requestId, LocalDate journalDate) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("仕訳を起票する権限がありません。経理担当者に依頼してください。");

        return db.inTransaction((DbTx tx) -> journalizeInternal(tx, actor, requestId, journalDate));
    }

    public int journalize(User actor, int requestId) {
        return journalize(actor, requestId, null);
    }

    /** C# の (List&lt;int&gt; JournalIds, List&lt;string&gt; Errors)。 */
    public record JournalizeManyResult(List<Integer> journalIds, List<String> errors) { }

    /** 複数申請の一括起票。 */
    public JournalizeManyResult journalizeMany(User actor, Iterable<Integer> requestIds, LocalDate journalDate) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("仕訳を起票する権限がありません。経理担当者に依頼してください。");

        var ids = new ArrayList<Integer>();
        var errors = new ArrayList<String>();

        for (var reqId : requestIds) {
            try {
                ids.add(db.inTransaction((DbTx tx) -> journalizeInternal(tx, actor, reqId, journalDate)));
            } catch (BusinessException ex) {
                errors.add("申請ID " + reqId + ": " + ex.getMessage());
            }
        }
        return new JournalizeManyResult(ids, errors);
    }

    public JournalizeManyResult journalizeMany(User actor, Iterable<Integer> requestIds) {
        return journalizeMany(actor, requestIds, null);
    }

    private record ReqInfo(int id, String no, int applicantId, String applicantName, String deptCode,
                           LocalDate requestDate, String title, String paymentMethod, BigDecimal advanceAmount,
                           String partnerCode, BigDecimal totalAmount, BigDecimal totalTax, String status,
                           LocalDate completedAt, Integer journalId) { }

    private record LineInfo(int lineNo, String accountCode, String deptCode, String partnerCode, String description,
                            BigDecimal amount, String taxCode, BigDecimal netAmount, BigDecimal deductibleTax,
                            BigDecimal nonDeductibleTax) { }

    private record GroupKey(String accountCode, String deptCode) { }

    /** C# の GroupBy(l =&gt; (AccountCode, DeptCode)).OrderBy(AccountCode).ThenBy(DeptCode)。 */
    private static <T> List<Map.Entry<GroupKey, List<T>>> groupByAccountDept(List<T> lines, Function<T, GroupKey> key) {
        var map = new LinkedHashMap<GroupKey, List<T>>();
        for (var l : lines) map.computeIfAbsent(key.apply(l), k -> new ArrayList<>()).add(l);
        var list = new ArrayList<>(map.entrySet());
        list.sort(Comparator.comparing((Map.Entry<GroupKey, List<T>> e) -> e.getKey().accountCode())
                .thenComparing(e -> e.getKey().deptCode()));
        return list;
    }

    private static <T, V> long distinctCount(List<T> items, Function<T, V> f) {
        var set = new LinkedHashSet<V>();
        for (var i : items) set.add(f.apply(i));
        return set.size();
    }

    private static <T> String joinDistinct(List<T> items, Function<T, String> f) {
        var set = new LinkedHashSet<String>();
        for (var i : items) set.add(f.apply(i));
        return String.join(" / ", set.stream().map(s -> s == null ? "" : s).toList());
    }

    private int journalizeInternal(DbTx tx, User actor, int requestId, LocalDate journalDate) {
        var req = Database.queryFirst(tx, """

                SELECT r.RequestId, r.RequestNo, r.ApplicantUserId, u.UserName AS ApplicantName, r.DeptCode,
                       r.RequestDate, r.Title, r.PaymentMethod, r.AdvanceAmount, r.PartnerCode,
                       r.TotalAmount, r.TotalTax, r.TotalNet, r.Status, r.CompletedAt, r.JournalId,
                       u.BankCode, u.BranchCode, u.BankAccountType, u.BankAccountNo, u.BankAccountKana
                FROM dbo.t_expense_request r WITH (UPDLOCK)
                INNER JOIN dbo.m_user u ON u.UserId = r.ApplicantUserId
                WHERE r.RequestId = @Id;""", r -> new ReqInfo(
                r.getInt("RequestId"),
                r.getString("RequestNo"),
                r.getInt("ApplicantUserId"),
                r.getString("ApplicantName"),
                r.getString("DeptCode"),
                r.getDate("RequestDate"),
                r.getString("Title"),
                r.getString("PaymentMethod"),
                r.getDecimal("AdvanceAmount"),
                r.getStringOrNull("PartnerCode"),
                r.getDecimal("TotalAmount"),
                r.getDecimal("TotalTax"),
                r.getString("Status"),
                r.getDateOrNull("CompletedAt"),
                r.getIntOrNull("JournalId")), p("@Id", requestId));
        if (req == null) throw new BusinessException("対象の申請が見つかりません。");

        if (!Codes.ReqApproved.equals(req.status()))
            throw new BusinessException(req.no() + " : ステータスが「" + Codes.requestStatusName(req.status()) + "」です。承認済みの申請のみ起票できます。");

        if (req.journalId() != null)
            throw new BusinessException(req.no() + " : 既に仕訳が起票されています。");

        var lines = Database.query(tx, """

                SELECT [LineNo], ExpenseDate, CategoryCode, AccountCode, DeptCode, PartnerCode, Description,
                       Amount, TaxCode, TaxAmount, NetAmount, DeductibleTax, NonDeductibleTax
                FROM dbo.t_expense_line WHERE RequestId = @Id ORDER BY [LineNo];""", r -> new LineInfo(
                r.getInt("LineNo"),
                r.getString("AccountCode"),
                r.getString("DeptCode"),
                r.getStringOrNull("PartnerCode"),
                r.getString("Description"),
                r.getDecimal("Amount"),
                r.getString("TaxCode"),
                r.getDecimal("NetAmount"),
                r.getDecimal("DeductibleTax"),
                r.getDecimal("NonDeductibleTax")), p("@Id", requestId));

        if (lines.isEmpty())
            throw new BusinessException(req.no() + " : 明細がありません。");

        var accInputTax = MasterService.getConfig(tx, Codes.CfgAccInputTax, "1210");
        var accAdvance = MasterService.getConfig(tx, Codes.CfgAccAdvance, "1160");
        var accPayable = MasterService.getConfig(tx, Codes.CfgAccPayableOther, "2120");
        var accReceivable = MasterService.getConfig(tx, Codes.CfgAccReceivableOther, "1180");

        var date = journalDate != null ? journalDate : req.completedAt() != null ? req.completedAt() : req.requestDate();

        var journal = new Journal();
        journal.journalDate = date;
        journal.journalType = Codes.JnlExpense;
        journal.description = "経費精算 " + req.no() + " " + req.title() + " (" + req.applicantName() + ")";
        journal.status = Codes.JnlDraft;
        journal.sourceType = "EXPENSE_REQUEST";
        journal.sourceId = requestId;

        /*--- 借方 : 費用 (勘定科目 × 部門で集約) ---*/
        var groups = groupByAccountDept(lines, l -> new GroupKey(l.accountCode(), l.deptCode()));

        for (var g : groups) {
            var items = g.getValue();
            var amount = Dec.sum(items, l -> l.netAmount().add(l.nonDeductibleTax()));
            if (amount.signum() == 0) continue;

            var jl = new JournalLine();
            jl.drCr = Codes.Debit;
            jl.accountCode = g.getKey().accountCode();
            jl.deptCode = g.getKey().deptCode();
            jl.partnerCode = distinctCount(items, LineInfo::partnerCode) == 1 ? items.get(0).partnerCode() : null;
            jl.amount = amount;
            jl.taxCode = distinctCount(items, LineInfo::taxCode) == 1 ? items.get(0).taxCode() : null;
            jl.taxAmount = Dec.sum(items, LineInfo::deductibleTax);
            jl.description = shorten(joinDistinct(items, LineInfo::description), 200);
            journal.lines.add(jl);
        }

        /*--- 借方 : 仮払消費税等 ---*/
        var inputTax = Dec.sum(lines, LineInfo::deductibleTax);
        if (inputTax.signum() > 0) {
            var jl = new JournalLine();
            jl.drCr = Codes.Debit;
            jl.accountCode = accInputTax;
            jl.deptCode = Codes.DeptCommon;
            jl.amount = inputTax;
            jl.description = "経費精算 " + req.no() + " 消費税";
            journal.lines.add(jl);
        }

        var debitTotal = Dec.sum(journal.lines, l -> l.amount);

        /*--- 貸方 ---*/
        Integer payableId = null;
        BigDecimal payableAmount = BigDecimal.ZERO;
        String payeeType = Codes.PayeeEmployee;
        String payeePartner = null;

        switch (req.paymentMethod()) {
            case Codes.PayReimburse -> {
                journal.lines.add(line(Codes.Credit, accPayable, Codes.DeptCommon, null, debitTotal, req.applicantName() + " 立替分"));
                payableAmount = debitTotal;
                payeeType = Codes.PayeeEmployee;
            }

            case Codes.PayAdvance -> {
                journal.lines.add(line(Codes.Credit, accAdvance, req.deptCode(), null, req.advanceAmount(), req.applicantName() + " 仮払金精算"));

                var diff = debitTotal.subtract(req.advanceAmount());
                if (diff.signum() > 0) {
                    journal.lines.add(line(Codes.Credit, accPayable, Codes.DeptCommon, null, diff, req.applicantName() + " 仮払超過分 (追加支給)"));
                    payableAmount = diff;
                    payeeType = Codes.PayeeEmployee;
                } else if (diff.signum() < 0) {
                    journal.lines.add(line(Codes.Debit, accReceivable, Codes.DeptCommon, null, diff.negate(), req.applicantName() + " 仮払残 (返金予定)"));
                }
            }

            case Codes.PayCard -> {
                if (req.partnerCode() == null || req.partnerCode().isBlank())
                    throw new BusinessException(req.no() + " : 法人カードの取引先 (カード会社) が設定されていません。");

                journal.lines.add(line(Codes.Credit, accPayable, Codes.DeptCommon, req.partnerCode(), debitTotal, "法人カード利用分"));
                payableAmount = debitTotal;
                payeeType = Codes.PayeePartner;
                payeePartner = req.partnerCode();
            }

            default -> throw new BusinessException(req.no() + " : 支払方法 '" + req.paymentMethod() + "' に対応する仕訳パターンがありません。");
        }

        var journalId = JournalService.createInternal(tx, actor, journal);

        /*--- 債務の登録 ---*/
        if (payableAmount.signum() > 0) {
            var dueDate = LocalDate.of(date.getYear(), date.getMonthValue(), 1).plusMonths(2).plusDays(-1); // 翌月末
            var payableNo = NumberGenerator.nextPayableNo(tx, date);

            var pid = Database.scalar(tx, """

                    INSERT INTO dbo.t_payable
                     (PayableNo, PayeeType, PayeeUserId, PayeePartnerCode, SourceType, SourceId,
                      AccountCode, DueDate, Amount, PaidAmount, Status, Description)
                    OUTPUT INSERTED.PayableId
                    VALUES (@No, @Type, @UserId, @Partner, @SrcType, @SrcId, @Acc, @Due, @Amount, 0, @Status, @Desc);""",
                    p("@No", payableNo),
                    p("@Type", payeeType),
                    p("@UserId", Codes.PayeeEmployee.equals(payeeType) ? (Integer) req.applicantId() : null),
                    p("@Partner", payeePartner),
                    p("@SrcType", "EXPENSE_REQUEST"),
                    p("@SrcId", requestId),
                    p("@Acc", accPayable),
                    p("@Due", dueDate),
                    p("@Amount", payableAmount),
                    p("@Status", Codes.PayableOpen),
                    p("@Desc", "経費精算 " + req.no() + " " + req.title()));

            payableId = Conv.toInt(pid);
        }

        Database.execute(tx, """

                UPDATE dbo.t_expense_request
                SET Status = @Status, JournalId = @Jid, PayableId = @Pid,
                    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE RequestId = @Id;""",
                p("@Status", Codes.ReqJournalized), p("@Jid", journalId), p("@Pid", payableId),
                p("@User", actor.userId), p("@Id", requestId));

        Database.execute(tx, """

                INSERT INTO dbo.t_approval_history (RequestId, StepNo, ActionCode, ActorUserId, Comment)
                VALUES (@Req, 0, @Action, @User, @Comment);""",
                p("@Req", requestId), p("@Action", Codes.ActJournal), p("@User", actor.userId),
                p("@Comment", "仕訳 " + journal.journalNo + " を起票 (計上日 " + Fmt.d(date, "yyyy/MM/dd") + ")"));

        AuditService.log(tx, actor, "EXPENSE_JOURNALIZED", "EXPENSE", Integer.toString(requestId),
                req.no() + " → 仕訳 " + journal.journalNo + " / " + Fmt.n0(debitTotal) + "円");

        return journalId;
    }

    private static JournalLine line(char drCr, String account, String dept, String partner, BigDecimal amount, String desc) {
        var l = new JournalLine();
        l.drCr = drCr;
        l.accountCode = account;
        l.deptCode = dept;
        l.partnerCode = partner;
        l.amount = amount;
        l.description = desc;
        return l;
    }

    private record UnjReq(String no, String status, Integer journalId, Integer payableId) { }

    private record SrcJournal(String no, LocalDate date, String type, String desc) { }

    /**
     * 起票済みの仕訳を取消して、申請を「承認済 (未起票)」に戻す。
     * 転記済みの場合は赤伝を作成する。
     */
    public void unjournalize(User actor, int requestId, String reason) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("権限がありません。");
        if (reason == null || reason.isBlank())
            throw new BusinessException("取消理由を入力してください。");

        db.inTransaction(tx -> {
            var req = Database.queryFirst(tx, """

                    SELECT RequestNo, Status, JournalId, PayableId
                    FROM dbo.t_expense_request WITH (UPDLOCK) WHERE RequestId = @Id;""",
                    r -> new UnjReq(
                            r.getString(0),
                            r.getString(1),
                            r.isDBNull(2) ? null : r.getInt(2),
                            r.isDBNull(3) ? null : r.getInt(3)), p("@Id", requestId));
            if (req == null) throw new BusinessException("対象の申請が見つかりません。");

            if (!Codes.ReqJournalized.equals(req.status()))
                throw new BusinessException("ステータスが「" + Codes.requestStatusName(req.status()) + "」のため取消できません。支払済みの場合は支払を先に取消してください。");

            if (req.journalId() == null)
                throw new BusinessException("紐づく仕訳がありません。");

            if (req.payableId() != null) {
                int payableId = req.payableId();
                var paid = Database.scalar(tx,
                        "SELECT PaidAmount FROM dbo.t_payable WHERE PayableId = @Id;", p("@Id", payableId));
                if (paid instanceof BigDecimal pa && pa.signum() > 0)
                    throw new BusinessException("既に一部または全部が支払われています。支払を先に取消してください。");

                Database.execute(tx,
                        "UPDATE dbo.t_payable SET Status = @Status WHERE PayableId = @Id;",
                        p("@Status", Codes.PayableCanceled), p("@Id", payableId));
            }

            var jStatus = Database.scalar(tx,
                    "SELECT Status FROM dbo.t_journal WHERE JournalId = @Id;", p("@Id", req.journalId())) instanceof String s ? s : null;

            if (Codes.JnlDraft.equals(jStatus)) {
                Database.execute(tx,
                        "UPDATE dbo.t_expense_request SET JournalId = NULL WHERE RequestId = @Id;", p("@Id", requestId));
                Database.execute(tx,
                        "DELETE FROM dbo.t_journal WHERE JournalId = @Id;", p("@Id", req.journalId()));
            } else if (Codes.JnlPosted.equals(jStatus)) {
                // 転記済みは削除せず、赤伝で取消す
                var src = Database.queryFirst(tx, """

                        SELECT JournalNo, JournalDate, JournalType, Description FROM dbo.t_journal WHERE JournalId = @Id;""",
                        r -> new SrcJournal(r.getString(0), r.getDate(1), r.getString(2), r.getString(3)),
                        p("@Id", req.journalId()));

                var srcLines = Database.query(tx, """

                        SELECT [LineNo], DrCr, AccountCode, DeptCode, PartnerCode, Amount, TaxCode, TaxAmount, Description
                        FROM dbo.t_journal_line WHERE JournalId = @Id ORDER BY [LineNo];""", r -> {
                    var l = new JournalLine();
                    l.drCr = r.getString(1).charAt(0) == Codes.Debit ? Codes.Credit : Codes.Debit;
                    l.accountCode = r.getString(2);
                    l.deptCode = r.getString(3);
                    l.partnerCode = r.isDBNull(4) ? null : r.getString(4);
                    l.amount = r.getDecimal(5);
                    l.taxCode = r.isDBNull(6) ? null : r.getString(6);
                    l.taxAmount = r.getDecimal(7).negate();
                    l.description = r.isDBNull(8) ? null : r.getString(8);
                    return l;
                }, p("@Id", req.journalId()));

                var rev = new Journal();
                rev.journalDate = LocalDate.now();
                rev.journalType = src.type();
                rev.description = "【取消】" + src.no() + " " + src.desc() + " / 理由: " + reason;
                rev.status = Codes.JnlPosted;
                rev.sourceType = "EXPENSE_REQUEST";
                rev.sourceId = requestId;
                rev.reversalOfId = req.journalId();
                rev.lines = new ArrayList<>(srcLines);
                rev.recalculate();

                var newId = JournalService.createInternal(tx, actor, rev);
                Database.execute(tx, """

                        UPDATE dbo.t_journal SET Status = @Posted, PostedAt = SYSDATETIME(), PostedByUserId = @User
                        WHERE JournalId = @Id;""", p("@Posted", Codes.JnlPosted), p("@User", actor.userId), p("@Id", newId));

                Database.execute(tx,
                        "UPDATE dbo.t_journal SET Status = @Rev WHERE JournalId = @Id;",
                        p("@Rev", Codes.JnlReversed), p("@Id", req.journalId()));
            } else {
                throw new BusinessException("この仕訳は既に取消済みです。");
            }

            Database.execute(tx, """

                    UPDATE dbo.t_expense_request
                    SET Status = @Status, JournalId = NULL, PayableId = NULL,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE RequestId = @Id;""",
                    p("@Status", Codes.ReqApproved), p("@User", actor.userId), p("@Id", requestId));

            Database.execute(tx, """

                    INSERT INTO dbo.t_approval_history (RequestId, StepNo, ActionCode, ActorUserId, Comment)
                    VALUES (@Req, 0, @Action, @User, @Comment);""",
                    p("@Req", requestId), p("@Action", Codes.ActJournal), p("@User", actor.userId),
                    p("@Comment", "仕訳起票を取消 / 理由: " + reason));

            AuditService.log(tx, actor, "EXPENSE_UNJOURNALIZED", "EXPENSE", Integer.toString(requestId),
                    req.no() + " / 理由: " + reason);
        });
    }

    /** 起票前に仕訳イメージを組み立てて画面に表示するための試算 (DB更新なし)。 */
    public Journal previewJournal(int requestId, LocalDate journalDate) {
        var req = expense.get(requestId);
        if (req == null) throw new BusinessException("対象の申請が見つかりません。");

        var accInputTax = dbConfig(Codes.CfgAccInputTax, "1210");
        var accAdvance = dbConfig(Codes.CfgAccAdvance, "1160");
        var accPayable = dbConfig(Codes.CfgAccPayableOther, "2120");
        var accReceivable = dbConfig(Codes.CfgAccReceivableOther, "1180");

        var date = journalDate != null ? journalDate
                : req.completedAt != null ? req.completedAt.toLocalDate() : req.requestDate;
        var j = new Journal();
        j.journalDate = date;
        j.journalType = Codes.JnlExpense;
        j.description = "経費精算 " + req.requestNo + " " + req.title + " (" + req.applicantName + ")";
        j.status = Codes.JnlDraft;

        for (var g : groupByAccountDept(req.lines, (ExpenseLine l) -> new GroupKey(l.accountCode, l.deptCode))) {
            var items = g.getValue();
            var amount = Dec.sum(items, ExpenseLine::expenseChargeAmount);
            if (amount.signum() == 0) continue;
            var jl = new JournalLine();
            jl.drCr = Codes.Debit;
            jl.accountCode = g.getKey().accountCode();
            jl.accountName = items.get(0).accountName;
            jl.deptCode = g.getKey().deptCode();
            jl.deptName = items.get(0).deptName;
            jl.amount = amount;
            jl.taxAmount = Dec.sum(items, l -> l.deductibleTax);
            jl.description = shorten(joinDistinct(items, l -> l.description), 200);
            j.lines.add(jl);
        }

        var inputTax = Dec.sum(req.lines, l -> l.deductibleTax);
        if (inputTax.signum() > 0) {
            j.lines.add(line(Codes.Debit, accInputTax, Codes.DeptCommon, null, inputTax, "消費税"));
        }

        var debitTotal = Dec.sum(j.lines, l -> l.amount);

        switch (req.paymentMethod) {
            case Codes.PayReimburse ->
                    j.lines.add(line(Codes.Credit, accPayable, Codes.DeptCommon, null, debitTotal, req.applicantName + " 立替分"));

            case Codes.PayAdvance -> {
                j.lines.add(line(Codes.Credit, accAdvance, req.deptCode, null, req.advanceAmount, "仮払金精算"));
                var diff = debitTotal.subtract(req.advanceAmount);
                if (diff.signum() > 0)
                    j.lines.add(line(Codes.Credit, accPayable, Codes.DeptCommon, null, diff, "仮払超過分 (追加支給)"));
                else if (diff.signum() < 0)
                    j.lines.add(line(Codes.Debit, accReceivable, Codes.DeptCommon, null, diff.negate(), "仮払残 (返金予定)"));
            }

            case Codes.PayCard -> {
                var l = line(Codes.Credit, accPayable, Codes.DeptCommon, req.partnerCode, debitTotal, "法人カード利用分");
                l.partnerName = req.partnerName;
                j.lines.add(l);
            }

            default -> { }
        }

        // 科目名を補完する
        var accounts = accountNames();
        for (var l : j.lines) {
            if ((l.accountName == null || l.accountName.isEmpty()) && accounts.containsKey(l.accountCode))
                l.accountName = accounts.get(l.accountCode);
        }

        j.recalculate();
        return j;
    }

    public Journal previewJournal(int requestId) {
        return previewJournal(requestId, null);
    }

    private String dbConfig(String key, String fallback) {
        var v = db.scalar("SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = @K;", p("@K", key));
        return v instanceof String s ? s : fallback;
    }

    private Map<String, String> accountNames() {
        var map = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (var x : db.query("SELECT AccountCode, AccountName FROM dbo.m_account;", r -> new String[] {r.getString(0), r.getString(1)})) {
            if (map.containsKey(x[0])) throw new IllegalArgumentException("同じキーの項目が既に追加されています: " + x[0]);
            map.put(x[0], x[1]);
        }
        return map;
    }

    private static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
