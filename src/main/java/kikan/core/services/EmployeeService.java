package kikan.core.services;

import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.Employee;
import kikan.core.models.EmployeeFilter;
import kikan.core.models.EmployeeHistory;
import kikan.core.models.EmployeePay;
import kikan.core.models.PayItem;
import kikan.core.models.Position;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static kikan.core.data.Database.p;

/**
 * 社員マスタ (人事)。
 *
 * 利用者マスタはログインと承認のための最小限の情報しか持たないので、
 * 生年月日・住所・給与などの人事情報はこちらに分けて持つ。
 * 所属や役職が変わったときは履歴を残し、いつ何が変わったかを追えるようにする。
 */
public final class EmployeeService {

    private final Database db;
    private final AuditService audit;

    public EmployeeService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String Select = """

            SELECT e.EmployeeId, e.EmployeeNo, e.UserId, u.LoginId AS UserLoginId,
                   e.LastName, e.FirstName, e.LastNameKana, e.FirstNameKana, e.Gender, e.BirthDate,
                   e.DeptCode, d.DeptName, e.PositionCode, p.PositionName,
                   ISNULL(p.Allowance, 0) AS PositionAllowance, ISNULL(p.IsManager, 0) AS IsManagerPosition,
                   e.EmploymentType, e.Status, e.HireDate, e.RetireDate,
                   e.PostalCode, e.Address, e.Phone, e.EmergencyName, e.EmergencyPhone,
                   e.BasicSalary, e.CommuteAllowance, e.DependentCount, e.HasSpouse,
                   e.HealthInsured, e.PensionInsured, e.EmploymentInsured, e.ResidentTax,
                   e.Remarks, e.CreatedAt, e.UpdatedAt, e.RowVer
            FROM dbo.m_employee e
            INNER JOIN dbo.m_department d ON d.DeptCode = e.DeptCode
            LEFT JOIN dbo.m_position p ON p.PositionCode = e.PositionCode
            LEFT JOIN dbo.m_user u ON u.UserId = e.UserId""";

    private static Employee map(Row r) throws SQLException {
        var e = new Employee();
        e.employeeId = r.getInt("EmployeeId");
        e.employeeNo = r.getString("EmployeeNo");
        e.userId = r.getIntOrNull("UserId");
        e.userLoginId = r.getStringOrNull("UserLoginId");
        e.lastName = r.getString("LastName");
        e.firstName = r.getString("FirstName");
        e.lastNameKana = r.getStringOrNull("LastNameKana");
        e.firstNameKana = r.getStringOrNull("FirstNameKana");
        e.gender = r.getStringOrNull("Gender");
        e.birthDate = r.getDateOrNull("BirthDate");
        e.deptCode = r.getString("DeptCode");
        e.deptName = r.getStringOrNull("DeptName");
        e.positionCode = r.getStringOrNull("PositionCode");
        e.positionName = r.getStringOrNull("PositionName");
        e.positionAllowance = r.getDecimal("PositionAllowance");
        e.isManagerPosition = r.getBool("IsManagerPosition");
        e.employmentType = r.getString("EmploymentType");
        e.status = r.getString("Status");
        e.hireDate = r.getDate("HireDate");
        e.retireDate = r.getDateOrNull("RetireDate");
        e.postalCode = r.getStringOrNull("PostalCode");
        e.address = r.getStringOrNull("Address");
        e.phone = r.getStringOrNull("Phone");
        e.emergencyName = r.getStringOrNull("EmergencyName");
        e.emergencyPhone = r.getStringOrNull("EmergencyPhone");
        e.basicSalary = r.getDecimal("BasicSalary");
        e.commuteAllowance = r.getDecimal("CommuteAllowance");
        e.dependentCount = r.getInt("DependentCount");
        e.hasSpouse = r.getBool("HasSpouse");
        e.healthInsured = r.getBool("HealthInsured");
        e.pensionInsured = r.getBool("PensionInsured");
        e.employmentInsured = r.getBool("EmploymentInsured");
        e.residentTax = r.getDecimal("ResidentTax");
        e.remarks = r.getStringOrNull("Remarks");
        e.createdAt = r.getDateTime("CreatedAt");
        e.updatedAt = r.getDateTime("UpdatedAt");
        e.rowVer = r.getBytes("RowVer");
        return e;
    }

    public List<Employee> search(EmployeeFilter f) {
        return db.query(Select + """

                WHERE (@Dept IS NULL OR e.DeptCode = @Dept)
                  AND (@Status IS NULL OR e.Status = @Status)
                  AND (@Type IS NULL OR e.EmploymentType = @Type)
                  AND (@Keyword IS NULL
                       OR e.EmployeeNo LIKE @Keyword
                       OR e.LastName + e.FirstName LIKE @Keyword
                       OR ISNULL(e.LastNameKana, N'') + ISNULL(e.FirstNameKana, N'') LIKE @Keyword)
                ORDER BY e.EmployeeNo;""",
                EmployeeService::map,
                p("@Dept", f.deptCode), p("@Status", f.status), p("@Type", f.employmentType),
                p("@Keyword", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword.strip() + "%"));
    }

    public Employee get(int employeeId) {
        var e = db.queryFirst(Select + " WHERE e.EmployeeId = @Id;", EmployeeService::map, p("@Id", employeeId));
        if (e == null) return null;

        e.fixedPays = listFixedPays(employeeId);
        return e;
    }

    /** ログインしている利用者に対応する社員。給与明細の自己参照に使う。 */
    public Employee getByUserId(int userId) {
        return db.queryFirst(Select + " WHERE e.UserId = @Id;", EmployeeService::map, p("@Id", userId));
    }

    /** 給与計算の対象になる社員 (在籍者のみ)。 */
    public List<Employee> listPayrollTargets() {
        var list = db.query(Select + " WHERE e.Status = @Active ORDER BY e.EmployeeNo;",
                EmployeeService::map, p("@Active", Codes.EmpActive));

        for (var e : list) e.fixedPays = listFixedPays(e.employeeId);
        return list;
    }

    public List<Position> listPositions() {
        return listPositions(true);
    }

    public List<Position> listPositions(boolean activeOnly) {
        return db.query("""

                SELECT PositionCode, PositionName, Allowance, IsManager, DisplayOrder, IsActive
                FROM dbo.m_position
                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                ORDER BY DisplayOrder, PositionCode;""",
                r -> {
                    var x = new Position();
                    x.positionCode = r.getString("PositionCode");
                    x.positionName = r.getString("PositionName");
                    x.allowance = r.getDecimal("Allowance");
                    x.isManager = r.getBool("IsManager");
                    x.displayOrder = r.getInt("DisplayOrder");
                    x.isActive = r.getBool("IsActive");
                    return x;
                }, p("@ActiveOnly", activeOnly));
    }

    public List<EmployeeHistory> listHistory(int employeeId) {
        return db.query("""

                SELECT h.HistoryId, h.EmployeeId, h.EventDate, h.EventType,
                       h.DeptCode, d.DeptName, h.PositionCode, p.PositionName,
                       h.BasicSalary, h.Description, h.CreatedAt, h.CreatedByUserId, u.UserName AS CreatedByName
                FROM dbo.t_employee_history h
                LEFT JOIN dbo.m_department d ON d.DeptCode = h.DeptCode
                LEFT JOIN dbo.m_position p ON p.PositionCode = h.PositionCode
                LEFT JOIN dbo.m_user u ON u.UserId = h.CreatedByUserId
                WHERE h.EmployeeId = @Id
                ORDER BY h.EventDate DESC, h.HistoryId DESC;""",
                r -> {
                    var h = new EmployeeHistory();
                    h.historyId = r.getInt("HistoryId");
                    h.employeeId = r.getInt("EmployeeId");
                    h.eventDate = r.getDate("EventDate");
                    h.eventType = r.getString("EventType");
                    h.deptCode = r.getStringOrNull("DeptCode");
                    h.deptName = r.getStringOrNull("DeptName");
                    h.positionCode = r.getStringOrNull("PositionCode");
                    h.positionName = r.getStringOrNull("PositionName");
                    h.basicSalary = r.getDecimalOrNull("BasicSalary");
                    h.description = r.getStringOrNull("Description");
                    h.createdAt = r.getDateTime("CreatedAt");
                    h.createdByUserId = r.getInt("CreatedByUserId");
                    h.createdByName = r.getStringOrNull("CreatedByName");
                    return h;
                }, p("@Id", employeeId));
    }

    public List<EmployeePay> listFixedPays(int employeeId) {
        return new ArrayList<>(db.query("""

                SELECT ep.EmployeePayId, ep.EmployeeId, ep.PayItemCode, pi.PayItemName, pi.ItemType,
                       ep.Amount, ep.ValidFrom, ep.ValidTo, ep.Remarks
                FROM dbo.m_employee_pay ep
                INNER JOIN dbo.m_pay_item pi ON pi.PayItemCode = ep.PayItemCode
                WHERE ep.EmployeeId = @Id
                ORDER BY pi.DisplayOrder, ep.PayItemCode;""",
                r -> {
                    var x = new EmployeePay();
                    x.employeePayId = r.getInt("EmployeePayId");
                    x.employeeId = r.getInt("EmployeeId");
                    x.payItemCode = r.getString("PayItemCode");
                    x.payItemName = r.getStringOrNull("PayItemName");
                    x.itemType = r.getStringOrNull("ItemType");
                    x.amount = r.getDecimal("Amount");
                    x.validFrom = r.getDateOrNull("ValidFrom");
                    x.validTo = r.getDateOrNull("ValidTo");
                    x.remarks = r.getStringOrNull("Remarks");
                    return x;
                }, p("@Id", employeeId)));
    }

    public List<PayItem> listPayItems() {
        return listPayItems(true);
    }

    public List<PayItem> listPayItems(boolean activeOnly) {
        return db.query("""

                SELECT PayItemCode, PayItemName, ItemType, CalcType, IsTaxable, IsInsuranceBase, IsOvertimeBase,
                       AccountCode, DisplayOrder, IsActive
                FROM dbo.m_pay_item
                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                ORDER BY DisplayOrder, PayItemCode;""",
                r -> {
                    var x = new PayItem();
                    x.payItemCode = r.getString("PayItemCode");
                    x.payItemName = r.getString("PayItemName");
                    x.itemType = r.getString("ItemType");
                    x.calcType = r.getString("CalcType");
                    x.isTaxable = r.getBool("IsTaxable");
                    x.isInsuranceBase = r.getBool("IsInsuranceBase");
                    x.isOvertimeBase = r.getBool("IsOvertimeBase");
                    x.accountCode = r.getStringOrNull("AccountCode");
                    x.displayOrder = r.getInt("DisplayOrder");
                    x.isActive = r.getBool("IsActive");
                    return x;
                }, p("@ActiveOnly", activeOnly));
    }

    /*================================================================
     * 登録・更新
     *==============================================================*/

    public List<ValidationIssue> validate(Employee e) {
        var issues = new ArrayList<ValidationIssue>();

        if (e.employeeNo == null || e.employeeNo.isBlank())
            issues.add(new ValidationIssue(true, "社員番号", "社員番号を入力してください。"));

        if (e.lastName == null || e.lastName.isBlank() || e.firstName == null || e.firstName.isBlank())
            issues.add(new ValidationIssue(true, "氏名", "姓と名を入力してください。"));

        if (e.deptCode == null || e.deptCode.isBlank())
            issues.add(new ValidationIssue(true, "所属", "所属部門を選んでください。"));

        if (e.basicSalary.signum() < 0 || e.commuteAllowance.signum() < 0 || e.residentTax.signum() < 0)
            issues.add(new ValidationIssue(true, "金額", "金額にマイナスは指定できません。"));

        if (e.retireDate != null && e.hireDate != null && e.retireDate.isBefore(e.hireDate))
            issues.add(new ValidationIssue(true, "退職日", "退職日は入社日以降にしてください。"));

        if (Codes.EmpRetired.equals(e.status) && e.retireDate == null)
            issues.add(new ValidationIssue(true, "退職日", "退職の社員には退職日を入力してください。"));

        if (!Codes.EmpRetired.equals(e.status) && e.retireDate != null)
            issues.add(new ValidationIssue(false, "退職日", "退職日が入っていますが、在籍状況が退職になっていません。"));

        if (e.birthDate != null && e.birthDate.isAfter(LocalDate.now()))
            issues.add(new ValidationIssue(true, "生年月日", "生年月日が未来の日付になっています。"));

        if (e.isPayrollTarget() && e.basicSalary.signum() <= 0 && !Codes.EmpPart.equals(e.employmentType))
            issues.add(new ValidationIssue(false, "基本給", "基本給が 0 円です。給与計算では支給が発生しません。"));

        if (e.birthDate == null)
            issues.add(new ValidationIssue(false, "生年月日", "生年月日が未入力です。介護保険料の判定ができません。"));

        return issues;
    }

    public int save(User actor, Employee e) {
        requirePermission(actor);

        var errors = validate(e).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(String.join("\n", errors.stream().map(x -> "[" + x.target + "] " + x.message).toList()));

        return db.inTransaction(tx -> {
            var dup = Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.m_employee WHERE EmployeeNo = @No AND EmployeeId <> @Id;",
                    p("@No", e.employeeNo.strip()), p("@Id", e.employeeId));

            if (Conv.toInt(dup) > 0)
                throw new BusinessException("社員番号 " + e.employeeNo + " は既に使われています。");

            if (e.userId != null) {
                var dupUser = Database.scalar(tx,
                        "SELECT COUNT(*) FROM dbo.m_employee WHERE UserId = @U AND EmployeeId <> @Id;",
                        p("@U", e.userId), p("@Id", e.employeeId));

                if (Conv.toInt(dupUser) > 0)
                    throw new BusinessException("この利用者は既に別の社員に紐づいています。");
            }

            var ps = new ArrayList<>(Arrays.asList(
                    p("@No", e.employeeNo.strip()), p("@UserId", e.userId),
                    p("@LastName", e.lastName.strip()), p("@FirstName", e.firstName.strip()),
                    p("@LastKana", trim(e.lastNameKana)), p("@FirstKana", trim(e.firstNameKana)),
                    p("@Gender", trim(e.gender)), p("@Birth", e.birthDate),
                    p("@Dept", e.deptCode), p("@Position", trim(e.positionCode)),
                    p("@Type", e.employmentType), p("@Status", e.status),
                    p("@Hire", e.hireDate), p("@Retire", e.retireDate),
                    p("@Postal", trim(e.postalCode)), p("@Address", trim(e.address)), p("@Phone", trim(e.phone)),
                    p("@EmName", trim(e.emergencyName)), p("@EmPhone", trim(e.emergencyPhone)),
                    p("@Basic", e.basicSalary), p("@Commute", e.commuteAllowance),
                    p("@Dep", e.dependentCount), p("@Spouse", e.hasSpouse),
                    p("@Health", e.healthInsured), p("@Pension", e.pensionInsured),
                    p("@EmpIns", e.employmentInsured), p("@ResTax", e.residentTax),
                    p("@Remarks", trim(e.remarks)), p("@User", actor.userId)));

            if (e.employeeId == 0) {
                var id = Database.scalar(tx, """

                        INSERT INTO dbo.m_employee
                         (EmployeeNo, UserId, LastName, FirstName, LastNameKana, FirstNameKana, Gender, BirthDate,
                          DeptCode, PositionCode, EmploymentType, Status, HireDate, RetireDate,
                          PostalCode, Address, Phone, EmergencyName, EmergencyPhone,
                          BasicSalary, CommuteAllowance, DependentCount, HasSpouse,
                          HealthInsured, PensionInsured, EmploymentInsured, ResidentTax, Remarks,
                          CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.EmployeeId
                        VALUES
                         (@No, @UserId, @LastName, @FirstName, @LastKana, @FirstKana, @Gender, @Birth,
                          @Dept, @Position, @Type, @Status, @Hire, @Retire,
                          @Postal, @Address, @Phone, @EmName, @EmPhone,
                          @Basic, @Commute, @Dep, @Spouse,
                          @Health, @Pension, @EmpIns, @ResTax, @Remarks,
                          @User, @User);""", ps.toArray(Database.Param[]::new));

                e.employeeId = Conv.toInt(id);

                // 入社の記録を自動で残す
                addHistoryInternal(tx, actor, e.employeeId, e.hireDate, Codes.HrHire,
                        e.deptCode, e.positionCode, e.basicSalary, "入社");

                AuditService.log(tx, actor, "EMPLOYEE_CREATED", "EMPLOYEE",
                        Integer.toString(e.employeeId), e.employeeNo + " " + e.fullName());
            } else {
                record Cur(String dept, String position, BigDecimal basic, String status, byte[] rowVer) { }
                var cur = Database.queryFirst(tx, """

                        SELECT DeptCode, PositionCode, BasicSalary, Status, RowVer
                        FROM dbo.m_employee WITH (UPDLOCK) WHERE EmployeeId = @Id;""",
                        r -> new Cur(r.getString(0), r.isDBNull(1) ? null : r.getString(1),
                                r.getDecimal(2), r.getString(3), r.getBytes(4)),
                        p("@Id", e.employeeId));
                if (cur == null) throw new BusinessException("対象の社員が見つかりません。");

                if (e.rowVer != null && !Arrays.equals(cur.rowVer(), e.rowVer))
                    throw new BusinessException("他の利用者がこの社員を更新しました。画面を再表示してからやり直してください。");

                ps.add(p("@Id", e.employeeId));
                Database.execute(tx, """

                        UPDATE dbo.m_employee
                        SET EmployeeNo = @No, UserId = @UserId, LastName = @LastName, FirstName = @FirstName,
                            LastNameKana = @LastKana, FirstNameKana = @FirstKana, Gender = @Gender, BirthDate = @Birth,
                            DeptCode = @Dept, PositionCode = @Position, EmploymentType = @Type, Status = @Status,
                            HireDate = @Hire, RetireDate = @Retire,
                            PostalCode = @Postal, Address = @Address, Phone = @Phone,
                            EmergencyName = @EmName, EmergencyPhone = @EmPhone,
                            BasicSalary = @Basic, CommuteAllowance = @Commute, DependentCount = @Dep, HasSpouse = @Spouse,
                            HealthInsured = @Health, PensionInsured = @Pension, EmploymentInsured = @EmpIns,
                            ResidentTax = @ResTax, Remarks = @Remarks,
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE EmployeeId = @Id;""",
                        ps.toArray(Database.Param[]::new));

                // 所属・役職・基本給・在籍状況が変わったら履歴に残す
                recordChange(tx, actor, e, cur.dept(), cur.position(), cur.basic(), cur.status());

                AuditService.log(tx, actor, "EMPLOYEE_UPDATED", "EMPLOYEE",
                        Integer.toString(e.employeeId), e.employeeNo + " " + e.fullName());
            }

            saveFixedPays(tx, e);
            return e.employeeId;
        });
    }

    /** 更新前後を比べ、意味のある変更だけを履歴にする。 */
    private static void recordChange(DbTx tx, User actor, Employee e,
                                     String oldDept, String oldPosition, BigDecimal oldBasic, String oldStatus) {
        var today = LocalDate.now();

        if (!Objects.equals(e.status, oldStatus)) {
            String type;
            if (Codes.EmpRetired.equals(e.status)) type = Codes.HrRetire;
            else if (Codes.EmpLeave.equals(e.status)) type = Codes.HrLeave;
            else if (Codes.EmpLeave.equals(oldStatus)) type = Codes.HrReturn;
            else type = Codes.HrTransfer;

            var date = Codes.HrRetire.equals(type) && e.retireDate != null ? e.retireDate : today;
            addHistoryInternal(tx, actor, e.employeeId, date, type, e.deptCode, e.positionCode,
                    null, Codes.employeeStatusName(oldStatus) + " → " + Codes.employeeStatusName(e.status));
        }

        if (!equalsIgnoreCase(e.deptCode, oldDept)) {
            addHistoryInternal(tx, actor, e.employeeId, today, Codes.HrTransfer,
                    e.deptCode, e.positionCode, null, "所属の変更");
        }

        if (!equalsIgnoreCase(e.positionCode, oldPosition)) {
            // 役職手当の大小で昇格・降格を分ける
            var newAllow = e.positionAllowance;
            var oldAllow = oldPosition == null ? BigDecimal.ZERO : Conv.toDecimal(Database.scalar(tx,
                    "SELECT ISNULL(MAX(Allowance), 0) FROM dbo.m_position WHERE PositionCode = @P;",
                    p("@P", oldPosition)));

            addHistoryInternal(tx, actor, e.employeeId, today,
                    newAllow.compareTo(oldAllow) >= 0 ? Codes.HrPromote : Codes.HrDemote,
                    e.deptCode, e.positionCode, null, "役職の変更");
        }

        if (e.basicSalary.compareTo(oldBasic) != 0) {
            addHistoryInternal(tx, actor, e.employeeId, today, Codes.HrSalary,
                    null, null, e.basicSalary, "基本給 " + Fmt.n0(oldBasic) + " 円 → " + Fmt.n0(e.basicSalary) + " 円");
        }
    }

    private static void saveFixedPays(DbTx tx, Employee e) {
        Database.execute(tx,
                "DELETE FROM dbo.m_employee_pay WHERE EmployeeId = @Id;", p("@Id", e.employeeId));

        for (var x : e.fixedPays.stream().filter(x -> !(x.payItemCode == null || x.payItemCode.isBlank())).toList()) {
            Database.execute(tx, """

                    INSERT INTO dbo.m_employee_pay (EmployeeId, PayItemCode, Amount, ValidFrom, ValidTo, Remarks)
                    VALUES (@Id, @Code, @Amount, @From, @To, @Remarks);""",
                    p("@Id", e.employeeId), p("@Code", x.payItemCode), p("@Amount", x.amount),
                    p("@From", x.validFrom), p("@To", x.validTo), p("@Remarks", trim(x.remarks)));
        }
    }

    /** 人事異動を手で追加する (発令日をさかのぼって登録できる)。 */
    public int addHistory(User actor, EmployeeHistory h) {
        requirePermission(actor);

        if (h.employeeId == 0)
            throw new BusinessException("対象の社員を選んでください。");

        return db.inTransaction(tx -> {
            return addHistoryInternal(tx, actor, h.employeeId, h.eventDate, h.eventType,
                    h.deptCode, h.positionCode, h.basicSalary, h.description);
        });
    }

    private static int addHistoryInternal(DbTx tx, User actor,
                                          int employeeId, LocalDate date, String type, String dept, String position,
                                          BigDecimal basicSalary, String description) {
        var id = Database.scalar(tx, """

                INSERT INTO dbo.t_employee_history
                 (EmployeeId, EventDate, EventType, DeptCode, PositionCode, BasicSalary, Description, CreatedByUserId)
                OUTPUT INSERTED.HistoryId
                VALUES (@Id, @Date, @Type, @Dept, @Position, @Basic, @Desc, @User);""",
                p("@Id", employeeId), p("@Date", date), p("@Type", type),
                p("@Dept", trim(dept)), p("@Position", trim(position)), p("@Basic", basicSalary),
                p("@Desc", trim(description)), p("@User", actor.userId));

        return Conv.toInt(id);
    }

    public void deleteHistory(User actor, int historyId) {
        requirePermission(actor);
        db.execute("DELETE FROM dbo.t_employee_history WHERE HistoryId = @Id;", p("@Id", historyId));
    }

    /** 社員を削除する。給与計算や手配に使われていれば消さない。 */
    public void delete(User actor, int employeeId) {
        requirePermission(actor);

        db.inTransaction(tx -> {
            var used = Conv.toInt(Database.scalar(tx, """

                    SELECT (SELECT COUNT(*) FROM dbo.t_payroll_detail WHERE EmployeeId = @Id)
                         + (SELECT COUNT(*) FROM dbo.t_assignment WHERE EmployeeId = @Id)
                         + (SELECT COUNT(*) FROM dbo.t_withholding_slip WHERE EmployeeId = @Id);""",
                    p("@Id", employeeId)));

            if (used > 0)
                throw new BusinessException("給与計算・人員手配・源泉徴収票で使われているため削除できません。退職に変更してください。");

            var name = Database.scalar(tx,
                    "SELECT EmployeeNo FROM dbo.m_employee WHERE EmployeeId = @Id;", p("@Id", employeeId));

            Database.execute(tx, "DELETE FROM dbo.m_employee WHERE EmployeeId = @Id;", p("@Id", employeeId));

            AuditService.log(tx, actor, "EMPLOYEE_DELETED", "EMPLOYEE",
                    Integer.toString(employeeId), name == null ? "" : name.toString());
        });
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static boolean equalsIgnoreCase(String a, String b) {
        return a == null ? b == null : a.equalsIgnoreCase(b);
    }

    /** 個人情報を扱うため、部門長・経理・役員・管理者だけに開放する。 */
    public static void requirePermission(User actor) {
        if (canEdit(actor)) return;

        throw new BusinessException("社員情報の登録・変更は部門長・経理・役員・システム管理者だけが行えます。");
    }

    public static boolean canEdit(User actor) {
        var r = actor.roleCode;
        return Codes.RoleManager.equals(r) || Codes.RoleAccounting.equals(r)
                || Codes.RoleExecutive.equals(r) || Codes.RoleAdmin.equals(r);
    }
}
