package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.Company;
import kikan.core.models.ConsolAccount;
import kikan.core.models.ConsolBalance;
import kikan.core.models.ConsolCompany;
import kikan.core.models.ConsolElimLine;
import kikan.core.models.ConsolElimination;
import kikan.core.models.ConsolInterco;
import kikan.core.models.ConsolMapping;
import kikan.core.models.ConsolProfitSummary;
import kikan.core.models.ConsolStatementRow;
import kikan.core.models.ConsolWorksheetRow;
import kikan.core.models.Consolidation;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;

/**
 * 連結決算。親会社のデータベースで動く。
 *
 * 各社の残高は、会社ごとに接続を開き直して読み出す。
 * データベースをまたぐ SQL は使わないため、会社ごとに
 * SQL Server のインスタンスが違っていても同じように動く。
 *
 * 取込は会社ごとに独立しているので、分散処理の 1 シャードに
 * そのまま割り当てられる (ImportOneCompany が 1 シャード分)。
 */
public final class ConsolidationService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;
    private final CompanyService companies;

    /** 関係会社株式の勘定科目。投資と資本の消去でだけ使う。 */
    private static final String InvestmentAccount = "1650";

    public ConsolidationService(Database db, AuditService audit, MasterService master, CompanyService companies) {
        this.db = db;
        this.audit = audit;
        this.master = master;
        this.companies = companies;
    }

    /*================================================================
     * 連結科目と対応づけ
     *==============================================================*/

    private static ConsolAccount mapAccount(Row r) throws SQLException {
        var a = new ConsolAccount();
        a.consolAccountCode = r.getString("ConsolAccountCode");
        a.consolAccountName = r.getString("ConsolAccountName");
        a.statementType = r.getString("StatementType");
        a.accountType = r.getString("AccountType");
        a.sectionName = r.getString("SectionName");
        a.normalBalance = r.getChar("NormalBalance");
        a.isEliminationOnly = r.getBool("IsEliminationOnly");
        a.displayOrder = r.getInt("DisplayOrder");
        a.isActive = r.getBool("IsActive");
        return a;
    }

    public List<ConsolAccount> listAccounts() {
        return listAccounts(true);
    }

    public List<ConsolAccount> listAccounts(boolean activeOnly) {
        return db.query("""

                SELECT ConsolAccountCode, ConsolAccountName, StatementType, AccountType, SectionName,
                       NormalBalance, IsEliminationOnly, DisplayOrder, IsActive
                FROM dbo.m_consol_account
                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                ORDER BY StatementType DESC, DisplayOrder, ConsolAccountCode;""",
                ConsolidationService::mapAccount, p("@ActiveOnly", activeOnly));
    }

    /** 連結科目をコードで引く表 (C# の ToDictionary(..., OrdinalIgnoreCase))。 */
    private Map<String, ConsolAccount> accountMap() {
        var map = new TreeMap<String, ConsolAccount>(String.CASE_INSENSITIVE_ORDER);
        for (var a : listAccounts()) {
            if (map.containsKey(a.consolAccountCode))
                throw new IllegalArgumentException("同じキーを持つ項目が既に追加されています: " + a.consolAccountCode);
            map.put(a.consolAccountCode, a);
        }
        return map;
    }

    private static String typeOf(Map<String, ConsolAccount> accounts, String code) {
        var a = accounts.get(code);
        return a == null ? null : a.accountType;
    }

    public List<ConsolMapping> listMappings() {
        return listMappings(null);
    }

    public List<ConsolMapping> listMappings(String companyCode) {
        return db.query("""

                SELECT m.ConsolMappingId, m.CompanyCode, m.AccountCode, m.ConsolAccountCode,
                       c.ConsolAccountName, m.Remarks
                FROM dbo.m_consol_mapping m
                INNER JOIN dbo.m_consol_account c ON c.ConsolAccountCode = m.ConsolAccountCode
                WHERE (@Code IS NULL OR m.CompanyCode = @Code OR m.CompanyCode IS NULL)
                ORDER BY m.AccountCode, m.CompanyCode;""",
                r -> {
                    var m = new ConsolMapping();
                    m.consolMappingId = r.getInt("ConsolMappingId");
                    m.companyCode = r.getStringOrNull("CompanyCode");
                    m.accountCode = r.getString("AccountCode");
                    m.consolAccountCode = r.getString("ConsolAccountCode");
                    m.consolAccountName = r.getStringOrNull("ConsolAccountName");
                    m.remarks = r.getStringOrNull("Remarks");
                    return m;
                }, p("@Code", companyCode));
    }

    /**
     * その会社の「勘定科目 → 連結科目」の対応表を作る。
     * 会社固有の対応があればそちらを優先し、無ければ既定を使う。
     */
    public Map<String, String> buildMappingFor(String companyCode) {
        var map = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);

        for (var m : listMappings(companyCode).stream()
                .sorted(Comparator.comparingInt(m -> m.isDefault() ? 0 : 1)).toList()) {
            // 既定を先に入れ、会社固有で上書きする
            map.put(m.accountCode, m.consolAccountCode);
        }
        return map;
    }

    public void saveMapping(User actor, ConsolMapping m) {
        if (m.accountCode == null || m.accountCode.isBlank() || m.consolAccountCode == null || m.consolAccountCode.isBlank())
            throw new BusinessException("勘定科目と連結科目の両方を指定してください。");

        if (m.consolMappingId > 0) {
            db.execute("""

                    UPDATE dbo.m_consol_mapping
                    SET CompanyCode = @Company, AccountCode = @Acc, ConsolAccountCode = @Consol, Remarks = @Remarks
                    WHERE ConsolMappingId = @Id;""",
                    p("@Id", m.consolMappingId), p("@Company", m.companyCode),
                    p("@Acc", m.accountCode), p("@Consol", m.consolAccountCode), p("@Remarks", m.remarks));
        } else {
            db.execute("""

                    INSERT INTO dbo.m_consol_mapping (CompanyCode, AccountCode, ConsolAccountCode, Remarks)
                    VALUES (@Company, @Acc, @Consol, @Remarks);""",
                    p("@Company", m.companyCode), p("@Acc", m.accountCode),
                    p("@Consol", m.consolAccountCode), p("@Remarks", m.remarks));
        }

        audit.log(actor, "CONSOL_MAPPING_SAVE", "CONSOL_MAPPING", String.valueOf(m.consolMappingId),
                (m.companyCode != null ? m.companyCode : "既定") + " " + m.accountCode + " → " + m.consolAccountCode);
    }

    public void deleteMapping(User actor, int id) {
        db.execute("DELETE FROM dbo.m_consol_mapping WHERE ConsolMappingId = @Id;", p("@Id", id));
        audit.log(actor, "CONSOL_MAPPING_DELETE", "CONSOL_MAPPING", String.valueOf(id), "対応づけを削除");
    }

    /*================================================================
     * 連結パッケージ
     *==============================================================*/

    private static final String ConsolSelect = """

            SELECT ConsolidationId, ConsolNo, FiscalYear, PeriodNo, Title, BaseDate, Status,
                   ImportedAt, FixedAt, FixedByUserId, Remarks, CreatedAt, CreatedByUserId,
                   UpdatedAt, UpdatedByUserId, RowVer
            FROM dbo.t_consolidation""";

    private static Consolidation mapConsol(Row r) throws SQLException {
        var c = new Consolidation();
        c.consolidationId = r.getInt("ConsolidationId");
        c.consolNo = r.getString("ConsolNo");
        c.fiscalYear = r.getInt("FiscalYear");
        c.periodNo = r.getInt("PeriodNo");
        c.title = r.getString("Title");
        c.baseDate = r.getDate("BaseDate");
        c.status = r.getString("Status");
        c.importedAt = r.getDateTimeOrNull("ImportedAt");
        c.fixedAt = r.getDateTimeOrNull("FixedAt");
        c.fixedByUserId = r.getIntOrNull("FixedByUserId");
        c.remarks = r.getStringOrNull("Remarks");
        c.createdAt = r.getDateTime("CreatedAt");
        c.createdByUserId = r.getInt("CreatedByUserId");
        c.updatedAt = r.getDateTime("UpdatedAt");
        c.updatedByUserId = r.getInt("UpdatedByUserId");
        c.rowVer = r.getBytes("RowVer");
        return c;
    }

    public List<Consolidation> listConsolidations() {
        return db.query(ConsolSelect + " ORDER BY FiscalYear DESC, PeriodNo DESC;", ConsolidationService::mapConsol);
    }

    public Consolidation get(int id) {
        var c = db.queryFirst(ConsolSelect + " WHERE ConsolidationId = @Id;", ConsolidationService::mapConsol, p("@Id", id));
        if (c == null) return null;
        c.companies = listConsolCompanies(id);
        return c;
    }

    public List<ConsolCompany> listConsolCompanies(int consolidationId) {
        return db.query("""

                SELECT ConsolCompanyId, ConsolidationId, CompanyCode, CompanyName, IsParent, OwnershipRatio,
                       ConsolidationScope, ImportStatus, ImportedAt, AccountCount, TotalDebit, TotalCredit, ErrorMessage
                FROM dbo.t_consol_company WHERE ConsolidationId = @Id
                ORDER BY IsParent DESC, CompanyCode;""",
                r -> {
                    var c = new ConsolCompany();
                    c.consolCompanyId = r.getInt("ConsolCompanyId");
                    c.consolidationId = r.getInt("ConsolidationId");
                    c.companyCode = r.getString("CompanyCode");
                    c.companyName = r.getString("CompanyName");
                    c.isParent = r.getBool("IsParent");
                    c.ownershipRatio = r.getDecimal("OwnershipRatio");
                    c.consolidationScope = r.getString("ConsolidationScope");
                    c.importStatus = r.getString("ImportStatus");
                    c.importedAt = r.getDateTimeOrNull("ImportedAt");
                    c.accountCount = r.getInt("AccountCount");
                    c.totalDebit = r.getDecimal("TotalDebit");
                    c.totalCredit = r.getDecimal("TotalCredit");
                    c.errorMessage = r.getStringOrNull("ErrorMessage");
                    return c;
                }, p("@Id", consolidationId));
    }

    /**
     * 連結パッケージを作り、統制データベースの会社一覧を写し取る。
     * 持株比率はこの時点のものを残す (あとで変わっても過去の連結は動かない)。
     */
    public int create(User actor, int fiscalYear, int periodNo, String title, LocalDate baseDate) {
        var dup = db.queryFirst(
                "SELECT ConsolNo FROM dbo.t_consolidation WHERE FiscalYear = @Y AND PeriodNo = @P;",
                r -> r.getString(0), p("@Y", fiscalYear), p("@P", periodNo));
        if (dup != null)
            throw new BusinessException(fiscalYear + "年度 第" + periodNo + "期の連結は既にあります (" + dup + ")。");

        var list = companies.listCompanies().stream().filter(Company::isConsolidated).toList();
        if (list.isEmpty())
            throw new BusinessException("連結の対象になる会社がありません。グループ会社の画面で登録してください。");
        if (list.stream().noneMatch(c -> c.isParent))
            throw new BusinessException("親会社が決まっていません。グループ会社の画面で 1 社を親会社にしてください。");

        return db.inTransaction((DbTx tx) -> {
            var no = NumberGenerator.nextConsolidationNo(tx, baseDate);

            var id = Conv.toInt(Database.scalar(tx, """

                    INSERT INTO dbo.t_consolidation
                     (ConsolNo, FiscalYear, PeriodNo, Title, BaseDate, Status, CreatedByUserId, UpdatedByUserId)
                    OUTPUT INSERTED.ConsolidationId
                    VALUES (@No, @Y, @P, @Title, @Date, @Status, @User, @User);""",
                    p("@No", no), p("@Y", fiscalYear), p("@P", periodNo), p("@Title", title),
                    p("@Date", baseDate), p("@Status", Codes.CnsDraft), p("@User", actor.userId)));

            for (var c : list) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_consol_company
                         (ConsolidationId, CompanyCode, CompanyName, IsParent, OwnershipRatio, ConsolidationScope, ImportStatus)
                        VALUES (@Id, @Code, @Name, @IsParent, @Ratio, @Scope, @Status);""",
                        p("@Id", id), p("@Code", c.companyCode), p("@Name", c.companyName),
                        p("@IsParent", c.isParent), p("@Ratio", c.ownershipRatio),
                        p("@Scope", c.consolidationScope), p("@Status", Codes.ImpPending));
            }

            AuditService.log(tx, actor, "CONSOLIDATION_CREATE", "CONSOLIDATION", String.valueOf(id),
                    no + " " + title + " (" + list.size() + " 社)");
            return id;
        });
    }

    public void delete(User actor, int id) {
        var c = get(id);
        if (c == null) throw new BusinessException("連結が見つかりません。");
        if (Codes.CnsFixed.equals(c.status))
            throw new BusinessException("確定済みの連結は削除できません。先に確定を取り消してください。");

        db.execute("DELETE FROM dbo.t_consolidation WHERE ConsolidationId = @Id;", p("@Id", id));
        audit.log(actor, "CONSOLIDATION_DELETE", "CONSOLIDATION", String.valueOf(id), c.consolNo);
    }

    public void fix(User actor, int id) {
        var c = get(id);
        if (c == null) throw new BusinessException("連結が見つかりません。");
        if (Codes.CnsFixed.equals(c.status)) throw new BusinessException("既に確定しています。");
        if (Codes.CnsDraft.equals(c.status)) throw new BusinessException("先に各社の残高を取り込んでください。");

        var unbalanced = listEliminations(id).stream().filter(e -> !e.isBalanced()).toList();
        if (!unbalanced.isEmpty())
            throw new BusinessException("貸借が一致していない消去仕訳が " + unbalanced.size() + " 件あります。");

        db.execute("""

                UPDATE dbo.t_consolidation
                SET Status = @Status, FixedAt = SYSDATETIME(), FixedByUserId = @User,
                    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE ConsolidationId = @Id;""",
                p("@Id", id), p("@Status", Codes.CnsFixed), p("@User", actor.userId));

        audit.log(actor, "CONSOLIDATION_FIX", "CONSOLIDATION", String.valueOf(id), c.consolNo);
    }

    public void unfix(User actor, int id) {
        db.execute("""

                UPDATE dbo.t_consolidation
                SET Status = @Status, FixedAt = NULL, FixedByUserId = NULL,
                    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE ConsolidationId = @Id;""",
                p("@Id", id), p("@Status", Codes.CnsEliminated), p("@User", actor.userId));
        audit.log(actor, "CONSOLIDATION_UNFIX", "CONSOLIDATION", String.valueOf(id), "確定を取り消し");
    }

    /*================================================================
     * 各社残高の取込
     *==============================================================*/

    private record SumRow(String account, String dept, BigDecimal dr, BigDecimal cr) { }

    /** 連結科目ごとの集計のキー (C# のタプル (Consol, Dept, Source))。 */
    private record TotalKey(String consol, String dept, String source) { }

    /**
     * 1 社分の残高を取り込む。分散処理では、これが 1 シャードになる。
     *
     * 取り込むのは「その会計年度の、計上済みの仕訳」を勘定科目ごとに
     * 借方・貸方で集計したもの。決算振替 (CARRY) と内部振替 (TRANSFER) は
     * 二重計上になるため除く。
     */
    public int importOneCompany(int consolidationId, String companyCode) {
        var header = get(consolidationId);
        if (header == null) throw new BusinessException("連結が見つかりません。");
        var target = header.companies.stream().filter(c -> c.companyCode.equals(companyCode)).findFirst().orElse(null);
        if (target == null) throw new BusinessException("会社 " + companyCode + " は、この連結の対象ではありません。");

        var company = companies.get(companyCode);
        if (company == null) throw new BusinessException("会社 " + companyCode + " が統制データベースにありません。");

        setImportStatus(consolidationId, companyCode, Codes.ImpImporting, null);

        try {
            var source = companies.databaseFor(company);
            var map = buildMappingFor(companyCode);

            // 各社の勘定科目ごとの借方・貸方
            var rows = source.query("""

                    SELECT AccountCode, DeptCode,
                           SUM(DebitAmount)  AS Dr,
                           SUM(CreditAmount) AS Cr
                    FROM dbo.v_journal_line_ext
                    WHERE FiscalYear = @Year
                      AND Status = @Posted
                      AND JournalType NOT IN (@Carry, @Transfer)
                      AND (@Period >= 13 OR PeriodNo <= @Period)
                    GROUP BY AccountCode, DeptCode
                    HAVING SUM(DebitAmount) <> 0 OR SUM(CreditAmount) <> 0;""",
                    r -> new SumRow(
                            r.getString("AccountCode"),
                            r.getStringOrNull("DeptCode"),
                            r.getDecimal("Dr"),
                            r.getDecimal("Cr")),
                    p("@Year", header.fiscalYear), p("@Posted", Codes.JnlPosted),
                    p("@Carry", Codes.JnlCarry), p("@Transfer", Codes.JnlTransfer),
                    p("@Period", header.periodNo));

            // 期首残高も足す (貸借対照表科目は前期からの繰越がある)
            var opening = source.query("""

                    SELECT AccountCode, DeptCode, SUM(DebitAmount) AS Dr, SUM(CreditAmount) AS Cr
                    FROM dbo.t_opening_balance
                    WHERE FiscalYear = @Year
                    GROUP BY AccountCode, DeptCode;""",
                    r -> new SumRow(
                            r.getString("AccountCode"),
                            r.getStringOrNull("DeptCode"),
                            r.getDecimal("Dr"),
                            r.getDecimal("Cr")),
                    p("@Year", header.fiscalYear));

            var accounts = accountMap();

            // 連結科目ごとにまとめる
            var totals = new LinkedHashMap<TotalKey, BigDecimal[]>();

            java.util.function.Consumer<SumRow> add = r -> {
                var consolCode = map.get(r.account());
                if (consolCode == null) {
                    // 対応づけが無い科目は、同じコードの連結科目があればそれを使う
                    if (!accounts.containsKey(r.account())) return;
                    consolCode = r.account();
                }
                var key = new TotalKey(consolCode, r.dept(), r.account());
                var cur = totals.getOrDefault(key, new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
                totals.put(key, new BigDecimal[] {cur[0].add(r.dr()), cur[1].add(r.cr())});
            };

            for (var r : opening) add.accept(r);
            for (var r : rows) add.accept(r);

            var saved = db.inTransaction((DbTx tx) -> {
                Database.execute(tx,
                        "DELETE FROM dbo.t_consol_balance WHERE ConsolidationId = @Id AND CompanyCode = @Code;",
                        p("@Id", consolidationId), p("@Code", companyCode));

                var n = 0;
                BigDecimal totalDr = BigDecimal.ZERO, totalCr = BigDecimal.ZERO;

                for (var e : totals.entrySet()) {
                    var consolCode = e.getKey().consol();
                    var dept = e.getKey().dept();
                    var sourceCode = e.getKey().source();
                    var dr = e.getValue()[0];
                    var cr = e.getValue()[1];

                    if (dr.signum() == 0 && cr.signum() == 0) continue;
                    var acc = accounts.get(consolCode);
                    var balance = acc != null ? acc.signedBalance(dr, cr) : dr.subtract(cr);

                    Database.execute(tx, """

                            INSERT INTO dbo.t_consol_balance
                             (ConsolidationId, CompanyCode, ConsolAccountCode, SourceAccountCode, DeptCode,
                              DebitAmount, CreditAmount, Balance)
                            VALUES (@Id, @Code, @Consol, @Source, @Dept, @Dr, @Cr, @Bal);""",
                            p("@Id", consolidationId), p("@Code", companyCode), p("@Consol", consolCode),
                            p("@Source", sourceCode), p("@Dept", dept),
                            p("@Dr", dr), p("@Cr", cr), p("@Bal", balance));

                    n++;
                    totalDr = totalDr.add(dr);
                    totalCr = totalCr.add(cr);
                }

                Database.execute(tx, """

                        UPDATE dbo.t_consol_company
                        SET ImportStatus = @Status, ImportedAt = SYSDATETIME(), AccountCount = @N,
                            TotalDebit = @Dr, TotalCredit = @Cr, ErrorMessage = NULL
                        WHERE ConsolidationId = @Id AND CompanyCode = @Code;""",
                        p("@Id", consolidationId), p("@Code", companyCode), p("@Status", Codes.ImpDone),
                        p("@N", n), p("@Dr", totalDr), p("@Cr", totalCr));

                return n;
            });

            return saved;
        } catch (RuntimeException ex) {
            setImportStatus(consolidationId, companyCode, Codes.ImpFailed, ex.getMessage() == null ? ex.toString() : ex.getMessage());
            throw ex;
        }
    }

    private void setImportStatus(int consolidationId, String companyCode, String status, String error) {
        db.execute("""

                UPDATE dbo.t_consol_company SET ImportStatus = @Status, ErrorMessage = @Error
                WHERE ConsolidationId = @Id AND CompanyCode = @Code;""",
                p("@Id", consolidationId), p("@Code", companyCode), p("@Status", status),
                p("@Error", error == null ? null : (error.length() > 500 ? error.substring(0, 500) : error)));
    }

    /** すべての会社の取込が終わったら、パッケージの状態を進める。 */
    public void finishImport(User actor, int consolidationId) {
        var list = listConsolCompanies(consolidationId);
        var failed = list.stream().filter(c -> Codes.ImpFailed.equals(c.importStatus)).count();
        var done = list.stream().filter(c -> Codes.ImpDone.equals(c.importStatus)).count();

        if (done == 0) return;

        db.execute("""

                UPDATE dbo.t_consolidation
                SET Status = CASE WHEN Status = @Draft THEN @Imported ELSE Status END,
                    ImportedAt = SYSDATETIME(), UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE ConsolidationId = @Id;""",
                p("@Id", consolidationId), p("@Draft", Codes.CnsDraft),
                p("@Imported", Codes.CnsImported), p("@User", actor.userId));

        audit.log(actor, "CONSOLIDATION_IMPORT", "CONSOLIDATION", String.valueOf(consolidationId),
                "取込 " + done + " 社 / 失敗 " + failed + " 社");
    }

    /*================================================================
     * 内部取引の照合
     *==============================================================*/

    private record IcRow(String counter, String account, int accountType, String plCategory, BigDecimal dr, BigDecimal cr) { }

    /**
     * 1 社分の内部取引を抽出する。分散処理では、これが 1 シャードになる。
     *
     * 取引先マスタの GroupCompanyCode にグループ会社の印が付いている
     * 取引先との仕訳を集める。相手側の計上額との差は、あとで突き合わせる。
     */
    public int extractIntercoFor(int consolidationId, String companyCode) {
        var header = get(consolidationId);
        if (header == null) throw new BusinessException("連結が見つかりません。");
        var company = companies.get(companyCode);
        if (company == null) throw new BusinessException("会社 " + companyCode + " がありません。");

        var source = companies.databaseFor(company);
        var map = buildMappingFor(companyCode);

        var rows = source.query("""

                SELECT p.GroupCompanyCode AS Counter, e.AccountCode, e.AccountType, e.PlCategory,
                       SUM(e.DebitAmount) AS Dr, SUM(e.CreditAmount) AS Cr
                FROM dbo.v_journal_line_ext e
                INNER JOIN dbo.m_partner p ON p.PartnerCode = e.PartnerCode
                WHERE e.FiscalYear = @Year
                  AND e.Status = @Posted
                  AND e.JournalType NOT IN (@Carry, @Transfer)
                  AND p.GroupCompanyCode IS NOT NULL
                  AND (@Period >= 13 OR e.PeriodNo <= @Period)
                GROUP BY p.GroupCompanyCode, e.AccountCode, e.AccountType, e.PlCategory
                HAVING SUM(e.DebitAmount) <> 0 OR SUM(e.CreditAmount) <> 0;""",
                r -> new IcRow(
                        r.getString("Counter"),
                        r.getString("AccountCode"),
                        r.getByte("AccountType"),
                        r.getStringOrNull("PlCategory"),
                        r.getDecimal("Dr"),
                        r.getDecimal("Cr")),
                p("@Year", header.fiscalYear), p("@Posted", Codes.JnlPosted),
                p("@Carry", Codes.JnlCarry), p("@Transfer", Codes.JnlTransfer),
                p("@Period", header.periodNo));

        var accounts = accountMap();

        return db.inTransaction((DbTx tx) -> {
            Database.execute(tx,
                    "DELETE FROM dbo.t_consol_interco WHERE ConsolidationId = @Id AND CompanyCode = @Code;",
                    p("@Id", consolidationId), p("@Code", companyCode));

            var n = 0;
            for (var r : rows) {
                var consolCode = map.getOrDefault(r.account(), r.account());
                var acc = accounts.get(consolCode);
                if (acc == null) continue;

                // 関係会社株式は「内部債権」ではなく「投資」なので、ここでは拾わない。
                // 投資と資本の消去で別に処理する (両方で消すと二重消去になる)。
                if (consolCode.equals(InvestmentAccount)) continue;

                String type;
                if ("REVENUE".equals(acc.accountType) && "NOI".equals(r.plCategory()) && consolCode.equals("4830"))
                    type = Codes.IcDividend;
                else if ("REVENUE".equals(acc.accountType) || "EXPENSE".equals(acc.accountType))
                    type = Codes.IcSales;
                else
                    type = Codes.IcReceivable;

                var amount = acc.signedBalance(r.dr(), r.cr()).abs();
                if (amount.signum() == 0) continue;

                Database.execute(tx, """

                        INSERT INTO dbo.t_consol_interco
                         (ConsolidationId, CompanyCode, CounterCompanyCode, IntercoType, ConsolAccountCode, Amount)
                        VALUES (@Id, @Code, @Counter, @Type, @Consol, @Amount);""",
                        p("@Id", consolidationId), p("@Code", companyCode), p("@Counter", r.counter()),
                        p("@Type", type), p("@Consol", consolCode), p("@Amount", amount));
                n++;
            }
            return n;
        });
    }

    /**
     * 抽出した内部取引を、相手側の計上額と突き合わせる。
     * 売上と仕入、売掛金と買掛金のように、対になる科目の金額を比べる。
     */
    public void matchInterco(int consolidationId) {
        db.execute("""

                /* 自社が計上した金額に対して、相手会社が「自社を相手」として
                   同じ種類で計上した金額を突き合わせる。 */
                UPDATE a
                SET CounterAmount = ISNULL(b.Amount, 0),
                    Difference    = a.Amount - ISNULL(b.Amount, 0)
                FROM dbo.t_consol_interco a
                OUTER APPLY (
                    SELECT SUM(x.Amount) AS Amount
                    FROM dbo.t_consol_interco x
                    WHERE x.ConsolidationId    = a.ConsolidationId
                      AND x.CompanyCode        = a.CounterCompanyCode
                      AND x.CounterCompanyCode = a.CompanyCode
                      AND x.IntercoType        = a.IntercoType
                ) b
                WHERE a.ConsolidationId = @Id;""", p("@Id", consolidationId));
    }

    public List<ConsolInterco> listInterco(int consolidationId) {
        return db.query("""

                SELECT i.IntercoId, i.ConsolidationId, i.CompanyCode, i.CounterCompanyCode, i.IntercoType,
                       i.ConsolAccountCode, c.ConsolAccountName, i.Amount, i.CounterAmount, i.Difference,
                       i.IsEliminated, i.Remarks
                FROM dbo.t_consol_interco i
                LEFT JOIN dbo.m_consol_account c ON c.ConsolAccountCode = i.ConsolAccountCode
                WHERE i.ConsolidationId = @Id
                ORDER BY i.IntercoType, i.CompanyCode, i.CounterCompanyCode, i.ConsolAccountCode;""",
                r -> {
                    var i = new ConsolInterco();
                    i.intercoId = r.getInt("IntercoId");
                    i.consolidationId = r.getInt("ConsolidationId");
                    i.companyCode = r.getString("CompanyCode");
                    i.counterCompanyCode = r.getString("CounterCompanyCode");
                    i.intercoType = r.getString("IntercoType");
                    i.consolAccountCode = r.getString("ConsolAccountCode");
                    i.consolAccountName = r.getStringOrNull("ConsolAccountName");
                    i.amount = r.getDecimal("Amount");
                    i.counterAmount = r.getDecimal("CounterAmount");
                    i.difference = r.getDecimal("Difference");
                    i.isEliminated = r.getBool("IsEliminated");
                    i.remarks = r.getStringOrNull("Remarks");
                    return i;
                }, p("@Id", consolidationId));
    }

    /*================================================================
     * 消去仕訳
     *==============================================================*/

    public List<ConsolElimination> listEliminations(int consolidationId) {
        var list = db.query("""

                SELECT ElimId, ConsolidationId, ElimNo, ElimType, Description, IsAuto,
                       CompanyCodeA, CompanyCodeB, TotalDebit, TotalCredit, CreatedAt, CreatedByUserId
                FROM dbo.t_consol_elimination WHERE ConsolidationId = @Id ORDER BY ElimNo;""",
                r -> {
                    var e = new ConsolElimination();
                    e.elimId = r.getInt("ElimId");
                    e.consolidationId = r.getInt("ConsolidationId");
                    e.elimNo = r.getInt("ElimNo");
                    e.elimType = r.getString("ElimType");
                    e.description = r.getString("Description");
                    e.isAuto = r.getBool("IsAuto");
                    e.companyCodeA = r.getStringOrNull("CompanyCodeA");
                    e.companyCodeB = r.getStringOrNull("CompanyCodeB");
                    e.totalDebit = r.getDecimal("TotalDebit");
                    e.totalCredit = r.getDecimal("TotalCredit");
                    e.createdAt = r.getDateTime("CreatedAt");
                    e.createdByUserId = r.getInt("CreatedByUserId");
                    return e;
                }, p("@Id", consolidationId));

        if (list.isEmpty()) return list;

        var lines = db.query("""

                SELECT l.ElimLineId, l.ElimId, l.[LineNo], l.DrCr, l.ConsolAccountCode,
                       c.ConsolAccountName, l.Amount, l.Description
                FROM dbo.t_consol_elim_line l
                INNER JOIN dbo.t_consol_elimination e ON e.ElimId = l.ElimId
                LEFT JOIN dbo.m_consol_account c ON c.ConsolAccountCode = l.ConsolAccountCode
                WHERE e.ConsolidationId = @Id
                ORDER BY l.ElimId, l.[LineNo];""",
                r -> {
                    var l = new ConsolElimLine();
                    l.elimLineId = r.getInt("ElimLineId");
                    l.elimId = r.getInt("ElimId");
                    l.lineNo = r.getInt("LineNo");
                    l.drCr = r.getChar("DrCr");
                    l.consolAccountCode = r.getString("ConsolAccountCode");
                    l.consolAccountName = r.getStringOrNull("ConsolAccountName");
                    l.amount = r.getDecimal("Amount");
                    l.description = r.getStringOrNull("Description");
                    return l;
                }, p("@Id", consolidationId));

        for (var e : list)
            e.lines = lines.stream().filter(l -> l.elimId == e.elimId).collect(Collectors.toCollection(ArrayList::new));

        return list;
    }

    public void saveElimination(User actor, ConsolElimination e) {
        var header = get(e.consolidationId);
        if (header == null) throw new BusinessException("連結が見つかりません。");
        if (!header.isEditable()) throw new BusinessException("確定済みの連結は変更できません。");

        e.recalculate();
        if (e.lines.isEmpty()) throw new BusinessException("明細を 1 行以上入力してください。");
        if (!e.isBalanced())
            throw new BusinessException("貸借が一致していません。借方 " + Fmt.n0(e.totalDebit) + " / 貸方 " + Fmt.n0(e.totalCredit));

        db.inTransaction((DbTx tx) -> {
            if (e.elimId > 0) {
                Database.execute(tx, """

                        UPDATE dbo.t_consol_elimination
                        SET ElimType = @Type, Description = @Desc, IsAuto = 0,
                            CompanyCodeA = @A, CompanyCodeB = @B, TotalDebit = @Dr, TotalCredit = @Cr
                        WHERE ElimId = @Id;""",
                        p("@Id", e.elimId), p("@Type", e.elimType), p("@Desc", e.description),
                        p("@A", e.companyCodeA), p("@B", e.companyCodeB),
                        p("@Dr", e.totalDebit), p("@Cr", e.totalCredit));

                Database.execute(tx, "DELETE FROM dbo.t_consol_elim_line WHERE ElimId = @Id;",
                        p("@Id", e.elimId));
            } else {
                var no = Conv.toInt(Database.scalar(tx,
                        "SELECT ISNULL(MAX(ElimNo), 0) + 1 FROM dbo.t_consol_elimination WHERE ConsolidationId = @Id;",
                        p("@Id", e.consolidationId)));

                e.elimId = Conv.toInt(Database.scalar(tx, """

                        INSERT INTO dbo.t_consol_elimination
                         (ConsolidationId, ElimNo, ElimType, Description, IsAuto, CompanyCodeA, CompanyCodeB,
                          TotalDebit, TotalCredit, CreatedByUserId)
                        OUTPUT INSERTED.ElimId
                        VALUES (@Id, @No, @Type, @Desc, @Auto, @A, @B, @Dr, @Cr, @User);""",
                        p("@Id", e.consolidationId), p("@No", no), p("@Type", e.elimType),
                        p("@Desc", e.description), p("@Auto", e.isAuto),
                        p("@A", e.companyCodeA), p("@B", e.companyCodeB),
                        p("@Dr", e.totalDebit), p("@Cr", e.totalCredit), p("@User", actor.userId)));
                e.elimNo = no;
            }

            var lineNo = 0;
            for (var l : e.lines) {
                lineNo++;
                Database.execute(tx, """

                        INSERT INTO dbo.t_consol_elim_line (ElimId, [LineNo], DrCr, ConsolAccountCode, Amount, Description)
                        VALUES (@Id, @No, @DrCr, @Acc, @Amount, @Desc);""",
                        p("@Id", e.elimId), p("@No", lineNo), p("@DrCr", String.valueOf(l.drCr)),
                        p("@Acc", l.consolAccountCode), p("@Amount", l.amount), p("@Desc", l.description));
            }

            Database.execute(tx, """

                    UPDATE dbo.t_consolidation
                    SET Status = CASE WHEN Status = @Imported THEN @Eliminated ELSE Status END,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE ConsolidationId = @Id;""",
                    p("@Id", e.consolidationId), p("@Imported", Codes.CnsImported),
                    p("@Eliminated", Codes.CnsEliminated), p("@User", actor.userId));

            AuditService.log(tx, actor, "CONSOL_ELIM_SAVE", "CONSOL_ELIM", String.valueOf(e.elimId),
                    e.typeName() + " " + e.description + " " + Fmt.n0(e.totalDebit));
        });
    }

    public void deleteElimination(User actor, int elimId) {
        db.execute("DELETE FROM dbo.t_consol_elimination WHERE ElimId = @Id;", p("@Id", elimId));
        audit.log(actor, "CONSOL_ELIM_DELETE", "CONSOL_ELIM", String.valueOf(elimId), "消去仕訳を削除");
    }

    /**
     * 自動で作れる消去仕訳を作り直す。
     * 手で入れたもの (IsAuto = 0) には触らない。
     */
    private final List<String> lastWarnings = new ArrayList<>();

    /**
     * 直前の自動消去で、作れなかったもの。
     * 画面がそのまま出せる文言にしてある。
     */
    public List<String> lastWarnings() {
        return Collections.unmodifiableList(lastWarnings);
    }

    /** 自動消去の 1 行 (C# のタプル (char DrCr, string Account, decimal Amount, string Note))。 */
    private record AutoLine(char drCr, String account, BigDecimal amount, String note) { }

    public int generateAutoEliminations(User actor, int consolidationId) {
        lastWarnings.clear();

        var header = get(consolidationId);
        if (header == null) throw new BusinessException("連結が見つかりません。");
        if (!header.isEditable()) throw new BusinessException("確定済みの連結は変更できません。");
        if (Codes.CnsDraft.equals(header.status)) throw new BusinessException("先に各社の残高を取り込んでください。");

        matchInterco(consolidationId);

        var interco = listInterco(consolidationId);
        var balances = listBalances(consolidationId);
        var accounts = accountMap();
        var made = 0;

        db.execute("""

                DELETE FROM dbo.t_consol_elimination WHERE ConsolidationId = @Id AND IsAuto = 1;""",
                p("@Id", consolidationId));

        /*--- 1. 内部売上高と内部仕入の消去 --------------------------
           A 社の売上 = B 社の仕入。同じ金額を両建てで消す。
           相手側の金額と差があるときは、小さいほうを消して差は残す
           (残った差は調べるべきものなので、勝手に消さない)。        */
        var salesGroups = interco.stream()
                .filter(i -> Codes.IcSales.equals(i.intercoType))
                .collect(Collectors.groupingBy(i -> List.of(i.companyCode, i.counterCompanyCode),
                        LinkedHashMap::new, Collectors.toList()));

        for (var g : salesGroups.values()) {
            // 収益側 (売上) だけを起点にする。費用側は相手会社の行で拾われる
            for (var i : g.stream().filter(x -> "REVENUE".equals(typeOf(accounts, x.consolAccountCode))).toList()) {
                var amount = Dec.min(i.amount, i.counterAmount.signum() == 0 ? i.amount : i.counterAmount);
                if (amount.signum() <= 0) continue;

                // 相手側の費用科目を探す (無ければ売上原価へ寄せる)
                var counterExpense = interco.stream().filter(x ->
                        x.companyCode.equals(i.counterCompanyCode) &&
                        x.counterCompanyCode.equals(i.companyCode) &&
                        "EXPENSE".equals(typeOf(accounts, x.consolAccountCode))).findFirst().orElse(null);

                var expenseCode = counterExpense != null ? counterExpense.consolAccountCode : "5120";
                if (!accounts.containsKey(expenseCode)) continue;

                made += addAuto(actor, consolidationId, Codes.ElimInterco,
                        "内部売上の消去 " + i.companyCode + " → " + i.counterCompanyCode,
                        i.companyCode, i.counterCompanyCode,
                        List.of(
                                new AutoLine('D', i.consolAccountCode, amount, "内部売上高の消去"),
                                new AutoLine('C', expenseCode, amount, "内部仕入の消去")));
            }
        }

        /*--- 2. 内部債権債務の消去 ----------------------------------*/
        var recvGroups = interco.stream()
                .filter(i -> Codes.IcReceivable.equals(i.intercoType))
                .collect(Collectors.groupingBy(i -> List.of(i.companyCode, i.counterCompanyCode),
                        LinkedHashMap::new, Collectors.toList()));

        for (var g : recvGroups.values()) {
            for (var i : g.stream().filter(x -> "ASSET".equals(typeOf(accounts, x.consolAccountCode))
                    && !x.consolAccountCode.equals(InvestmentAccount)).toList()) {
                var counterLiability = interco.stream().filter(x ->
                        x.companyCode.equals(i.counterCompanyCode) &&
                        x.counterCompanyCode.equals(i.companyCode) &&
                        "LIABILITY".equals(typeOf(accounts, x.consolAccountCode))).findFirst().orElse(null);

                if (counterLiability == null) continue;

                var amount = Dec.min(i.amount, counterLiability.amount);
                if (amount.signum() <= 0) continue;

                made += addAuto(actor, consolidationId, Codes.ElimReceivable,
                        "内部債権債務の消去 " + i.companyCode + " ⇔ " + i.counterCompanyCode,
                        i.companyCode, i.counterCompanyCode,
                        List.of(
                                new AutoLine('D', counterLiability.consolAccountCode, amount, "内部債務の消去"),
                                new AutoLine('C', i.consolAccountCode, amount, "内部債権の消去")));
            }
        }

        /*--- 3. 受取配当金の消去 ------------------------------------*/
        for (var i : interco.stream().filter(x -> Codes.IcDividend.equals(x.intercoType) && x.amount.signum() > 0).toList()) {
            made += addAuto(actor, consolidationId, Codes.ElimDividend,
                    "受取配当金の消去 " + i.companyCode + " ← " + i.counterCompanyCode,
                    i.companyCode, i.counterCompanyCode,
                    List.of(
                            new AutoLine('D', i.consolAccountCode, i.amount, "受取配当金の消去"),
                            new AutoLine('C', "3310", i.amount, "利益剰余金へ戻す")));
        }

        /*--- 4. 投資と資本の消去 (のれん・非支配株主持分) -------------
           親会社の「関係会社株式」と、子会社の資本 (資本金 + 剰余金) を
           相殺する。持分を超える部分はのれん、持分に満たない部分は
           非支配株主持分として残す。                                 */
        var parentRow = header.companies.stream().filter(c -> c.isParent).findFirst().orElse(null);
        var parent = parentRow == null ? null : companies.get(parentRow.companyCode);

        if (parentRow != null && parent != null) {
            for (var sub : header.companies.stream().filter(c -> !c.isParent && Codes.ConsolFull.equals(c.consolidationScope)).toList()) {
                // 投資額は、親会社の帳簿でその子会社を相手に計上した関係会社株式
                var investment = getInvestmentIn(parent, sub.companyCode, header.fiscalYear);

                var equity = Dec.sum(balances.stream()
                        .filter(b -> b.companyCode.equals(sub.companyCode))
                        .filter(b -> "EQUITY".equals(typeOf(accounts, b.consolAccountCode)))
                        .toList(), b -> b.balance);

                if (equity.signum() == 0 && investment.signum() == 0) continue;

                // 親会社の帳簿に関係会社株式が無いなら、消せる投資が無い。
                // 以前はここで「持分相当額を投資額とみなす」として貸方に立てていたが、
                // 実在しない投資を消すことになり、関係会社株式が実際の残高を
                // 超えて減ってしまう (会社を 1 社足しただけで連結の値が狂った)。
                // 自動では作らず、気づけるように控えておく。
                if (investment.signum() <= 0) {
                    lastWarnings.add(
                            sub.companyCode + " " + sub.companyName + " : 親会社の帳簿に関係会社株式の計上が無いため、"
                            + "投資と資本の消去は作れませんでした。取得原価を仕訳に入れるか、消去仕訳を手で足してください。");
                    continue;
                }

                var ratio = Dec.div(sub.ownershipRatio, 100);
                var share = Dec.roundHalfUp(equity.multiply(ratio), 0);
                var minority = equity.subtract(share);

                var cost = investment;
                var goodwill = cost.subtract(share);

                var lines = new ArrayList<AutoLine>();

                // 子会社の資本を消す (借方)
                for (var b : balances.stream()
                        .filter(b -> b.companyCode.equals(sub.companyCode))
                        .filter(b -> "EQUITY".equals(typeOf(accounts, b.consolAccountCode)))
                        .filter(b -> b.balance.signum() != 0).toList()) {
                    lines.add(new AutoLine('D', b.consolAccountCode, b.balance.abs(), sub.companyName + " の資本"));
                }

                if (cost.signum() > 0)
                    lines.add(new AutoLine('C', InvestmentAccount, cost, sub.companyName + " への投資"));
                if (minority.signum() > 0)
                    lines.add(new AutoLine('C', Codes.ConsolMinority, minority, "非支配株主持分"));
                if (goodwill.signum() > 0)
                    lines.add(new AutoLine('D', Codes.ConsolGoodwill, goodwill, "のれん"));
                else if (goodwill.signum() < 0)
                    lines.add(new AutoLine('C', Codes.ConsolNegativeGoodwill, goodwill.negate(), "負ののれん発生益"));

                var dr = Dec.sum(lines.stream().filter(l -> l.drCr() == 'D').toList(), AutoLine::amount);
                var cr = Dec.sum(lines.stream().filter(l -> l.drCr() == 'C').toList(), AutoLine::amount);
                if (lines.isEmpty() || dr.compareTo(cr) != 0) continue;

                made += addAuto(actor, consolidationId, Codes.ElimCapital,
                        "投資と資本の消去 " + sub.companyName + " (持分 " + Fmt.n(sub.ownershipRatio, "0.##") + "%)",
                        parentRow.companyCode, sub.companyCode, lines);
            }
        }

        /*--- 5. 非支配株主に帰属する当期純利益 --------------------------
           子会社の当期純利益のうち、非支配株主の持分に相当する額を
           連結の当期純利益から振り替える。                            */
        for (var sub : header.companies.stream().filter(c -> !c.isParent && Codes.ConsolFull.equals(c.consolidationScope)).toList()) {
            if (sub.minorityRatio().signum() <= 0) continue;

            var subProfit = subsidiaryProfit(balances, accounts, sub.companyCode);
            var minorityShare = Dec.roundHalfUp(Dec.div(subProfit.multiply(sub.minorityRatio()), 100), 0);
            if (minorityShare.signum() == 0) continue;

            // 利益なら持分を増やし、損失なら持分を減らす
            made += minorityShare.signum() > 0
                    ? addAuto(actor, consolidationId, Codes.ElimCapital,
                        "非支配株主に帰属する当期純利益 " + sub.companyName + " (" + Fmt.n(sub.minorityRatio(), "0.##") + "%)",
                        null, sub.companyCode,
                        List.of(
                                new AutoLine('D', Codes.ConsolMinorityProfit, minorityShare, "非支配株主に帰属する当期純利益"),
                                new AutoLine('C', Codes.ConsolMinority, minorityShare, "非支配株主持分の増加")))
                    : addAuto(actor, consolidationId, Codes.ElimCapital,
                        "非支配株主に帰属する当期純損失 " + sub.companyName + " (" + Fmt.n(sub.minorityRatio(), "0.##") + "%)",
                        null, sub.companyCode,
                        List.of(
                                new AutoLine('D', Codes.ConsolMinority, minorityShare.negate(), "非支配株主持分の減少"),
                                new AutoLine('C', Codes.ConsolMinorityProfit, minorityShare.negate(), "非支配株主に帰属する当期純損失")));
        }

        /*--- 6. のれんの償却 --------------------------------------------
           投資と資本の消去で出たのれんを、設定した年数で均等に償却する。 */
        int years;
        try {
            years = Integer.parseInt(master.getConfig("CONSOL_GOODWILL_YEARS", "5").strip());
        } catch (Exception ex) {
            years = 5;
        }
        if (years > 0) {
            var goodwill = Dec.sum(listEliminations(consolidationId).stream()
                    .filter(e -> e.isAuto && Codes.ElimCapital.equals(e.elimType))
                    .flatMap(e -> e.lines.stream())
                    .filter(l -> Codes.ConsolGoodwill.equals(l.consolAccountCode) && l.isDebit())
                    .toList(), l -> l.amount);

            if (goodwill.signum() > 0) {
                var amortization = Dec.roundHalfUp(Dec.div(goodwill, years), 0);
                if (amortization.signum() > 0) {
                    made += addAuto(actor, consolidationId, Codes.ElimCapital,
                            "のれんの償却 (" + years + " 年均等)", null, null,
                            List.of(
                                    new AutoLine('D', Codes.ConsolGoodwillAmort, amortization, "のれん償却額"),
                                    new AutoLine('C', Codes.ConsolGoodwill, amortization, "のれんの減少")));
                }
            }
        }

        db.execute("""

                UPDATE dbo.t_consolidation
                SET Status = CASE WHEN Status = @Imported THEN @Eliminated ELSE Status END,
                    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                WHERE ConsolidationId = @Id;""",
                p("@Id", consolidationId), p("@Imported", Codes.CnsImported),
                p("@Eliminated", Codes.CnsEliminated), p("@User", actor.userId));

        db.execute("UPDATE dbo.t_consol_interco SET IsEliminated = 1 WHERE ConsolidationId = @Id;",
                p("@Id", consolidationId));

        audit.log(actor, "CONSOLIDATION_AUTO_ELIM", "CONSOLIDATION", String.valueOf(consolidationId), "自動消去 " + made + " 件");
        return made;
    }

    /** 取り込んだ残高から、その会社の当期純利益 (収益 - 費用) を求める。 */
    private static BigDecimal subsidiaryProfit(List<ConsolBalance> balances,
                                               Map<String, ConsolAccount> accounts,
                                               String companyCode) {
        BigDecimal revenue = BigDecimal.ZERO, expense = BigDecimal.ZERO;

        for (var b : balances.stream().filter(b -> b.companyCode.equals(companyCode)).toList()) {
            var acc = accounts.get(b.consolAccountCode);
            if (acc == null) continue;
            if ("REVENUE".equals(acc.accountType)) revenue = revenue.add(b.balance);
            else if ("EXPENSE".equals(acc.accountType)) expense = expense.add(b.balance);
        }

        return revenue.subtract(expense);
    }

    private int addAuto(User actor, int consolidationId, String type, String description,
                        String companyA, String companyB, List<AutoLine> lines) {
        var e = new ConsolElimination();
        e.consolidationId = consolidationId;
        e.elimType = type;
        e.description = description;
        e.isAuto = true;
        e.companyCodeA = companyA;
        e.companyCodeB = companyB;

        for (var x : lines) {
            if (x.amount().signum() <= 0) continue;
            var l = new ConsolElimLine();
            l.drCr = x.drCr();
            l.consolAccountCode = x.account();
            l.amount = x.amount();
            l.description = x.note();
            e.lines.add(l);
        }

        e.recalculate();
        if (e.lines.isEmpty() || !e.isBalanced()) return 0;

        // SaveElimination は IsAuto を 0 にしてしまうので、ここでは直接書く
        db.inTransaction((DbTx tx) -> {
            var no = Conv.toInt(Database.scalar(tx,
                    "SELECT ISNULL(MAX(ElimNo), 0) + 1 FROM dbo.t_consol_elimination WHERE ConsolidationId = @Id;",
                    p("@Id", consolidationId)));

            var elimId = Conv.toInt(Database.scalar(tx, """

                    INSERT INTO dbo.t_consol_elimination
                     (ConsolidationId, ElimNo, ElimType, Description, IsAuto, CompanyCodeA, CompanyCodeB,
                      TotalDebit, TotalCredit, CreatedByUserId)
                    OUTPUT INSERTED.ElimId
                    VALUES (@Id, @No, @Type, @Desc, 1, @A, @B, @Dr, @Cr, @User);""",
                    p("@Id", consolidationId), p("@No", no), p("@Type", type), p("@Desc", description),
                    p("@A", companyA), p("@B", companyB),
                    p("@Dr", e.totalDebit), p("@Cr", e.totalCredit), p("@User", actor.userId)));

            var lineNo = 0;
            for (var l : e.lines) {
                lineNo++;
                Database.execute(tx, """

                        INSERT INTO dbo.t_consol_elim_line (ElimId, [LineNo], DrCr, ConsolAccountCode, Amount, Description)
                        VALUES (@Id, @No, @DrCr, @Acc, @Amount, @Desc);""",
                        p("@Id", elimId), p("@No", lineNo), p("@DrCr", String.valueOf(l.drCr)),
                        p("@Acc", l.consolAccountCode), p("@Amount", l.amount), p("@Desc", l.description));
            }
        });

        return 1;
    }

    /**
     * 親会社が持っている、その子会社の株式の取得原価。
     *
     * 関係会社株式の残高のうち、取引先がその子会社であるものを集める。
     * 取引先マスタの GroupCompanyCode で子会社を見分ける。
     */
    public BigDecimal getInvestmentIn(Company parent, String subsidiaryCode, int fiscalYear) {
        var pdb = companies.databaseFor(parent);

        var v = pdb.scalar("""

                SELECT SUM(e.DebitAmount - e.CreditAmount)
                FROM dbo.v_journal_line_ext e
                INNER JOIN dbo.m_partner p ON p.PartnerCode = e.PartnerCode
                WHERE e.AccountCode = @Account
                  AND e.Status = @Posted
                  AND e.JournalType NOT IN (@Carry, @Transfer)
                  AND e.FiscalYear <= @Year
                  AND p.GroupCompanyCode = @Sub;""",
                p("@Account", InvestmentAccount), p("@Posted", Codes.JnlPosted),
                p("@Carry", Codes.JnlCarry), p("@Transfer", Codes.JnlTransfer),
                p("@Year", fiscalYear), p("@Sub", subsidiaryCode));

        return v == null ? BigDecimal.ZERO : Conv.toDecimal(v);
    }

    /*================================================================
     * 精算表
     *==============================================================*/

    public List<ConsolBalance> listBalances(int consolidationId) {
        return db.query("""

                SELECT ConsolBalanceId, ConsolidationId, CompanyCode, ConsolAccountCode, SourceAccountCode,
                       DeptCode, DebitAmount, CreditAmount, Balance
                FROM dbo.t_consol_balance WHERE ConsolidationId = @Id;""",
                r -> {
                    var b = new ConsolBalance();
                    b.consolBalanceId = r.getInt("ConsolBalanceId");
                    b.consolidationId = r.getInt("ConsolidationId");
                    b.companyCode = r.getString("CompanyCode");
                    b.consolAccountCode = r.getString("ConsolAccountCode");
                    b.sourceAccountCode = r.getStringOrNull("SourceAccountCode");
                    b.deptCode = r.getStringOrNull("DeptCode");
                    b.debitAmount = r.getDecimal("DebitAmount");
                    b.creditAmount = r.getDecimal("CreditAmount");
                    b.balance = r.getDecimal("Balance");
                    return b;
                }, p("@Id", consolidationId));
    }

    /**
     * 連結精算表を組む。
     * 個別合算 → 消去 → 連結 の並びで、連結科目ごとに 1 行。
     */
    public List<ConsolWorksheetRow> getWorksheet(int consolidationId) {
        var accounts = listAccounts();
        var balances = listBalances(consolidationId);
        var elims = listEliminations(consolidationId);

        // C# の Dictionary (OrdinalIgnoreCase) と同じく、追加順を保ったまま大文字小文字を区別せずに引く
        var rows = new LinkedHashMap<String, ConsolWorksheetRow>();
        var keys = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (var a : accounts) {
            if (keys.containsKey(a.consolAccountCode))
                throw new IllegalArgumentException("同じキーを持つ項目が既に追加されています: " + a.consolAccountCode);
            keys.put(a.consolAccountCode, a.consolAccountCode);
            var row = new ConsolWorksheetRow();
            row.consolAccountCode = a.consolAccountCode;
            row.consolAccountName = a.consolAccountName;
            row.statementType = a.statementType;
            row.accountType = a.accountType;
            row.sectionName = a.sectionName;
            row.normalBalance = a.normalBalance;
            row.displayOrder = a.displayOrder;
            rows.put(a.consolAccountCode, row);
        }

        java.util.function.Function<String, ConsolWorksheetRow> find = code -> {
            var k = keys.get(code);
            return k == null ? null : rows.get(k);
        };

        for (var b : balances) {
            var row = find.apply(b.consolAccountCode);
            if (row == null) continue;
            row.byCompany.put(b.companyCode, row.byCompany.getOrDefault(b.companyCode, BigDecimal.ZERO).add(b.balance));
            row.simple = row.simple.add(b.balance);
        }

        for (var line : elims.stream().flatMap(e -> e.lines.stream()).toList()) {
            var row = find.apply(line.consolAccountCode);
            if (row == null) continue;
            if (line.isDebit()) row.elimDebit = row.elimDebit.add(line.amount);
            else row.elimCredit = row.elimCredit.add(line.amount);
        }

        return rows.values().stream()
                .filter(ConsolWorksheetRow::hasAnyValue)
                // C# 版の不具合を修正: C# は OrderByDescending(StatementType) で "PL" が "BS" より先に来ていた。
                // コメント (BS を先に) どおり、貸借対照表 → 損益計算書の順に並べる
                .sorted(Comparator.comparingInt((ConsolWorksheetRow r) -> "BS".equals(r.statementType) ? 0 : 1)   // BS を先に
                        .thenComparingInt(r -> r.displayOrder)
                        .thenComparing(r -> r.consolAccountCode))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    /** 連結損益計算書の要約。 */
    public ConsolProfitSummary getProfitSummary(int consolidationId) {
        var accounts = accountMap();
        var sheet = getWorksheet(consolidationId);
        var s = new ConsolProfitSummary();

        for (var row : sheet.stream().filter(r -> "PL".equals(r.statementType)).toList()) {
            var amount = row.consolidated();
            var acc = accounts.get(row.consolAccountCode);
            var section = acc != null && acc.sectionName != null ? acc.sectionName : row.sectionName;

            switch (section) {
                case "売上高" -> s.sales = s.sales.add(amount);
                case "売上原価" -> s.costOfSales = s.costOfSales.add(amount);
                case "販売費及び一般管理費" -> s.sga = s.sga.add(amount);
                case "営業外収益" -> s.nonOperatingIncome = s.nonOperatingIncome.add(amount);
                case "営業外費用" -> s.nonOperatingExpense = s.nonOperatingExpense.add(amount);
                case "特別利益" -> s.extraordinaryIncome = s.extraordinaryIncome.add(amount);
                case "特別損失" -> s.extraordinaryExpense = s.extraordinaryExpense.add(amount);
                case "法人税等" -> {
                    if (Codes.ConsolMinorityProfit.equals(row.consolAccountCode)) s.minorityProfit = s.minorityProfit.add(amount);
                    else s.incomeTax = s.incomeTax.add(amount);
                }
                default -> { }
            }
        }

        return s;
    }

    /** 連結貸借対照表 / 損益計算書を、表示用の行の並びで返す。 */
    public List<ConsolStatementRow> getStatement(int consolidationId, String statementType) {
        var sheet = getWorksheet(consolidationId).stream().filter(r -> Objects.equals(r.statementType, statementType)).toList();
        var result = new ArrayList<ConsolStatementRow>();

        var sections = sheet.stream().collect(Collectors.groupingBy(r -> r.sectionName, LinkedHashMap::new, Collectors.toList()));

        for (var section : sections.entrySet()) {
            var head = new ConsolStatementRow();
            head.sectionName = section.getKey();
            head.consolAccountName = section.getKey();
            head.isSubtotal = true;
            result.add(head);

            for (var row : section.getValue().stream().sorted(Comparator.comparingInt(r -> r.displayOrder)).toList()) {
                if (row.statementAmount().signum() == 0) continue;
                var line = new ConsolStatementRow();
                line.sectionName = section.getKey();
                line.consolAccountCode = row.consolAccountCode;
                line.consolAccountName = row.consolAccountName;
                line.amount = row.statementAmount();
                line.indent = 1;
                result.add(line);
            }

            var total = new ConsolStatementRow();
            total.sectionName = section.getKey();
            total.consolAccountName = section.getKey() + " 合計";
            total.amount = Dec.sum(section.getValue(), ConsolWorksheetRow::statementAmount);
            total.isSubtotal = true;
            result.add(total);
        }

        return result;
    }
}
