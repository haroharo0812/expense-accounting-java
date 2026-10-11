package kikan.app;

import kikan.core.data.AppSettings;
import kikan.core.data.Database;
import kikan.core.models.Codes;
import kikan.core.models.Company;
import kikan.core.models.User;
import kikan.core.services.*;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

/**
 * アプリケーション全体で共有する状態とサービス群 (C# 版 Session と同じ)。
 *
 * C# のプロパティ {@code Session.Expense} は、Java ではフィールド {@code session.expense}。
 * 計算するもの ({@code CurrentUser} / {@code CanSee} / {@code Config} など) はメソッド。
 */
public final class Session {

    public Session(AppSettings settings) {
        this.settings = settings;

        // 統制データベース (グループ会社・分散処理) は会社を切り替えても変わらない
        companies = new CompanyService(settings);
        provisioner = new CompanyProvisioner(settings);
        cluster = new ClusterService(settings);
        entra = new EntraAuthService(settings);
        mail = new MailNotifier(settings);

        // 会社が決まるまでは既定の接続を使う。ログイン画面で会社を選ぶと差し替わる。
        db = new Database(settings.connectionString);
        buildServices();
    }

    /**
     * 業務サービスを、いま選ばれている会社のデータベースで作り直す。
     * 会社を切り替えるたびに呼ぶ。
     */
    private void buildServices() {
        audit = new AuditService(db);
        master = new MasterService(db, audit);
        auth = new AuthService(db, audit);
        expense = new ExpenseService(db, audit, master);
        journal = new JournalService(db, audit);
        expenseJournal = new ExpenseJournalService(db, audit, expense);
        report = new ReportService(db, master);
        payment = new PaymentService(db, audit);
        closing = new ClosingService(db, audit, master, report);
        features = new FeatureService(db, audit);
        general = new GeneralRequestService(db, audit);
        evidence = new EvidenceService(db, audit, settings);
        quotation = new QuotationService(db, audit, master);
        order = new PurchaseOrderService(db, audit, master, quotation);
        invoice = new InvoiceService(db, audit, master);
        receipt = new ReceiptService(db, audit, master, invoice);
        edi = new EdiService(db, audit, master, order, mail);
        taxReturn = new TaxReturnService(db, audit, master, report);
        product = new ProductService(db, audit, master);
        salesQuote = new SalesQuotationService(db, audit, master, product);
        projects = new ProjectService(db, audit, master);
        projectBudget = new ProjectBudgetService(db, audit, master);
        projectLabor = new ProjectLaborService(db, audit, master);
        allocation = new AllocationService(db, audit, master);
        inventory = new InventoryService(db, audit);
        manufacturing = new ManufacturingService(db, audit, master, product);
        bulletin = new BulletinService(db, audit);
        tasks = new TaskService(db, audit);
        employees = new EmployeeService(db, audit);
        payroll = new PayrollService(db, audit, employees);
        assignments = new AssignmentService(db, audit);
        budgets = new BudgetService(db, audit);
        management = new ManagementAccountingService(db, master);
        biExport = new BiExportService(db, audit, master);

        /*--- 追加機能 (グループ会社・工事・製造) ---*/
        consolidation = new ConsolidationService(db, audit, master, companies);
        groupBi = new GroupBiService(companies);
        keishin = new KeishinService(db, audit, master);
        estimates = new EstimateService(db, audit, master);
        acceptance = new OrderAcceptanceService(db, audit, master);
        production = new ProductionService(db, audit, master, product, inventory);

        /*--- 期日管理・明細検索 ---*/
        notes = new NoteService(db, audit, master);
        dueSchedule = new DueScheduleService(db);
        detailSearch = new DetailSearchService(db);

        /*--- 表示レイアウト (BI 画面・帳票) ---*/
        layouts = new LayoutService(db, audit);

        /*--- EB データ (銀行の入出金明細) の取り込み ---*/
        ebImport = new EbImportService(db, audit, master, invoice, receipt);

        /*--- データベースの負荷と使用状況 ---*/
        dbStat = new DbStatService(db, audit, master);

        /*--- 製造小売 (SPA)・導入残高・デモデータの切替 ---*/
        spa = new SpaService(db, audit);
        opening = new OpeningService(db, audit);
        demoData = new DemoDataService(db, audit);
    }

    /**
     * 会社を切り替える。業務データは会社ごとに別のデータベースにあるため、
     * 接続を差し替えてサービスをすべて作り直す。
     * ログイン中の利用者と、読み込み済みの設定は破棄する。
     */
    public void switchCompany(Company company) {
        if (company == null) throw new IllegalArgumentException("company");
        currentCompany = company;
        db = companies.databaseFor(company);

        currentUser = null;
        visibleFeatures = null;
        config = null;

        buildServices();
    }

    public final AppSettings settings;
    public Database db;

    /*----------------------------------------------------------------
     * グループ会社 : 統制データベース側。会社を切り替えても作り直さない。
     *--------------------------------------------------------------*/

    public final CompanyService companies;

    /** 会社のデータベースを作る。グループ会社の画面から使う。 */
    public final CompanyProvisioner provisioner;
    public final ClusterService cluster;

    /** いま開いている会社。ログイン画面で選ぶまでは null。 */
    public Company currentCompany;

    /** この会社が連結の頂点 (親会社) か。連結メニューの出し分けに使う。 */
    public boolean isParentCompany() {
        return currentCompany != null && currentCompany.isParent;
    }

    public String companyLabel() {
        return currentCompany == null ? "" : currentCompany.companyName;
    }

    public AuditService audit;
    public MasterService master;

    /*--- 期日管理 (手形・でんさい・ファクタリング) と明細検索 ---*/
    public NoteService notes;
    public DueScheduleService dueSchedule;
    public DetailSearchService detailSearch;
    public AuthService auth;
    public ExpenseService expense;
    public JournalService journal;
    public ExpenseJournalService expenseJournal;
    public ReportService report;
    public PaymentService payment;
    public ClosingService closing;
    public FeatureService features;
    public GeneralRequestService general;
    public EvidenceService evidence;
    public QuotationService quotation;
    public PurchaseOrderService order;
    public final EntraAuthService entra;
    public InvoiceService invoice;
    public ReceiptService receipt;
    public final MailNotifier mail;
    public EdiService edi;
    public TaxReturnService taxReturn;
    public ProductService product;
    public SalesQuotationService salesQuote;
    public ProjectService projects;
    public ProjectBudgetService projectBudget;
    public ProjectLaborService projectLabor;
    public AllocationService allocation;
    public InventoryService inventory;
    public ManufacturingService manufacturing;
    public BulletinService bulletin;
    public TaskService tasks;
    public EmployeeService employees;
    public PayrollService payroll;
    public AssignmentService assignments;
    public BudgetService budgets;
    public ManagementAccountingService management;
    public BiExportService biExport;

    /** BI 画面と帳票の表示レイアウト。 */
    public LayoutService layouts;

    /** EB データ (銀行の入出金明細) の取り込みと、入金への引き当て。 */
    public EbImportService ebImport;

    /** テーブルの負荷と、データベース使用状況の記録。 */
    public DbStatService dbStat;

    /*----------------------------------------------------------------
     * 追加機能
     *--------------------------------------------------------------*/

    /** 連結決算。親会社でログインしたときだけ意味を持つ。 */
    public ConsolidationService consolidation;

    /** 統合 BI と連結税務。会社をまたいで読む。 */
    public GroupBiService groupBi;

    /** 経営事項審査。 */
    public KeishinService keishin;

    /** 積算。 */
    public EstimateService estimates;

    /** 発注書と請書。 */
    public OrderAcceptanceService acceptance;

    /** 生産計画・所要量計算・外注加工・設備負荷。 */
    public ProductionService production;

    /** 製造小売 (SPA)。店舗・店舗在庫・販売計画・消化率。 */
    public SpaService spa;

    /** 導入開始前の残高登録。 */
    public OpeningService opening;

    /** デモデータの切替。 */
    public DemoDataService demoData;

    private User currentUser;
    private Set<String> visibleFeatures;

    /** ログイン中の利用者。未ログインの状態で参照すると例外。 */
    public User currentUser() {
        if (currentUser == null) throw new IllegalStateException("ログインしていません。");
        return currentUser;
    }

    public boolean isLoggedIn() {
        return currentUser != null;
    }

    public void setUser(User user) {
        currentUser = user;
        visibleFeatures = null;
    }

    public void clearUser() {
        currentUser = null;
        visibleFeatures = null;
    }

    /*----------------------------------------------------------------
     * 機能の表示制御
     *--------------------------------------------------------------*/

    /** ログイン中の利用者に表示する機能キー。 */
    public Set<String> visibleFeatures() {
        if (visibleFeatures == null) visibleFeatures = features.getVisibleKeys(currentUser(), isParentCompany());
        return visibleFeatures;
    }

    public boolean canSee(String featureKey) {
        return visibleFeatures().contains(featureKey);
    }

    public void reloadFeatures() {
        visibleFeatures = null;
    }

    /*----------------------------------------------------------------
     * よく使う設定値のキャッシュ
     *--------------------------------------------------------------*/

    private Map<String, String> config;

    public Map<String, String> config() {
        if (config == null) config = master.loadConfig();
        return config;
    }

    public void reloadConfig() {
        config = master.loadConfig();
    }

    public String companyName() {
        var v = config().get(Codes.CfgCompanyName);
        return v == null ? "" : v;
    }

    public int currentFiscalYear() {
        var v = config().get(Codes.CfgCurrentFiscalYear);
        if (v != null) {
            try {
                return Integer.parseInt(v.trim());
            } catch (NumberFormatException ignored) {
                // 下で今日から決める
            }
        }
        var today = LocalDate.now();
        return today.getMonthValue() >= 4 ? today.getYear() : today.getYear() - 1;
    }
}
