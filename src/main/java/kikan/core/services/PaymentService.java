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
import kikan.core.models.Payable;
import kikan.core.models.Payment;
import kikan.core.models.PaymentDetail;
import kikan.core.models.User;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static kikan.core.data.Database.p;

/** 債務管理と支払 (振込データ作成・消込)。 */
public final class PaymentService {
    private final Database db;
    private final AuditService audit;

    public PaymentService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /*================================================================
     * 債務
     *==============================================================*/

    private static final String PayableSelect = """

            SELECT p.PayableId, p.PayableNo, p.PayeeType, p.PayeeUserId, p.PayeePartnerCode,
                   CASE WHEN p.PayeeType = N'EMPLOYEE' THEN u.UserName ELSE pt.PartnerName END AS PayeeName,
                   p.SourceType, p.SourceId, COALESCE(er.RequestNo, po.OrderNo) AS SourceNo,
                   p.AccountCode, a.AccountName, p.DueDate, p.Amount, p.PaidAmount, p.Status,
                   p.Description, p.CreatedAt,
                   CASE WHEN p.PayeeType = N'EMPLOYEE' THEN u.BankCode        ELSE pt.BankCode        END AS BankCode,
                   CASE WHEN p.PayeeType = N'EMPLOYEE' THEN u.BranchCode      ELSE pt.BranchCode      END AS BranchCode,
                   CASE WHEN p.PayeeType = N'EMPLOYEE' THEN u.BankAccountType ELSE pt.BankAccountType END AS BankAccountType,
                   CASE WHEN p.PayeeType = N'EMPLOYEE' THEN u.BankAccountNo   ELSE pt.BankAccountNo   END AS BankAccountNo,
                   CASE WHEN p.PayeeType = N'EMPLOYEE' THEN u.BankAccountKana ELSE pt.BankAccountKana END AS BankAccountKana
            FROM dbo.t_payable p
            LEFT JOIN dbo.m_user u ON u.UserId = p.PayeeUserId
            LEFT JOIN dbo.m_partner pt ON pt.PartnerCode = p.PayeePartnerCode
            LEFT JOIN dbo.m_account a ON a.AccountCode = p.AccountCode
            LEFT JOIN dbo.t_expense_request er ON er.RequestId = p.SourceId AND p.SourceType = N'EXPENSE_REQUEST'
            LEFT JOIN dbo.t_purchase_order po ON po.PurchaseOrderId = p.SourceId AND p.SourceType = N'PURCHASE_ORDER'""";

    private static Payable mapPayable(Row r) throws SQLException {
        var x = new Payable();
        x.payableId = r.getInt("PayableId");
        x.payableNo = r.getString("PayableNo");
        x.payeeType = r.getString("PayeeType");
        x.payeeUserId = r.getIntOrNull("PayeeUserId");
        x.payeePartnerCode = r.getStringOrNull("PayeePartnerCode");
        x.payeeName = r.getStringOrNull("PayeeName");
        x.sourceType = r.getString("SourceType");
        x.sourceId = r.getIntOrNull("SourceId");
        x.sourceNo = r.getStringOrNull("SourceNo");
        x.accountCode = r.getString("AccountCode");
        x.accountName = r.getStringOrNull("AccountName");
        x.dueDate = r.getDate("DueDate");
        x.amount = r.getDecimal("Amount");
        x.paidAmount = r.getDecimal("PaidAmount");
        x.status = r.getString("Status");
        x.description = r.getStringOrNull("Description");
        x.createdAt = r.getDateTime("CreatedAt");
        x.bankCode = r.getStringOrNull("BankCode");
        x.branchCode = r.getStringOrNull("BranchCode");
        x.bankAccountType = r.getStringOrNull("BankAccountType");
        x.bankAccountNo = r.getStringOrNull("BankAccountNo");
        x.bankAccountKana = r.getStringOrNull("BankAccountKana");
        return x;
    }

    private static String nullIfBlank(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    /** 債務の一覧。dueTo を指定すると支払期日で絞り込む。 */
    public List<Payable> listPayables(String status, LocalDate dueTo, String payeeType) {
        return db.query(PayableSelect + """

                WHERE (@Status IS NULL OR p.Status = @Status)
                  AND (@DueTo IS NULL OR p.DueDate <= @DueTo)
                  AND (@PayeeType IS NULL OR p.PayeeType = @PayeeType)
                ORDER BY p.DueDate, p.PayableId;""", PaymentService::mapPayable,
                p("@Status", nullIfBlank(status)),
                p("@DueTo", dueTo),
                p("@PayeeType", nullIfBlank(payeeType)));
    }

    public List<Payable> listPayables() {
        return listPayables(null, null, null);
    }

    public List<Payable> listPayables(String status) {
        return listPayables(status, null, null);
    }

    public List<Payable> listPayables(String status, LocalDate dueTo) {
        return listPayables(status, dueTo, null);
    }

    /** 未払 (OPEN / PARTIAL) の債務。 */
    public List<Payable> listOpenPayables(LocalDate dueTo) {
        return db.query(PayableSelect + """

                WHERE p.Status IN (@Open, @Partial)
                  AND (@DueTo IS NULL OR p.DueDate <= @DueTo)
                ORDER BY p.DueDate, p.PayableId;""", PaymentService::mapPayable,
                p("@Open", Codes.PayableOpen), p("@Partial", Codes.PayablePartial), p("@DueTo", dueTo));
    }

    public List<Payable> listOpenPayables() {
        return listOpenPayables(null);
    }

    public Payable getPayable(int payableId) {
        return db.queryFirst(PayableSelect + " WHERE p.PayableId = @Id;", PaymentService::mapPayable, p("@Id", payableId));
    }

    /*================================================================
     * 支払
     *==============================================================*/

    private static final String PaymentSelect = """

            SELECT p.PaymentId, p.PaymentNo, p.PaymentDate, p.PayFromAccount, a.AccountName AS PayFromAccountName,
                   p.TotalAmount, p.Status, p.JournalId, j.JournalNo, p.FbFileName, p.Remarks,
                   p.CreatedAt, p.CreatedByUserId, u.UserName AS CreatedByName
            FROM dbo.t_payment p
            LEFT JOIN dbo.m_account a ON a.AccountCode = p.PayFromAccount
            LEFT JOIN dbo.t_journal j ON j.JournalId = p.JournalId
            LEFT JOIN dbo.m_user u ON u.UserId = p.CreatedByUserId""";

    private static Payment mapPayment(Row r) throws SQLException {
        var x = new Payment();
        x.paymentId = r.getInt("PaymentId");
        x.paymentNo = r.getString("PaymentNo");
        x.paymentDate = r.getDate("PaymentDate");
        x.payFromAccount = r.getString("PayFromAccount");
        x.payFromAccountName = r.getStringOrNull("PayFromAccountName");
        x.totalAmount = r.getDecimal("TotalAmount");
        x.status = r.getString("Status");
        x.journalId = r.getIntOrNull("JournalId");
        x.journalNo = r.getStringOrNull("JournalNo");
        x.fbFileName = r.getStringOrNull("FbFileName");
        x.remarks = r.getStringOrNull("Remarks");
        x.createdAt = r.getDateTime("CreatedAt");
        x.createdByUserId = r.getInt("CreatedByUserId");
        x.createdByName = r.getStringOrNull("CreatedByName");
        return x;
    }

    public List<Payment> listPayments(LocalDate from, LocalDate to) {
        return db.query(PaymentSelect + """

                WHERE p.PaymentDate BETWEEN @From AND @To
                ORDER BY p.PaymentDate DESC, p.PaymentId DESC;""", PaymentService::mapPayment,
                p("@From", from), p("@To", to));
    }

    public Payment getPayment(int paymentId) {
        var pm = db.queryFirst(PaymentSelect + " WHERE p.PaymentId = @Id;", PaymentService::mapPayment, p("@Id", paymentId));
        if (pm == null) return null;

        pm.details = db.query("""

                SELECT PaymentDetailId, PaymentId, [LineNo], PayableId, Amount
                FROM dbo.t_payment_detail WHERE PaymentId = @Id ORDER BY [LineNo];""",
                r -> {
                    var d = new PaymentDetail();
                    d.paymentDetailId = r.getInt("PaymentDetailId");
                    d.paymentId = r.getInt("PaymentId");
                    d.lineNo = r.getInt("LineNo");
                    d.payableId = r.getInt("PayableId");
                    d.amount = r.getDecimal("Amount");
                    return d;
                }, p("@Id", paymentId));

        for (var d : pm.details)
            d.payable = getPayable(d.payableId);

        return pm;
    }

    private record PayInfo(String no, BigDecimal amount, BigDecimal paid, String status) { }

    /** 支払データを作成する (未確定)。 */
    public int createPayment(User actor, LocalDate paymentDate, String payFromAccount, List<Integer> payableIds, String remarks) {
        requireAccounting(actor);

        if (payableIds.isEmpty())
            throw new BusinessException("支払対象を1件以上選択してください。");

        return db.inTransaction((DbTx tx) -> {
            var paymentNo = NumberGenerator.nextPaymentNo(tx, paymentDate);
            BigDecimal total = BigDecimal.ZERO;
            var lineNo = 1;

            var pid = Database.scalar(tx, """

                    INSERT INTO dbo.t_payment
                     (PaymentNo, PaymentDate, PayFromAccount, TotalAmount, Status, Remarks, CreatedByUserId)
                    OUTPUT INSERTED.PaymentId
                    VALUES (@No, @Date, @Acc, 0, @Status, @Remarks, @User);""",
                    p("@No", paymentNo), p("@Date", paymentDate), p("@Acc", payFromAccount),
                    p("@Status", Codes.PaymentDraft), p("@Remarks", remarks), p("@User", actor.userId));

            var paymentId = Conv.toInt(pid);

            for (var payableId : new LinkedHashSet<>(payableIds)) {
                var pay = Database.queryFirst(tx, """

                        SELECT PayableNo, Amount, PaidAmount, Status
                        FROM dbo.t_payable WITH (UPDLOCK) WHERE PayableId = @Id;""",
                        r -> new PayInfo(r.getString(0), r.getDecimal(1), r.getDecimal(2), r.getString(3)),
                        p("@Id", payableId));
                if (pay == null) throw new BusinessException("債務ID " + payableId + " が見つかりません。");

                if (Codes.PayablePaid.equals(pay.status()) || Codes.PayableCanceled.equals(pay.status()))
                    throw new BusinessException(pay.no() + " は既に「" + Codes.payableStatusName(pay.status()) + "」です。");

                var remaining = pay.amount().subtract(pay.paid());
                if (remaining.signum() <= 0)
                    throw new BusinessException(pay.no() + " の未払残高がありません。");

                var already = Database.scalar(tx, """

                        SELECT 1 FROM dbo.t_payment_detail d
                        INNER JOIN dbo.t_payment pm ON pm.PaymentId = d.PaymentId
                        WHERE d.PayableId = @Id AND pm.Status = @Draft;""", p("@Id", payableId), p("@Draft", Codes.PaymentDraft));
                if (already != null)
                    throw new BusinessException(pay.no() + " は作成中の別の支払データに含まれています。");

                Database.execute(tx, """

                        INSERT INTO dbo.t_payment_detail (PaymentId, [LineNo], PayableId, Amount)
                        VALUES (@Pm, @No, @Pa, @Amount);""",
                        p("@Pm", paymentId), p("@No", lineNo++), p("@Pa", payableId), p("@Amount", remaining));

                total = total.add(remaining);
            }

            Database.execute(tx,
                    "UPDATE dbo.t_payment SET TotalAmount = @T WHERE PaymentId = @Id;",
                    p("@T", total), p("@Id", paymentId));

            AuditService.log(tx, actor, "PAYMENT_CREATED", "PAYMENT", Integer.toString(paymentId),
                    paymentNo + " " + payableIds.size() + "件 " + Fmt.n0(total) + "円");

            return paymentId;
        });
    }

    public int createPayment(User actor, LocalDate paymentDate, String payFromAccount, List<Integer> payableIds) {
        return createPayment(actor, paymentDate, payFromAccount, payableIds, null);
    }

    private record PmInfo(String no, LocalDate date, String account, BigDecimal total, String status) { }

    private record DetailInfo(int payableId, BigDecimal amount, String payeeType, String partnerCode, String accountCode,
                              BigDecimal payableAmount, BigDecimal paidAmount, String sourceType, Integer sourceId,
                              String payeeName) { }

    private record AccPartner(String accountCode, String partnerCode) { }

    /**
     * 支払を確定する。支払仕訳 (借) 未払金 / (貸) 預金 を作成・転記し、債務を消し込む。
     * 経費精算から発生した債務は、申請のステータスも「支払済」にする。
     */
    public int confirmPayment(User actor, int paymentId) {
        requireAccounting(actor);

        return db.inTransaction((DbTx tx) -> {
            var pm = Database.queryFirst(tx, """

                    SELECT PaymentNo, PaymentDate, PayFromAccount, TotalAmount, Status
                    FROM dbo.t_payment WITH (UPDLOCK) WHERE PaymentId = @Id;""",
                    r -> new PmInfo(r.getString(0), r.getDate(1), r.getString(2), r.getDecimal(3), r.getString(4)),
                    p("@Id", paymentId));
            if (pm == null) throw new BusinessException("対象の支払データが見つかりません。");

            if (!Codes.PaymentDraft.equals(pm.status()))
                throw new BusinessException("この支払データは「" + Codes.payableStatusName(pm.status()) + "」のため確定できません。");

            var details = Database.query(tx, """

                    SELECT d.PayableId, d.Amount, p.PayeeType, p.PayeeUserId, p.PayeePartnerCode,
                           p.AccountCode, p.Amount AS PayableAmount, p.PaidAmount, p.SourceType, p.SourceId,
                           CASE WHEN p.PayeeType = N'EMPLOYEE' THEN u.UserName ELSE pt.PartnerName END AS PayeeName
                    FROM dbo.t_payment_detail d
                    INNER JOIN dbo.t_payable p WITH (UPDLOCK) ON p.PayableId = d.PayableId
                    LEFT JOIN dbo.m_user u ON u.UserId = p.PayeeUserId
                    LEFT JOIN dbo.m_partner pt ON pt.PartnerCode = p.PayeePartnerCode
                    WHERE d.PaymentId = @Id
                    ORDER BY d.[LineNo];""", r -> new DetailInfo(
                    r.getInt("PayableId"),
                    r.getDecimal("Amount"),
                    r.getString("PayeeType"),
                    r.getStringOrNull("PayeePartnerCode"),
                    r.getString("AccountCode"),
                    r.getDecimal("PayableAmount"),
                    r.getDecimal("PaidAmount"),
                    r.getString("SourceType"),
                    r.getIntOrNull("SourceId"),
                    r.getStringOrNull("PayeeName")), p("@Id", paymentId));

            if (details.isEmpty())
                throw new BusinessException("支払明細がありません。");

            /*--- 支払仕訳 ---*/
            var journal = new Journal();
            journal.journalDate = pm.date();
            journal.journalType = Codes.JnlPayment;
            journal.description = "支払 " + pm.no();
            journal.status = Codes.JnlPosted;
            journal.sourceType = "PAYMENT";
            journal.sourceId = paymentId;

            var groups = new LinkedHashMap<AccPartner, List<DetailInfo>>();
            for (var d : details) groups.computeIfAbsent(new AccPartner(d.accountCode(), d.partnerCode()), k -> new ArrayList<>()).add(d);
            for (Map.Entry<AccPartner, List<DetailInfo>> g : groups.entrySet()) {
                var l = new JournalLine();
                l.drCr = Codes.Debit;
                l.accountCode = g.getKey().accountCode();
                l.deptCode = Codes.DeptCommon;
                l.partnerCode = g.getKey().partnerCode();
                l.amount = Dec.sum(g.getValue(), DetailInfo::amount);
                l.description = "支払 " + pm.no() + " 消込";
                journal.lines.add(l);
            }

            var cr = new JournalLine();
            cr.drCr = Codes.Credit;
            cr.accountCode = pm.account();
            cr.deptCode = Codes.DeptCommon;
            cr.amount = Dec.sum(details, DetailInfo::amount);
            cr.description = "支払 " + pm.no() + " 出金";
            journal.lines.add(cr);

            journal.recalculate();
            var journalId = JournalService.createInternal(tx, actor, journal);
            Database.execute(tx, """

                    UPDATE dbo.t_journal SET Status = @Posted, PostedAt = SYSDATETIME(), PostedByUserId = @User
                    WHERE JournalId = @Id;""",
                    p("@Posted", Codes.JnlPosted), p("@User", actor.userId), p("@Id", journalId));

            /*--- 債務の消込 ---*/
            for (var d : details) {
                var newPaid = d.paidAmount().add(d.amount());
                var status = newPaid.compareTo(d.payableAmount()) >= 0 ? Codes.PayablePaid : Codes.PayablePartial;

                Database.execute(tx, """

                        UPDATE dbo.t_payable SET PaidAmount = @Paid, Status = @Status WHERE PayableId = @Id;""",
                        p("@Paid", newPaid), p("@Status", status), p("@Id", d.payableId()));

                if (Codes.PayablePaid.equals(status) && "EXPENSE_REQUEST".equals(d.sourceType()) && d.sourceId() != null) {
                    int reqId = d.sourceId();
                    Database.execute(tx, """

                            UPDATE dbo.t_expense_request
                            SET Status = @Paid, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                            WHERE RequestId = @Id AND Status = @Journalized;""",
                            p("@Paid", Codes.ReqPaid), p("@Journalized", Codes.ReqJournalized),
                            p("@User", actor.userId), p("@Id", reqId));

                    Database.execute(tx, """

                            INSERT INTO dbo.t_approval_history (RequestId, StepNo, ActionCode, ActorUserId, Comment)
                            VALUES (@Req, 0, @Action, @User, @Comment);""",
                            p("@Req", reqId), p("@Action", Codes.ActPay), p("@User", actor.userId),
                            p("@Comment", "支払 " + pm.no() + " (" + Fmt.d(pm.date(), "yyyy/MM/dd") + ") で精算"));
                }
            }

            Database.execute(tx, """

                    UPDATE dbo.t_payment SET Status = @Confirmed, JournalId = @Jid WHERE PaymentId = @Id;""",
                    p("@Confirmed", Codes.PaymentConfirmed), p("@Jid", journalId), p("@Id", paymentId));

            AuditService.log(tx, actor, "PAYMENT_CONFIRMED", "PAYMENT", Integer.toString(paymentId),
                    pm.no() + " " + Fmt.n0(pm.total()) + "円 → 仕訳 " + journal.journalNo);

            return journalId;
        });
    }

    /** 未確定の支払データを削除する。 */
    public void deletePayment(User actor, int paymentId) {
        requireAccounting(actor);

        db.inTransaction(tx -> {
            var status = Database.scalar(tx,
                    "SELECT Status FROM dbo.t_payment WITH (UPDLOCK) WHERE PaymentId = @Id;", p("@Id", paymentId)) instanceof String s ? s : null;
            if (status == null) throw new BusinessException("対象の支払データが見つかりません。");

            if (!Codes.PaymentDraft.equals(status))
                throw new BusinessException("確定済みの支払データは削除できません。仕訳の取消で対応してください。");

            Database.execute(tx, "DELETE FROM dbo.t_payment WHERE PaymentId = @Id;", p("@Id", paymentId));
            AuditService.log(tx, actor, "PAYMENT_DELETED", "PAYMENT", Integer.toString(paymentId));
        });
    }

    /*================================================================
     * 全銀データ
     *==============================================================*/

    /** C# の (string FilePath, int Count, decimal Total, List&lt;string&gt; Warnings)。 */
    public record ZenginExportResult(String filePath, int count, BigDecimal total, List<String> warnings) { }

    /** 支払データから全銀協 総合振込フォーマットのファイルを出力する。 */
    public ZenginExportResult exportZengin(User actor, int paymentId, String exportFolder, Map<String, String> config) {
        requireAccounting(actor);

        var payment = getPayment(paymentId);
        if (payment == null) throw new BusinessException("対象の支払データが見つかりません。");

        var warnings = new ArrayList<String>();
        var records = new ArrayList<ZenginRecord>();

        for (var d : payment.details) {
            var p = d.payable;
            if (p == null) continue;

            if (!p.hasBankAccount()) {
                warnings.add(p.payableNo + " " + (p.payeeName == null ? "" : p.payeeName) + " : 振込先口座が未登録のため除外しました。");
                continue;
            }

            var rec = new ZenginRecord();
            rec.bankCode = p.bankCode;
            rec.bankName = "";
            rec.branchCode = p.branchCode;
            rec.branchName = "";
            rec.accountType = p.bankAccountType;
            rec.accountNo = p.bankAccountNo;
            rec.payeeName = p.bankAccountKana;
            rec.amount = d.amount;
            // 顧客コード1 : 支払先コード / 顧客コード2 : 債務番号の連番部分 (各10桁)
            rec.customerCode1 = Codes.PayeeEmployee.equals(p.payeeType)
                    ? "EMP" + (p.payeeUserId == null ? "" : String.format("%07d", p.payeeUserId))
                    : p.payeePartnerCode != null ? p.payeePartnerCode : "";
            rec.customerCode2 = p.payableNo.replace("PAY-", "").replace("-", "");
            records.add(rec);
        }

        if (records.isEmpty())
            throw new BusinessException("振込可能な明細がありません。振込先口座の登録状況を確認してください。");

        java.util.function.BinaryOperator<String> cfg = (key, fallback) -> {
            var v = config.get(key);
            return v != null && !v.isBlank() ? v : fallback;
        };

        var header = new ZenginHeader();
        header.requestorCode = cfg.apply("FB_REQUESTOR_CODE", "0000000000");
        header.requestorName = cfg.apply("FB_REQUESTOR_NAME", "");
        header.transferDate = payment.paymentDate;
        header.bankCode = cfg.apply("FB_BANK_CODE", "0000");
        header.bankName = cfg.apply("FB_BANK_NAME", "");
        header.branchCode = cfg.apply("FB_BRANCH_CODE", "000");
        header.branchName = cfg.apply("FB_BRANCH_NAME", "");
        header.accountType = cfg.apply("FB_ACCOUNT_TYPE", "1");
        header.accountNo = cfg.apply("FB_ACCOUNT_NO", "0000000");

        try {
            Files.createDirectories(Path.of(exportFolder));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        var fileName = "FB_" + payment.paymentNo + "_" + Fmt.d(LocalDateTime.now(), "yyyyMMddHHmmss") + ".txt";
        var path = Path.of(exportFolder, fileName).toString();

        ZenginWriter.writeFile(path, header, records);

        db.execute("UPDATE dbo.t_payment SET FbFileName = @F WHERE PaymentId = @Id;",
                p("@F", fileName), p("@Id", paymentId));

        var total = Dec.sum(records, r -> r.amount);
        audit.log(actor, "FB_EXPORTED", "PAYMENT", Integer.toString(paymentId),
                fileName + " " + records.size() + "件 " + Fmt.n0(total) + "円");

        return new ZenginExportResult(path, records.size(), total, warnings);
    }

    private static void requireAccounting(User actor) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("支払処理を行う権限がありません。経理担当者に依頼してください。");
    }
}
