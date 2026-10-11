package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.AppSettings;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.ExpenseLine;
import kikan.core.models.ExpenseRequest;
import kikan.core.models.GeneralRequest;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;

import static kikan.core.data.Database.p;

/**
 * 経費・申請・承認のテスト (G1a) で使うデータの準備。テスト用 DB (本番の複製) だけに書き込む。
 *
 * 利用者 : yamada (営業部 D100・一般) / suzuki (営業部長 MANAGER) / keiri (ACCOUNTING) / kbucho (経理部長 UserId=8) /
 * yakuin (EXECUTIVE) / admin / tanaka (工事部 一般)。
 * 経費の承認ルート : 5 万円未満 = 部門長 → 経理、5〜30 万円 = 部門長 → 経理 → 役員、30 万円以上 = 部門長 → 経理 → 経理部長 → 役員。
 */
public final class G1aTestData {
    private G1aTestData() { }

    public static Database db() {
        return TestDb.database();
    }

    public static AuditService audit() {
        return new AuditService(db());
    }

    public static MasterService master() {
        return new MasterService(db(), audit());
    }

    public static ExpenseService expense() {
        return new ExpenseService(db(), audit(), master());
    }

    public static GeneralRequestService general() {
        return new GeneralRequestService(db(), audit());
    }

    /** 証憑の保管先を一時フォルダにした EvidenceService。 */
    public static EvidenceService evidence(Path receiptFolder) {
        var settings = AppSettings.load().copy();
        settings.connectionString = TestDb.connectionString();
        settings.receiptFolder = receiptFolder.toString();
        return new EvidenceService(db(), audit(), settings);
    }

    public static User user(String loginId) {
        return master().listUsers(false).stream().filter(u -> u.loginId.equalsIgnoreCase(loginId)).findFirst().orElseThrow();
    }

    /** 経費明細 1 行 (事務用品・課税仕入 10%・領収書あり・適格請求書あり)。 */
    public static ExpenseLine line(long amount) {
        var l = new ExpenseLine();
        l.expenseDate = LocalDate.now().minusDays(3);
        l.categoryCode = "E220";   // 消耗品 (上限なし)
        l.accountCode = "6250";
        l.deptCode = "D100";
        l.description = "テスト用 消耗品";
        l.amount = BigDecimal.valueOf(amount);
        l.taxCode = "T10";
        l.hasReceipt = true;
        l.hasInvoiceReg = true;
        l.invoiceRegNo = "T1234567890123";
        return l;
    }

    /** yamada の経費申請 (立替精算) を下書きで保存して RequestId を返す。 */
    public static int newExpenseDraft(String title, long... amounts) {
        var yamada = user("yamada");
        var req = new ExpenseRequest();
        req.applicantUserId = yamada.userId;
        req.deptCode = yamada.deptCode;
        req.requestDate = LocalDate.now();
        req.title = title;
        for (var a : amounts) req.lines.add(line(a));
        return expense().save(yamada, req);
    }

    /** yamada の稟議 (RINGI) を下書きで保存して RequestId を返す。 */
    public static int newRingiDraft(String title, long amount) {
        var yamada = user("yamada");
        var req = new GeneralRequest();
        req.requestTypeCode = "RINGI";
        req.applicantUserId = yamada.userId;
        req.deptCode = yamada.deptCode;
        req.requestDate = LocalDate.now();
        req.title = title;
        req.amount = BigDecimal.valueOf(amount);
        req.body = "テスト用の稟議です。";
        req.values.put(1, "業務効率化のため");
        req.values.put(2, LocalDate.now().plusDays(10).toString().replace('-', '/'));
        return general().save(yamada, req);
    }

    public static String expenseStatus(int requestId) {
        return Conv.asString(db().scalar("SELECT Status FROM dbo.t_expense_request WHERE RequestId = @Id;", p("@Id", requestId)));
    }

    public static int expenseStep(int requestId) {
        return Conv.toInt(db().scalar("SELECT CurrentStepNo FROM dbo.t_expense_request WHERE RequestId = @Id;", p("@Id", requestId)));
    }

    public static String generalStatus(int requestId) {
        return Conv.asString(db().scalar("SELECT Status FROM dbo.t_general_request WHERE RequestId = @Id;", p("@Id", requestId)));
    }

    public static int generalStep(int requestId) {
        return Conv.toInt(db().scalar("SELECT CurrentStepNo FROM dbo.t_general_request WHERE RequestId = @Id;", p("@Id", requestId)));
    }

    /** 一時フォルダ (テスト後に消す)。 */
    public static Path tempDir(String prefix) {
        try {
            return Files.createTempDirectory(prefix);
        } catch (java.io.IOException ex) {
            throw new java.io.UncheckedIOException(ex);
        }
    }

    /** フォルダを中身ごと消す (読み取り専用の属性も外す)。 */
    public static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try (var s = Files.walk(dir)) {
            for (var p : s.sorted(java.util.Comparator.reverseOrder()).toList()) {
                try {
                    p.toFile().setWritable(true);
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
                    // 消せないものは残す
                }
            }
        } catch (Exception ignored) {
            // 残っても次のテストには影響しない
        }
    }
}
