package kikan.core.services;

import kikan.core.data.AppSettings;
import kikan.core.data.ConnectionStrings;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.Company;
import kikan.core.models.CompanyUser;

import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static kikan.core.data.Database.p;

/**
 * グループ会社の管理。統制データベース (m_company) だけを見る。
 *
 * 業務データは会社ごとに別のデータベースにあり、このサービスは
 * 「どの会社が、どのデータベースを使うか」を答えるだけである。
 * 会社をまたいでデータを読むのは連結処理と統合 BI だけで、
 * そのときも会社ごとに接続を開き直す。
 */
public final class CompanyService {
    private final Database control;
    private final String baseConnectionString;

    public CompanyService(AppSettings settings) {
        baseConnectionString = settings.connectionString;
        control = new Database(settings.controlConnectionString());
    }

    public Database control() {
        return control;
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String CompanySelect = """

            SELECT CompanyCode, CompanyName, ShortName, DatabaseName, ServerName, ParentCompanyCode,
                   IsParent, OwnershipRatio, ConsolidationScope, CorporateNumber, InvoiceRegNo,
                   FiscalMonth, Address, Remarks, DisplayOrder, IsActive, RowVer
            FROM dbo.m_company""";

    private static Company map(Row r) throws SQLException {
        var c = new Company();
        c.companyCode = r.getString("CompanyCode");
        c.companyName = r.getString("CompanyName");
        c.shortName = r.getString("ShortName");
        c.databaseName = r.getString("DatabaseName");
        c.serverName = r.getStringOrNull("ServerName");
        c.parentCompanyCode = r.getStringOrNull("ParentCompanyCode");
        c.isParent = r.getBool("IsParent");
        c.ownershipRatio = r.getDecimal("OwnershipRatio");
        c.consolidationScope = r.getString("ConsolidationScope");
        c.corporateNumber = r.getStringOrNull("CorporateNumber");
        c.invoiceRegNo = r.getStringOrNull("InvoiceRegNo");
        c.fiscalMonth = r.getByte("FiscalMonth");   // TINYINT
        c.address = r.getStringOrNull("Address");
        c.remarks = r.getStringOrNull("Remarks");
        c.displayOrder = r.getInt("DisplayOrder");
        c.isActive = r.getBool("IsActive");
        c.rowVer = r.getBytes("RowVer");
        return c;
    }

    public List<Company> listCompanies() {
        return listCompanies(true);
    }

    public List<Company> listCompanies(boolean activeOnly) {
        return control.query(CompanySelect + """

                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                ORDER BY DisplayOrder, CompanyCode;""", CompanyService::map, p("@ActiveOnly", activeOnly));
    }

    public Company get(String companyCode) {
        return control.queryFirst(CompanySelect + " WHERE CompanyCode = @Code;", CompanyService::map, p("@Code", companyCode));
    }

    /** 連結の頂点になる会社。無ければ null。 */
    public Company getParent() {
        return control.queryFirst(CompanySelect + " WHERE IsParent = 1 AND IsActive = 1;", CompanyService::map);
    }

    /**
     * ログイン画面に出す会社。
     * m_company_user にその利用者の行が 1 件も無ければ、すべての会社を返す。
     */
    public List<Company> listSelectableCompanies(String loginId) {
        if (loginId == null || loginId.isBlank()) return listCompanies();

        var restricted = Conv.toInt(control.scalar(
                "SELECT COUNT(*) FROM dbo.m_company_user WHERE LoginId = @Id AND IsActive = 1;",
                p("@Id", loginId))) > 0;

        if (!restricted) return listCompanies();

        return control.query(CompanySelect + """

                WHERE IsActive = 1
                  AND CompanyCode IN (SELECT CompanyCode FROM dbo.m_company_user WHERE LoginId = @Id AND IsActive = 1)
                ORDER BY DisplayOrder, CompanyCode;""", CompanyService::map, p("@Id", loginId));
    }

    /*================================================================
     * 接続
     *==============================================================*/

    /** その会社の業務データベースへの接続文字列。 */
    public String connectionStringFor(Company company) {
        return ConnectionStrings.forServer(baseConnectionString, company.serverName, company.databaseName);
    }

    public Database databaseFor(Company company) {
        return new Database(connectionStringFor(company));
    }

    /** 接続できるか確かめる。成功なら null、失敗ならメッセージ。 */
    public String testCompany(Company company) {
        try {
            var db = databaseFor(company);
            var error = db.testConnection();
            if (error != null) return describeConnectionError(company, error);

            // テーブルが作られているかどうかまで見る
            var hasTables = Conv.toInt(db.scalar(
                    "SELECT COUNT(*) FROM sys.tables WHERE name = N'm_user';"));
            return hasTables > 0
                    ? null
                    : "データベース '" + company.databaseName + "' はありますが、テーブルがありません。"
                      + " [データベースを作成] で作れます。";
        } catch (Exception ex) {
            return describeConnectionError(company, ex.getMessage());
        }
    }

    /**
     * 接続の失敗を、読んで次の行動が分かる文言にする。
     *
     * SQL Server は「データベースがまだ無い」ことを
     * 「このログインで要求されたデータベースを開けません。ログインに失敗しました」と言う。
     * そのまま出すと権限の問題に見えるが、実際は作っていないだけのことが多い。
     * メッセージの文字を読むのではなく、master に聞いて有無を確かめる
     * (文言は SQL Server の言語設定で変わるため)。
     */
    private String describeConnectionError(Company company, String raw) {
        try {
            var master = new Database(
                    ConnectionStrings.forServer(baseConnectionString, company.serverName, "master"));

            var exists = Conv.toInt(master.scalar(
                    "SELECT COUNT(*) FROM sys.databases WHERE name = @Name;",
                    p("@Name", company.databaseName))) > 0;

            if (!exists) {
                return "データベース '" + company.databaseName + "' がまだありません。"
                        + " [データベースを作成] で作成してください。";
            }
        } catch (Exception ex) {
            // master にも繋げないなら、元のメッセージのほうが手がかりになる
        }

        return raw;
    }

    /** 一覧の各社について接続を確かめ、connectionError に結果を入れて返す。 */
    public List<Company> listWithStatus() {
        var list = listCompanies(false);
        for (var c : list) c.connectionError = testCompany(c);
        return list;
    }

    /*================================================================
     * 更新
     *==============================================================*/

    public void save(Company c) {
        validate(c);

        var exists = Conv.toInt(control.scalar(
                "SELECT COUNT(*) FROM dbo.m_company WHERE CompanyCode = @Code;", p("@Code", c.companyCode))) > 0;

        if (exists) {
            control.execute("""

                    UPDATE dbo.m_company
                    SET CompanyName = @Name, ShortName = @Short, DatabaseName = @Db, ServerName = @Server,
                        ParentCompanyCode = @Parent, IsParent = @IsParent, OwnershipRatio = @Ratio,
                        ConsolidationScope = @Scope, CorporateNumber = @CorpNo, InvoiceRegNo = @InvNo,
                        FiscalMonth = @FM, Address = @Addr, Remarks = @Remarks,
                        DisplayOrder = @Order, IsActive = @Active, UpdatedAt = SYSDATETIME()
                    WHERE CompanyCode = @Code;""", parameters(c));
        } else {
            control.execute("""

                    INSERT INTO dbo.m_company
                     (CompanyCode, CompanyName, ShortName, DatabaseName, ServerName, ParentCompanyCode,
                      IsParent, OwnershipRatio, ConsolidationScope, CorporateNumber, InvoiceRegNo,
                      FiscalMonth, Address, Remarks, DisplayOrder, IsActive)
                    VALUES (@Code, @Name, @Short, @Db, @Server, @Parent, @IsParent, @Ratio, @Scope,
                            @CorpNo, @InvNo, @FM, @Addr, @Remarks, @Order, @Active);""", parameters(c));
        }

        // 連結の頂点は 1 社だけ
        if (c.isParent) {
            control.execute("UPDATE dbo.m_company SET IsParent = 0 WHERE CompanyCode <> @Code;",
                    p("@Code", c.companyCode));
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static Database.Param[] parameters(Company c) {
        return new Database.Param[] {
            p("@Code", c.companyCode),
            p("@Name", c.companyName),
            p("@Short", c.shortName),
            p("@Db", c.databaseName),
            p("@Server", blankToNull(c.serverName)),
            p("@Parent", blankToNull(c.parentCompanyCode)),
            p("@IsParent", c.isParent),
            p("@Ratio", c.ownershipRatio),
            p("@Scope", c.consolidationScope),
            p("@CorpNo", blankToNull(c.corporateNumber)),
            p("@InvNo", blankToNull(c.invoiceRegNo)),
            p("@FM", c.fiscalMonth),
            p("@Addr", blankToNull(c.address)),
            p("@Remarks", blankToNull(c.remarks)),
            p("@Order", c.displayOrder),
            p("@Active", c.isActive),
        };
    }

    private void validate(Company c) {
        if (c.companyCode == null || c.companyCode.isBlank())
            throw new BusinessException("会社コードを入力してください。");
        if (c.companyName == null || c.companyName.isBlank())
            throw new BusinessException("会社名を入力してください。");
        if (c.databaseName == null || c.databaseName.isBlank())
            throw new BusinessException("データベース名を入力してください。");
        if (c.ownershipRatio.signum() <= 0 || c.ownershipRatio.compareTo(java.math.BigDecimal.valueOf(100)) > 0)
            throw new BusinessException("持株比率は 0 より大きく 100 以下で入力してください。");
        if (c.fiscalMonth < 1 || c.fiscalMonth > 12)
            throw new BusinessException("決算月は 1 〜 12 で入力してください。");
        if (c.parentCompanyCode != null && !c.parentCompanyCode.isBlank() && c.parentCompanyCode.equals(c.companyCode))
            throw new BusinessException("自分自身を親会社にはできません。");

        // 同じデータベースを 2 社が使うと、データが混ざる
        var dup = control.queryFirst(
                "SELECT CompanyCode FROM dbo.m_company WHERE DatabaseName = @Db AND CompanyCode <> @Code;",
                r -> r.getString(0), p("@Db", c.databaseName), p("@Code", c.companyCode));
        if (dup != null)
            throw new BusinessException("データベース '" + c.databaseName + "' は会社 " + dup + " が使っています。会社ごとに別のデータベースが必要です。");
    }

    /*================================================================
     * 会社ごとのログイン許可
     *==============================================================*/

    public List<CompanyUser> listCompanyUsers(String companyCode) {
        return control.query("""

                SELECT CompanyCode, LoginId, IsActive FROM dbo.m_company_user
                WHERE CompanyCode = @Code ORDER BY LoginId;""",
                r -> {
                    var u = new CompanyUser();
                    u.companyCode = r.getString("CompanyCode");
                    u.loginId = r.getString("LoginId");
                    u.isActive = r.getBool("IsActive");
                    return u;
                }, p("@Code", companyCode));
    }

    public void setCompanyUsers(String companyCode, Iterable<String> loginIds) {
        control.inTransaction(tx -> {
            Database.execute(tx, "DELETE FROM dbo.m_company_user WHERE CompanyCode = @Code;",
                    p("@Code", companyCode));
            var ids = new LinkedHashSet<String>();
            for (var x : loginIds) if (x != null && !x.isBlank()) ids.add(x);
            for (var id : ids) {
                Database.execute(tx,
                        "INSERT INTO dbo.m_company_user (CompanyCode, LoginId) VALUES (@Code, @Id);",
                        p("@Code", companyCode), p("@Id", id.strip()));
            }
        });
    }

    /*================================================================
     * 統制設定
     *==============================================================*/

    /** 統制設定 (キーは大文字小文字を区別しない)。 */
    public Map<String, String> loadConfig() {
        var dict = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (var e : control.query(
                "SELECT ConfigKey, ConfigValue FROM dbo.m_control_config;",
                r -> Map.entry(r.getString(0), r.getString(1)))) {
            dict.put(e.getKey(), e.getValue());
        }
        return dict;
    }

    public String groupName() {
        var v = loadConfig().get("GROUP_NAME");
        return v != null ? v : "グループ";
    }
}
