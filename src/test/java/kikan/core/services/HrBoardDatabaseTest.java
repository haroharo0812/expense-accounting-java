package kikan.core.services;

import kikan.TestDb;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.Assignment;
import kikan.core.models.AssignmentFilter;
import kikan.core.models.Bulletin;
import kikan.core.models.BulletinFilter;
import kikan.core.models.BulletinTarget;
import kikan.core.models.Codes;
import kikan.core.models.Employee;
import kikan.core.models.EmployeeFilter;
import kikan.core.models.EmployeeHistory;
import kikan.core.models.EmployeePay;
import kikan.core.models.User;
import kikan.core.models.WorkTask;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 掲示板・作業依頼・人事・給与・源泉徴収票・人員手配のデータベースでの確認。
 *
 * IntegrationChecks は C# 版 DatabaseIntegrationTests の「掲示板・作業依頼」「人事・給与・人員手配」の部分。
 * Flows はテスト用 DB (本番の複製) に書き込んで、登録 → 更新 → 履歴 / 計算 → 確定 の流れを確かめる。
 */
class HrBoardDatabaseTest {

    /** 他のテストの書き込みに左右されないよう、本番の複製から作り直して始める。 */
    @org.junit.jupiter.api.BeforeAll
    static void 新しいテスト用DBで始める() {
        kikan.TestDb.fresh();
    }


    private static Database db() {
        return TestDb.database();
    }

    private static AuditService audit() {
        return new AuditService(db());
    }

    private static User user(String loginId) {
        return new MasterService(db(), audit()).listUsers().stream()
                .filter(u -> u.loginId.equalsIgnoreCase(loginId)).findFirst().orElseThrow();
    }

    private static void assertDec(long expected, BigDecimal actual) {
        assertEquals(0, BigDecimal.valueOf(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    private static String unique(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }

    /*================================================================
     * C# DatabaseIntegrationTests (掲示板・作業依頼・人事・給与・人員手配)
     *==============================================================*/

    @Nested
    class IntegrationChecks {

        @Test
        void 掲示は宛先に含まれる利用者にだけ見える() {
            var bulletin = new BulletinService(db(), audit());
            var keiri = user("keiri");     // 経理部 / ACCOUNTING
            var yamada = user("yamada");   // 営業部 / EMPLOYEE

            var forKeiri = bulletin.search(keiri, new BulletinFilter());
            var forYamada = bulletin.search(yamada, new BulletinFilter());

            // 経理ロールあての掲示は、経理には見えて営業の一般社員には見えない
            var roleOnly = forKeiri.stream().filter(b ->
                    b.targets.stream().anyMatch(t -> Codes.TargetRole.equals(t.targetType) && Codes.RoleAccounting.equals(t.targetKey))).toList();

            for (var b : roleOnly)
                assertTrue(forYamada.stream().noneMatch(x -> x.bulletinId == b.bulletinId));

            // 全社あては両方に見える
            var toAll = forKeiri.stream().filter(b -> b.targets.stream().anyMatch(t -> Codes.TargetAll.equals(t.targetType))).toList();
            for (var b : toAll)
                assertTrue(forYamada.stream().anyMatch(x -> x.bulletinId == b.bulletinId));
        }

        @Test
        void 部門あての掲示はその部門にだけ見える() {
            var bulletin = new BulletinService(db(), audit());
            var tanaka = user("tanaka");   // 工事部
            var yamada = user("yamada");   // 営業部

            var forTanaka = bulletin.search(tanaka, new BulletinFilter());
            var forYamada = bulletin.search(yamada, new BulletinFilter());

            var deptOnly = forTanaka.stream().filter(b ->
                    b.targets.stream().allMatch(t -> Codes.TargetDept.equals(t.targetType)) && !b.targets.isEmpty()).toList();

            for (var b : deptOnly) {
                assertTrue(b.targets.stream().anyMatch(t -> tanaka.deptCode.equals(t.targetKey)));
                assertTrue(forYamada.stream().noneMatch(x -> x.bulletinId == b.bulletinId));
            }
        }

        @Test
        void 下書きの掲示は一覧に出ない() {
            var bulletin = new BulletinService(db(), audit());
            var admin = user("admin");

            var f = new BulletinFilter();
            f.status = Codes.BoardPublished;
            var published = bulletin.search(admin, f);
            published.forEach(b -> assertEquals(Codes.BoardPublished, b.status));

            var f2 = new BulletinFilter();
            f2.mineOnly = false;
            f2.status = Codes.BoardDraft;
            f2.includeExpired = true;
            var drafts = bulletin.search(admin, f2);
            drafts.forEach(b -> assertEquals(Codes.BoardDraft, b.status));
        }

        @Test
        void 既読にすると未読の件数が減る() {
            var bulletin = new BulletinService(db(), audit());
            var u = user("kobayashi");
            var before = bulletin.countUnread(u);

            var f = new BulletinFilter();
            f.unreadOnly = true;
            var unread = bulletin.search(u, f).stream().findFirst().orElse(null);
            if (unread == null) return;   // すべて既読なら確かめることがない

            try {
                bulletin.markRead(u, unread.bulletinId);
                assertEquals(before - 1, bulletin.countUnread(u));

                // 二重に押しても増減しない
                bulletin.markRead(u, unread.bulletinId);
                assertEquals(before - 1, bulletin.countUnread(u));
            } finally {
                db().execute("DELETE FROM dbo.t_bulletin_read WHERE BulletinId = @B AND UserId = @U;",
                        p("@B", unread.bulletinId), p("@U", u.userId));
            }
        }

        @Test
        void 掲示の宛先は種別に応じたキーを持つ() {
            var broken = db().query("""
                    SELECT CONVERT(NVARCHAR(20), BulletinTargetId) FROM dbo.t_bulletin_target
                    WHERE (TargetType = N'ALL' AND TargetKey IS NOT NULL)
                       OR (TargetType <> N'ALL' AND TargetKey IS NULL);""", r -> r.getString(0));

            assertEquals(List.of(), broken);
        }

        @Test
        void 作業依頼の実績工数は履歴の合計と一致する() {
            var broken = db().query("""
                    SELECT t.TaskNo
                    FROM dbo.t_task t
                    OUTER APPLY (SELECT SUM(SpentHours) AS Hours FROM dbo.t_task_comment WHERE TaskId = t.TaskId) c
                    WHERE t.ActualHours <> ISNULL(c.Hours, 0);""", r -> r.getString(0));

            assertEquals(List.of(), broken);
        }

        @Test
        void 完了した作業依頼は進捗が100パーセントになる() {
            var broken = db().query("""
                    SELECT TaskNo FROM dbo.t_task
                    WHERE Status IN (N'DONE', N'CLOSED') AND ProgressRate <> 100;""", r -> r.getString(0));

            assertEquals(List.of(), broken);
        }

        @Test
        void 標準報酬月額の等級は隙間なく連続している() {
            record G(int no, BigDecimal standard, BigDecimal lower, BigDecimal upper) { }
            var grades = db().query("""
                    SELECT GradeNo, StandardAmount, LowerAmount, UpperAmount
                    FROM dbo.m_insurance_grade ORDER BY GradeNo;""",
                    r -> new G(r.getInt(0), r.getDecimal(1), r.getDecimal(2), r.isDBNull(3) ? null : r.getDecimal(3)));

            assertFalse(grades.isEmpty());

            for (var i = 0; i < grades.size() - 1; i++) {
                // 前の等級の上限が次の等級の下限になっていないと、そこに入る報酬月額が拾えない
                assertEquals(0, grades.get(i + 1).lower().compareTo(grades.get(i).upper()));

                // 標準報酬月額は等級が上がるほど大きくなる
                assertTrue(grades.get(i + 1).standard().compareTo(grades.get(i).standard()) > 0);

                // 標準報酬月額は自分の等級の範囲に入っている
                assertTrue(grades.get(i).standard().compareTo(grades.get(i).lower()) >= 0
                        && grades.get(i).standard().compareTo(grades.get(i).upper()) <= 0);
            }

            assertNull(grades.get(grades.size() - 1).upper());   // 最上位の等級には上限がない
        }

        @Test
        void 給与の合計は明細の合計と一致する() {
            var broken = db().query("""
                    SELECT p.PeriodYm
                    FROM dbo.t_payroll p
                    OUTER APPLY (SELECT SUM(TotalEarning) AS E, SUM(TotalDeduction) AS D, SUM(NetPay) AS N,
                                        COUNT(*) AS C
                                 FROM dbo.t_payroll_detail WHERE PayrollId = p.PayrollId) x
                    WHERE p.TotalEarning <> ISNULL(x.E, 0) OR p.TotalDeduction <> ISNULL(x.D, 0)
                       OR p.TotalNet <> ISNULL(x.N, 0) OR p.EmployeeCount <> ISNULL(x.C, 0);""",
                    r -> r.getString(0));

            assertEquals(List.of(), broken);
        }

        @Test
        void 給与明細の支給控除は行の合計と一致する() {
            var broken = db().query("""
                    SELECT CONVERT(NVARCHAR(20), d.PayrollDetailId)
                    FROM dbo.t_payroll_detail d
                    OUTER APPLY (SELECT
                            SUM(CASE WHEN i.ItemType = N'EARNING'   THEN l.Amount ELSE 0 END) AS E,
                            SUM(CASE WHEN i.ItemType = N'DEDUCTION' THEN l.Amount ELSE 0 END) AS D
                         FROM dbo.t_payroll_line l
                         INNER JOIN dbo.m_pay_item i ON i.PayItemCode = l.PayItemCode
                         WHERE l.PayrollDetailId = d.PayrollDetailId) x
                    WHERE d.TotalEarning <> ISNULL(x.E, 0) OR d.TotalDeduction <> ISNULL(x.D, 0);""",
                    r -> r.getString(0));

            assertEquals(List.of(), broken);
        }

        @Test
        void 差引支給額は支給から控除を引いた額になる() {
            var broken = db().query("""
                    SELECT CONVERT(NVARCHAR(20), PayrollDetailId) FROM dbo.t_payroll_detail
                    WHERE NetPay <> TotalEarning - TotalDeduction;""", r -> r.getString(0));

            assertEquals(List.of(), broken);
        }

        @Test
        void 課税支給額は支給合計を超えない() {
            var broken = db().query("""
                    SELECT CONVERT(NVARCHAR(20), PayrollDetailId) FROM dbo.t_payroll_detail
                    WHERE TaxableEarning > TotalEarning;""", r -> r.getString(0));

            assertEquals(List.of(), broken);
        }

        @Test
        void 加入していない保険の保険料は計上されない() {
            var broken = db().query("""
                    SELECT e.EmployeeNo
                    FROM dbo.t_payroll_detail d
                    INNER JOIN dbo.m_employee e ON e.EmployeeId = d.EmployeeId
                    WHERE (e.HealthInsured = 0 AND d.HealthInsurance <> 0)
                       OR (e.PensionInsured = 0 AND d.PensionInsurance <> 0)
                       OR (e.EmploymentInsured = 0 AND d.EmploymentInsurance <> 0);""", r -> r.getString(0));

            assertEquals(List.of(), broken);
        }

        @Test
        void 確定した給与には貸借の一致した仕訳がある() {
            var broken = db().query("""
                    SELECT p.PeriodYm
                    FROM dbo.t_payroll p
                    LEFT JOIN dbo.t_journal j ON j.JournalId = p.JournalId
                    WHERE p.Status = N'FIXED'
                      AND (p.JournalId IS NULL OR j.TotalDebit <> j.TotalCredit);""", r -> r.getString(0));

            assertEquals(List.of(), broken);

            // 計算中の給与には仕訳を起こさない
            var draftWithJournal = db().query(
                    "SELECT PeriodYm FROM dbo.t_payroll WHERE Status = N'DRAFT' AND JournalId IS NOT NULL;",
                    r -> r.getString(0));

            assertEquals(List.of(), draftWithJournal);
        }

        @Test
        void 給与仕訳の借方は総支給額と会社負担の社会保険料になる() {
            record R(String period, BigDecimal debit, BigDecimal earning, BigDecimal company) { }
            var rows = db().query("""
                    SELECT p.PeriodYm,
                           (SELECT SUM(jl.Amount) FROM dbo.t_journal_line jl
                            WHERE jl.JournalId = p.JournalId AND jl.DrCr = 'D') AS Debit,
                           (SELECT SUM(d.TotalEarning) FROM dbo.t_payroll_detail d WHERE d.PayrollId = p.PayrollId) AS Earning,
                           (SELECT SUM(d.HealthInsurance + d.PensionInsurance) FROM dbo.t_payroll_detail d
                            WHERE d.PayrollId = p.PayrollId) AS Company
                    FROM dbo.t_payroll p WHERE p.Status = N'FIXED';""",
                    r -> new R(r.getString(0), r.getDecimal(1), r.getDecimal(2), r.getDecimal(3)));

            assertFalse(rows.isEmpty());
            for (var r : rows) assertEquals(0, r.earning().add(r.company()).compareTo(r.debit()), r.period());
        }

        @Test
        void 源泉徴収票は確定した給与の集計と一致する() {
            var broken = db().query("""
                    SELECT e.EmployeeNo
                    FROM dbo.t_withholding_slip s
                    INNER JOIN dbo.m_employee e ON e.EmployeeId = s.EmployeeId
                    CROSS APPLY (SELECT ISNULL(SUM(d.TaxableEarning), 0) AS Payment,
                                        ISNULL(SUM(d.IncomeTax), 0) AS Tax,
                                        ISNULL(SUM(d.HealthInsurance + d.PensionInsurance + d.EmploymentInsurance), 0) AS Social
                                 FROM dbo.t_payroll_detail d
                                 INNER JOIN dbo.t_payroll p ON p.PayrollId = d.PayrollId
                                 WHERE d.EmployeeId = s.EmployeeId
                                   AND LEFT(p.PeriodYm, 4) = CONVERT(CHAR(4), s.TargetYear)
                                   AND p.Status = N'FIXED') x
                    WHERE s.PaymentAmount <> x.Payment
                       OR s.WithholdingTax <> x.Tax
                       OR s.SocialInsurance <> x.Social;""", r -> r.getString(0));

            assertEquals(List.of(), broken);
        }

        @Test
        void 源泉徴収票の給与所得控除後の金額は支払金額から控除を引いた額になる() {
            var broken = db().query("""
                    SELECT CONVERT(NVARCHAR(20), SlipId) FROM dbo.t_withholding_slip
                    WHERE IncomeAfterDeduction <> PaymentAmount - EmploymentDeduction
                       OR EmploymentDeduction > PaymentAmount;""", r -> r.getString(0));

            assertEquals(List.of(), broken);
        }

        @Test
        void 給与計算は在籍している社員だけを対象にする() {
            var broken = db().query("""
                    SELECT e.EmployeeNo
                    FROM dbo.t_payroll_detail d
                    INNER JOIN dbo.m_employee e ON e.EmployeeId = d.EmployeeId
                    WHERE e.Status <> N'ACTIVE';""", r -> r.getString(0));

            assertEquals(List.of(), broken);
        }

        @Test
        void 人員手配の期間と稼働率は正しい範囲に収まる() {
            var broken = db().query("""
                    SELECT CONVERT(NVARCHAR(20), AssignmentId) FROM dbo.t_assignment
                    WHERE EndDate < StartDate OR AllocationRate NOT BETWEEN 1 AND 100 OR PlannedHours < 0;""",
                    r -> r.getString(0));

            assertEquals(List.of(), broken);
        }

        @Test
        void 人員手配の対象は実在する() {
            var broken = db().query("""
                    SELECT CONVERT(NVARCHAR(20), a.AssignmentId)
                    FROM dbo.t_assignment a
                    WHERE (a.TargetType = N'PROJECT' AND NOT EXISTS (SELECT 1 FROM dbo.m_project p WHERE p.ProjectId = a.TargetId))
                       OR (a.TargetType = N'LOT'     AND NOT EXISTS (SELECT 1 FROM dbo.t_lot l WHERE l.LotId = a.TargetId))
                       OR (a.TargetType = N'TASK'    AND NOT EXISTS (SELECT 1 FROM dbo.t_task t WHERE t.TaskId = a.TargetId));""",
                    r -> r.getString(0));

            assertEquals(List.of(), broken);
        }

        @Test
        void 手配の重なりを稼働率の合計で検出する() {
            var assignments = new AssignmentService(db(), audit());

            // 同じ社員・同じ期間で合計が上限を超える組み合わせをデータベース側で求める
            var expected = new HashSet<>(db().query("""
                    SELECT DISTINCT a.EmployeeId
                    FROM dbo.t_assignment a
                    INNER JOIN dbo.t_assignment b ON b.EmployeeId = a.EmployeeId
                        AND b.AssignmentId <> a.AssignmentId
                        AND b.StartDate <= a.EndDate AND b.EndDate >= a.StartDate
                    WHERE a.Status IN (N'PLANNED', N'CONFIRMED') AND b.Status IN (N'PLANNED', N'CONFIRMED')
                      AND a.AllocationRate + b.AllocationRate > 100;""", r -> r.getInt(0)));

            var over = new HashSet<Integer>();
            for (var a : assignments.listOverBooked(LocalDate.of(2026, 1, 1), LocalDate.of(2027, 12, 31), 100))
                over.add(a.employeeId);

            assertEquals(expected, over);
        }

        @Test
        void 手配のない社員は空きとして数える() {
            var assignments = new AssignmentService(db(), audit());

            var from = LocalDate.of(2026, 9, 1);
            var to = LocalDate.of(2026, 9, 30);
            var workload = assignments.workload(from, to, null, 100);

            assertFalse(workload.isEmpty());

            for (var w : workload) {
                var actual = Conv.toInt(db().scalar("""
                        SELECT COUNT(*) FROM dbo.t_assignment
                        WHERE EmployeeId = @E AND Status IN (N'PLANNED', N'CONFIRMED')
                          AND EndDate >= @From AND StartDate <= @To;""",
                        p("@E", w.employeeId), p("@From", from), p("@To", to)));

                assertEquals(actual, w.count);
                assertEquals(actual == 0, w.isFree());
            }
        }

        @Test
        void 完了した手配は削除できない() {
            var assignments = new AssignmentService(db(), audit());
            var actor = user("admin");

            var done = db().queryFirst(
                    "SELECT TOP 1 AssignmentId FROM dbo.t_assignment WHERE Status = N'DONE';",
                    r -> r.getInt(0));
            if (done == null) return;

            assertThrows(BusinessException.class, () -> assignments.delete(actor, done));
        }

        @Test
        void 給与の計算と確定は経理以外には許さない() {
            var yamada = user("yamada");   // 一般社員
            var keiri = user("keiri");

            assertThrows(BusinessException.class, () -> PayrollService.requirePermission(yamada));
            PayrollService.requirePermission(keiri);   // 例外にならないこと

            assertFalse(PayrollService.canEdit(yamada));
            assertTrue(PayrollService.canEdit(keiri));

            // 社員情報は部門長にも開放する
            var suzuki = user("suzuki");
            assertTrue(EmployeeService.canEdit(suzuki));
            assertFalse(EmployeeService.canEdit(yamada));
        }
    }

    /*================================================================
     * テスト用 DB に書き込む流れ
     *==============================================================*/

    @Nested
    class Flows {

        @Test
        void 掲示を宛先付きで作り公開すると宛先の人だけが読め既読が数えられる() {
            var service = new BulletinService(db(), audit());
            var admin = user("admin");
            var tanaka = user("tanaka");   // 工事部
            var yamada = user("yamada");   // 営業部

            // 一般社員は作れない
            assertThrows(BusinessException.class, () -> service.save(yamada, BulletinService.createNew()));

            var b = BulletinService.createNew();
            b.title = unique("G7 工事部あて ");
            b.body = "足場の点検を行います。";
            b.targets.clear();
            var t = new BulletinTarget();
            t.targetType = Codes.TargetDept;
            t.targetKey = tanaka.deptCode;
            b.targets.add(t);
            var u = new BulletinTarget();
            u.targetType = Codes.TargetUser;
            u.targetKey = Integer.toString(admin.userId);
            b.targets.add(u);

            var id = service.save(admin, b);
            assertTrue(id > 0);

            // 下書きは自分宛ての掲載中の一覧には出ない
            var mine = new BulletinFilter();
            mine.status = Codes.BoardPublished;
            assertTrue(service.search(tanaka, mine).stream().noneMatch(x -> x.bulletinId == id));

            service.publish(admin, id);
            assertThrows(BusinessException.class, () -> service.publish(admin, id));   // 二重公開はできない

            var forTanaka = service.search(tanaka, mine);
            var forYamada = service.search(yamada, mine);
            assertTrue(forTanaka.stream().anyMatch(x -> x.bulletinId == id && !x.isRead));
            assertTrue(forYamada.stream().noneMatch(x -> x.bulletinId == id));

            var got = service.get(admin, id);
            assertEquals(Codes.BoardPublished, got.status);
            assertNotNull(got.publishedAt);
            assertEquals(2, got.targets.size());
            assertEquals(Codes.TargetDept, got.targets.get(0).targetType);   // 部門 → 個人 の順
            assertEquals(admin.userName, got.targets.get(1).targetName);
            var expectedUsers = Conv.toInt(db().scalar(
                    "SELECT COUNT(*) FROM dbo.m_user WHERE IsActive = 1 AND (DeptCode = @D OR UserId = @U);",
                    p("@D", tanaka.deptCode), p("@U", admin.userId)));
            assertEquals(expectedUsers, got.targetUserCount);

            var unreadBefore = service.countUnread(tanaka);
            service.markRead(tanaka, id);
            service.markRead(tanaka, id);
            assertEquals(unreadBefore - 1, service.countUnread(tanaka));

            got = service.get(tanaka, id);
            assertTrue(got.isRead);
            assertEquals(1, got.readCount);
            assertEquals(1, service.listReaders(id).size());
            assertEquals(tanaka.userName, service.listReaders(id).get(0).userName());
            assertTrue(service.listUnreadUsers(id).stream().noneMatch(x -> x.userName().equals(tanaka.userName)));
            assertTrue(service.listUnreadUsers(id).stream().anyMatch(x -> x.userName().equals(admin.userName)));
            assertEquals(expectedUsers - 1, service.listUnreadUsers(id).size());

            // 編集すると宛先は入れ替わる (全社だけにする)
            got = service.get(admin, id);
            got.targets.clear();
            got.targets.add(new BulletinTarget());
            service.save(admin, got);
            assertEquals(Codes.TargetAll, service.listTargets(id).get(0).targetType);
            assertNull(service.listTargets(id).get(0).targetKey);

            // 古い RowVer での更新は止める
            var stale = service.get(admin, id);
            service.save(admin, service.get(admin, id));
            assertThrows(BusinessException.class, () -> service.save(admin, stale));

            service.close(admin, id);
            assertThrows(BusinessException.class, () -> service.save(admin, service.get(admin, id)));

            service.delete(admin, id);
            assertNull(service.get(admin, id));
            assertEquals(1, Conv.toInt(db().scalar(
                    "SELECT COUNT(*) FROM dbo.t_audit_log WHERE EventType = N'BULLETIN_DELETED' AND TargetId = @Id;",
                    p("@Id", Integer.toString(id)))));
        }

        @Test
        void 掲示の入力チェック() {
            var service = new BulletinService(db(), audit());
            var b = BulletinService.createNew();
            b.title = "";
            b.body = " ";
            b.targets.clear();
            b.publishTo = b.publishFrom.minusDays(1);
            var errors = service.validate(b).stream().filter(i -> i.isError).map(i -> i.target).toList();
            assertEquals(List.of("件名", "本文", "宛先", "掲載期間"), errors);

            var warn = BulletinService.createNew();
            warn.title = "x";
            warn.body = "y";
            warn.importance = Codes.ImpUrgent;
            var d = new BulletinTarget();
            d.targetType = Codes.TargetDept;
            d.targetKey = "D100";
            warn.targets.add(d);
            var warnings = service.validate(warn).stream().filter(i -> !i.isError).map(i -> i.message).toList();
            assertEquals(List.of("全社が含まれているため、他の宛先は効果がありません。",
                    "緊急の掲示です。先頭に固定することを検討してください。"), warnings);
        }

        @Test
        void 作業依頼を作り担当を決めて進捗とコメントを積み上げる() {
            var service = new TaskService(db(), audit());
            var admin = user("admin");
            var tanaka = user("tanaka");

            var t = TaskService.createNew(admin);
            t.title = unique("G7 作業 ");
            t.estimatedHours = new BigDecimal("8");
            var id = service.save(admin, t, "作成しました", BigDecimal.ZERO);

            var got = service.get(id);
            assertTrue(got.taskNo.startsWith("TSK-" + kikan.core.Fmt.d(LocalDate.now(), "yyyyMM") + "-"));
            assertEquals(Codes.WorkNew, got.status);
            assertEquals(1, got.comments.size());   // 新規作成は状態の変化 (null → NEW) として残る
            assertEquals("作成しました", got.comments.get(0).comment);

            // 担当なしで状態を進めることはできない
            got.status = Codes.WorkInProgress;
            var g = got;
            assertThrows(BusinessException.class, () -> service.save(admin, g));

            service.assign(admin, id, tanaka.userId, "お願いします");
            got = service.get(id);
            assertEquals(Codes.WorkAssigned, got.status);
            assertEquals(tanaka.userId, got.assigneeUserId);
            assertTrue(got.watchers.contains(tanaka.userId));
            assertTrue(got.comments.get(got.comments.size() - 1).changeText().contains("担当 (未割当) → " + tanaka.userName));

            service.updateProgress(tanaka, id, Codes.WorkInProgress, 40, new BigDecimal("3"), "着手");
            got = service.get(id);
            assertEquals(Codes.WorkInProgress, got.status);
            assertEquals(40, got.progressRate);
            assertDec(3, got.actualHours);
            assertNotNull(got.startDate);

            service.addComment(tanaka, id, "途中経過", new BigDecimal("2.5"));
            assertThrows(BusinessException.class, () -> service.addComment(tanaka, id, " ", BigDecimal.ZERO));
            got = service.get(id);
            assertEquals(0, new BigDecimal("5.5").compareTo(got.actualHours));

            service.updateProgress(tanaka, id, Codes.WorkDone, 80, BigDecimal.ZERO, null);
            got = service.get(id);
            assertEquals(100, got.progressRate);   // 完了にすると 100%
            assertEquals(LocalDate.now(), got.doneDate);
            assertTrue(service.search(filterAssignee(tanaka.userId, true)).stream().noneMatch(x -> x.taskId == id));
            assertTrue(service.search(filterAssignee(tanaka.userId, false)).stream().anyMatch(x -> x.taskId == id));

            // 実績工数は履歴の合計と一致する
            var hours = Conv.toDecimal(db().scalar("SELECT SUM(SpentHours) FROM dbo.t_task_comment WHERE TaskId = @Id;", p("@Id", id)));
            assertEquals(0, hours.compareTo(got.actualHours));

            assertThrows(BusinessException.class, () -> service.cancel(admin, id, " "));
            service.cancel(admin, id, "不要になった");
            got = service.get(id);
            assertEquals(Codes.WorkCanceled, got.status);
            assertEquals("取消 : 不要になった", got.comments.get(got.comments.size() - 1).comment);
            assertThrows(BusinessException.class, () -> service.assign(admin, id, admin.userId, null));

            // 子があると消せない
            var child = TaskService.createNew(admin);
            child.title = "子の作業";
            child.parentTaskId = id;
            var childId = service.save(admin, child);
            assertThrows(BusinessException.class, () -> service.delete(admin, id));
            service.delete(admin, childId);
            service.delete(admin, id);
            assertNull(service.get(id));
        }

        private kikan.core.models.TaskFilter filterAssignee(int userId, boolean openOnly) {
            var f = new kikan.core.models.TaskFilter();
            f.assigneeUserId = userId;
            f.openOnly = openOnly;
            return f;
        }

        @Test
        void 社員を登録し所属と役職と基本給を変えると履歴が残る() {
            var service = new EmployeeService(db(), audit());
            var admin = user("admin");

            var e = new Employee();
            e.employeeNo = unique("G7");
            e.lastName = "試験";
            e.firstName = "太郎";
            e.deptCode = "D100";
            e.positionCode = "P90";
            e.basicSalary = new BigDecimal("250000");
            e.birthDate = LocalDate.of(1990, 1, 1);
            e.hireDate = LocalDate.of(2025, 4, 1);
            var pay = new EmployeePay();
            pay.payItemCode = "QUALIFY";
            pay.amount = new BigDecimal("10000");
            e.fixedPays.add(pay);

            assertThrows(BusinessException.class, () -> service.save(user("yamada"), e));

            var id = service.save(admin, e);
            var got = service.get(id);
            assertEquals("試験 太郎", got.fullName());
            assertEquals(1, got.fixedPays.size());
            var history = service.listHistory(id);
            assertEquals(1, history.size());
            assertEquals(Codes.HrHire, history.get(0).eventType);
            assertEquals(LocalDate.of(2025, 4, 1), history.get(0).eventDate);

            // 同じ社員番号は使えない
            var dup = new Employee();
            dup.employeeNo = e.employeeNo;
            dup.lastName = "重複";
            dup.firstName = "花子";
            dup.deptCode = "D100";
            assertThrows(BusinessException.class, () -> service.save(admin, dup));

            got.deptCode = "D200";
            got.positionCode = "P50";
            got.positionAllowance = new BigDecimal("30000");
            got.basicSalary = new BigDecimal("280000");
            service.save(admin, got);

            history = service.listHistory(id);
            var types = history.stream().map(h -> h.eventType).toList();
            assertTrue(types.contains(Codes.HrTransfer));
            assertTrue(types.contains(Codes.HrPromote));
            assertTrue(types.contains(Codes.HrSalary));
            assertTrue(history.stream().anyMatch(h -> "基本給 250,000 円 → 280,000 円".equals(h.description)));

            // 休職 → 復職
            got = service.get(id);
            got.status = Codes.EmpLeave;
            service.save(admin, got);
            got = service.get(id);
            got.status = Codes.EmpActive;
            service.save(admin, got);
            types = service.listHistory(id).stream().map(h -> h.eventType).toList();
            assertTrue(types.contains(Codes.HrLeave));
            assertTrue(types.contains(Codes.HrReturn));

            // 手で異動を登録する
            var h = new EmployeeHistory();
            h.employeeId = id;
            h.eventDate = LocalDate.of(2025, 10, 1);
            h.eventType = Codes.HrTransfer;
            h.deptCode = "D200";
            h.description = "応援";
            var hid = service.addHistory(admin, h);
            assertTrue(service.listHistory(id).stream().anyMatch(x -> x.historyId == hid && "工事部".equals(x.deptName) || x.historyId == hid));
            service.deleteHistory(admin, hid);
            assertTrue(service.listHistory(id).stream().noneMatch(x -> x.historyId == hid));

            var f = new EmployeeFilter();
            f.keyword = e.employeeNo;
            assertEquals(1, service.search(f).size());

            service.delete(admin, id);
            assertNull(service.get(id));
        }

        @Test
        void 月の給与を計算すると社会保険の等級と源泉所得税がC版と同じになり確定で仕訳と源泉徴収票ができる() {
            var employees = new EmployeeService(db(), audit());
            var payroll = new PayrollService(db(), audit(), employees);
            var keiri = user("keiri");

            // C# 版 PayrollComputeTests と同じ社員 (主任 = 役職手当 15,000 円)
            var e = new Employee();
            e.employeeNo = unique("G7P");
            e.lastName = "田中";
            e.firstName = "二郎";
            e.deptCode = "D200";
            e.positionCode = "P60";
            e.birthDate = LocalDate.of(1988, 11, 5);
            e.hireDate = LocalDate.of(2020, 4, 1);
            e.basicSalary = new BigDecimal("330000");
            e.commuteAllowance = new BigDecimal("16000");
            e.dependentCount = 1;
            e.hasSpouse = true;
            e.residentTax = new BigDecimal("18000");
            var q = new EmployeePay();
            q.payItemCode = "QUALIFY";
            q.amount = new BigDecimal("20000");
            e.fixedPays.add(q);
            var empId = employees.save(keiri, e);

            assertThrows(BusinessException.class, () -> payroll.create(user("yamada"), "202610", LocalDate.of(2026, 11, 25)));
            assertThrows(BusinessException.class, () -> payroll.create(keiri, "2026-10", LocalDate.of(2026, 11, 25)));

            var payrollId = payroll.create(keiri, "202610", LocalDate.of(2026, 11, 25));
            assertThrows(BusinessException.class, () -> payroll.create(keiri, "202610", LocalDate.of(2026, 11, 25)));
            assertEquals("2026年10月分 給与", payroll.get(payrollId).title);

            // 計算する前は勤怠を入れられない
            assertThrows(BusinessException.class, () -> payroll.saveInput(keiri, payrollId, empId,
                    new BigDecimal("20"), new BigDecimal("20"), BigDecimal.ZERO, null));

            var calc = payroll.calculate(keiri, payrollId);
            var targets = employees.listPayrollTargets().size();
            assertEquals(targets, calc.employeeCount);
            assertEquals(targets, calc.details.size());

            // その他控除 5,000 円も入れる (C# 版はその他控除があると確定で貸借が合わず止まった)
            payroll.saveInput(keiri, payrollId, empId, new BigDecimal("20.0"), new BigDecimal("20.0"), new BigDecimal("5000"), "残業あり");
            calc = payroll.calculate(keiri, payrollId);

            var d = calc.details.stream().filter(x -> x.employeeId == empId).findFirst().orElseThrow();
            // C# 版の期待値: 330,000 + 15,000 + 20,000 + 57,032 (時間外) + 16,000 (通勤) = 438,032
            assertDec(438032, d.totalEarning);
            assertDec(422032, d.taxableEarning);
            assertDec(440000, d.insuranceBase);           // 健康保険の等級 (報酬月額 438,032 → 標準報酬 440,000)
            assertDec(21956, d.healthInsurance);          // 37 歳 = 介護保険なし
            assertDec(40260, d.pensionInsurance);
            assertDec(2409, d.employmentInsurance);
            assertDec(18000, d.residentTax);
            var social = new BigDecimal("21956").add(new BigDecimal("40260")).add(new BigDecimal("2409"));
            var expectedTax = PayrollCalculator.monthlyIncomeTax(new BigDecimal("422032"), social, 2, new PayrollRates());
            assertEquals(0, expectedTax.compareTo(d.incomeTax));
            assertEquals(0, d.incomeTax.remainder(BigDecimal.TEN).signum());
            assertEquals(0, d.totalEarning.subtract(d.totalDeduction).compareTo(d.netPay));
            assertDec(20, d.overtimeHours);
            assertEquals("残業あり", d.remarks);

            // 給与明細 (1 人分)
            var slip = payroll.getDetail(d.payrollDetailId);
            assertEquals(e.employeeNo, slip.employeeNo);
            assertEquals("田中 二郎", slip.employeeName);
            assertDec(57032, slip.earnings().stream().filter(l -> l.payItemCode.equals(Codes.ItemOvertime)).findFirst().orElseThrow().amount);
            assertEquals(List.of("基本給", "役職手当", "資格手当", "時間外手当", "通勤手当"),
                    slip.earnings().stream().map(l -> l.payItemName).toList());
            assertEquals(0, slip.totalDeduction.compareTo(kikan.core.Dec.sum(slip.deductions(), l -> l.amount)));

            // 確定すると仕訳が起き、変更できなくなる
            var journalId = payroll.fix(keiri, payrollId);
            var fixedPayroll = payroll.get(payrollId);
            assertTrue(fixedPayroll.isFixed());
            assertEquals(journalId, fixedPayroll.journalId);
            assertNotNull(fixedPayroll.journalNo);
            assertThrows(BusinessException.class, () -> payroll.calculate(keiri, payrollId));
            assertThrows(BusinessException.class, () -> payroll.delete(keiri, payrollId));

            record J(BigDecimal debit, BigDecimal credit, String status) { }
            var j = db().queryFirst("SELECT TotalDebit, TotalCredit, Status FROM dbo.t_journal WHERE JournalId = @Id;",
                    r -> new J(r.getDecimal(0), r.getDecimal(1), r.getString(2)), p("@Id", journalId));
            assertEquals(0, j.debit().compareTo(j.credit()));
            assertEquals(Codes.JnlPosted, j.status());
            var company = kikan.core.Dec.sum(fixedPayroll.details, x -> x.healthInsurance.add(x.pensionInsurance));
            assertEquals(0, fixedPayroll.totalEarning.add(company).compareTo(j.debit()));

            // 預り金 = 控除合計 (その他控除を含む) + 会社負担、未払金 = 差引支給額
            var deposit = Conv.toDecimal(db().scalar(
                    "SELECT SUM(Amount) FROM dbo.t_journal_line WHERE JournalId = @Id AND DrCr = 'C' AND Description = N'社会保険料・源泉所得税・住民税の預り';",
                    p("@Id", journalId)));
            assertEquals(0, fixedPayroll.totalDeduction.add(company).compareTo(deposit));
            var payable = Conv.toDecimal(db().scalar(
                    "SELECT SUM(Amount) FROM dbo.t_journal_line WHERE JournalId = @Id AND DrCr = 'C' AND Description = N'差引支給額';",
                    p("@Id", journalId)));
            assertEquals(0, fixedPayroll.totalNet.compareTo(payable));
            assertTrue(d.lines.stream().anyMatch(l -> l.payItemCode.equals("OTHERDED") && l.amount.compareTo(new BigDecimal("5000")) == 0));

            // 源泉徴収票 (2026 年)
            var created = payroll.createWithholdingSlips(keiri, 2026);
            assertTrue(created > 0);
            var mine = payroll.listSlips(2026).stream().filter(s -> s.employeeId == empId).findFirst().orElseThrow();
            assertDec(422032, mine.paymentAmount);
            assertEquals(0, PayrollCalculator.employmentIncomeDeduction(new BigDecimal("422032")).compareTo(mine.employmentDeduction));
            assertEquals(0, mine.paymentAmount.subtract(mine.employmentDeduction).max(BigDecimal.ZERO).compareTo(mine.incomeAfterDeduction));
            assertEquals(0, d.incomeTax.compareTo(mine.withholdingTax));
            assertEquals(0, social.compareTo(mine.socialInsurance));
            assertEquals(0, social.add(new BigDecimal("480000")).add(new BigDecimal("760000")).compareTo(mine.deductionTotal));
            assertEquals(1, mine.dependentCount);
            assertTrue(mine.hasSpouse);

            // 確定した源泉徴収票は作り直さない
            payroll.fixSlip(keiri, mine.slipId);
            payroll.createWithholdingSlips(keiri, 2026);
            var again = payroll.listSlips(2026).stream().filter(s -> s.employeeId == empId).toList();
            assertEquals(1, again.size());
            assertEquals(mine.slipId, again.get(0).slipId);
            assertEquals(Codes.SlipFixed, again.get(0).status);

            // 給与・源泉徴収票で使われた社員は削除できない
            assertThrows(BusinessException.class, () -> employees.delete(keiri, empId));
            assertThrows(BusinessException.class, () -> payroll.createWithholdingSlips(keiri, 2031));
        }

        @Test
        void 手配を登録すると重なりと社員ごとの状況に反映される() {
            var employees = new EmployeeService(db(), audit());
            var service = new AssignmentService(db(), audit());
            var admin = user("admin");

            var e = new Employee();
            e.employeeNo = unique("G7A");
            e.lastName = "手配";
            e.firstName = "三郎";
            e.deptCode = "D200";
            e.basicSalary = new BigDecimal("200000");
            e.birthDate = LocalDate.of(1995, 5, 5);
            var empId = employees.save(admin, e);

            var projects = service.listTargets(Codes.AsgProject);
            var tasks = service.listTargets(Codes.AsgTask);
            assertFalse(projects.isEmpty());
            assertTrue(service.listTargets("XXX").isEmpty());

            var from = LocalDate.of(2030, 4, 1);
            var a1 = new Assignment();
            a1.targetType = Codes.AsgProject;
            a1.targetId = projects.get(0).id();
            a1.employeeId = empId;
            a1.startDate = from;
            a1.endDate = from.plusDays(9);
            a1.allocationRate = 60;
            a1.plannedHours = new BigDecimal("48");
            var id1 = service.save(admin, a1);

            var a2 = new Assignment();
            a2.targetType = tasks.isEmpty() ? Codes.AsgProject : Codes.AsgTask;
            a2.targetId = tasks.isEmpty() ? projects.get(0).id() : tasks.get(0).id();
            a2.employeeId = empId;
            a2.startDate = from.plusDays(5);
            a2.endDate = from.plusDays(14);
            a2.allocationRate = 50;
            a2.plannedHours = BigDecimal.ZERO;

            // 重なりは保存前の注意になる (保存は止めない)
            var warnings = service.validateForSave(a2).stream().filter(i -> !i.isError).map(i -> i.message).toList();
            assertEquals(List.of("この期間は他の手配と合わせて 110% になります (上限 100%)。", "予定工数が 0 時間です。"), warnings);
            var id2 = service.save(admin, a2);

            assertEquals(110, service.get(id1).overlapRate);
            assertEquals(60, service.maxOverlapRate(empId, from, from.plusDays(30), id2));

            var f = new AssignmentFilter();
            f.employeeId = empId;
            var list = service.search(f);
            assertEquals(2, list.size());
            assertTrue(list.stream().allMatch(a -> a.overlapRate == 110 && a.isOverBooked(100)));
            assertTrue(service.listOverBooked(from, from.plusDays(30), 100).stream().anyMatch(a -> a.employeeId == empId));

            var w = service.workload(from, from.plusDays(30), "D200", 100).stream()
                    .filter(x -> x.employeeId == empId).findFirst().orElseThrow();
            assertEquals(2, w.count);
            assertDec(48, w.plannedHours);
            assertEquals(5, w.overBookedDays);   // 6 日目〜10 日目が 110%
            assertFalse(w.isFree());

            // 存在しない手配先は握らせない
            var bad = new Assignment();
            bad.targetType = Codes.AsgProject;
            bad.targetId = 99999999;
            bad.employeeId = empId;
            bad.plannedHours = BigDecimal.ONE;
            assertThrows(BusinessException.class, () -> service.save(admin, bad));

            // 状態の変更
            service.confirm(admin, id1);
            assertThrows(BusinessException.class, () -> service.confirm(admin, id1));
            service.cancel(admin, id2);
            assertEquals(60, service.get(id1).overlapRate);
            service.complete(admin, id1);
            assertThrows(BusinessException.class, () -> service.delete(admin, id1));
            var done = service.get(id1);
            assertThrows(BusinessException.class, () -> service.save(admin, done));
            service.delete(admin, id2);
            assertNull(service.get(id2));
            assertEquals(1, Conv.toInt(db().scalar(
                    "SELECT COUNT(*) FROM dbo.t_audit_log WHERE EventType = N'ASSIGNMENT_STATUS' AND TargetId = @Id AND Detail = N'確定 → 完了';",
                    p("@Id", Integer.toString(id1)))));
        }
    }
}
