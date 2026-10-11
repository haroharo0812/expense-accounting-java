package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.ApprovalHistory;
import kikan.core.models.ApprovalInboxItem;
import kikan.core.models.ApprovalTask;
import kikan.core.models.Codes;
import kikan.core.models.EvidenceSource;
import kikan.core.models.ExpenseCategory;
import kikan.core.models.ExpenseLine;
import kikan.core.models.ExpenseRequest;
import kikan.core.models.Partner;
import kikan.core.models.TaxClass;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;

/** 経費精算ワークフロー。 */
public final class ExpenseService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    public ExpenseService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String RequestSelect = """

            SELECT r.RequestId, r.RequestNo, r.ApplicantUserId, u.UserName AS ApplicantName,
                   r.DeptCode, d.DeptName, r.RequestDate, r.Title, r.PaymentMethod, r.AdvanceAmount,
                   r.PartnerCode, p.PartnerName, r.TotalAmount, r.TotalTax, r.TotalNet, r.Status,
                   r.CurrentStepNo, r.SubmittedAt, r.CompletedAt, r.JournalId, j.JournalNo, r.PayableId,
                   r.Remarks, r.CreatedAt, r.CreatedByUserId, r.UpdatedAt, r.UpdatedByUserId, r.RowVer
            FROM dbo.t_expense_request r
            INNER JOIN dbo.m_user u ON u.UserId = r.ApplicantUserId
            INNER JOIN dbo.m_department d ON d.DeptCode = r.DeptCode
            LEFT JOIN dbo.m_partner p ON p.PartnerCode = r.PartnerCode
            LEFT JOIN dbo.t_journal j ON j.JournalId = r.JournalId""";

    private static ExpenseRequest mapRequest(Row r) throws SQLException {
        var x = new ExpenseRequest();
        x.requestId = r.getInt("RequestId");
        x.requestNo = r.getString("RequestNo");
        x.applicantUserId = r.getInt("ApplicantUserId");
        x.applicantName = r.getStringOrNull("ApplicantName");
        x.deptCode = r.getString("DeptCode");
        x.deptName = r.getStringOrNull("DeptName");
        x.requestDate = r.getDate("RequestDate");
        x.title = r.getString("Title");
        x.paymentMethod = r.getString("PaymentMethod");
        x.advanceAmount = r.getDecimal("AdvanceAmount");
        x.partnerCode = r.getStringOrNull("PartnerCode");
        x.partnerName = r.getStringOrNull("PartnerName");
        x.totalAmount = r.getDecimal("TotalAmount");
        x.totalTax = r.getDecimal("TotalTax");
        x.totalNet = r.getDecimal("TotalNet");
        x.status = r.getString("Status");
        x.currentStepNo = r.getInt("CurrentStepNo");
        x.submittedAt = r.getDateTimeOrNull("SubmittedAt");
        x.completedAt = r.getDateTimeOrNull("CompletedAt");
        x.journalId = r.getIntOrNull("JournalId");
        x.journalNo = r.getStringOrNull("JournalNo");
        x.payableId = r.getIntOrNull("PayableId");
        x.remarks = r.getStringOrNull("Remarks");
        x.createdAt = r.getDateTime("CreatedAt");
        x.createdByUserId = r.getInt("CreatedByUserId");
        x.updatedAt = r.getDateTime("UpdatedAt");
        x.updatedByUserId = r.getInt("UpdatedByUserId");
        x.rowVer = r.getBytes("RowVer");
        return x;
    }

    private static final String LineSelect = """

            SELECT l.LineId, l.RequestId, l.[LineNo], l.ExpenseDate, l.CategoryCode, c.CategoryName,
                   l.AccountCode, a.AccountName, l.DeptCode, d.DeptName, l.PartnerCode, p.PartnerName,
                   l.Description, l.Attendees, l.Amount, l.TaxCode, t.TaxName, l.TaxAmount, l.NetAmount,
                   l.DeductibleTax, l.NonDeductibleTax, l.HasReceipt, l.HasInvoiceReg, l.InvoiceRegNo, l.ReceiptFileName
            FROM dbo.t_expense_line l
            INNER JOIN dbo.m_expense_category c ON c.CategoryCode = l.CategoryCode
            INNER JOIN dbo.m_account a ON a.AccountCode = l.AccountCode
            INNER JOIN dbo.m_department d ON d.DeptCode = l.DeptCode
            INNER JOIN dbo.m_tax_class t ON t.TaxCode = l.TaxCode
            LEFT JOIN dbo.m_partner p ON p.PartnerCode = l.PartnerCode""";

    private static ExpenseLine mapLine(Row r) throws SQLException {
        var x = new ExpenseLine();
        x.lineId = r.getInt("LineId");
        x.requestId = r.getInt("RequestId");
        x.lineNo = r.getInt("LineNo");
        x.expenseDate = r.getDate("ExpenseDate");
        x.categoryCode = r.getString("CategoryCode");
        x.categoryName = r.getStringOrNull("CategoryName");
        x.accountCode = r.getString("AccountCode");
        x.accountName = r.getStringOrNull("AccountName");
        x.deptCode = r.getString("DeptCode");
        x.deptName = r.getStringOrNull("DeptName");
        x.partnerCode = r.getStringOrNull("PartnerCode");
        x.partnerName = r.getStringOrNull("PartnerName");
        x.description = r.getString("Description");
        x.attendees = r.getStringOrNull("Attendees");
        x.amount = r.getDecimal("Amount");
        x.taxCode = r.getString("TaxCode");
        x.taxName = r.getStringOrNull("TaxName");
        x.taxAmount = r.getDecimal("TaxAmount");
        x.netAmount = r.getDecimal("NetAmount");
        x.deductibleTax = r.getDecimal("DeductibleTax");
        x.nonDeductibleTax = r.getDecimal("NonDeductibleTax");
        x.hasReceipt = r.getBool("HasReceipt");
        x.hasInvoiceReg = r.getBool("HasInvoiceReg");
        x.invoiceRegNo = r.getStringOrNull("InvoiceRegNo");
        x.receiptFileName = r.getStringOrNull("ReceiptFileName");
        return x;
    }

    private static final String TaskSelect = """

            SELECT t.TaskId, t.RequestId, t.StepNo, t.StepName, t.ApproverType, t.ApproverRole,
                   t.ApproverUserId, au.UserName AS ApproverName, t.Status, t.ActedByUserId,
                   cu.UserName AS ActedByName, t.ActedAt, t.Comment
            FROM dbo.t_approval_task t
            LEFT JOIN dbo.m_user au ON au.UserId = t.ApproverUserId
            LEFT JOIN dbo.m_user cu ON cu.UserId = t.ActedByUserId""";

    private static ApprovalTask mapTask(Row r) throws SQLException {
        var x = new ApprovalTask();
        x.taskId = r.getInt("TaskId");
        x.requestId = r.getInt("RequestId");
        x.stepNo = r.getInt("StepNo");
        x.stepName = r.getString("StepName");
        x.approverType = r.getString("ApproverType");
        x.approverRole = r.getStringOrNull("ApproverRole");
        x.approverUserId = r.getIntOrNull("ApproverUserId");
        x.approverName = r.getStringOrNull("ApproverName");
        x.status = r.getString("Status");
        x.actedByUserId = r.getIntOrNull("ActedByUserId");
        x.actedByName = r.getStringOrNull("ActedByName");
        x.actedAt = r.getDateTimeOrNull("ActedAt");
        x.comment = r.getStringOrNull("Comment");
        return x;
    }

    public ExpenseRequest get(int requestId) {
        var req = db.queryFirst(RequestSelect + " WHERE r.RequestId = @Id;", ExpenseService::mapRequest, p("@Id", requestId));
        if (req == null) return null;
        req.lines = db.query(LineSelect + " WHERE l.RequestId = @Id ORDER BY l.[LineNo];", ExpenseService::mapLine, p("@Id", requestId));
        req.tasks = db.query(TaskSelect + " WHERE t.RequestId = @Id ORDER BY t.StepNo;", ExpenseService::mapTask, p("@Id", requestId));
        return req;
    }

    public List<ExpenseRequest> search(ExpenseFilter f) {
        return db.query(RequestSelect + """

                WHERE (@From IS NULL OR r.RequestDate >= @From)
                  AND (@To IS NULL OR r.RequestDate <= @To)
                  AND (@Status IS NULL OR r.Status = @Status)
                  AND (@Applicant IS NULL OR r.ApplicantUserId = @Applicant)
                  AND (@Dept IS NULL OR r.DeptCode = @Dept)
                  AND (@Kw IS NULL OR r.Title LIKE @Kw OR r.RequestNo LIKE @Kw)
                  AND (@ApprovedOnly = 0 OR (r.Status = @Approved AND r.JournalId IS NULL))
                ORDER BY r.RequestId DESC;""", ExpenseService::mapRequest,
                p("@From", f.from), p("@To", f.to),
                p("@Status", isBlank(f.status) ? null : f.status),
                p("@Applicant", f.applicantUserId),
                p("@Dept", isBlank(f.deptCode) ? null : f.deptCode),
                p("@Kw", isBlank(f.keyword) ? null : "%" + f.keyword + "%"),
                p("@ApprovedOnly", f.approvedOnly),
                p("@Approved", Codes.ReqApproved));
    }

    public List<ApprovalHistory> getHistory(int requestId) {
        return db.query("""

                SELECT h.HistoryId, h.RequestId, h.StepNo, h.ActionCode, h.ActorUserId,
                       u.UserName AS ActorName, h.Comment, h.ActedAt
                FROM dbo.t_approval_history h
                INNER JOIN dbo.m_user u ON u.UserId = h.ActorUserId
                WHERE h.RequestId = @Id
                ORDER BY h.HistoryId;""", r -> {
            var x = new ApprovalHistory();
            x.historyId = r.getInt("HistoryId");
            x.requestId = r.getInt("RequestId");
            x.stepNo = r.getInt("StepNo");
            x.actionCode = r.getString("ActionCode");
            x.actorUserId = r.getInt("ActorUserId");
            x.actorName = r.getStringOrNull("ActorName");
            x.comment = r.getStringOrNull("Comment");
            x.actedAt = r.getDateTime("ActedAt");
            return x;
        }, p("@Id", requestId));
    }

    /** 自分が承認すべき申請の一覧。 */
    public List<ApprovalInboxItem> getApprovalInbox(User user) {
        return db.query("""

                SELECT r.RequestId, r.RequestNo, r.RequestDate, u.UserName AS ApplicantName,
                       d.DeptName, r.Title, r.TotalAmount, t.StepNo, t.StepName, r.SubmittedAt
                FROM dbo.t_approval_task t
                INNER JOIN dbo.t_expense_request r ON r.RequestId = t.RequestId
                INNER JOIN dbo.m_user u ON u.UserId = r.ApplicantUserId
                INNER JOIN dbo.m_department d ON d.DeptCode = r.DeptCode
                WHERE t.Status = @Waiting
                  AND r.Status = @Pending
                  AND t.StepNo = r.CurrentStepNo
                  AND r.ApplicantUserId <> @Me
                  AND ( t.ApproverUserId = @Me
                     OR (t.ApproverType = @RoleType AND t.ApproverRole = @MyRole) )
                ORDER BY r.SubmittedAt;""", r -> {
            var x = new ApprovalInboxItem();
            x.requestId = r.getInt("RequestId");
            x.requestNo = r.getString("RequestNo");
            x.requestDate = r.getDate("RequestDate");
            x.applicantName = r.getString("ApplicantName");
            x.deptName = r.getString("DeptName");
            x.title = r.getString("Title");
            x.totalAmount = r.getDecimal("TotalAmount");
            x.stepNo = r.getInt("StepNo");
            x.stepName = r.getString("StepName");
            x.submittedAt = r.getDateTimeOrNull("SubmittedAt");
            return x;
        },
                p("@Waiting", Codes.TaskWaiting), p("@Pending", Codes.ReqPending),
                p("@Me", user.userId), p("@RoleType", Codes.ApproverRole), p("@MyRole", user.roleCode));
    }

    /*================================================================
     * 計算
     *==============================================================*/

    /** 明細の消費税を再計算し、ヘッダの合計を更新する。 */
    public void recalculate(ExpenseRequest req) {
        Map<String, TaxClass> taxes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (var t : master.listTaxClasses(false)) taxes.put(t.taxCode, t);
        var transitions = master.listInvoiceTransitions();
        var mode = TaxCalculator.parseRounding(master.getConfig(Codes.CfgTaxRounding, "FLOOR"));

        for (var line : req.lines) {
            var tax = taxes.get(line.taxCode);
            if (tax == null)
                throw new BusinessException("税区分 '" + line.taxCode + "' が存在しません。");

            var rate = TaxCalculator.findTransitionRate(transitions, line.expenseDate);
            TaxCalculator.apply(line, tax, line.hasInvoiceReg, rate, mode);
        }

        req.totalAmount = Dec.sum(req.lines, l -> l.amount);
        req.totalTax = Dec.sum(req.lines, l -> l.deductibleTax);
        req.totalNet = Dec.sum(req.lines, ExpenseLine::expenseChargeAmount);
    }

    /*================================================================
     * 入力チェック
     *==============================================================*/

    /** 申請内容を検証する。エラーが1件でもあれば申請できない。 */
    public List<ValidationIssue> validate(ExpenseRequest req) {
        var issues = new ArrayList<ValidationIssue>();

        if (isBlank(req.title))
            issues.add(new ValidationIssue(true, "件名", "件名を入力してください。"));

        if (req.lines.isEmpty())
            issues.add(new ValidationIssue(true, "明細", "明細を1件以上入力してください。"));

        if (Codes.PayCard.equals(req.paymentMethod) && isBlank(req.partnerCode))
            issues.add(new ValidationIssue(true, "カード会社", "法人カードの場合はカード会社 (取引先) を指定してください。"));

        if (Codes.PayAdvance.equals(req.paymentMethod) && req.advanceAmount.signum() <= 0)
            issues.add(new ValidationIssue(true, "仮払金額", "仮払精算の場合は仮払金額を入力してください。"));

        if (!Codes.PayAdvance.equals(req.paymentMethod) && req.advanceAmount.signum() != 0)
            issues.add(new ValidationIssue(true, "仮払金額", "仮払精算以外では仮払金額を0にしてください。"));

        Map<String, ExpenseCategory> categories = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (var c : master.listCategories(false)) categories.put(c.categoryCode, c);
        Map<String, Partner> partners = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (var pt : master.listPartners(false)) partners.put(pt.partnerCode, pt);
        int deadlineDays;
        try {
            deadlineDays = Integer.parseInt(master.getConfig(Codes.CfgExpenseDeadline, "60").strip());
        } catch (Exception ex) {
            deadlineDays = 60;
        }

        var today = LocalDate.now();
        for (var line : req.lines) {
            var target = "明細" + line.lineNo;

            var cat = categories.get(line.categoryCode);
            if (cat == null) {
                issues.add(new ValidationIssue(true, target, "費目 '" + line.categoryCode + "' が存在しません。"));
                continue;
            }

            if (!cat.isActive)
                issues.add(new ValidationIssue(true, target, "費目 '" + cat.categoryName + "' は現在使用できません。"));

            if (line.amount.signum() <= 0)
                issues.add(new ValidationIssue(true, target, "金額は1円以上で入力してください。"));

            if (isBlank(line.description))
                issues.add(new ValidationIssue(true, target, "摘要を入力してください。"));

            if (line.expenseDate.isAfter(today))
                issues.add(new ValidationIssue(true, target, "発生日 " + Fmt.d(line.expenseDate, "yyyy/MM/dd") + " が未来日です。"));

            long elapsed = ChronoUnit.DAYS.between(line.expenseDate, today);
            if (elapsed > deadlineDays)
                issues.add(new ValidationIssue(true, target,
                        "発生日から" + elapsed + "日経過しています。申請期限は" + deadlineDays + "日以内です。経理へ相談してください。"));
            else if (elapsed > deadlineDays * 0.75)
                issues.add(new ValidationIssue(false, target,
                        "発生日から" + elapsed + "日経過しています (期限" + deadlineDays + "日)。早めに申請してください。"));

            var limit = cat.limitPerLine;
            if (limit != null && line.amount.compareTo(limit) > 0)
                issues.add(new ValidationIssue(true, target,
                        "費目 '" + cat.categoryName + "' の上限 " + Fmt.n0(limit) + " 円を超えています (申請額 " + Fmt.n0(line.amount) + " 円)。"));

            if (!line.hasReceipt && line.amount.compareTo(cat.receiptRequiredOver) > 0)
                issues.add(new ValidationIssue(true, target,
                        "領収書が必要です (費目 '" + cat.categoryName + "' は " + Fmt.n0(cat.receiptRequiredOver) + " 円超で領収書必須)。"));

            if (cat.requiresAttendees && isBlank(line.attendees))
                issues.add(new ValidationIssue(true, target,
                        "費目 '" + cat.categoryName + "' は参加者・相手先の記載が必要です。"));

            if (cat.requiresPartner && isBlank(line.partnerCode))
                issues.add(new ValidationIssue(true, target,
                        "費目 '" + cat.categoryName + "' は取引先の指定が必要です。"));

            if (!isBlank(line.partnerCode) && !partners.containsKey(line.partnerCode))
                issues.add(new ValidationIssue(true, target, "取引先 '" + line.partnerCode + "' が存在しません。"));

            // インボイス : 登録番号がない課税仕入れは控除額が減るため警告する
            if (line.taxAmount.signum() > 0 && !line.hasInvoiceReg)
                issues.add(new ValidationIssue(false, target,
                        "適格請求書 (インボイス) なしとして計上します。控除対象外消費税 " + Fmt.n0(line.nonDeductibleTax) + " 円を費用に算入します。"));

            if (line.hasInvoiceReg && isBlank(line.invoiceRegNo))
                issues.add(new ValidationIssue(false, target, "登録番号 (T+13桁) が未入力です。"));

            if (!isBlank(line.invoiceRegNo) && !isValidInvoiceRegNo(line.invoiceRegNo))
                issues.add(new ValidationIssue(false, target,
                        "登録番号 '" + line.invoiceRegNo + "' の形式が正しくありません (T + 数字13桁)。"));
        }

        if (Codes.PayAdvance.equals(req.paymentMethod) && req.advanceAmount.signum() > 0) {
            var diff = req.totalAmount.subtract(req.advanceAmount);
            if (diff.signum() > 0)
                issues.add(new ValidationIssue(false, "仮払精算",
                        "仮払額を " + Fmt.n0(diff) + " 円超過しています。差額は未払金として追加支給します。"));
            else if (diff.signum() < 0)
                issues.add(new ValidationIssue(false, "仮払精算",
                        "仮払額が " + Fmt.n0(diff.negate()) + " 円余っています。差額は未収入金として返金対象になります。"));
        }

        return issues;
    }

    public static boolean isValidInvoiceRegNo(String no) {
        if (isBlank(no)) return false;
        var s = no.strip();
        return s.length() == 14
                && (s.charAt(0) == 'T' || s.charAt(0) == 't')
                && s.substring(1).chars().allMatch(ch -> ch >= '0' && ch <= '9');
    }

    /*================================================================
     * 登録・更新・削除
     *==============================================================*/

    private record CurVer(String status, byte[] rowVer) { }

    private record CurApplicant(String status, String no, int applicant) { }

    /** 下書きの保存 (新規 / 更新)。RequestId を返す。 */
    public int save(User actor, ExpenseRequest req) {
        if (req.requestId != 0 && !req.isEditable())
            throw new BusinessException("ステータスが「" + req.statusName() + "」の申請は編集できません。");

        if (req.requestId != 0 && req.applicantUserId != actor.userId && !actor.isAdmin())
            throw new BusinessException("他の利用者の申請は編集できません。");

        recalculate(req);

        return db.inTransaction(tx -> {
            if (req.requestId == 0) {
                req.requestNo = NumberGenerator.nextExpenseNo(tx, req.requestDate);
                req.status = Codes.ReqDraft;

                var id = Database.scalar(tx, """

                        INSERT INTO dbo.t_expense_request
                         (RequestNo, ApplicantUserId, DeptCode, RequestDate, Title, PaymentMethod, AdvanceAmount,
                          PartnerCode, TotalAmount, TotalTax, TotalNet, Status, CurrentStepNo, Remarks,
                          CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.RequestId
                        VALUES (@No, @Applicant, @Dept, @Date, @Title, @Pm, @Adv, @Partner,
                                @Total, @Tax, @Net, @Status, 0, @Remarks, @User, @User);""",
                        p("@No", req.requestNo), p("@Applicant", req.applicantUserId), p("@Dept", req.deptCode),
                        p("@Date", req.requestDate), p("@Title", req.title), p("@Pm", req.paymentMethod),
                        p("@Adv", req.advanceAmount), p("@Partner", req.partnerCode),
                        p("@Total", req.totalAmount), p("@Tax", req.totalTax), p("@Net", req.totalNet),
                        p("@Status", req.status), p("@Remarks", req.remarks), p("@User", actor.userId));

                req.requestId = Conv.toInt(id);
                AuditService.log(tx, actor, "EXPENSE_CREATED", "EXPENSE", String.valueOf(req.requestId), req.requestNo);
            } else {
                var cur = Database.queryFirst(tx,
                        "SELECT Status, RowVer FROM dbo.t_expense_request WITH (UPDLOCK) WHERE RequestId = @Id;",
                        r -> new CurVer(r.getString(0), r.getBytes(1)), p("@Id", req.requestId));
                if (cur == null) throw new BusinessException("対象の申請が見つかりません。");

                if (!(Codes.ReqDraft.equals(cur.status()) || Codes.ReqReturned.equals(cur.status())))
                    throw new BusinessException("ステータスが「" + Codes.requestStatusName(cur.status()) + "」に変わっています。画面を再表示してください。");

                if (req.rowVer != null && !Arrays.equals(cur.rowVer(), req.rowVer))
                    throw new BusinessException("他の利用者がこの申請を更新しました。画面を再表示してからやり直してください。");

                Database.execute(tx, """

                        UPDATE dbo.t_expense_request
                        SET DeptCode = @Dept, RequestDate = @Date, Title = @Title, PaymentMethod = @Pm,
                            AdvanceAmount = @Adv, PartnerCode = @Partner, TotalAmount = @Total, TotalTax = @Tax,
                            TotalNet = @Net, Remarks = @Remarks, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE RequestId = @Id;""",
                        p("@Id", req.requestId), p("@Dept", req.deptCode), p("@Date", req.requestDate),
                        p("@Title", req.title), p("@Pm", req.paymentMethod), p("@Adv", req.advanceAmount),
                        p("@Partner", req.partnerCode), p("@Total", req.totalAmount), p("@Tax", req.totalTax),
                        p("@Net", req.totalNet), p("@Remarks", req.remarks), p("@User", actor.userId));

                Database.execute(tx, "DELETE FROM dbo.t_expense_line WHERE RequestId = @Id;", p("@Id", req.requestId));
                AuditService.log(tx, actor, "EXPENSE_UPDATED", "EXPENSE", String.valueOf(req.requestId), req.requestNo);
            }

            var no = 1;
            for (var l : req.lines) {
                l.lineNo = no++;
                Database.execute(tx, """

                        INSERT INTO dbo.t_expense_line
                         (RequestId, [LineNo], ExpenseDate, CategoryCode, AccountCode, DeptCode, PartnerCode,
                          Description, Attendees, Amount, TaxCode, TaxAmount, NetAmount, DeductibleTax,
                          NonDeductibleTax, HasReceipt, HasInvoiceReg, InvoiceRegNo, ReceiptFileName)
                        VALUES (@Req, @No, @Date, @Cat, @Acc, @Dept, @Partner, @Desc, @Att, @Amount, @Tax,
                                @TaxAmt, @Net, @Ded, @NonDed, @Receipt, @Inv, @InvNo, @File);""",
                        p("@Req", req.requestId), p("@No", l.lineNo), p("@Date", l.expenseDate),
                        p("@Cat", l.categoryCode), p("@Acc", l.accountCode), p("@Dept", l.deptCode),
                        p("@Partner", isBlank(l.partnerCode) ? null : l.partnerCode),
                        p("@Desc", l.description), p("@Att", l.attendees), p("@Amount", l.amount),
                        p("@Tax", l.taxCode), p("@TaxAmt", l.taxAmount), p("@Net", l.netAmount),
                        p("@Ded", l.deductibleTax), p("@NonDed", l.nonDeductibleTax),
                        p("@Receipt", l.hasReceipt), p("@Inv", l.hasInvoiceReg),
                        p("@InvNo", l.invoiceRegNo), p("@File", l.receiptFileName));
            }

            // C# 版の不具合を修正: 保存後に RowVer を読み直していなかったため、同じ画面で
            // もう一度保存する (申請に失敗して直してから再保存する) と「他の利用者が更新しました」で止まっていた。
            req.rowVer = Database.queryFirst(tx, "SELECT RowVer FROM dbo.t_expense_request WHERE RequestId = @Id;",
                    r -> r.getBytes(0), p("@Id", req.requestId));

            return req.requestId;
        });
    }

    public void delete(User actor, int requestId) {
        db.inTransaction(tx -> {
            var cur = Database.queryFirst(tx,
                    "SELECT Status, RequestNo, ApplicantUserId FROM dbo.t_expense_request WITH (UPDLOCK) WHERE RequestId = @Id;",
                    r -> new CurApplicant(r.getString(0), r.getString(1), r.getInt(2)), p("@Id", requestId));
            if (cur == null) throw new BusinessException("対象の申請が見つかりません。");

            if (cur.applicant() != actor.userId && !actor.isAdmin())
                throw new BusinessException("他の利用者の申請は削除できません。");

            if (!Codes.ReqDraft.equals(cur.status()))
                throw new BusinessException("下書きの申請のみ削除できます。申請済みのものは取下げてください。");

            // C# 版の不具合を修正: 下書きを削除しても証憑の登録 (t_evidence) が残り、どの申請にも属さない証憑になっていた。
            // 登録だけを消す (ファイルの実体は消さない。証憑の「登録解除」と同じ)。フォルダをロックした証憑があれば削除しない。
            var locked = Conv.toInt(Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_evidence WHERE SourceType = @T AND SourceId = @Id AND IsFolderLocked = 1;",
                    p("@T", EvidenceSource.ExpenseRequest), p("@Id", requestId)));
            if (locked > 0)
                throw new BusinessException("フォルダをロックした証憑があるため削除できません。先にロックを解除してください。");
            Database.execute(tx, "DELETE FROM dbo.t_evidence WHERE SourceType = @T AND SourceId = @Id;",
                    p("@T", EvidenceSource.ExpenseRequest), p("@Id", requestId));

            Database.execute(tx, "DELETE FROM dbo.t_expense_request WHERE RequestId = @Id;", p("@Id", requestId));
            AuditService.log(tx, actor, "EXPENSE_DELETED", "EXPENSE", String.valueOf(requestId), cur.no());
        });
    }

    /*================================================================
     * ワークフロー
     *==============================================================*/

    public void submit(User actor, int requestId) {
        submit(actor, requestId, null);
    }

    /** 申請する。承認ルートを構築し、承認待ちにする。 */
    public void submit(User actor, int requestId, String comment) {
        db.inTransaction(tx -> {
            var req = Database.queryFirst(tx, RequestSelect + " WHERE r.RequestId = @Id;",
                    ExpenseService::mapRequest, p("@Id", requestId));
            if (req == null) throw new BusinessException("対象の申請が見つかりません。");

            if (req.applicantUserId != actor.userId && !actor.isAdmin())
                throw new BusinessException("他の利用者の申請は提出できません。");

            if (!req.isEditable())
                throw new BusinessException("ステータスが「" + req.statusName() + "」の申請は提出できません。");

            req.lines = Database.query(tx, LineSelect + " WHERE l.RequestId = @Id ORDER BY l.[LineNo];",
                    ExpenseService::mapLine, p("@Id", requestId));

            var issues = validate(req);
            var errors = issues.stream().filter(i -> i.isError).toList();
            if (!errors.isEmpty())
                throw new BusinessException("入力内容にエラーがあります。\n\n" +
                        errors.stream().map(e -> "・" + e.target + " : " + e.message).collect(Collectors.joining("\n")));

            var steps = ApprovalRouteBuilder.build(
                    tx, ApprovalRouteBuilder.GroupExpense, req.totalAmount,
                    req.deptCode, req.deptName != null ? req.deptName : req.deptCode, req.applicantUserId);

            Database.execute(tx, "DELETE FROM dbo.t_approval_task WHERE RequestId = @Id;", p("@Id", requestId));

            for (var s : steps) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_approval_task
                         (RequestId, StepNo, StepName, ApproverType, ApproverRole, ApproverUserId, Status, ActedByUserId, ActedAt, Comment)
                        VALUES (@Req, @Step, @Name, @Type, @Role, @User, @Status, @ActedBy, @ActedAt, @Comment);""",
                        p("@Req", requestId), p("@Step", s.stepNo), p("@Name", s.stepName),
                        p("@Type", s.approverType), p("@Role", s.approverRole), p("@User", s.approverUserId),
                        p("@Status", s.status), p("@ActedBy", s.actedByUserId), p("@ActedAt", s.actedAt),
                        p("@Comment", s.comment));
            }

            var firstWaiting = steps.stream().filter(s -> Codes.TaskWaiting.equals(s.status)).findFirst().orElse(null);

            if (firstWaiting == null) {
                // すべてスキップされた (申請者自身が全承認者) 場合は即承認済とする
                Database.execute(tx, """

                        UPDATE dbo.t_expense_request
                        SET Status = @Status, CurrentStepNo = 0, SubmittedAt = SYSDATETIME(), CompletedAt = SYSDATETIME(),
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE RequestId = @Id;""",
                        p("@Status", Codes.ReqApproved), p("@User", actor.userId), p("@Id", requestId));
            } else {
                Database.execute(tx, """

                        UPDATE dbo.t_expense_request
                        SET Status = @Status, CurrentStepNo = @Step, SubmittedAt = SYSDATETIME(), CompletedAt = NULL,
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE RequestId = @Id;""",
                        p("@Status", Codes.ReqPending), p("@Step", firstWaiting.stepNo),
                        p("@User", actor.userId), p("@Id", requestId));
            }

            addHistory(tx, requestId, 0, Codes.ActSubmit, actor.userId, comment);
            AuditService.log(tx, actor, "EXPENSE_SUBMITTED", "EXPENSE", String.valueOf(requestId),
                    req.requestNo + " " + Fmt.n0(req.totalAmount) + "円");
        });
    }

    /** 承認。最終ステップなら申請全体を承認済みにする。 */
    public void approve(User actor, int requestId, String comment) {
        actOnTask(actor, requestId, comment, Codes.TaskApproved);
    }

    /** 却下 (ワークフロー終了)。 */
    public void reject(User actor, int requestId, String comment) {
        if (isBlank(comment))
            throw new BusinessException("却下する場合は理由を入力してください。");
        actOnTask(actor, requestId, comment, Codes.TaskRejected);
    }

    /** 差戻し (申請者が修正して再申請できる)。C# の Return (Java の予約語のため returnRequest)。 */
    public void returnRequest(User actor, int requestId, String comment) {
        if (isBlank(comment))
            throw new BusinessException("差戻しの場合は理由を入力してください。");
        actOnTask(actor, requestId, comment, Codes.TaskReturned);
    }

    private record ReqHead(int id, String no, int applicant, String status, int step, BigDecimal total) { }

    private record TaskHead(int taskId, int stepNo, String stepName, String type, String role, Integer userId, String status) { }

    private void actOnTask(User actor, int requestId, String comment, String action) {
        db.inTransaction(tx -> {
            var req = Database.queryFirst(tx, """

                    SELECT RequestId, RequestNo, ApplicantUserId, Status, CurrentStepNo, TotalAmount
                    FROM dbo.t_expense_request WITH (UPDLOCK) WHERE RequestId = @Id;""",
                    r -> new ReqHead(r.getInt(0), r.getString(1), r.getInt(2), r.getString(3), r.getInt(4), r.getDecimal(5)),
                    p("@Id", requestId));
            if (req == null) throw new BusinessException("対象の申請が見つかりません。");

            if (!Codes.ReqPending.equals(req.status()))
                throw new BusinessException("ステータスが「" + Codes.requestStatusName(req.status()) + "」のため承認操作はできません。画面を再表示してください。");

            if (req.applicant() == actor.userId)
                throw new BusinessException("自分自身の申請は承認できません。");

            var task = Database.queryFirst(tx, """

                    SELECT TaskId, StepNo, StepName, ApproverType, ApproverRole, ApproverUserId, Status
                    FROM dbo.t_approval_task WITH (UPDLOCK)
                    WHERE RequestId = @Id AND StepNo = @Step;""",
                    r -> new TaskHead(
                            r.getInt(0),
                            r.getInt(1),
                            r.getString(2),
                            r.getString(3),
                            r.isDBNull(4) ? null : r.getString(4),
                            r.isDBNull(5) ? null : r.getInt(5),
                            r.getString(6)), p("@Id", requestId), p("@Step", req.step()));
            if (task == null) throw new BusinessException("承認タスクが見つかりません。");

            if (!Codes.TaskWaiting.equals(task.status()))
                throw new BusinessException("このステップは既に処理済みです。画面を再表示してください。");

            // 承認権限の確認 (管理者は代行できる)
            if (!ApprovalRouteBuilder.canAct(actor, task.type(), task.role(), task.userId()))
                throw new BusinessException("「" + task.stepName() + "」を承認する権限がありません。");

            Database.execute(tx, """

                    UPDATE dbo.t_approval_task
                    SET Status = @Status, ActedByUserId = @User, ActedAt = SYSDATETIME(), Comment = @Comment
                    WHERE TaskId = @TaskId;""",
                    p("@Status", action), p("@User", actor.userId), p("@Comment", comment), p("@TaskId", task.taskId()));

            switch (action) {
                case Codes.TaskApproved -> {
                    var next = Database.scalar(tx, """

                            SELECT MIN(StepNo) FROM dbo.t_approval_task
                            WHERE RequestId = @Id AND StepNo > @Step AND Status = @Waiting;""",
                            p("@Id", requestId), p("@Step", req.step()), p("@Waiting", Codes.TaskWaiting));

                    if (next == null) {
                        Database.execute(tx, """

                                UPDATE dbo.t_expense_request
                                SET Status = @Status, CurrentStepNo = 0, CompletedAt = SYSDATETIME(),
                                    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                                WHERE RequestId = @Id;""",
                                p("@Status", Codes.ReqApproved), p("@User", actor.userId), p("@Id", requestId));
                    } else {
                        Database.execute(tx, """

                                UPDATE dbo.t_expense_request
                                SET CurrentStepNo = @Next, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                                WHERE RequestId = @Id;""",
                                p("@Next", Conv.toInt(next)), p("@User", actor.userId), p("@Id", requestId));
                    }

                    addHistory(tx, requestId, task.stepNo(), Codes.ActApprove, actor.userId, comment);
                    AuditService.log(tx, actor, "EXPENSE_APPROVED", "EXPENSE", String.valueOf(requestId),
                            req.no() + " step" + task.stepNo() + " " + task.stepName());
                }

                case Codes.TaskRejected -> {
                    Database.execute(tx, """

                            UPDATE dbo.t_expense_request
                            SET Status = @Status, CurrentStepNo = 0, CompletedAt = SYSDATETIME(),
                                UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                            WHERE RequestId = @Id;""",
                            p("@Status", Codes.ReqRejected), p("@User", actor.userId), p("@Id", requestId));
                    addHistory(tx, requestId, task.stepNo(), Codes.ActReject, actor.userId, comment);
                    AuditService.log(tx, actor, "EXPENSE_REJECTED", "EXPENSE", String.valueOf(requestId), req.no());
                }

                case Codes.TaskReturned -> {
                    Database.execute(tx, """

                            UPDATE dbo.t_expense_request
                            SET Status = @Status, CurrentStepNo = 0, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                            WHERE RequestId = @Id;""",
                            p("@Status", Codes.ReqReturned), p("@User", actor.userId), p("@Id", requestId));
                    addHistory(tx, requestId, task.stepNo(), Codes.ActReturn, actor.userId, comment);
                    AuditService.log(tx, actor, "EXPENSE_RETURNED", "EXPENSE", String.valueOf(requestId), req.no());
                }

                default -> { }
            }
        });
    }

    /** 申請の取下げ。申請者のみ、承認完了前に限る。 */
    public void cancel(User actor, int requestId, String comment) {
        db.inTransaction(tx -> {
            var cur = Database.queryFirst(tx,
                    "SELECT Status, RequestNo, ApplicantUserId FROM dbo.t_expense_request WITH (UPDLOCK) WHERE RequestId = @Id;",
                    r -> new CurApplicant(r.getString(0), r.getString(1), r.getInt(2)), p("@Id", requestId));
            if (cur == null) throw new BusinessException("対象の申請が見つかりません。");

            if (cur.applicant() != actor.userId && !actor.isAdmin())
                throw new BusinessException("他の利用者の申請は取下げできません。");

            if (!(Codes.ReqDraft.equals(cur.status()) || Codes.ReqPending.equals(cur.status()) || Codes.ReqReturned.equals(cur.status())))
                throw new BusinessException("ステータスが「" + Codes.requestStatusName(cur.status()) + "」の申請は取下げできません。");

            Database.execute(tx, """

                    UPDATE dbo.t_expense_request
                    SET Status = @Status, CurrentStepNo = 0, CompletedAt = SYSDATETIME(),
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE RequestId = @Id;""",
                    p("@Status", Codes.ReqCanceled), p("@User", actor.userId), p("@Id", requestId));

            Database.execute(tx, """

                    UPDATE dbo.t_approval_task SET Status = @Skipped
                    WHERE RequestId = @Id AND Status = @Waiting;""",
                    p("@Skipped", Codes.TaskSkipped), p("@Id", requestId), p("@Waiting", Codes.TaskWaiting));

            addHistory(tx, requestId, 0, Codes.ActCancel, actor.userId, comment);
            AuditService.log(tx, actor, "EXPENSE_CANCELED", "EXPENSE", String.valueOf(requestId), cur.no());
        });
    }

    private static void addHistory(DbTx tx, int requestId, int stepNo,
                                   String action, int actorUserId, String comment) {
        Database.execute(tx, """

                INSERT INTO dbo.t_approval_history (RequestId, StepNo, ActionCode, ActorUserId, Comment)
                VALUES (@Req, @Step, @Action, @User, @Comment);""",
                p("@Req", requestId), p("@Step", stepNo), p("@Action", action),
                p("@User", actorUserId), p("@Comment", comment));
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
