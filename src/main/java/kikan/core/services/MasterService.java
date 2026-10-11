package kikan.core.services;

import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Account;
import kikan.core.models.ApprovalRule;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.ExpenseCategory;
import kikan.core.models.FiscalPeriod;
import kikan.core.models.FiscalYear;
import kikan.core.models.InvoiceTransition;
import kikan.core.models.Partner;
import kikan.core.models.TaxClass;
import kikan.core.models.User;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.temporal.TemporalAccessor;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static kikan.core.data.Database.p;

/** マスタの参照と保守。 */
public final class MasterService {
    private final Database db;
    private final AuditService audit;

    public MasterService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /*================================================================
     * システム設定
     *==============================================================*/

    /** システム設定 (キーは大文字小文字を区別しない)。 */
    public Map<String, String> loadConfig() {
        var dict = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (var e : db.query(
                "SELECT ConfigKey, ConfigValue FROM dbo.m_system_config;",
                r -> Map.entry(r.getString(0), r.getString(1)))) {
            dict.put(e.getKey(), e.getValue());
        }
        return dict;
    }

    public String getConfig(String key) {
        return getConfig(key, "");
    }

    public String getConfig(String key, String fallback) {
        var v = db.scalar(
                "SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = @K;", p("@K", key));
        return v instanceof String s ? s : fallback;
    }

    public void setConfig(User actor, String key, String value) {
        db.execute("""

                UPDATE dbo.m_system_config SET ConfigValue = @V, UpdatedAt = SYSDATETIME() WHERE ConfigKey = @K;
                IF @@ROWCOUNT = 0
                    INSERT INTO dbo.m_system_config (ConfigKey, ConfigValue) VALUES (@K, @V);""",
                p("@K", key), p("@V", value));
        audit.log(actor, "CONFIG_UPDATED", "CONFIG", key, value);
    }

    public static String getConfig(DbTx tx, String key) {
        return getConfig(tx, key, "");
    }

    public static String getConfig(DbTx tx, String key, String fallback) {
        var v = Database.scalar(tx,
                "SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = @K;", p("@K", key));
        return v instanceof String s ? s : fallback;
    }

    /*================================================================
     * 部門
     *==============================================================*/

    private static Department mapDept(Row r) throws SQLException {
        var d = new Department();
        d.deptCode = r.getString("DeptCode");
        d.deptName = r.getString("DeptName");
        d.parentDeptCode = r.getStringOrNull("ParentDeptCode");
        d.managerUserId = r.getIntOrNull("ManagerUserId");
        d.displayOrder = r.getInt("DisplayOrder");
        d.isActive = r.getBool("IsActive");
        return d;
    }

    public List<Department> listDepartments() {
        return listDepartments(true, false);
    }

    public List<Department> listDepartments(boolean activeOnly) {
        return listDepartments(activeOnly, false);
    }

    public List<Department> listDepartments(boolean activeOnly, boolean includeCommon) {
        var sql = """

                SELECT DeptCode, DeptName, ParentDeptCode, ManagerUserId, DisplayOrder, IsActive
                FROM dbo.m_department
                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                  AND (@IncludeCommon = 1 OR DeptCode <> N'*')
                ORDER BY DisplayOrder, DeptCode;""";
        return db.query(sql, MasterService::mapDept, p("@ActiveOnly", activeOnly), p("@IncludeCommon", includeCommon));
    }

    public void saveDepartment(User actor, Department d, boolean isNew) {
        if (isNew) {
            db.execute("""

                    INSERT INTO dbo.m_department (DeptCode, DeptName, ParentDeptCode, ManagerUserId, DisplayOrder, IsActive)
                    VALUES (@Code, @Name, @Parent, @Mgr, @Order, @Active);""",
                    p("@Code", d.deptCode), p("@Name", d.deptName), p("@Parent", d.parentDeptCode),
                    p("@Mgr", d.managerUserId), p("@Order", d.displayOrder), p("@Active", d.isActive));
        } else {
            db.execute("""

                    UPDATE dbo.m_department
                    SET DeptName = @Name, ParentDeptCode = @Parent, ManagerUserId = @Mgr,
                        DisplayOrder = @Order, IsActive = @Active
                    WHERE DeptCode = @Code;""",
                    p("@Code", d.deptCode), p("@Name", d.deptName), p("@Parent", d.parentDeptCode),
                    p("@Mgr", d.managerUserId), p("@Order", d.displayOrder), p("@Active", d.isActive));
        }
        audit.log(actor, isNew ? "DEPT_CREATED" : "DEPT_UPDATED", "DEPARTMENT", d.deptCode, d.deptName);
    }

    /*================================================================
     * 利用者
     *==============================================================*/

    private static User mapUser(Row r) throws SQLException {
        var u = new User();
        u.userId = r.getInt("UserId");
        u.loginId = r.getString("LoginId");
        u.userName = r.getString("UserName");
        u.roleCode = r.getString("RoleCode");
        u.deptCode = r.getString("DeptCode");
        u.deptName = r.getStringOrNull("DeptName");
        u.email = r.getStringOrNull("Email");
        u.entraObjectId = r.getStringOrNull("EntraObjectId");
        u.bankCode = r.getStringOrNull("BankCode");
        u.branchCode = r.getStringOrNull("BranchCode");
        u.bankAccountType = r.getStringOrNull("BankAccountType");
        u.bankAccountNo = r.getStringOrNull("BankAccountNo");
        u.bankAccountKana = r.getStringOrNull("BankAccountKana");
        u.isActive = r.getBool("IsActive");
        return u;
    }

    private static final String UserSelect = """

            SELECT u.UserId, u.LoginId, u.UserName, u.RoleCode, u.DeptCode, d.DeptName, u.Email, u.EntraObjectId,
                   u.BankCode, u.BranchCode, u.BankAccountType, u.BankAccountNo, u.BankAccountKana, u.IsActive
            FROM dbo.m_user u
            INNER JOIN dbo.m_department d ON d.DeptCode = u.DeptCode""";

    public List<User> listUsers() {
        return listUsers(true);
    }

    public List<User> listUsers(boolean activeOnly) {
        return db.query(
                UserSelect + " WHERE (@ActiveOnly = 0 OR u.IsActive = 1) ORDER BY u.UserId;",
                MasterService::mapUser, p("@ActiveOnly", activeOnly));
    }

    public User getUser(int userId) {
        return db.queryFirst(UserSelect + " WHERE u.UserId = @Id;", MasterService::mapUser, p("@Id", userId));
    }

    public List<User> listUsersByRole(String roleCode) {
        return db.query(
                UserSelect + " WHERE u.RoleCode = @Role AND u.IsActive = 1 ORDER BY u.UserId;",
                MasterService::mapUser, p("@Role", roleCode));
    }

    /** 新規登録。ログインIDの重複時はエラーメッセージを返す。 */
    public String createUser(User actor, User u, String initialPassword) {
        if (!actor.isAdmin()) return "権限がありません。";

        var strength = PasswordHasher.validateStrength(initialPassword);
        if (strength != null) return strength;

        var dup = db.scalar("SELECT 1 FROM dbo.m_user WHERE LoginId = @L;", p("@L", u.loginId));
        if (dup != null) return "ログインID '" + u.loginId + "' は既に使用されています。";

        var hs = PasswordHasher.create(initialPassword);
        var id = db.scalar("""

                INSERT INTO dbo.m_user
                 (LoginId, UserName, PasswordHash, PasswordSalt, RoleCode, DeptCode, Email,
                  BankCode, BranchCode, BankAccountType, BankAccountNo, BankAccountKana, IsActive)
                OUTPUT INSERTED.UserId
                VALUES (@LoginId, @Name, @Hash, @Salt, @Role, @Dept, @Email,
                        @BankCode, @BranchCode, @AccType, @AccNo, @AccKana, @Active);""",
                p("@LoginId", u.loginId), p("@Name", u.userName), p("@Hash", hs.hash()), p("@Salt", hs.salt()),
                p("@Role", u.roleCode), p("@Dept", u.deptCode), p("@Email", u.email),
                p("@BankCode", u.bankCode), p("@BranchCode", u.branchCode), p("@AccType", u.bankAccountType),
                p("@AccNo", u.bankAccountNo), p("@AccKana", u.bankAccountKana), p("@Active", u.isActive));

        u.userId = Conv.toInt(id);
        audit.log(actor, "USER_CREATED", "USER", Integer.toString(u.userId), u.loginId + " / " + u.userName);
        return null;
    }

    public String updateUser(User actor, User u) {
        if (!actor.isAdmin()) return "権限がありません。";

        db.execute("""

                UPDATE dbo.m_user
                SET UserName = @Name, RoleCode = @Role, DeptCode = @Dept, Email = @Email,
                    BankCode = @BankCode, BranchCode = @BranchCode, BankAccountType = @AccType,
                    BankAccountNo = @AccNo, BankAccountKana = @AccKana, IsActive = @Active
                WHERE UserId = @Id;""",
                p("@Id", u.userId), p("@Name", u.userName), p("@Role", u.roleCode), p("@Dept", u.deptCode),
                p("@Email", u.email), p("@BankCode", u.bankCode), p("@BranchCode", u.branchCode),
                p("@AccType", u.bankAccountType), p("@AccNo", u.bankAccountNo),
                p("@AccKana", u.bankAccountKana), p("@Active", u.isActive));

        audit.log(actor, "USER_UPDATED", "USER", Integer.toString(u.userId), u.loginId + " / " + u.userName);
        return null;
    }

    /*================================================================
     * 勘定科目
     *==============================================================*/

    private static Account mapAccount(Row r) throws SQLException {
        var a = new Account();
        a.accountCode = r.getString("AccountCode");
        a.accountName = r.getString("AccountName");
        a.accountKana = r.getStringOrNull("AccountKana");
        a.accountType = r.getByte("AccountType");
        a.normalBalance = r.getChar("NormalBalance");
        a.statementType = r.getString("StatementType");
        a.bsCategory = r.getStringOrNull("BsCategory");
        a.plCategory = r.getStringOrNull("PlCategory");
        a.displayOrder = r.getInt("DisplayOrder");
        a.requiresDept = r.getBool("RequiresDept");
        a.requiresPartner = r.getBool("RequiresPartner");
        a.isTaxAccount = r.getBool("IsTaxAccount");
        a.isControl = r.getBool("IsControl");
        a.isActive = r.getBool("IsActive");
        a.costBehavior = r.getString("CostBehavior");
        return a;
    }

    private static final String AccountSelect = """

            SELECT AccountCode, AccountName, AccountKana, AccountType, NormalBalance, StatementType,
                   BsCategory, PlCategory, DisplayOrder, RequiresDept, RequiresPartner,
                   IsTaxAccount, IsControl, IsActive, CostBehavior
            FROM dbo.m_account""";

    public List<Account> listAccounts() {
        return listAccounts(true, false);
    }

    public List<Account> listAccounts(boolean activeOnly) {
        return listAccounts(activeOnly, false);
    }

    public List<Account> listAccounts(boolean activeOnly, boolean includeSummary) {
        return db.query(AccountSelect + """

                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                  AND (@IncludeSummary = 1 OR PlCategory IS NULL OR PlCategory <> N'SUMM')
                ORDER BY DisplayOrder, AccountCode;""",
                MasterService::mapAccount, p("@ActiveOnly", activeOnly), p("@IncludeSummary", includeSummary));
    }

    public Account getAccount(String accountCode) {
        return db.queryFirst(AccountSelect + " WHERE AccountCode = @C;", MasterService::mapAccount, p("@C", accountCode));
    }

    public void saveAccount(User actor, Account a, boolean isNew) {
        if (isNew) {
            db.execute("""

                    INSERT INTO dbo.m_account
                     (AccountCode, AccountName, AccountKana, AccountType, NormalBalance, StatementType,
                      BsCategory, PlCategory, DisplayOrder, RequiresDept, RequiresPartner, IsTaxAccount, IsControl,
                      IsActive, CostBehavior)
                    VALUES (@Code, @Name, @Kana, @Type, @NB, @St, @Bs, @Pl, @Order, @RDept, @RPart, @Tax, @Ctl,
                            @Active, @Behavior);""",
                    accountParams(a));
        } else {
            db.execute("""

                    UPDATE dbo.m_account
                    SET AccountName = @Name, AccountKana = @Kana, AccountType = @Type, NormalBalance = @NB,
                        StatementType = @St, BsCategory = @Bs, PlCategory = @Pl, DisplayOrder = @Order,
                        RequiresDept = @RDept, RequiresPartner = @RPart, IsTaxAccount = @Tax,
                        IsControl = @Ctl, IsActive = @Active, CostBehavior = @Behavior
                    WHERE AccountCode = @Code;""",
                    accountParams(a));
        }
        audit.log(actor, isNew ? "ACCOUNT_CREATED" : "ACCOUNT_UPDATED", "ACCOUNT", a.accountCode, a.accountName);
    }

    private static Database.Param[] accountParams(Account a) {
        return new Database.Param[] {
            p("@Code", a.accountCode), p("@Name", a.accountName), p("@Kana", a.accountKana),
            p("@Type", a.accountType), p("@NB", String.valueOf(a.normalBalance)), p("@St", a.statementType),
            p("@Bs", a.bsCategory), p("@Pl", a.plCategory), p("@Order", a.displayOrder),
            p("@RDept", a.requiresDept), p("@RPart", a.requiresPartner),
            p("@Tax", a.isTaxAccount), p("@Ctl", a.isControl), p("@Active", a.isActive),
            p("@Behavior", a.costBehavior == null || a.costBehavior.isBlank() ? Codes.CostNone : a.costBehavior),
        };
    }

    /*================================================================
     * 税区分
     *==============================================================*/

    private static TaxClass mapTax(Row r) throws SQLException {
        var t = new TaxClass();
        t.taxCode = r.getString("TaxCode");
        t.taxName = r.getString("TaxName");
        t.taxType = r.getByte("TaxType");
        t.taxRate = r.getDecimal("TaxRate");
        t.nationalRate = r.getDecimal("NationalRate");
        t.isIncluded = r.getBool("IsIncluded");
        t.isDeductible = r.getBool("IsDeductible");
        t.displayOrder = r.getInt("DisplayOrder");
        t.isActive = r.getBool("IsActive");
        return t;
    }

    public List<TaxClass> listTaxClasses() {
        return listTaxClasses(true);
    }

    public List<TaxClass> listTaxClasses(boolean activeOnly) {
        return db.query("""

                SELECT TaxCode, TaxName, TaxType, TaxRate, NationalRate, IsIncluded, IsDeductible, DisplayOrder, IsActive
                FROM dbo.m_tax_class
                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                ORDER BY DisplayOrder, TaxCode;""", MasterService::mapTax, p("@ActiveOnly", activeOnly));
    }

    /*================================================================
     * 取引先
     *==============================================================*/

    private static Partner mapPartner(Row r) throws SQLException {
        var x = new Partner();
        x.partnerCode = r.getString("PartnerCode");
        x.partnerName = r.getString("PartnerName");
        x.partnerKana = r.getStringOrNull("PartnerKana");
        x.invoiceRegNo = r.getStringOrNull("InvoiceRegNo");
        x.bankCode = r.getStringOrNull("BankCode");
        x.branchCode = r.getStringOrNull("BranchCode");
        x.bankAccountType = r.getStringOrNull("BankAccountType");
        x.bankAccountNo = r.getStringOrNull("BankAccountNo");
        x.bankAccountKana = r.getStringOrNull("BankAccountKana");
        x.closingDay = r.getIntOrNull("ClosingDay");
        x.paymentMonthOffset = r.getIntOrNull("PaymentMonthOffset");
        x.paymentDay = r.getIntOrNull("PaymentDay");
        x.groupCompanyCode = r.getStringOrNull("GroupCompanyCode");
        x.isActive = r.getBool("IsActive");
        return x;
    }

    private static final String PartnerSelect = """

            SELECT PartnerCode, PartnerName, PartnerKana, InvoiceRegNo, BankCode, BranchCode,
                   BankAccountType, BankAccountNo, BankAccountKana, ClosingDay,
                   PaymentMonthOffset, PaymentDay, GroupCompanyCode, IsActive
            FROM dbo.m_partner""";

    public List<Partner> listPartners() {
        return listPartners(true);
    }

    public List<Partner> listPartners(boolean activeOnly) {
        return db.query(PartnerSelect + """

                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                ORDER BY PartnerCode;""", MasterService::mapPartner, p("@ActiveOnly", activeOnly));
    }

    public Partner getPartner(String code) {
        return db.queryFirst(PartnerSelect + " WHERE PartnerCode = @C;", MasterService::mapPartner, p("@C", code));
    }

    public void savePartner(User actor, Partner x, boolean isNew) {
        var ps = new Database.Param[] {
            p("@Code", x.partnerCode), p("@Name", x.partnerName), p("@Kana", x.partnerKana),
            p("@Inv", x.invoiceRegNo), p("@BankCode", x.bankCode), p("@BranchCode", x.branchCode),
            p("@AccType", x.bankAccountType), p("@AccNo", x.bankAccountNo), p("@AccKana", x.bankAccountKana),
            p("@Closing", x.closingDay), p("@Offset", x.paymentMonthOffset), p("@PayDay", x.paymentDay),
            p("@Group", x.groupCompanyCode == null || x.groupCompanyCode.isBlank() ? null : x.groupCompanyCode),
            p("@Active", x.isActive),
        };

        if (isNew) {
            db.execute("""

                    INSERT INTO dbo.m_partner
                     (PartnerCode, PartnerName, PartnerKana, InvoiceRegNo, BankCode, BranchCode,
                      BankAccountType, BankAccountNo, BankAccountKana, ClosingDay, PaymentMonthOffset, PaymentDay,
                      GroupCompanyCode, IsActive)
                    VALUES (@Code, @Name, @Kana, @Inv, @BankCode, @BranchCode,
                            @AccType, @AccNo, @AccKana, @Closing, @Offset, @PayDay, @Group, @Active);""", ps);
        } else {
            db.execute("""

                    UPDATE dbo.m_partner
                    SET PartnerName = @Name, PartnerKana = @Kana, InvoiceRegNo = @Inv,
                        BankCode = @BankCode, BranchCode = @BranchCode, BankAccountType = @AccType,
                        BankAccountNo = @AccNo, BankAccountKana = @AccKana, ClosingDay = @Closing,
                        PaymentMonthOffset = @Offset, PaymentDay = @PayDay,
                        GroupCompanyCode = @Group, IsActive = @Active
                    WHERE PartnerCode = @Code;""", ps);
        }
        audit.log(actor, isNew ? "PARTNER_CREATED" : "PARTNER_UPDATED", "PARTNER", x.partnerCode, x.partnerName);
    }

    /*================================================================
     * 経費費目
     *==============================================================*/

    private static ExpenseCategory mapCategory(Row r) throws SQLException {
        var c = new ExpenseCategory();
        c.categoryCode = r.getString("CategoryCode");
        c.categoryName = r.getString("CategoryName");
        c.accountCode = r.getString("AccountCode");
        c.accountName = r.getStringOrNull("AccountName");
        c.defaultTaxCode = r.getString("DefaultTaxCode");
        c.limitPerLine = r.getDecimalOrNull("LimitPerLine");
        c.receiptRequiredOver = r.getDecimal("ReceiptRequiredOver");
        c.requiresPartner = r.getBool("RequiresPartner");
        c.requiresAttendees = r.getBool("RequiresAttendees");
        c.description = r.getStringOrNull("Description");
        c.displayOrder = r.getInt("DisplayOrder");
        c.isActive = r.getBool("IsActive");
        return c;
    }

    private static final String CategorySelect = """

            SELECT c.CategoryCode, c.CategoryName, c.AccountCode, a.AccountName, c.DefaultTaxCode,
                   c.LimitPerLine, c.ReceiptRequiredOver, c.RequiresPartner, c.RequiresAttendees,
                   c.Description, c.DisplayOrder, c.IsActive
            FROM dbo.m_expense_category c
            INNER JOIN dbo.m_account a ON a.AccountCode = c.AccountCode""";

    public List<ExpenseCategory> listCategories() {
        return listCategories(true);
    }

    public List<ExpenseCategory> listCategories(boolean activeOnly) {
        return db.query(CategorySelect + """

                WHERE (@ActiveOnly = 0 OR c.IsActive = 1)
                ORDER BY c.DisplayOrder, c.CategoryCode;""", MasterService::mapCategory, p("@ActiveOnly", activeOnly));
    }

    public ExpenseCategory getCategory(String code) {
        return db.queryFirst(CategorySelect + " WHERE c.CategoryCode = @C;", MasterService::mapCategory, p("@C", code));
    }

    public void saveCategory(User actor, ExpenseCategory c, boolean isNew) {
        var ps = new Database.Param[] {
            p("@Code", c.categoryCode), p("@Name", c.categoryName), p("@Acc", c.accountCode),
            p("@Tax", c.defaultTaxCode), p("@Limit", c.limitPerLine), p("@Receipt", c.receiptRequiredOver),
            p("@RPart", c.requiresPartner), p("@RAtt", c.requiresAttendees),
            p("@Desc", c.description), p("@Order", c.displayOrder), p("@Active", c.isActive),
        };

        if (isNew) {
            db.execute("""

                    INSERT INTO dbo.m_expense_category
                     (CategoryCode, CategoryName, AccountCode, DefaultTaxCode, LimitPerLine, ReceiptRequiredOver,
                      RequiresPartner, RequiresAttendees, Description, DisplayOrder, IsActive)
                    VALUES (@Code, @Name, @Acc, @Tax, @Limit, @Receipt, @RPart, @RAtt, @Desc, @Order, @Active);""", ps);
        } else {
            db.execute("""

                    UPDATE dbo.m_expense_category
                    SET CategoryName = @Name, AccountCode = @Acc, DefaultTaxCode = @Tax, LimitPerLine = @Limit,
                        ReceiptRequiredOver = @Receipt, RequiresPartner = @RPart, RequiresAttendees = @RAtt,
                        Description = @Desc, DisplayOrder = @Order, IsActive = @Active
                    WHERE CategoryCode = @Code;""", ps);
        }
        audit.log(actor, isNew ? "CATEGORY_CREATED" : "CATEGORY_UPDATED", "CATEGORY", c.categoryCode, c.categoryName);
    }

    /*================================================================
     * 会計年度・会計期間
     *==============================================================*/

    private static FiscalYear mapYear(Row r) throws SQLException {
        var y = new FiscalYear();
        y.year = r.getInt("FiscalYear");
        y.startDate = r.getDate("StartDate");
        y.endDate = r.getDate("EndDate");
        y.status = r.getString("Status");
        y.closedAt = r.getDateTimeOrNull("ClosedAt");
        y.closedByUserId = r.getIntOrNull("ClosedByUserId");
        return y;
    }

    public List<FiscalYear> listFiscalYears() {
        return db.query(
                "SELECT FiscalYear, StartDate, EndDate, Status, ClosedAt, ClosedByUserId FROM dbo.m_fiscal_year ORDER BY FiscalYear;",
                MasterService::mapYear);
    }

    public FiscalYear getFiscalYear(int year) {
        return db.queryFirst(
                "SELECT FiscalYear, StartDate, EndDate, Status, ClosedAt, ClosedByUserId FROM dbo.m_fiscal_year WHERE FiscalYear = @Y;",
                MasterService::mapYear, p("@Y", year));
    }

    private static FiscalPeriod mapPeriod(Row r) throws SQLException {
        var x = new FiscalPeriod();
        x.fiscalYear = r.getInt("FiscalYear");
        x.periodNo = r.getInt("PeriodNo");
        x.startDate = r.getDate("StartDate");
        x.endDate = r.getDate("EndDate");
        x.status = r.getString("Status");
        x.closedAt = r.getDateTimeOrNull("ClosedAt");
        x.closedByUserId = r.getIntOrNull("ClosedByUserId");
        return x;
    }

    private static final String PeriodSelect = """

            SELECT FiscalYear, PeriodNo, StartDate, EndDate, Status, ClosedAt, ClosedByUserId
            FROM dbo.m_fiscal_period""";

    public List<FiscalPeriod> listPeriods(int fiscalYear) {
        return db.query(PeriodSelect + " WHERE FiscalYear = @Y ORDER BY PeriodNo;",
                MasterService::mapPeriod, p("@Y", fiscalYear));
    }

    /** 指定日 (LocalDate / LocalDateTime) が属する会計期間。存在しなければ null。 */
    public FiscalPeriod findPeriodByDate(TemporalAccessor date) {
        return db.queryFirst(PeriodSelect + """

                WHERE PeriodNo <= 12 AND @D BETWEEN StartDate AND EndDate;""",
                MasterService::mapPeriod, p("@D", LocalDate.from(date)));
    }

    public static FiscalPeriod findPeriodByDate(DbTx tx, TemporalAccessor date) {
        return Database.queryFirst(tx, PeriodSelect + """

                WHERE PeriodNo <= 12 AND @D BETWEEN StartDate AND EndDate;""",
                MasterService::mapPeriod, p("@D", LocalDate.from(date)));
    }

    public FiscalPeriod getPeriod(int fiscalYear, int periodNo) {
        return db.queryFirst(PeriodSelect + " WHERE FiscalYear = @Y AND PeriodNo = @P;",
                MasterService::mapPeriod, p("@Y", fiscalYear), p("@P", periodNo));
    }

    /*================================================================
     * 承認ルート
     *==============================================================*/

    public List<ApprovalRule> listApprovalRules() {
        return listApprovalRules(true, null);
    }

    public List<ApprovalRule> listApprovalRules(boolean activeOnly) {
        return listApprovalRules(activeOnly, null);
    }

    public List<ApprovalRule> listApprovalRules(boolean activeOnly, String ruleGroup) {
        return db.query("""

                SELECT RuleId, RuleGroup, RuleName, MinAmount, MaxAmount, StepNo, StepName,
                       ApproverType, ApproverRole, ApproverUserId, IsActive
                FROM dbo.m_approval_rule
                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                  AND (@Group IS NULL OR RuleGroup = @Group)
                ORDER BY RuleGroup, MinAmount, StepNo;""", r -> {
            var x = new ApprovalRule();
            x.ruleId = r.getInt("RuleId");
            x.ruleGroup = r.getString("RuleGroup");
            x.ruleName = r.getString("RuleName");
            x.minAmount = r.getDecimal("MinAmount");
            x.maxAmount = r.getDecimal("MaxAmount");
            x.stepNo = r.getInt("StepNo");
            x.stepName = r.getString("StepName");
            x.approverType = r.getString("ApproverType");
            x.approverRole = r.getStringOrNull("ApproverRole");
            x.approverUserId = r.getIntOrNull("ApproverUserId");
            x.isActive = r.getBool("IsActive");
            return x;
        }, p("@ActiveOnly", activeOnly), p("@Group", ruleGroup == null || ruleGroup.isBlank() ? null : ruleGroup));
    }

    /*================================================================
     * インボイス経過措置
     *==============================================================*/

    public List<InvoiceTransition> listInvoiceTransitions() {
        return db.query("""

                SELECT TransitionId, StartDate, EndDate, DeductionRate, Description
                FROM dbo.m_invoice_transition
                ORDER BY StartDate;""", r -> {
            var x = new InvoiceTransition();
            x.transitionId = r.getInt("TransitionId");
            x.startDate = r.getDate("StartDate");
            x.endDate = r.getDate("EndDate");
            x.deductionRate = r.getDecimal("DeductionRate");
            x.description = r.getStringOrNull("Description");
            return x;
        });
    }
}
