package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.Employee;
import kikan.core.models.InsuranceGrade;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.PayItem;
import kikan.core.models.Payroll;
import kikan.core.models.PayrollDetail;
import kikan.core.models.PayrollLine;
import kikan.core.models.User;
import kikan.core.models.WithholdingSlip;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static kikan.core.data.Database.p;

/**
 * 給与計算。
 *
 *   年月ごとに 1 件の給与計算を作る
 *     → 在籍している社員を並べ、支給と控除を計算する
 *     → 勤務日数・時間外時間・その他控除は画面で直してから再計算する
 *     → 確定すると金額が固定され、給与仕訳が起票される
 *
 * 年が明けたら、その年の給与を集計して源泉徴収票を作る。
 *
 * 社会保険料と所得税の計算は {@link PayrollCalculator} に分けてあり、
 * 料率はシステム設定から読む。制度改定はコードではなく設定の変更で吸収する。
 */
public final class PayrollService {

    private final Database db;
    private final AuditService audit;
    private final EmployeeService employees;

    public PayrollService(Database db, AuditService audit, EmployeeService employees) {
        this.db = db;
        this.audit = audit;
        this.employees = employees;
    }

    /*================================================================
     * 料率・等級
     *==============================================================*/

    public PayrollRates loadRates() {
        var c = new MasterService(db, audit).loadConfig();

        var r = new PayrollRates();
        r.healthRate = dec(c, Codes.CfgPayHealthRate, new BigDecimal("9.98"));
        r.careRate = dec(c, Codes.CfgPayCareRate, new BigDecimal("1.59"));
        r.careAge = integer(c, Codes.CfgPayCareAge, 40);
        r.pensionRate = dec(c, Codes.CfgPayPensionRate, new BigDecimal("18.30"));
        r.employmentRate = dec(c, Codes.CfgPayEmpInsRate, new BigDecimal("0.55"));
        r.overtimeRate = dec(c, Codes.CfgPayOvertimeRate, new BigDecimal("125"));
        r.monthlyHours = dec(c, Codes.CfgPayMonthlyHours, new BigDecimal("160"));
        r.basicDeduction = dec(c, Codes.CfgPayBasicDeduction, new BigDecimal("480000"));
        r.dependentDeduction = dec(c, Codes.CfgPayDependentDed, new BigDecimal("380000"));
        return r;
    }

    private static BigDecimal dec(Map<String, String> c, String key, BigDecimal fallback) {
        var v = c.get(key);
        if (v == null) return fallback;
        try {
            return new BigDecimal(v.strip().replace(",", ""));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static int integer(Map<String, String> c, String key, int fallback) {
        var v = c.get(key);
        if (v == null) return fallback;
        try {
            return Integer.parseInt(v.strip());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    public List<InsuranceGrade> listGrades() {
        return db.query("""

                SELECT GradeNo, PensionGradeNo, StandardAmount, LowerAmount, UpperAmount
                FROM dbo.m_insurance_grade ORDER BY GradeNo;""",
                r -> {
                    var g = new InsuranceGrade();
                    g.gradeNo = r.getInt("GradeNo");
                    g.pensionGradeNo = r.getIntOrNull("PensionGradeNo");
                    g.standardAmount = r.getDecimal("StandardAmount");
                    g.lowerAmount = r.getDecimal("LowerAmount");
                    g.upperAmount = r.getDecimalOrNull("UpperAmount");
                    return g;
                });
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String Select = """

            SELECT p.PayrollId, p.PeriodYm, p.PayDate, p.Title, p.Status,
                   p.TotalEarning, p.TotalDeduction, p.TotalNet, p.EmployeeCount,
                   p.JournalId, j.JournalNo, p.FixedAt, p.FixedByUserId, p.Remarks,
                   p.CreatedAt, p.UpdatedAt, p.RowVer
            FROM dbo.t_payroll p
            LEFT JOIN dbo.t_journal j ON j.JournalId = p.JournalId""";

    private static Payroll map(Row r) throws SQLException {
        var p = new Payroll();
        p.payrollId = r.getInt("PayrollId");
        p.periodYm = r.getString("PeriodYm");
        p.payDate = r.getDate("PayDate");
        p.title = r.getString("Title");
        p.status = r.getString("Status");
        p.totalEarning = r.getDecimal("TotalEarning");
        p.totalDeduction = r.getDecimal("TotalDeduction");
        p.totalNet = r.getDecimal("TotalNet");
        p.employeeCount = r.getInt("EmployeeCount");
        p.journalId = r.getIntOrNull("JournalId");
        p.journalNo = r.getStringOrNull("JournalNo");
        p.fixedAt = r.getDateTimeOrNull("FixedAt");
        p.fixedByUserId = r.getIntOrNull("FixedByUserId");
        p.remarks = r.getStringOrNull("Remarks");
        p.createdAt = r.getDateTime("CreatedAt");
        p.updatedAt = r.getDateTime("UpdatedAt");
        p.rowVer = r.getBytes("RowVer");
        return p;
    }

    public List<Payroll> listPayrolls() {
        return listPayrolls(null);
    }

    public List<Payroll> listPayrolls(Integer year) {
        return db.query(Select + """

                WHERE (@Year IS NULL OR LEFT(p.PeriodYm, 4) = @Year)
                ORDER BY p.PeriodYm DESC;""",
                PayrollService::map, p("@Year", year == null ? null : year.toString()));
    }

    public Payroll get(int payrollId) {
        return get(payrollId, true);
    }

    public Payroll get(int payrollId, boolean withDetails) {
        var p = db.queryFirst(Select + " WHERE p.PayrollId = @Id;", PayrollService::map, p("@Id", payrollId));
        if (p == null) return null;

        if (withDetails) {
            p.details = listDetails(payrollId);
            var lines = listLines(payrollId);
            for (var d : p.details)
                d.lines = new ArrayList<>(lines.stream().filter(l -> l.payrollDetailId == d.payrollDetailId).toList());
        }
        return p;
    }

    private static PayrollDetail mapDetail(Row r) throws SQLException {
        var d = new PayrollDetail();
        d.payrollDetailId = r.getInt("PayrollDetailId");
        d.payrollId = r.getInt("PayrollId");
        d.employeeId = r.getInt("EmployeeId");
        d.employeeNo = r.getStringOrNull("EmployeeNo");
        d.employeeName = r.getStringOrNull("EmployeeName");
        d.deptCode = r.getStringOrNull("DeptCode");
        d.deptName = r.getStringOrNull("DeptName");
        d.workDays = r.getDecimal("WorkDays");
        d.overtimeHours = r.getDecimal("OvertimeHours");
        d.totalEarning = r.getDecimal("TotalEarning");
        d.taxableEarning = r.getDecimal("TaxableEarning");
        d.insuranceBase = r.getDecimal("InsuranceBase");
        d.healthInsurance = r.getDecimal("HealthInsurance");
        d.pensionInsurance = r.getDecimal("PensionInsurance");
        d.employmentInsurance = r.getDecimal("EmploymentInsurance");
        d.incomeTax = r.getDecimal("IncomeTax");
        d.residentTax = r.getDecimal("ResidentTax");
        d.totalDeduction = r.getDecimal("TotalDeduction");
        d.netPay = r.getDecimal("NetPay");
        d.remarks = r.getStringOrNull("Remarks");
        return d;
    }

    private static PayrollLine mapLine(Row r) throws SQLException {
        var l = new PayrollLine();
        l.payrollLineId = r.getInt("PayrollLineId");
        l.payrollDetailId = r.getInt("PayrollDetailId");
        l.payItemCode = r.getString("PayItemCode");
        l.payItemName = r.getStringOrNull("PayItemName");
        l.itemType = r.getStringOrNull("ItemType");
        l.displayOrder = r.getInt("DisplayOrder");
        l.amount = r.getDecimal("Amount");
        return l;
    }

    public List<PayrollDetail> listDetails(int payrollId) {
        return new ArrayList<>(db.query("""

                SELECT d.PayrollDetailId, d.PayrollId, d.EmployeeId, e.EmployeeNo,
                       e.LastName + N' ' + e.FirstName AS EmployeeName, e.DeptCode, dp.DeptName,
                       d.WorkDays, d.OvertimeHours, d.TotalEarning, d.TaxableEarning, d.InsuranceBase,
                       d.HealthInsurance, d.PensionInsurance, d.EmploymentInsurance,
                       d.IncomeTax, d.ResidentTax, d.TotalDeduction, d.NetPay, d.Remarks
                FROM dbo.t_payroll_detail d
                INNER JOIN dbo.m_employee e ON e.EmployeeId = d.EmployeeId
                INNER JOIN dbo.m_department dp ON dp.DeptCode = e.DeptCode
                WHERE d.PayrollId = @Id
                ORDER BY e.EmployeeNo;""",
                PayrollService::mapDetail, p("@Id", payrollId)));
    }

    private List<PayrollLine> listLines(int payrollId) {
        return db.query("""

                SELECT l.PayrollLineId, l.PayrollDetailId, l.PayItemCode, i.PayItemName, i.ItemType, i.DisplayOrder, l.Amount
                FROM dbo.t_payroll_line l
                INNER JOIN dbo.t_payroll_detail d ON d.PayrollDetailId = l.PayrollDetailId
                INNER JOIN dbo.m_pay_item i ON i.PayItemCode = l.PayItemCode
                WHERE d.PayrollId = @Id
                ORDER BY i.DisplayOrder, l.PayItemCode;""",
                PayrollService::mapLine, p("@Id", payrollId));
    }

    /** 1 人分の給与明細 (給与明細書の印刷に使う)。 */
    public PayrollDetail getDetail(int payrollDetailId) {
        var d = db.queryFirst("""

                SELECT d.PayrollDetailId, d.PayrollId, d.EmployeeId, e.EmployeeNo,
                       e.LastName + N' ' + e.FirstName AS EmployeeName, e.DeptCode, dp.DeptName,
                       d.WorkDays, d.OvertimeHours, d.TotalEarning, d.TaxableEarning, d.InsuranceBase,
                       d.HealthInsurance, d.PensionInsurance, d.EmploymentInsurance,
                       d.IncomeTax, d.ResidentTax, d.TotalDeduction, d.NetPay, d.Remarks
                FROM dbo.t_payroll_detail d
                INNER JOIN dbo.m_employee e ON e.EmployeeId = d.EmployeeId
                INNER JOIN dbo.m_department dp ON dp.DeptCode = e.DeptCode
                WHERE d.PayrollDetailId = @Id;""",
                PayrollService::mapDetail, p("@Id", payrollDetailId));

        if (d == null) return null;

        d.lines = new ArrayList<>(db.query("""

                SELECT l.PayrollLineId, l.PayrollDetailId, l.PayItemCode, i.PayItemName, i.ItemType, i.DisplayOrder, l.Amount
                FROM dbo.t_payroll_line l
                INNER JOIN dbo.m_pay_item i ON i.PayItemCode = l.PayItemCode
                WHERE l.PayrollDetailId = @Id
                ORDER BY i.DisplayOrder, l.PayItemCode;""",
                PayrollService::mapLine, p("@Id", payrollDetailId)));

        return d;
    }

    /*================================================================
     * 給与計算
     *==============================================================*/

    public int create(User actor, String periodYm, LocalDate payDate) {
        return create(actor, periodYm, payDate, null);
    }

    /** 年月を指定して給与計算を作る。同じ年月は 1 件しか作れない。 */
    public int create(User actor, String periodYm, LocalDate payDate, String title) {
        requirePermission(actor);

        if (periodYm == null || periodYm.length() != 6 || !isInt(periodYm))
            throw new BusinessException("対象年月は yyyyMM の形式で指定してください。");

        return db.inTransaction(tx -> {
            var dup = Conv.toInt(Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_payroll WHERE PeriodYm = @Ym;", p("@Ym", periodYm)));

            if (dup > 0)
                throw new BusinessException(periodYm.substring(0, 4) + "年" + Integer.parseInt(periodYm.substring(4)) + "月分は既に作成されています。");

            var name = title;
            if (name == null || name.isBlank())
                name = periodYm.substring(0, 4) + "年" + Integer.parseInt(periodYm.substring(4)) + "月分 給与";

            var id = Database.scalar(tx, """

                    INSERT INTO dbo.t_payroll (PeriodYm, PayDate, Title, Status, CreatedByUserId, UpdatedByUserId)
                    OUTPUT INSERTED.PayrollId
                    VALUES (@Ym, @Date, @Title, @Status, @User, @User);""",
                    p("@Ym", periodYm), p("@Date", payDate), p("@Title", name),
                    p("@Status", Codes.PayrollDraft), p("@User", actor.userId));

            var payrollId = Conv.toInt(id);
            AuditService.log(tx, actor, "PAYROLL_CREATED", "PAYROLL", Integer.toString(payrollId), name);
            return payrollId;
        });
    }

    /** 勤務日数・時間外時間・その他控除を保存する。金額は再計算で反映する。 */
    public void saveInput(User actor, int payrollId, int employeeId,
                          BigDecimal workDays, BigDecimal overtimeHours, BigDecimal otherDeduction, String remarks) {
        requirePermission(actor);

        if (workDays.signum() < 0 || overtimeHours.signum() < 0 || otherDeduction.signum() < 0)
            throw new BusinessException("勤務日数・時間外時間・その他控除にマイナスは指定できません。");

        db.inTransaction(tx -> {
            requireDraft(tx, payrollId);

            var detailId = Database.scalar(tx, """

                    SELECT PayrollDetailId FROM dbo.t_payroll_detail
                    WHERE PayrollId = @P AND EmployeeId = @E;""", p("@P", payrollId), p("@E", employeeId));

            if (detailId == null)
                throw new BusinessException("この社員は給与計算の対象に含まれていません。先に計算を実行してください。");

            Database.execute(tx, """

                    UPDATE dbo.t_payroll_detail
                    SET WorkDays = @Days, OvertimeHours = @Hours, Remarks = @Remarks
                    WHERE PayrollDetailId = @Id;""",
                    p("@Id", detailId), p("@Days", workDays), p("@Hours", overtimeHours),
                    p("@Remarks", remarks == null || remarks.isBlank() ? null : remarks.strip()));

            Database.execute(tx,
                    "DELETE FROM dbo.t_payroll_line WHERE PayrollDetailId = @Id AND PayItemCode = @Code;",
                    p("@Id", detailId), p("@Code", "OTHERDED"));

            if (otherDeduction.signum() > 0) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_payroll_line (PayrollDetailId, PayItemCode, Amount)
                        VALUES (@Id, @Code, @Amount);""",
                        p("@Id", detailId), p("@Code", "OTHERDED"), p("@Amount", otherDeduction));
            }
        });
    }

    private record Input(int employeeId, BigDecimal workDays, BigDecimal hours, String remarks, BigDecimal otherDed) { }

    /**
     * 給与を計算する。在籍している社員を対象にし、
     * 画面で入力済みの勤務日数・時間外時間・その他控除は引き継ぐ。
     */
    public Payroll calculate(User actor, int payrollId) {
        requirePermission(actor);

        var rates = loadRates();
        var grades = listGrades();
        var items = new TreeMap<String, PayItem>(String.CASE_INSENSITIVE_ORDER);
        for (var i : employees.listPayItems()) {
            if (items.containsKey(i.payItemCode)) throw new IllegalArgumentException("同じキーの項目が既に追加されています: " + i.payItemCode);
            items.put(i.payItemCode, i);
        }
        var targets = employees.listPayrollTargets();

        db.inTransaction(tx -> {
            var payroll = requireDraft(tx, payrollId);

            // 画面で入力した値を残しておく
            var inputs = new LinkedHashMap<Integer, Input>();
            for (var x : Database.query(tx, """

                    SELECT d.EmployeeId, d.WorkDays, d.OvertimeHours, d.Remarks,
                           ISNULL((SELECT SUM(Amount) FROM dbo.t_payroll_line l
                                   WHERE l.PayrollDetailId = d.PayrollDetailId AND l.PayItemCode = N'OTHERDED'), 0) AS OtherDed
                    FROM dbo.t_payroll_detail d WHERE d.PayrollId = @Id;""",
                    r -> new Input(r.getInt(0), r.getDecimal(1), r.getDecimal(2),
                            r.isDBNull(3) ? null : r.getString(3), r.getDecimal(4)),
                    p("@Id", payrollId))) {
                inputs.put(x.employeeId(), x);
            }

            Database.execute(tx, "DELETE FROM dbo.t_payroll_detail WHERE PayrollId = @Id;",
                    p("@Id", payrollId));

            BigDecimal totalEarning = BigDecimal.ZERO, totalDeduction = BigDecimal.ZERO, totalNet = BigDecimal.ZERO;

            for (var e : targets) {
                var input = inputs.get(e.employeeId);

                var result = compute(e, rates, grades, items, payroll.payDate,
                        input != null ? input.hours() : BigDecimal.ZERO,
                        input != null ? input.otherDed() : BigDecimal.ZERO);

                var detailId = Conv.toInt(Database.scalar(tx, """

                        INSERT INTO dbo.t_payroll_detail
                         (PayrollId, EmployeeId, WorkDays, OvertimeHours, TotalEarning, TaxableEarning, InsuranceBase,
                          HealthInsurance, PensionInsurance, EmploymentInsurance, IncomeTax, ResidentTax,
                          TotalDeduction, NetPay, Remarks)
                        OUTPUT INSERTED.PayrollDetailId
                        VALUES (@P, @E, @Days, @Hours, @Earn, @Taxable, @Base,
                                @Health, @Pension, @EmpIns, @Tax, @ResTax, @Ded, @Net, @Remarks);""",
                        p("@P", payrollId), p("@E", e.employeeId),
                        p("@Days", input != null ? input.workDays() : BigDecimal.ZERO),
                        p("@Hours", input != null ? input.hours() : BigDecimal.ZERO),
                        p("@Earn", result.totalEarning), p("@Taxable", result.taxableEarning),
                        p("@Base", result.insuranceBase), p("@Health", result.healthInsurance),
                        p("@Pension", result.pensionInsurance), p("@EmpIns", result.employmentInsurance),
                        p("@Tax", result.incomeTax), p("@ResTax", result.residentTax),
                        p("@Ded", result.totalDeduction), p("@Net", result.netPay),
                        p("@Remarks", input != null ? input.remarks() : null)));

                for (var line : result.lines.stream().filter(l -> l.amount.signum() != 0).toList()) {
                    Database.execute(tx, """

                            INSERT INTO dbo.t_payroll_line (PayrollDetailId, PayItemCode, Amount)
                            VALUES (@Id, @Code, @Amount);""",
                            p("@Id", detailId), p("@Code", line.payItemCode), p("@Amount", line.amount));
                }

                totalEarning = totalEarning.add(result.totalEarning);
                totalDeduction = totalDeduction.add(result.totalDeduction);
                totalNet = totalNet.add(result.netPay);
            }

            Database.execute(tx, """

                    UPDATE dbo.t_payroll
                    SET TotalEarning = @Earn, TotalDeduction = @Ded, TotalNet = @Net, EmployeeCount = @Count,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE PayrollId = @Id;""",
                    p("@Id", payrollId), p("@Earn", totalEarning), p("@Ded", totalDeduction),
                    p("@Net", totalNet), p("@Count", targets.size()), p("@User", actor.userId));

            AuditService.log(tx, actor, "PAYROLL_CALCULATED", "PAYROLL", Integer.toString(payrollId),
                    targets.size() + "名 支給計 " + Fmt.n0(totalEarning) + "円");
        });

        return get(payrollId);
    }

    /** 社員 1 人分の計算。データベースに触れないので、単体でも確かめられる。 */
    public static PayrollDetail compute(Employee e, PayrollRates rates,
                                        List<InsuranceGrade> grades, Map<String, PayItem> items,
                                        LocalDate payDate, BigDecimal overtimeHours, BigDecimal otherDeduction) {
        var d = new PayrollDetail();
        d.employeeId = e.employeeId;
        d.overtimeHours = overtimeHours;

        /*--- 支給 ---*/
        add(d, items, Codes.ItemBasic, e.basicSalary);
        add(d, items, Codes.ItemPosition, e.positionAllowance);

        for (var x : e.fixedPays.stream().filter(x -> x.isValidOn(payDate)).toList()) {
            // 基本給・役職手当・通勤手当は社員マスタから求めるため、二重に足さない
            if (Codes.ItemBasic.equals(x.payItemCode) || Codes.ItemPosition.equals(x.payItemCode)
                    || Codes.ItemCommute.equals(x.payItemCode)) continue;
            add(d, items, x.payItemCode, x.amount);
        }

        // 時間外手当。管理監督者には付けない
        if (!e.isManagerPosition && overtimeHours.signum() > 0) {
            var otBase = Dec.sum(d.lines.stream()
                    .filter(l -> Codes.PayEarning.equals(l.itemType)
                            && items.get(l.payItemCode) != null && items.get(l.payItemCode).isOvertimeBase)
                    .toList(), l -> l.amount);

            add(d, items, Codes.ItemOvertime, PayrollCalculator.overtime(otBase, overtimeHours, rates));
        }

        add(d, items, Codes.ItemCommute, e.commuteAllowance);

        d.totalEarning = Dec.sum(d.lines.stream().filter(l -> Codes.PayEarning.equals(l.itemType)).toList(), l -> l.amount);

        d.taxableEarning = Dec.sum(d.lines.stream()
                .filter(l -> Codes.PayEarning.equals(l.itemType)
                        && (items.get(l.payItemCode) == null || items.get(l.payItemCode).isTaxable))
                .toList(), l -> l.amount);

        /*--- 社会保険 ---*/
        var insuranceMonthly = Dec.sum(d.lines.stream()
                .filter(l -> Codes.PayEarning.equals(l.itemType)
                        && (items.get(l.payItemCode) == null || items.get(l.payItemCode).isInsuranceBase))
                .toList(), l -> l.amount);

        d.insuranceBase = PayrollCalculator.standardAmount(grades, insuranceMonthly);

        if (e.healthInsured)
            d.healthInsurance = PayrollCalculator.healthInsurance(d.insuranceBase, rates, e.ageAt(payDate));

        if (e.pensionInsured) {
            var pensionBase = PayrollCalculator.pensionStandardAmount(grades, insuranceMonthly);
            d.pensionInsurance = PayrollCalculator.pensionInsurance(pensionBase, rates);
        }

        if (e.employmentInsured)
            d.employmentInsurance = PayrollCalculator.employmentInsurance(d.totalEarning, rates);

        /*--- 税 ---*/
        d.incomeTax = PayrollCalculator.monthlyIncomeTax(
                d.taxableEarning, d.socialInsurance(), e.dependentTotal(), rates);

        d.residentTax = e.residentTax;

        add(d, items, Codes.ItemHealth, d.healthInsurance);
        add(d, items, Codes.ItemPension, d.pensionInsurance);
        add(d, items, Codes.ItemEmpIns, d.employmentInsurance);
        add(d, items, Codes.ItemIncomeTax, d.incomeTax);
        add(d, items, Codes.ItemResTax, d.residentTax);
        add(d, items, "OTHERDED", otherDeduction);

        d.totalDeduction = Dec.sum(d.lines.stream().filter(l -> Codes.PayDeduction.equals(l.itemType)).toList(), l -> l.amount);
        d.netPay = d.totalEarning.subtract(d.totalDeduction);
        return d;
    }

    /** Compute の中の Add (C# のローカル関数)。 */
    private static void add(PayrollDetail d, Map<String, PayItem> items, String code, BigDecimal amount) {
        if (amount.signum() == 0) return;
        var item = items.get(code);
        var line = new PayrollLine();
        line.payItemCode = code;
        line.payItemName = item != null ? item.payItemName : code;
        line.itemType = item != null ? item.itemType : Codes.PayEarning;
        line.displayOrder = item != null ? item.displayOrder : 100;
        line.amount = amount;
        d.lines.add(line);
    }

    /*================================================================
     * 確定・仕訳
     *==============================================================*/

    public int fix(User actor, int payrollId) {
        return fix(actor, payrollId, true);
    }

    private record FixRow(String type, String dept, BigDecimal earning, BigDecimal health, BigDecimal pension,
                          BigDecimal empIns, BigDecimal tax, BigDecimal resTax, BigDecimal deduction, BigDecimal net) { }

    /**
     * 給与を確定し、給与仕訳を起票する。
     *
     *   借 給料手当 / 役員報酬   総支給額
     *   借 法定福利費            会社負担の社会保険料
     *   貸 預り金                本人負担の社会保険料 + 源泉所得税 + 住民税 + 会社負担分
     *   貸 未払金                差引支給額
     */
    public int fix(User actor, int payrollId, boolean postJournal) {
        requirePermission(actor);

        var master = new MasterService(db, audit);
        var salaryAcc = master.getConfig(Codes.CfgAccSalary, "6120");
        var officerAcc = master.getConfig(Codes.CfgAccOfficerSalary, "6110");
        var welfareAcc = master.getConfig(Codes.CfgAccLegalWelfare, "6130");
        var depositAcc = master.getConfig(Codes.CfgAccDeposit, "2140");
        var payableAcc = master.getConfig(Codes.CfgAccPayableOther, "2120");

        return db.inTransaction(tx -> {
            var payroll = requireDraft(tx, payrollId);

            var rows = Database.query(tx, """

                    SELECT e.EmploymentType, e.DeptCode, d.TotalEarning, d.HealthInsurance, d.PensionInsurance,
                           d.EmploymentInsurance, d.IncomeTax, d.ResidentTax, d.TotalDeduction, d.NetPay
                    FROM dbo.t_payroll_detail d
                    INNER JOIN dbo.m_employee e ON e.EmployeeId = d.EmployeeId
                    WHERE d.PayrollId = @Id;""",
                    r -> new FixRow(r.getString(0), r.getString(1), r.getDecimal(2), r.getDecimal(3), r.getDecimal(4),
                            r.getDecimal(5), r.getDecimal(6), r.getDecimal(7), r.getDecimal(8), r.getDecimal(9)),
                    p("@Id", payrollId));

            if (rows.isEmpty())
                throw new BusinessException("計算されていません。先に計算を実行してください。");

            var officerPay = Dec.sum(rows.stream().filter(x -> Codes.EmpOfficer.equals(x.type())).toList(), FixRow::earning);
            var staffPay = Dec.sum(rows.stream().filter(x -> !Codes.EmpOfficer.equals(x.type())).toList(), FixRow::earning);

            // 健康保険・厚生年金は労使折半なので、会社負担は本人負担と同額とみなす
            var companyShare = Dec.sum(rows, x -> x.health().add(x.pension()));
            // C# 版の不具合を修正: C# 版は健保・厚年・雇用・所得税・住民税だけを預り金にしていたため、
            // その他控除 (OTHERDED) があると「差引支給額 = 総支給額 − 控除合計」との差だけ貸借が合わず、確定できなかった。
            // 控除合計 (その他控除を含む) をすべて預り金に計上する。
            var withheld = Dec.sum(rows, FixRow::deduction);
            var net = Dec.sum(rows, FixRow::net);

            var journal = new Journal();
            journal.journalDate = payroll.payDate;
            journal.journalType = Codes.JnlNormal;
            journal.description = payroll.title + " 給与計上";
            journal.status = Codes.JnlDraft;

            var no = 1;
            if (staffPay.signum() > 0)
                journal.lines.add(line(no++, Codes.Debit, salaryAcc, staffPay, "給与"));

            if (officerPay.signum() > 0)
                journal.lines.add(line(no++, Codes.Debit, officerAcc, officerPay, "役員報酬"));

            if (companyShare.signum() > 0)
                journal.lines.add(line(no++, Codes.Debit, welfareAcc, companyShare, "社会保険料 会社負担分"));

            if (withheld.add(companyShare).signum() > 0)
                journal.lines.add(line(no++, Codes.Credit, depositAcc, withheld.add(companyShare),
                        "社会保険料・源泉所得税・住民税の預り"));

            if (net.signum() > 0)
                journal.lines.add(line(no, Codes.Credit, payableAcc, net, "差引支給額"));

            journal.recalculate();

            var journalId = JournalService.createInternal(tx, actor, journal);
            if (postJournal) JournalService.postInternal(tx, actor, journalId);

            Database.execute(tx, """

                    UPDATE dbo.t_payroll
                    SET Status = @Status, JournalId = @JournalId, FixedAt = SYSDATETIME(), FixedByUserId = @User,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE PayrollId = @Id;""",
                    p("@Id", payrollId), p("@Status", Codes.PayrollFixed),
                    p("@JournalId", journalId), p("@User", actor.userId));

            AuditService.log(tx, actor, "PAYROLL_FIXED", "PAYROLL", Integer.toString(payrollId),
                    payroll.title + " 差引支給額 " + Fmt.n0(net) + "円");

            return journalId;
        });
    }

    private static JournalLine line(int no, char drCr, String account, BigDecimal amount, String description) {
        var l = new JournalLine();
        l.lineNo = no;
        l.drCr = drCr;
        l.accountCode = account;
        l.deptCode = Codes.DeptCommon;
        l.amount = amount;
        l.description = description;
        return l;
    }

    /** 計算中の給与を削除する。確定済みは消せない。 */
    public void delete(User actor, int payrollId) {
        requirePermission(actor);

        db.inTransaction(tx -> {
            var p = requireDraft(tx, payrollId);

            Database.execute(tx, "DELETE FROM dbo.t_payroll WHERE PayrollId = @Id;", p("@Id", payrollId));
            AuditService.log(tx, actor, "PAYROLL_DELETED", "PAYROLL", Integer.toString(payrollId), p.title);
        });
    }

    /*================================================================
     * 源泉徴収票
     *==============================================================*/

    private record SlipSum(int employeeId, int dependents, boolean spouse, BigDecimal payment, BigDecimal social, BigDecimal tax) { }

    /**
     * 指定した年に確定した給与を集計し、社員ごとの源泉徴収票を作る。
     * 既にある年の分は作り直す (確定済みのものは残す)。
     */
    public int createWithholdingSlips(User actor, int year) {
        requirePermission(actor);

        var rates = loadRates();

        return db.inTransaction(tx -> {
            var sums = Database.query(tx, """

                    SELECT d.EmployeeId, e.DependentCount, e.HasSpouse,
                           SUM(d.TaxableEarning) AS Payment,
                           SUM(d.HealthInsurance + d.PensionInsurance + d.EmploymentInsurance) AS Social,
                           SUM(d.IncomeTax) AS Tax
                    FROM dbo.t_payroll_detail d
                    INNER JOIN dbo.t_payroll p ON p.PayrollId = d.PayrollId
                    INNER JOIN dbo.m_employee e ON e.EmployeeId = d.EmployeeId
                    WHERE LEFT(p.PeriodYm, 4) = @Year AND p.Status = @Fixed
                    GROUP BY d.EmployeeId, e.DependentCount, e.HasSpouse;""",
                    r -> new SlipSum(r.getInt(0), r.getInt(1), r.getBoolean(2),
                            r.getDecimal(3), r.getDecimal(4), r.getDecimal(5)),
                    p("@Year", Integer.toString(year)), p("@Fixed", Codes.PayrollFixed));

            if (sums.isEmpty())
                throw new BusinessException(year + "年に確定した給与がありません。");

            Database.execute(tx,
                    "DELETE FROM dbo.t_withholding_slip WHERE TargetYear = @Y AND Status = @Draft;",
                    p("@Y", year), p("@Draft", Codes.SlipDraft));

            var created = 0;
            for (var s : sums) {
                var exists = Conv.toInt(Database.scalar(tx,
                        "SELECT COUNT(*) FROM dbo.t_withholding_slip WHERE TargetYear = @Y AND EmployeeId = @E;",
                        p("@Y", year), p("@E", s.employeeId())));

                if (exists > 0) continue;   // 確定済みは作り直さない

                var dependents = s.dependents() + (s.spouse() ? 1 : 0);
                var empDeduction = PayrollCalculator.employmentIncomeDeduction(s.payment());
                var afterDeduction = Dec.max(BigDecimal.ZERO, s.payment().subtract(empDeduction));
                var deductionTotal = s.social().add(rates.basicDeduction)
                        .add(BigDecimal.valueOf(dependents).multiply(rates.dependentDeduction));

                Database.execute(tx, """

                        INSERT INTO dbo.t_withholding_slip
                         (TargetYear, EmployeeId, PaymentAmount, EmploymentDeduction, IncomeAfterDeduction,
                          SocialInsurance, DeductionTotal, WithholdingTax, DependentCount, HasSpouse, Status, CreatedByUserId)
                        VALUES (@Y, @E, @Payment, @EmpDed, @After, @Social, @DedTotal, @Tax, @Dep, @Spouse, @Status, @User);""",
                        p("@Y", year), p("@E", s.employeeId()), p("@Payment", s.payment()),
                        p("@EmpDed", empDeduction), p("@After", afterDeduction),
                        p("@Social", s.social()), p("@DedTotal", deductionTotal), p("@Tax", s.tax()),
                        p("@Dep", s.dependents()), p("@Spouse", s.spouse()),
                        p("@Status", Codes.SlipDraft), p("@User", actor.userId));

                created++;
            }

            AuditService.log(tx, actor, "WITHHOLDING_CREATED", "WITHHOLDING",
                    Integer.toString(year), created + "名分を作成");

            return created;
        });
    }

    public List<WithholdingSlip> listSlips(int year) {
        return db.query("""

                SELECT s.SlipId, s.TargetYear, s.EmployeeId, e.EmployeeNo,
                       e.LastName + N' ' + e.FirstName AS EmployeeName,
                       ISNULL(e.LastNameKana, N'') + N' ' + ISNULL(e.FirstNameKana, N'') AS EmployeeKana,
                       e.Address, p.PositionName,
                       s.PaymentAmount, s.EmploymentDeduction, s.IncomeAfterDeduction, s.SocialInsurance,
                       s.DeductionTotal, s.WithholdingTax, s.DependentCount, s.HasSpouse, s.Status, s.Remarks, s.CreatedAt
                FROM dbo.t_withholding_slip s
                INNER JOIN dbo.m_employee e ON e.EmployeeId = s.EmployeeId
                LEFT JOIN dbo.m_position p ON p.PositionCode = e.PositionCode
                WHERE s.TargetYear = @Year
                ORDER BY e.EmployeeNo;""",
                r -> {
                    var s = new WithholdingSlip();
                    s.slipId = r.getInt("SlipId");
                    s.targetYear = r.getInt("TargetYear");
                    s.employeeId = r.getInt("EmployeeId");
                    s.employeeNo = r.getStringOrNull("EmployeeNo");
                    s.employeeName = r.getStringOrNull("EmployeeName");
                    s.employeeKana = r.getStringOrNull("EmployeeKana");
                    s.address = r.getStringOrNull("Address");
                    s.positionName = r.getStringOrNull("PositionName");
                    s.paymentAmount = r.getDecimal("PaymentAmount");
                    s.employmentDeduction = r.getDecimal("EmploymentDeduction");
                    s.incomeAfterDeduction = r.getDecimal("IncomeAfterDeduction");
                    s.socialInsurance = r.getDecimal("SocialInsurance");
                    s.deductionTotal = r.getDecimal("DeductionTotal");
                    s.withholdingTax = r.getDecimal("WithholdingTax");
                    s.dependentCount = r.getInt("DependentCount");
                    s.hasSpouse = r.getBool("HasSpouse");
                    s.status = r.getString("Status");
                    s.remarks = r.getStringOrNull("Remarks");
                    s.createdAt = r.getDateTime("CreatedAt");
                    return s;
                }, p("@Year", year));
    }

    /** 源泉徴収票を確定する。以後は作り直しの対象から外れる。 */
    public void fixSlip(User actor, int slipId) {
        requirePermission(actor);

        db.inTransaction(tx -> {
            Database.execute(tx,
                    "UPDATE dbo.t_withholding_slip SET Status = @Status WHERE SlipId = @Id;",
                    p("@Id", slipId), p("@Status", Codes.SlipFixed));

            AuditService.log(tx, actor, "WITHHOLDING_FIXED", "WITHHOLDING", Integer.toString(slipId), "");
        });
    }

    /*================================================================
     * 共通
     *==============================================================*/

    private static Payroll requireDraft(DbTx tx, int payrollId) {
        var p = Database.queryFirst(tx, """

                SELECT PayrollId, PeriodYm, PayDate, Title, Status
                FROM dbo.t_payroll WITH (UPDLOCK) WHERE PayrollId = @Id;""",
                r -> {
                    var x = new Payroll();
                    x.payrollId = r.getInt(0);
                    x.periodYm = r.getString(1);
                    x.payDate = r.getDate(2);
                    x.title = r.getString(3);
                    x.status = r.getString(4);
                    return x;
                }, p("@Id", payrollId));
        if (p == null) throw new BusinessException("対象の給与計算が見つかりません。");

        if (p.isFixed())
            throw new BusinessException("確定済みの給与は変更できません。");

        return p;
    }

    private static boolean isInt(String s) {
        try {
            Integer.parseInt(s.strip());
            return true;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    /** 給与は経理・役員・システム管理者だけが扱える。 */
    public static void requirePermission(User actor) {
        if (canEdit(actor)) return;

        throw new BusinessException("給与の計算・確定は経理・役員・システム管理者だけが行えます。");
    }

    public static boolean canEdit(User actor) {
        var r = actor.roleCode;
        return Codes.RoleAccounting.equals(r) || Codes.RoleExecutive.equals(r) || Codes.RoleAdmin.equals(r);
    }
}
