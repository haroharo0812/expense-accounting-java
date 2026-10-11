package kikan.core.models;

import java.util.List;

/** コード値の定義。DB の CHECK 制約と一致させること。 */
public final class Codes {
    private Codes() { }

    /*--- ロール ---*/
    public static final String RoleEmployee = "EMPLOYEE";
    public static final String RoleManager = "MANAGER";
    public static final String RoleAccounting = "ACCOUNTING";
    public static final String RoleExecutive = "EXECUTIVE";
    public static final String RoleAdmin = "ADMIN";

    /*--- 経費申請ステータス ---*/
    public static final String ReqDraft = "DRAFT";
    public static final String ReqPending = "PENDING";
    public static final String ReqReturned = "RETURNED";
    public static final String ReqRejected = "REJECTED";
    public static final String ReqCanceled = "CANCELED";
    public static final String ReqApproved = "APPROVED";
    public static final String ReqJournalized = "JOURNALIZED";
    public static final String ReqPaid = "PAID";

    /*--- 支払方法 ---*/
    public static final String PayReimburse = "REIMBURSE";
    public static final String PayAdvance = "ADVANCE";
    public static final String PayCard = "CARD";

    /*--- 承認タスク ---*/
    public static final String TaskWaiting = "WAITING";
    public static final String TaskApproved = "APPROVED";
    public static final String TaskRejected = "REJECTED";
    public static final String TaskReturned = "RETURNED";
    public static final String TaskSkipped = "SKIPPED";

    public static final String ApproverDeptManager = "DEPT_MANAGER";
    public static final String ApproverRole = "ROLE";
    public static final String ApproverUser = "USER";

    /*--- 承認履歴アクション ---*/
    public static final String ActSubmit = "SUBMIT";
    public static final String ActApprove = "APPROVE";
    public static final String ActReject = "REJECT";
    public static final String ActReturn = "RETURN";
    public static final String ActCancel = "CANCEL";
    public static final String ActJournal = "JOURNAL";
    public static final String ActPay = "PAY";

    /*--- 仕訳 ---*/
    public static final String JnlNormal = "NORMAL";
    public static final String JnlExpense = "EXPENSE";
    public static final String JnlPayment = "PAYMENT";
    public static final String JnlAdjust = "ADJUST";
    public static final String JnlTransfer = "TRANSFER";
    public static final String JnlCarry = "CARRY";

    public static final String JnlDraft = "DRAFT";
    public static final String JnlPosted = "POSTED";
    public static final String JnlReversed = "REVERSED";

    public static final char Debit = 'D';
    public static final char Credit = 'C';

    /*--- 債務・支払 ---*/
    public static final String PayableOpen = "OPEN";
    public static final String PayablePartial = "PARTIAL";
    public static final String PayablePaid = "PAID";
    public static final String PayableCanceled = "CANCELED";

    public static final String PayeeEmployee = "EMPLOYEE";
    public static final String PayeePartner = "PARTNER";

    public static final String PaymentDraft = "DRAFT";
    public static final String PaymentConfirmed = "CONFIRMED";
    public static final String PaymentCanceled = "CANCELED";

    /*--- 見積 ---*/
    public static final String QuoDraft = "DRAFT";
    public static final String QuoReceived = "RECEIVED";
    public static final String QuoAdopted = "ADOPTED";
    public static final String QuoRejected = "REJECTED";

    /*--- 発注 ---*/
    public static final String PoDraft = "DRAFT";
    public static final String PoOrdered = "ORDERED";
    public static final String PoReceived = "RECEIVED";
    public static final String PoCanceled = "CANCELED";

    /*--- 請求 ---*/
    public static final String InvDraft = "DRAFT";
    public static final String InvIssued = "ISSUED";
    public static final String InvPartial = "PARTIAL";
    public static final String InvPaid = "PAID";
    public static final String InvCanceled = "CANCELED";

    /*--- 入金 ---*/
    public static final String RcpDraft = "DRAFT";
    public static final String RcpConfirmed = "CONFIRMED";
    public static final String RcpCanceled = "CANCELED";

    /*--- 商品 (物販) ---*/
    public static final String ProductSingle = "SINGLE";
    public static final String ProductSet = "SET";
    public static final String ProductProcessed = "PROCESSED";

    /*--- 販売見積 (物販) ---*/
    public static final String SqDraft = "DRAFT";
    public static final String SqSubmitted = "SUBMITTED";
    public static final String SqAccepted = "ACCEPTED";
    public static final String SqLost = "LOST";
    public static final String SqExpired = "EXPIRED";
    public static final String SqCanceled = "CANCELED";

    /*--- 業態 ---*/
    public static final String BizRetail = "RETAIL";
    public static final String BizConstruction = "CONSTRUCTION";
    public static final String BizManufacturing = "MANUFACTURING";

    /*--- 工事 ---*/
    public static final String PjPlanned = "PLANNED";
    public static final String PjOrdered = "ORDERED";
    public static final String PjActive = "ACTIVE";
    public static final String PjDone = "DONE";
    public static final String PjClosed = "CLOSED";
    public static final String PjCanceled = "CANCELED";

    public static final String RecogCompleted = "COMPLETED";
    public static final String RecogPercentage = "PERCENTAGE";

    /*--- 原価区分 ---*/
    public static final String CostMaterial = "MATERIAL";
    public static final String CostLabor = "LABOR";
    public static final String CostSubcon = "SUBCON";
    public static final String CostMachine = "MACHINE"; // 積算で使う機械経費
    public static final String CostExpense = "EXPENSE";

    /*--- 実行予算・出来高 ---*/
    public static final String BudgetDraft = "DRAFT";
    public static final String BudgetFixed = "FIXED";

    /*--- 配賦 ---*/
    public static final String BasisCost = "COST";
    public static final String BasisLabor = "LABOR";
    public static final String BasisBudget = "BUDGET";
    public static final String BasisEqual = "EQUAL";

    public static final String AllocDraft = "DRAFT";
    public static final String AllocPosted = "POSTED";
    public static final String AllocCanceled = "CANCELED";

    /*--- 製造ロット ---*/
    public static final String LotPlanned = "PLANNED";
    public static final String LotReleased = "RELEASED";
    public static final String LotWip = "WIP";
    public static final String LotSemi = "SEMI";
    public static final String LotFinished = "FINISHED";
    public static final String LotCanceled = "CANCELED";

    /*--- 工程実績 ---*/
    public static final String ProcWaiting = "WAITING";
    public static final String ProcRunning = "RUNNING";
    public static final String ProcDone = "DONE";
    public static final String ProcSkipped = "SKIPPED";

    /*--- 在庫の状態 ---*/
    public static final String StockMaterial = "MATERIAL";
    public static final String StockWip = "WIP";
    public static final String StockSemi = "SEMI";
    public static final String StockFinished = "FINISHED";

    public static final String MoveIn = "IN";
    public static final String MoveOut = "OUT";
    public static final String MoveAdjust = "ADJUST";

    /*--- FAX 送信 ---*/
    public static final String FaxQueued = "QUEUED";
    public static final String FaxSent = "SENT";
    public static final String FaxFailed = "FAILED";

    /*--- 掲示板 ---*/
    public static final String BoardNotice = "NOTICE";
    public static final String BoardRule = "RULE";
    public static final String BoardSystem = "SYSTEM";
    public static final String BoardEvent = "EVENT";
    public static final String BoardOther = "OTHER";

    public static final String ImpNormal = "NORMAL";
    public static final String ImpHigh = "HIGH";
    public static final String ImpUrgent = "URGENT";

    public static final String BoardDraft = "DRAFT";
    public static final String BoardPublished = "PUBLISHED";
    public static final String BoardClosed = "CLOSED";

    public static final String TargetAll = "ALL";
    public static final String TargetDept = "DEPT";
    public static final String TargetRole = "ROLE";
    public static final String TargetUser = "USER";

    /*--- 作業依頼 (承認タスクとは別物なので Work 接頭辞にする) ---*/
    public static final String WorkNew = "NEW";
    public static final String WorkAssigned = "ASSIGNED";
    public static final String WorkInProgress = "IN_PROGRESS";
    public static final String WorkReview = "REVIEW";
    public static final String WorkDone = "DONE";
    public static final String WorkClosed = "CLOSED";
    public static final String WorkCanceled = "CANCELED";

    public static final String PrioLow = "LOW";
    public static final String PrioNormal = "NORMAL";
    public static final String PrioHigh = "HIGH";
    public static final String PrioUrgent = "URGENT";

    /*--- 人事 ---*/
    public static final String EmpRegular = "REGULAR"; // 正社員
    public static final String EmpContract = "CONTRACT"; // 契約社員
    public static final String EmpPart = "PART"; // パート・アルバイト
    public static final String EmpOfficer = "OFFICER"; // 役員

    public static final String EmpActive = "ACTIVE"; // 在籍
    public static final String EmpLeave = "LEAVE"; // 休職
    public static final String EmpRetired = "RETIRED"; // 退職

    public static final String GenderMale = "MALE";
    public static final String GenderFemale = "FEMALE";
    public static final String GenderOther = "OTHER";

    /*--- 人事異動の種別 ---*/
    public static final String HrHire = "HIRE";
    public static final String HrTransfer = "TRANSFER";
    public static final String HrPromote = "PROMOTE";
    public static final String HrDemote = "DEMOTE";
    public static final String HrLeave = "LEAVE";
    public static final String HrReturn = "RETURN";
    public static final String HrRetire = "RETIRE";
    public static final String HrSalary = "SALARY";

    /*--- 給与 ---*/
    public static final String PayEarning = "EARNING"; // 支給
    public static final String PayDeduction = "DEDUCTION"; // 控除

    public static final String PayFixed = "FIXED"; // 社員ごとの固定額
    public static final String PayManual = "MANUAL"; // 毎月入力
    public static final String PayAuto = "AUTO"; // 計算で求める

    public static final String PayrollDraft = "DRAFT";
    public static final String PayrollFixed = "FIXED";

    public static final String SlipDraft = "DRAFT";
    public static final String SlipFixed = "FIXED";

    /*--- 支給控除項目コード (計算で使う既定の項目) ---*/
    public static final String ItemBasic = "BASIC"; // 基本給
    public static final String ItemPosition = "POSITION"; // 役職手当
    public static final String ItemOvertime = "OVERTIME"; // 時間外手当
    public static final String ItemCommute = "COMMUTE"; // 通勤手当 (非課税)
    public static final String ItemHealth = "HEALTH"; // 健康保険料
    public static final String ItemPension = "PENSION"; // 厚生年金保険料
    public static final String ItemEmpIns = "EMPINS"; // 雇用保険料
    public static final String ItemIncomeTax = "INCOMETAX"; // 源泉所得税
    public static final String ItemResTax = "RESTAX"; // 住民税

    /*--- 人員手配 ---*/
    public static final String AsgProject = "PROJECT"; // 工事
    public static final String AsgLot = "LOT"; // 製造ロット
    public static final String AsgTask = "TASK"; // 作業依頼

    public static final String AsgPlanned = "PLANNED";
    public static final String AsgConfirmed = "CONFIRMED";
    public static final String AsgDone = "DONE";
    public static final String AsgCanceled = "CANCELED";

    /*--- BI (予算・管理会計・分析用データ) ---*/
    /* 予算の状態は工事の実行予算と同じ DRAFT / FIXED を使う (Codes.BudgetDraft / BudgetFixed) */

    /* 費用の性質。限界利益と損益分岐点を出すのに使う */
    public static final String CostVariable = "VARIABLE";
    public static final String CostFixed = "FIXED";
    public static final String CostNone = "NONE";

    public static final String SnapRunning = "RUNNING";
    public static final String SnapSuccess = "SUCCESS";
    public static final String SnapFailed = "FAILED";

    /*--- 期間・年度 ---*/
    public static final String PeriodOpen = "OPEN";
    public static final String PeriodClosed = "CLOSED";
    public static final String YearOpen = "OPEN";
    public static final String YearClosing = "CLOSING";
    public static final String YearClosed = "CLOSED";

    /*--- 勘定科目 ---*/
    public static final int TypeAsset = 1;
    public static final int TypeLiability = 2;
    public static final int TypeEquity = 3;
    public static final int TypeRevenue = 4;
    public static final int TypeExpense = 5;

    public static final String StBs = "BS";
    public static final String StPl = "PL";

    /*--- システム設定キー ---*/
    public static final String CfgCompanyName = "COMPANY_NAME";
    public static final String CfgCurrentFiscalYear = "CURRENT_FISCAL_YEAR";
    public static final String CfgExpenseDeadline = "EXPENSE_DEADLINE_DAYS";
    public static final String CfgTaxRounding = "TAX_ROUNDING";
    public static final String CfgAccCash = "ACC_CASH";
    public static final String CfgAccBank = "ACC_BANK";
    public static final String CfgAccAdvance = "ACC_ADVANCE";
    public static final String CfgAccReceivableOther = "ACC_RECEIVABLE_OTHER";
    public static final String CfgAccInputTax = "ACC_INPUT_TAX";
    public static final String CfgAccPayableOther = "ACC_PAYABLE_OTHER";
    public static final String CfgAccIncomeSummary = "ACC_INCOME_SUMMARY";
    public static final String CfgAccRetainedEarn = "ACC_RETAINED_EARNINGS";

    /** この金額以上の発注は、承認済みの申請への紐づけを必須にする。 */
    public static final String CfgOrderRequestRequired = "ORDER_REQUEST_REQUIRED_AMOUNT";

    public static final String CfgAccReceivable = "ACC_RECEIVABLE";
    public static final String CfgAccSales = "ACC_SALES";
    public static final String CfgAccOutputTax = "ACC_OUTPUT_TAX";
    public static final String CfgAccBankFee = "ACC_BANK_FEE";
    public static final String CfgAccSuspenseReceipt = "ACC_SUSPENSE_RECEIPT";

    /*--- 期日管理 (手形・でんさい・ファクタリング) ---*/
    public static final String CfgAccNoteReceivable = "ACC_NOTE_RECEIVABLE";
    public static final String CfgAccNotePayable = "ACC_NOTE_PAYABLE";
    public static final String CfgAccDensaiReceivable = "ACC_DENSAI_RECEIVABLE";
    public static final String CfgAccDensaiPayable = "ACC_DENSAI_PAYABLE";
    public static final String CfgAccNoteDishonored = "ACC_NOTE_DISHONORED";
    public static final String CfgAccNoteSaleLoss = "ACC_NOTE_SALE_LOSS";

    /** 期日管理で「まもなく期日」として色を付ける日数。 */
    public static final String CfgNoteAlertDays = "NOTE_ALERT_DAYS";

    /** 期日予定表で先まで見る月数。 */
    public static final String CfgDueScheduleMonths = "DUE_SCHEDULE_MONTHS";

    public static final String CfgAccCogs = "ACC_COGS";
    public static final String CfgProductSalesTax = "PRODUCT_SALES_TAX";
    public static final String CfgProductPurchaseTax = "PRODUCT_PURCHASE_TAX";

    /** 目標粗利率(%)。販売見積がこれを下回ると画面で注意を出す。 */
    public static final String CfgTargetMarginRate = "SALES_TARGET_MARGIN_RATE";

    /** 有効な業態の CSV。ここに無い業態のメニューは出さない。 */
    public static final String CfgBusinessTypes = "BUSINESS_TYPES";

    public static final String CfgAccProjectWip = "ACC_PROJECT_WIP";
    public static final String CfgAccProjectSales = "ACC_PROJECT_SALES";
    public static final String CfgAccProjectCogs = "ACC_PROJECT_COGS";
    public static final String CfgAccProjectAdvance = "ACC_PROJECT_ADVANCE";
    public static final String CfgAccLaborTransfer = "ACC_LABOR_TRANSFER";
    public static final String CfgProjectDefaultRate = "PROJECT_DEFAULT_RATE";

    public static final String CfgAccMaterial = "ACC_MATERIAL";
    public static final String CfgAccWip = "ACC_WIP";
    public static final String CfgAccSemi = "ACC_SEMI";
    public static final String CfgAccFinished = "ACC_FINISHED";

    /*--- 給与計算のパラメータ ---*/
    public static final String CfgPayHealthRate = "PAY_HEALTH_RATE";
    public static final String CfgPayCareRate = "PAY_CARE_RATE";
    public static final String CfgPayCareAge = "PAY_CARE_AGE";
    public static final String CfgPayPensionRate = "PAY_PENSION_RATE";
    public static final String CfgPayEmpInsRate = "PAY_EMPLOYMENT_RATE";
    public static final String CfgPayOvertimeRate = "PAY_OVERTIME_RATE";
    public static final String CfgPayMonthlyHours = "PAY_MONTHLY_HOURS";
    public static final String CfgPayBasicDeduction = "PAY_BASIC_DEDUCTION";
    public static final String CfgPayDependentDed = "PAY_DEPENDENT_DEDUCTION";
    public static final String CfgAccSalary = "ACC_SALARY";
    public static final String CfgAccOfficerSalary = "ACC_OFFICER_SALARY";
    public static final String CfgAccLegalWelfare = "ACC_LEGAL_WELFARE";
    public static final String CfgAccDeposit = "ACC_DEPOSIT";

    /** 1 人が同じ日に手配される稼働率の上限(%)。超えると画面で注意を出す。 */
    public static final String CfgAssignMaxRate = "ASSIGN_MAX_RATE";

    /*--- BI ---*/
    public static final String CfgBiTargetServer = "BI_TARGET_SERVER";
    public static final String CfgBiTargetDatabase = "BI_TARGET_DATABASE";
    public static final String CfgBiTargetAuth = "BI_TARGET_AUTH";
    public static final String CfgBiTargetUser = "BI_TARGET_USER";
    public static final String CfgBiTargetPassword = "BI_TARGET_PASSWORD";
    public static final String CfgBiTargetTables = "BI_TARGET_TABLES";

    /** 目標限界利益率(%)。管理会計の画面でこれを下回ると注意を出す。 */
    public static final String CfgBiMarginRate = "BI_TARGET_MARGIN_RATE";

    public static final String DeptCommon = "*";

    /*--- 機能キー (m_feature.FeatureKey) ---*/
    public static final class Features {
        private Features() { }

        public static final String Dashboard = "dashboard";
        public static final String ExpenseList = "expense.list";
        public static final String ExpenseNew = "expense.new";
        public static final String GeneralList = "general.list";
        public static final String GeneralNew = "general.new";
        public static final String Approval = "approval";
        public static final String AccJournalize = "acc.journalize";
        public static final String AccVoucher = "acc.voucher";
        public static final String AccJournal = "acc.journal";
        public static final String AccPayable = "acc.payable";
        public static final String RepTrial = "rep.trial";
        public static final String RepLedger = "rep.ledger";
        public static final String RepStatement = "rep.statement";
        public static final String RepExpense = "rep.expense";
        public static final String Closing = "closing";
        public static final String ProcQuotation = "proc.quotation";
        public static final String ProcOrder = "proc.order";
        public static final String ArInvoice = "ar.invoice";
        public static final String ArReceipt = "ar.receipt";
        public static final String ProcEdi = "proc.edi";
        public static final String TaxReturn = "tax.return";
        public static final String SalesProduct = "sales.product";
        public static final String SalesQuote = "sales.quotation";
        public static final String SalesProfit = "sales.profit";
        public static final String ConstProject = "const.project";
        public static final String ConstLabor = "const.labor";
        public static final String ConstProgress = "const.progress";
        public static final String ConstCost = "const.cost";
        public static final String MfgLot = "mfg.lot";
        public static final String MfgInventory = "mfg.inventory";
        public static final String MfgProcess = "mfg.process";
        public static final String Board = "board";
        public static final String Task = "task";
        public static final String HrEmployee = "hr.employee";
        public static final String HrPayroll = "hr.payroll";
        public static final String HrWithholding = "hr.withholding";
        public static final String HrAssignment = "hr.assignment";
        public static final String BiBudget = "bi.budget";
        public static final String BiVariance = "bi.variance";
        public static final String BiManagement = "bi.management";
        public static final String BiDashboard = "bi.dashboard";
        public static final String BiExport = "bi.export";
        public static final String Master = "master";
        public static final String Audit = "audit";

        /*--- グループ会社・連結 (親会社だけ) ---*/
        public static final String GroupCompany = "group.company";
        public static final String ConsolPackage = "consol.package";
        public static final String ConsolWorksheet = "consol.worksheet";
        public static final String ConsolBi = "consol.bi";
        public static final String ConsolTax = "consol.tax";

        /*--- 分散処理 ---*/
        public static final String ClusterMonitor = "cluster.monitor";

        /*--- 工事 ---*/
        public static final String ConstEstimate = "const.estimate";
        public static final String ConstKeishin = "const.keishin";
        public static final String ConstAcceptance = "const.acceptance";

        /*--- 製造 ---*/
        public static final String MfgPlan = "mfg.plan";
        public static final String MfgMrp = "mfg.mrp";
        public static final String MfgLoad = "mfg.load";
        public static final String MfgSubcontract = "mfg.subcontract";

        /*--- 期日管理 ---*/
        public static final String FinNote = "fin.note";
        public static final String FinDueSchedule = "fin.duesched";

        /*--- 明細検索 ---*/
        public static final String RepDetail = "rep.detail";

        /*--- 帳票レイアウト ---*/
        public static final String RepLayout = "rep.layout";

        /*--- EB データ (銀行の入出金明細) ---*/
        public static final String ArEbImport = "ar.ebimport";
        public static final String ArEbFormat = "ar.ebformat";

        /*--- データベースの負荷と使用状況 ---*/
        public static final String SysDbLoad = "sys.dbload";
        public static final String SysDbUsage = "sys.dbusage";

        /*--- 製造小売 (SPA) ---*/
        public static final String SpaStore = "spa.store";
        public static final String SpaSalesPlan = "spa.salesplan";
        public static final String SpaSellThrough = "spa.sellthrough";

        /*--- 導入残高・デモデータ ---*/
        public static final String AccOpening = "acc.opening";
        public static final String SysDemoData = "sys.demodata";
    }

    /*--- 表示名 ---*/
    public static String requestStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case ReqDraft -> "下書き";
            case ReqPending -> "承認待ち";
            case ReqReturned -> "差戻し";
            case ReqRejected -> "却下";
            case ReqCanceled -> "取下げ";
            case ReqApproved -> "承認済";
            case ReqJournalized -> "仕訳起票済";
            case ReqPaid -> "支払済";
            default -> s;
        };
    }

    public static String paymentMethodName(String s) {
        if (s == null) return null;
        return switch (s) {
            case PayReimburse -> "立替精算";
            case PayAdvance -> "仮払精算";
            case PayCard -> "法人カード";
            default -> s;
        };
    }

    public static String roleName(String s) {
        if (s == null) return null;
        return switch (s) {
            case RoleEmployee -> "一般";
            case RoleManager -> "部門長";
            case RoleAccounting -> "経理";
            case RoleExecutive -> "役員";
            case RoleAdmin -> "システム管理者";
            default -> s;
        };
    }

    public static String journalTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case JnlNormal -> "通常仕訳";
            case JnlExpense -> "経費精算";
            case JnlPayment -> "支払";
            case JnlAdjust -> "決算整理";
            case JnlTransfer -> "損益振替";
            case JnlCarry -> "次期繰越";
            default -> s;
        };
    }

    public static String journalStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case JnlDraft -> "未転記";
            case JnlPosted -> "転記済";
            case JnlReversed -> "取消済";
            default -> s;
        };
    }

    public static String taskStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case TaskWaiting -> "承認待ち";
            case TaskApproved -> "承認";
            case TaskRejected -> "却下";
            case TaskReturned -> "差戻し";
            case TaskSkipped -> "スキップ";
            default -> s;
        };
    }

    public static String actionName(String s) {
        if (s == null) return null;
        return switch (s) {
            case ActSubmit -> "申請";
            case ActApprove -> "承認";
            case ActReject -> "却下";
            case ActReturn -> "差戻し";
            case ActCancel -> "取下げ";
            case ActJournal -> "仕訳起票";
            case ActPay -> "支払";
            default -> s;
        };
    }

    public static String invoiceStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case InvDraft -> "未発行";
            case InvIssued -> "発行済";
            case InvPartial -> "一部入金";
            case InvPaid -> "入金済";
            case InvCanceled -> "取消";
            default -> s;
        };
    }

    public static String receiptStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case RcpDraft -> "未確定";
            case RcpConfirmed -> "確定";
            case RcpCanceled -> "取消";
            default -> s;
        };
    }

    public static String quotationStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case QuoDraft -> "下書き";
            case QuoReceived -> "入手済";
            case QuoAdopted -> "採用";
            case QuoRejected -> "不採用";
            default -> s;
        };
    }

    public static String productTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case ProductSingle -> "単品";
            case ProductSet -> "セット品";
            case ProductProcessed -> "加工品";
            default -> s;
        };
    }

    public static String salesQuoteStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case SqDraft -> "作成中";
            case SqSubmitted -> "提出済";
            case SqAccepted -> "受注";
            case SqLost -> "失注";
            case SqExpired -> "期限切れ";
            case SqCanceled -> "取消";
            default -> s;
        };
    }

    public static String boardCategoryName(String s) {
        if (s == null) return null;
        return switch (s) {
            case BoardNotice -> "お知らせ";
            case BoardRule -> "規程・通達";
            case BoardSystem -> "システム連絡";
            case BoardEvent -> "行事";
            case BoardOther -> "その他";
            default -> s;
        };
    }

    public static String importanceName(String s) {
        if (s == null) return null;
        return switch (s) {
            case ImpNormal -> "通常";
            case ImpHigh -> "重要";
            case ImpUrgent -> "緊急";
            default -> s;
        };
    }

    public static String boardStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case BoardDraft -> "下書き";
            case BoardPublished -> "掲載中";
            case BoardClosed -> "掲載終了";
            default -> s;
        };
    }

    public static String targetTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case TargetAll -> "全社";
            case TargetDept -> "部門";
            case TargetRole -> "ロール";
            case TargetUser -> "個人";
            default -> s;
        };
    }

    public static String workTaskStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case WorkNew -> "新規";
            case WorkAssigned -> "担当割当";
            case WorkInProgress -> "対応中";
            case WorkReview -> "確認待ち";
            case WorkDone -> "完了";
            case WorkClosed -> "終了";
            case WorkCanceled -> "取消";
            default -> s;
        };
    }

    public static String priorityName(String s) {
        if (s == null) return null;
        return switch (s) {
            case PrioLow -> "低";
            case PrioNormal -> "通常";
            case PrioHigh -> "高";
            case PrioUrgent -> "緊急";
            default -> s;
        };
    }

    public static String employmentTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case EmpRegular -> "正社員";
            case EmpContract -> "契約社員";
            case EmpPart -> "パート・アルバイト";
            case EmpOfficer -> "役員";
            default -> s;
        };
    }

    public static String employeeStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case EmpActive -> "在籍";
            case EmpLeave -> "休職";
            case EmpRetired -> "退職";
            default -> s;
        };
    }

    public static String genderName(String s) {
        if (s == null) return "";
        return switch (s) {
            case GenderMale -> "男性";
            case GenderFemale -> "女性";
            case GenderOther -> "その他";
            default -> "";
        };
    }

    public static String hrEventName(String s) {
        if (s == null) return null;
        return switch (s) {
            case HrHire -> "入社";
            case HrTransfer -> "異動";
            case HrPromote -> "昇格";
            case HrDemote -> "降格";
            case HrLeave -> "休職";
            case HrReturn -> "復職";
            case HrRetire -> "退職";
            case HrSalary -> "給与改定";
            default -> s;
        };
    }

    public static String payItemTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case PayEarning -> "支給";
            case PayDeduction -> "控除";
            default -> s;
        };
    }

    public static String payCalcTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case PayFixed -> "固定";
            case PayManual -> "毎月入力";
            case PayAuto -> "自動計算";
            default -> s;
        };
    }

    public static String payrollStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case PayrollDraft -> "計算中";
            case PayrollFixed -> "確定";
            default -> s;
        };
    }

    public static String assignTargetName(String s) {
        if (s == null) return null;
        return switch (s) {
            case AsgProject -> "工事";
            case AsgLot -> "製造ロット";
            case AsgTask -> "作業依頼";
            default -> s;
        };
    }

    public static String assignStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case AsgPlanned -> "予定";
            case AsgConfirmed -> "確定";
            case AsgDone -> "完了";
            case AsgCanceled -> "取消";
            default -> s;
        };
    }

    public static String budgetStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case BudgetDraft -> "編集中";
            case BudgetFixed -> "確定";
            default -> s;
        };
    }

    public static String costBehaviorName(String s) {
        if (s == null) return "";
        return switch (s) {
            case CostVariable -> "変動費";
            case CostFixed -> "固定費";
            case CostNone -> "";
            default -> "";
        };
    }

    public static String snapshotStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case SnapRunning -> "実行中";
            case SnapSuccess -> "成功";
            case SnapFailed -> "失敗";
            default -> s;
        };
    }

    public static String businessTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case BizRetail -> "物販";
            case BizConstruction -> "工事";
            case BizManufacturing -> "製造";
            default -> s;
        };
    }

    public static String projectStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case PjPlanned -> "計画";
            case PjOrdered -> "受注";
            case PjActive -> "施工中";
            case PjDone -> "完成";
            case PjClosed -> "精算済";
            case PjCanceled -> "中止";
            default -> s;
        };
    }

    public static String recognitionName(String s) {
        if (s == null) return null;
        return switch (s) {
            case RecogCompleted -> "工事完成基準";
            case RecogPercentage -> "工事進行基準";
            default -> s;
        };
    }

    public static String costCategoryName(String s) {
        if (s == null) return null;
        return switch (s) {
            case CostMaterial -> "材料費";
            case CostLabor -> "労務費";
            case CostSubcon -> "外注費";
            case CostMachine -> "機械経費";
            case CostExpense -> "経費";
            default -> s;
        };
    }

    /** 積算でも同じ区分を使う。 */
    public static String costTypeName(String s) {
        return costCategoryName(s);
    }

    public static String basisTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case BasisCost -> "直接原価の比";
            case BasisLabor -> "工数の比";
            case BasisBudget -> "実行予算の比";
            case BasisEqual -> "均等";
            default -> s;
        };
    }

    public static String lotStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case LotPlanned -> "計画";
            case LotReleased -> "製造指示済";
            case LotWip -> "仕掛";
            case LotSemi -> "半製品";
            case LotFinished -> "製品";
            case LotCanceled -> "中止";
            default -> s;
        };
    }

    public static String processStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case ProcWaiting -> "待機";
            case ProcRunning -> "作業中";
            case ProcDone -> "完了";
            case ProcSkipped -> "省略";
            default -> s;
        };
    }

    public static String stockStateName(String s) {
        if (s == null) return null;
        return switch (s) {
            case StockMaterial -> "材料";
            case StockWip -> "仕掛品";
            case StockSemi -> "半製品";
            case StockFinished -> "製品";
            default -> s;
        };
    }

    public static String moveTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case MoveIn -> "入庫";
            case MoveOut -> "出庫";
            case MoveAdjust -> "棚卸調整";
            default -> s;
        };
    }

    public static String orderStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case PoDraft -> "未発注";
            case PoOrdered -> "発注済";
            case PoReceived -> "検収済";
            case PoCanceled -> "取消";
            default -> s;
        };
    }

    public static String payableStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case PayableOpen -> "未払";
            case PayablePartial -> "一部支払";
            case PayablePaid -> "支払済";
            case PayableCanceled -> "取消";
            default -> s;
        };
    }

    public static String plCategoryName(String s) {
        if (s == null) return "";
        return switch (s) {
            case "SALES" -> "売上高";
            case "COGS" -> "売上原価";
            case "SGA" -> "販売費及び一般管理費";
            case "NOI" -> "営業外収益";
            case "NOE" -> "営業外費用";
            case "EXI" -> "特別利益";
            case "EXE" -> "特別損失";
            case "TAX" -> "法人税、住民税及び事業税";
            case "SUMM" -> "決算振替";
            default -> s;
        };
    }

    public static String bsCategoryName(String s) {
        if (s == null) return "";
        return switch (s) {
            case "CA" -> "流動資産";
            case "FA" -> "固定資産";
            case "CL" -> "流動負債";
            case "FL" -> "固定負債";
            case "NA" -> "純資産";
            default -> s;
        };
    }

    /*================================================================
     * グループ会社・連結
     *==============================================================*/
    public static final String ConsolFull = "FULL";
    public static final String ConsolEquity = "EQUITY";
    public static final String ConsolNone = "NONE";

    public static String consolScopeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case ConsolFull -> "連結";
            case ConsolEquity -> "持分法";
            case ConsolNone -> "対象外";
            default -> s;
        };
    }

    /*--- 連結パッケージの状態 ---*/
    public static final String CnsDraft = "DRAFT";
    public static final String CnsImported = "IMPORTED";
    public static final String CnsEliminated = "ELIMINATED";
    public static final String CnsFixed = "FIXED";

    public static String consolStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case CnsDraft -> "作成中";
            case CnsImported -> "残高取込済";
            case CnsEliminated -> "消去入力済";
            case CnsFixed -> "確定";
            default -> s;
        };
    }

    /*--- 消去仕訳の種類 ---*/
    public static final String ElimCapital = "CAPITAL";
    public static final String ElimInterco = "INTERCO";
    public static final String ElimReceivable = "RECEIVABLE";
    public static final String ElimUnrealized = "UNREALIZED";
    public static final String ElimDividend = "DIVIDEND";
    public static final String ElimOther = "OTHER";

    public static String elimTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case ElimCapital -> "投資と資本の消去";
            case ElimInterco -> "内部取引高の消去";
            case ElimReceivable -> "内部債権債務の消去";
            case ElimUnrealized -> "未実現利益の消去";
            case ElimDividend -> "受取配当金の消去";
            case ElimOther -> "その他";
            default -> s;
        };
    }

    /*--- 内部取引の種類 ---*/
    public static final String IcSales = "SALES";
    public static final String IcReceivable = "RECEIVABLE";
    public static final String IcDividend = "DIVIDEND";

    public static String intercoTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case IcSales -> "売上・仕入";
            case IcReceivable -> "債権・債務";
            case IcDividend -> "配当";
            default -> s;
        };
    }

    /*--- 各社残高の取込状況 ---*/
    public static final String ImpPending = "PENDING";
    public static final String ImpImporting = "IMPORTING";
    public static final String ImpDone = "DONE";
    public static final String ImpFailed = "FAILED";

    public static String importStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case ImpPending -> "未取込";
            case ImpImporting -> "取込中";
            case ImpDone -> "取込済";
            case ImpFailed -> "失敗";
            default -> s;
        };
    }

    /*--- 連結固有の科目 ---*/
    public static final String ConsolGoodwill = "C110"; // のれん
    public static final String ConsolNegativeGoodwill = "C120"; // 負ののれん発生益
    public static final String ConsolMinority = "C210"; // 非支配株主持分
    public static final String ConsolGoodwillAmort = "C310"; // のれん償却額
    public static final String ConsolMinorityProfit = "C320"; // 非支配株主に帰属する当期純利益
    public static final String ConsolEquityProfit = "C330"; // 持分法による投資損益

    /*================================================================
     * 分散処理
     *==============================================================*/
    public static final String NodeOnline = "ONLINE";
    public static final String NodeBusy = "BUSY";
    public static final String NodeOffline = "OFFLINE";

    public static String nodeStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case NodeOnline -> "待機中";
            case NodeBusy -> "処理中";
            case NodeOffline -> "停止";
            default -> s;
        };
    }

    public static final String JobQueued = "QUEUED";
    public static final String JobRunning = "RUNNING";
    public static final String JobDone = "DONE";
    public static final String JobFailed = "FAILED";
    public static final String JobCanceled = "CANCELED";

    public static String jobStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case JobQueued -> "待機";
            case JobRunning -> "実行中";
            case JobDone -> "完了";
            case JobFailed -> "失敗あり";
            case JobCanceled -> "中止";
            default -> s;
        };
    }

    public static final String ShardQueued = "QUEUED";
    public static final String ShardRunning = "RUNNING";
    public static final String ShardDone = "DONE";
    public static final String ShardFailed = "FAILED";
    public static final String ShardSkipped = "SKIPPED";

    public static String shardStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case ShardQueued -> "待機";
            case ShardRunning -> "処理中";
            case ShardDone -> "完了";
            case ShardFailed -> "失敗";
            case ShardSkipped -> "対象なし";
            default -> s;
        };
    }

    public static final String SplitByCompany = "COMPANY";
    public static final String SplitByPeriod = "PERIOD";
    public static final String SplitByDept = "DEPT";
    public static final String SplitByTable = "TABLE";
    public static final String SplitByProduct = "PRODUCT";

    public static String splitByName(String s) {
        if (s == null) return null;
        return switch (s) {
            case SplitByCompany -> "会社ごと";
            case SplitByPeriod -> "会計期ごと";
            case SplitByDept -> "部門ごと";
            case SplitByTable -> "テーブルごと";
            case SplitByProduct -> "品目ごと";
            default -> s;
        };
    }

    /*--- ジョブの種類 ---*/
    public static final String JobConsolImport = "CONSOL_IMPORT";
    public static final String JobConsolInterco = "CONSOL_INTERCO";
    public static final String JobBiExport = "BI_EXPORT";
    public static final String JobTrialBalance = "TRIAL_BALANCE";
    public static final String JobMrp = "MRP";
    public static final String JobProjectCost = "PROJECT_COST";

    /*================================================================
     * 工事 : 経営事項審査
     *==============================================================*/
    public static final String OrderPrime = "PRIME"; // 元請
    public static final String OrderSub = "SUB"; // 下請

    public static String orderTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case OrderPrime -> "元請";
            case OrderSub -> "下請";
            default -> s;
        };
    }

    public static final String KsnDraft = "DRAFT";
    public static final String KsnCalculated = "CALCULATED";
    public static final String KsnSubmitted = "SUBMITTED";

    public static String keishinStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case KsnDraft -> "作成中";
            case KsnCalculated -> "試算済";
            case KsnSubmitted -> "提出済";
            default -> s;
        };
    }

    /*--- 技術者の区分 ---*/
    public static final String GradeL1 = "L1";
    public static final String GradeL2 = "L2";
    public static final String GradeL3 = "L3";
    public static final String GradeL4 = "L4";
    public static final String GradeL5 = "L5";
    public static final String GradeL6 = "L6";

    public static String engineerGradeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case GradeL1 -> "1級監理受講者";
            case GradeL2 -> "1級技術者";
            case GradeL3 -> "監理技術者補佐";
            case GradeL4 -> "登録基幹技能者";
            case GradeL5 -> "2級技術者";
            case GradeL6 -> "その他技術者";
            default -> s;
        };
    }

    /*--- 評点換算表の種類 ---*/
    public static final String RuleX1Sales = "X1_SALES";
    public static final String RuleX2Capital = "X2_CAPITAL";
    public static final String RuleX2Profit = "X2_PROFIT";
    public static final String RuleYScore = "Y_SCORE";
    public static final String RuleZEngineer = "Z_ENGINEER";
    public static final String RuleZSales = "Z_SALES";
    public static final String RuleEngineer = "ENGINEER";
    public static final String RuleWItem = "W_ITEM";

    /*================================================================
     * 工事 : 積算
     *==============================================================*/
    /* 原価区分 (MATERIAL / LABOR / SUBCON / MACHINE / EXPENSE) は工事の節に定義済み */

    public static final String EstDraft = "DRAFT";
    public static final String EstFixed = "FIXED";
    public static final String EstCanceled = "CANCELED";

    public static String estimateStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case EstDraft -> "作成中";
            case EstFixed -> "確定";
            case EstCanceled -> "取消";
            default -> s;
        };
    }

    /*================================================================
     * 発注書・請書
     *==============================================================*/
    public static final String SendPrint = "PRINT";
    public static final String SendMail = "MAIL";
    public static final String SendEmail = "EMAIL";
    public static final String SendFax = "FAX";
    public static final String SendEdi = "EDI";

    public static String sendMethodName(String s) {
        if (s == null) return null;
        return switch (s) {
            case SendPrint -> "印刷して手渡し";
            case SendMail -> "郵送";
            case SendEmail -> "メール";
            case SendFax -> "FAX";
            case SendEdi -> "EDI";
            default -> s;
        };
    }

    public static final String AccWaiting = "WAITING";
    public static final String AccReceived = "RECEIVED";
    public static final String AccRejected = "REJECTED";
    public static final String AccWaived = "WAIVED";

    public static String acceptanceStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case AccWaiting -> "未受領";
            case AccReceived -> "受領済";
            case AccRejected -> "差戻し";
            case AccWaived -> "省略";
            default -> s;
        };
    }

    public static final String RecvPaper = "PAPER";
    public static final String RecvEmail = "EMAIL";
    public static final String RecvFax = "FAX";
    public static final String RecvSeal = "SEAL";

    public static String receiveMethodName(String s) {
        if (s == null) return "";
        return switch (s) {
            case RecvPaper -> "紙";
            case RecvEmail -> "メール";
            case RecvFax -> "FAX";
            case RecvSeal -> "押印済PDF";
            default -> s;
        };
    }

    /*================================================================
     * 製造 : 生産管理
     *==============================================================*/
    public static final String PlanDraft = "DRAFT";
    public static final String PlanFixed = "FIXED";
    public static final String PlanClosed = "CLOSED";

    public static String planStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case PlanDraft -> "作成中";
            case PlanFixed -> "確定";
            case PlanClosed -> "完了";
            default -> s;
        };
    }

    public static final String BucketDay = "DAY";
    public static final String BucketWeek = "WEEK";
    public static final String BucketMonth = "MONTH";

    public static String bucketName(String s) {
        if (s == null) return null;
        return switch (s) {
            case BucketDay -> "日次";
            case BucketWeek -> "週次";
            case BucketMonth -> "月次";
            default -> s;
        };
    }

    public static final String DemandOrder = "ORDER";
    public static final String DemandForecast = "FORECAST";
    public static final String DemandSafety = "SAFETY";

    public static String demandTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case DemandOrder -> "受注";
            case DemandForecast -> "見込";
            case DemandSafety -> "安全在庫";
            default -> s;
        };
    }

    public static final String SourceMake = "MAKE";
    public static final String SourceBuy = "BUY";
    public static final String SourceSubcon = "SUBCON";

    public static String sourceTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case SourceMake -> "自社製造";
            case SourceBuy -> "購買";
            case SourceSubcon -> "外注加工";
            default -> s;
        };
    }

    public static final String SupplyFree = "FREE";
    public static final String SupplyPaid = "PAID";
    public static final String SupplyNone = "NONE";

    public static String supplyTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case SupplyFree -> "無償支給";
            case SupplyPaid -> "有償支給";
            case SupplyNone -> "支給なし";
            default -> s;
        };
    }

    public static final String SbcDraft = "DRAFT";
    public static final String SbcOrdered = "ORDERED";
    public static final String SbcSupplied = "SUPPLIED";
    public static final String SbcReceived = "RECEIVED";
    public static final String SbcClosed = "CLOSED";
    public static final String SbcCanceled = "CANCELED";

    public static String subcontractStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case SbcDraft -> "作成中";
            case SbcOrdered -> "発注済";
            case SbcSupplied -> "支給済";
            case SbcReceived -> "受入済";
            case SbcClosed -> "完了";
            case SbcCanceled -> "取消";
            default -> s;
        };
    }

    public static final String MrpRunning = "RUNNING";
    public static final String MrpDone = "DONE";
    public static final String MrpFailed = "FAILED";

    /*================================================================
     * 期日管理 (手形・電子記録債権・ファクタリング)
     *
     * DB の CHECK 制約 (db/06_notes_schema.sql) と一致させること。
     *==============================================================*/

    /*--- 区分 : 受け取ったものか、振り出したものか ---*/
    public static final String NoteReceivable = "RECEIVABLE";
    public static final String NotePayable = "PAYABLE";

    public static String noteKindName(String s) {
        if (s == null) return null;
        return switch (s) {
            case NoteReceivable -> "受取";
            case NotePayable -> "支払";
            default -> s;
        };
    }

    /*--- 種類 ---*/
    public static final String InstBill = "BILL"; // 手形
    public static final String InstDensai = "DENSAI"; // 電子記録債権
    public static final String InstFactoring = "FACTORING"; // 譲渡した債権
    public static final String InstCheck = "CHECK"; // 小切手

    public static String instrumentName(String s) {
        if (s == null) return null;
        return switch (s) {
            case InstBill -> "手形";
            case InstDensai -> "でんさい";
            case InstFactoring -> "ファクタリング";
            case InstCheck -> "小切手";
            default -> s;
        };
    }

    /*--- 状態 ---*/
    public static final String NoteHeld = "HELD"; // 手元にある / 振出済
    public static final String NoteEndorsed = "ENDORSED"; // 裏書譲渡した
    public static final String NoteDiscounted = "DISCOUNTED"; // 割り引いた
    public static final String NoteFactored = "FACTORED"; // 譲渡した
    public static final String NoteSettled = "SETTLED"; // 決済された
    public static final String NoteDishonored = "DISHONORED"; // 不渡りになった
    public static final String NoteCanceled = "CANCELED";

    public static String noteStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case NoteHeld -> "保有";
            case NoteEndorsed -> "裏書譲渡";
            case NoteDiscounted -> "割引";
            case NoteFactored -> "譲渡";
            case NoteSettled -> "決済済";
            case NoteDishonored -> "不渡";
            case NoteCanceled -> "取消";
            default -> s;
        };
    }

    /*--- できごと ---*/
    public static final String NoteEvReceive = "RECEIVE";
    public static final String NoteEvIssue = "ISSUE";
    public static final String NoteEvEndorse = "ENDORSE";
    public static final String NoteEvDiscount = "DISCOUNT";
    public static final String NoteEvFactor = "FACTOR";
    public static final String NoteEvSettle = "SETTLE";
    public static final String NoteEvDishonor = "DISHONOR";
    public static final String NoteEvJump = "JUMP";

    public static String noteEventName(String s) {
        if (s == null) return null;
        return switch (s) {
            case NoteEvReceive -> "受取";
            case NoteEvIssue -> "振出";
            case NoteEvEndorse -> "裏書譲渡";
            case NoteEvDiscount -> "割引";
            case NoteEvFactor -> "債権譲渡";
            case NoteEvSettle -> "決済";
            case NoteEvDishonor -> "不渡";
            case NoteEvJump -> "期日延期";
            default -> s;
        };
    }

    /*--- 消し込む相手 ---*/
    public static final String NoteTargetInvoice = "INVOICE";
    public static final String NoteTargetPayable = "PAYABLE";

    /*--- 取引先の決済条件 ---*/
    public static final String SettleTransfer = "TRANSFER";
    public static final String SettleBill = "BILL";
    public static final String SettleDensai = "DENSAI";
    public static final String SettleMixed = "MIXED";

    public static String settlementTypeName(String s) {
        if (s == null) return "";
        return switch (s) {
            case SettleTransfer -> "振込";
            case SettleBill -> "手形";
            case SettleDensai -> "でんさい";
            case SettleMixed -> "現金・手形併用";
            case "" -> "";
            default -> s;
        };
    }

    /**
     * 期日一覧の「決済手段」の表示名。
     *
     * v_due_schedule は、請求と債務には決済条件のコード (TRANSFER)、
     * 証書には証書の種類のコード (BILL / DENSAI …) を入れている。
     * どちらで来ても読める名前にする。
     */
    public static String dueInstrumentName(String s) {
        if (s == null) return "";
        return switch (s) {
            case "" -> "";
            case InstBill -> "手形";
            case InstDensai -> "でんさい";
            case InstFactoring -> "ファクタリング";
            case InstCheck -> "小切手";
            case SettleTransfer -> "振込";
            case SettleMixed -> "現金・手形併用";
            default -> s;
        };
    }

    /*--- 期日の向き (資金繰り) ---*/
    public static final String DueIn = "IN"; // 入金
    public static final String DueOut = "OUT"; // 支払

    public static String dueDirectionName(String s) {
        if (s == null) return null;
        return switch (s) {
            case DueIn -> "入金";
            case DueOut -> "支払";
            default -> s;
        };
    }

    /*================================================================
     * 明細検索で探せる伝票の種類
     *==============================================================*/

    public static final String SrcJournal = "JOURNAL";
    public static final String SrcExpense = "EXPENSE";
    public static final String SrcInvoice = "INVOICE";
    public static final String SrcOrder = "ORDER";
    public static final String SrcReceipt = "RECEIPT";
    public static final String SrcPayment = "PAYMENT";
    public static final String SrcNote = "NOTE";

    public static String detailSourceName(String s) {
        if (s == null) return null;
        return switch (s) {
            case SrcJournal -> "仕訳明細";
            case SrcExpense -> "経費明細";
            case SrcInvoice -> "請求明細";
            case SrcOrder -> "発注明細";
            case SrcReceipt -> "入金充当";
            case SrcPayment -> "支払充当";
            case SrcNote -> "手形・債権";
            default -> s;
        };
    }

    /** 明細検索で選べる種類を、画面に出す順で返す。 */
    public static final List<ValueLabel> DetailSources = List.of(
        new ValueLabel(SrcJournal, "仕訳明細"),
        new ValueLabel(SrcExpense, "経費明細"),
        new ValueLabel(SrcInvoice, "請求明細"),
        new ValueLabel(SrcOrder,   "発注明細"),
        new ValueLabel(SrcReceipt, "入金充当"),
        new ValueLabel(SrcPayment, "支払充当"),
        new ValueLabel(SrcNote,    "手形・債権"));

    /*================================================================
     * 製造小売 (SPA)
     *==============================================================*/

    /*--- 店舗の種類 ---*/
    public static final String StoreDirect = "DIRECT";
    public static final String StoreFc = "FC";
    public static final String StoreEc = "EC";
    public static final String StoreOutlet = "OUTLET";

    public static String storeTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case StoreDirect -> "直営";
            case StoreFc -> "フランチャイズ";
            case StoreEc -> "ネット";
            case StoreOutlet -> "アウトレット";
            default -> s;
        };
    }

    public static final List<ValueLabel> StoreTypes = List.of(
        new ValueLabel(StoreDirect, "直営"),
        new ValueLabel(StoreFc,     "フランチャイズ"),
        new ValueLabel(StoreEc,     "ネット"),
        new ValueLabel(StoreOutlet, "アウトレット"));

    /*--- 店舗在庫の動き ---*/
    public static final String SMoveShip = "SHIP"; // 本部 → 店舗
    public static final String SMoveTransfer = "TRANSFER"; // 店舗 → 店舗
    public static final String SMoveSale = "SALE"; // 店頭で売れた
    public static final String SMoveReturn = "RETURN"; // 店舗 → 本部
    public static final String SMoveAdjust = "ADJUST"; // 棚卸調整

    public static String storeMoveTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case SMoveShip -> "本部出荷";
            case SMoveTransfer -> "店舗間移動";
            case SMoveSale -> "店頭売上";
            case SMoveReturn -> "本部返品";
            case SMoveAdjust -> "棚卸調整";
            default -> s;
        };
    }

    /*--- 販売計画から生産計画へ渡したことを表す需要区分 ---*/
    public static final String DemandSalesPlan = "SALES_PLAN";

    /*--- 製造原価を商品原価へ引き継ぐ方法 ---*/
    public static final String CostMethodLatest = "LATEST";
    public static final String CostMethodAverage = "AVERAGE";

    public static String costMethodName(String s) {
        if (s == null) return null;
        return switch (s) {
            case CostMethodLatest -> "直近ロット";
            case CostMethodAverage -> "加重平均";
            default -> s;
        };
    }

    public static final String CfgSpaSellThroughWarn = "SPA_SELLTHROUGH_WARN";
    public static final String CfgSpaCostMethod = "SPA_COST_METHOD";
    public static final String CfgSpaPlanUseSafety = "SPA_PLAN_USE_SAFETY";
    public static final String CfgSpaStockAccount = "SPA_STOCK_ACCOUNT";

    /*================================================================
     * 導入残高
     *==============================================================*/

    public static final String OpeningDraft = "DRAFT";
    public static final String OpeningFixed = "FIXED";

    public static String openingStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case OpeningDraft -> "作成中";
            case OpeningFixed -> "確定";
            default -> s;
        };
    }

    /*--- 補助明細の種類。画面のタブと検算の単位がこれで揃う ---*/
    public static final String OpeningAccount = "ACCOUNT";
    public static final String OpeningAr = "AR";
    public static final String OpeningAp = "AP";
    public static final String OpeningStock = "STOCK";
    public static final String OpeningNote = "NOTE";
    public static final String OpeningProject = "PROJECT";
    public static final String OpeningLot = "LOT";

    public static String openingSectionName(String s) {
        if (s == null) return null;
        return switch (s) {
            case OpeningAccount -> "科目残高";
            case OpeningAr -> "売掛金";
            case OpeningAp -> "買掛金";
            case OpeningStock -> "在庫";
            case OpeningNote -> "手形・でんさい";
            case OpeningProject -> "工事";
            case OpeningLot -> "製造ロット";
            default -> s;
        };
    }

    /*--- 手形の向き ---*/
    public static final String NoteReceive = "RECEIVE";
    public static final String NotePay = "PAY";

    public static String noteDirectionName(String s) {
        if (s == null) return null;
        return switch (s) {
            case NoteReceive -> "受取";
            case NotePay -> "支払";
            default -> s;
        };
    }

    public static final String CfgOpeningTolerance = "OPENING_TOLERANCE";
    public static final String CfgOpeningStrict = "OPENING_STRICT";

    /*================================================================
     * デモデータの切替
     *==============================================================*/

    public static final String DemoNone = "NONE";
    public static final String DemoStandard = "STANDARD";
    public static final String DemoConstruction = "CONSTRUCTION";

    public static String demoModeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case DemoNone -> "データ無し (本番開始)";
            case DemoStandard -> "総合デモ";
            case DemoConstruction -> "建設業 (業種別)";
            default -> s;
        };
    }

    public static final String DemoActionClear = "CLEAR";
    public static final String DemoActionApply = "APPLY";

    public static final String CfgDemoMode = "DEMO_MODE";
    public static final String CfgDemoConstType = "DEMO_CONST_TYPE";
    public static final String CfgDemoClearKeyword = "DEMO_CLEAR_KEYWORD";

    /** 値と表示名の組 (C# のタプル (string Value, string Label))。 */
    public record ValueLabel(String value, String label) { }
}
