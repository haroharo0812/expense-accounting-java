package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;

import static kikan.core.data.Database.p;

/**
 * 仕訳・支払のテスト (G1b) で使うデータの準備。テスト用 DB (本番の複製) だけに書き込む。
 *
 * 本番の複製には「承認済み」の申請が法人カードの 1 件 (EXP-202609-0004) しかないため、
 * それを写して支払方法・仮払額を変えた承認済み申請を作る。
 */
public final class G1bTestData {
    private G1bTestData() { }

    /** 写し元 : 承認済みの法人カード申請 (明細 3 行、税込 84,700 円 / 控除対象税 7,700 円)。 */
    public static final String SourceRequestNo = "EXP-202609-0004";

    private static final AtomicInteger Seq = new AtomicInteger();

    public static Database db() {
        return TestDb.database();
    }

    public static AuditService audit() {
        return new AuditService(db());
    }

    public static MasterService master() {
        return new MasterService(db(), audit());
    }

    public static JournalService journal() {
        return new JournalService(db(), audit());
    }

    public static ExpenseService expense() {
        return new ExpenseService(db(), audit(), master());
    }

    public static ExpenseJournalService expenseJournal() {
        return new ExpenseJournalService(db(), audit(), expense());
    }

    public static PaymentService payment() {
        return new PaymentService(db(), audit());
    }

    public static User user(String loginId) {
        return master().listUsers(false).stream().filter(u -> u.loginId.equalsIgnoreCase(loginId)).findFirst().orElseThrow();
    }

    /** 経理担当者。 */
    public static User keiri() {
        return user("keiri");
    }

    public static int sourceRequestId() {
        return Conv.toInt(db().scalar("SELECT RequestId FROM dbo.t_expense_request WHERE RequestNo = @No;", p("@No", SourceRequestNo)));
    }

    /**
     * 写し元の申請を、支払方法・仮払額・申請者を変えて「承認済み」で複製する。戻り値は RequestId。
     * applicantLogin が null なら写し元と同じ申請者。
     */
    public static int copyApprovedRequest(String paymentMethod, BigDecimal advanceAmount, String applicantLogin) {
        var src = sourceRequestId();
        var no = "EXP-T1B-" + System.currentTimeMillis() % 100000 + "-" + Seq.incrementAndGet();
        Integer applicant = applicantLogin == null ? null : user(applicantLogin).userId;
        var id = Conv.toInt(db().scalar("""
                INSERT INTO dbo.t_expense_request
                 (RequestNo, ApplicantUserId, DeptCode, RequestDate, Title, PaymentMethod, AdvanceAmount, PartnerCode,
                  TotalAmount, TotalTax, TotalNet, Status, CurrentStepNo, SubmittedAt, CompletedAt,
                  CreatedByUserId, UpdatedByUserId)
                OUTPUT INSERTED.RequestId
                SELECT @No, ISNULL(@Applicant, ApplicantUserId), DeptCode, RequestDate, Title + N' (G1bテスト)', @Method, @Adv,
                       CASE WHEN @Method = N'CARD' THEN PartnerCode ELSE NULL END,
                       TotalAmount, TotalTax, TotalNet, N'APPROVED', CurrentStepNo, SubmittedAt, CompletedAt,
                       CreatedByUserId, UpdatedByUserId
                FROM dbo.t_expense_request WHERE RequestId = @Src;""",
                p("@No", no), p("@Applicant", applicant), p("@Method", paymentMethod), p("@Adv", advanceAmount), p("@Src", src)));
        db().execute("""
                INSERT INTO dbo.t_expense_line
                 (RequestId, [LineNo], ExpenseDate, CategoryCode, AccountCode, DeptCode, PartnerCode, ProjectId, Description,
                  Attendees, Amount, TaxCode, TaxAmount, NetAmount, DeductibleTax, NonDeductibleTax, HasReceipt, HasInvoiceReg,
                  InvoiceRegNo, ReceiptFileName)
                SELECT @Id, [LineNo], ExpenseDate, CategoryCode, AccountCode, DeptCode, PartnerCode, ProjectId, Description,
                       Attendees, Amount, TaxCode, TaxAmount, NetAmount, DeductibleTax, NonDeductibleTax, HasReceipt, HasInvoiceReg,
                       InvoiceRegNo, ReceiptFileName
                FROM dbo.t_expense_line WHERE RequestId = @Src;""", p("@Id", id), p("@Src", src));
        return id;
    }

    public static String requestStatus(int requestId) {
        return Conv.asString(db().scalar("SELECT Status FROM dbo.t_expense_request WHERE RequestId = @Id;", p("@Id", requestId)));
    }

    public static Integer requestPayableId(int requestId) {
        return Conv.toIntOrNull(db().scalar("SELECT PayableId FROM dbo.t_expense_request WHERE RequestId = @Id;", p("@Id", requestId)));
    }
}
