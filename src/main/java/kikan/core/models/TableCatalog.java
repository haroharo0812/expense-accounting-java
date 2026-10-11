package kikan.core.models;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

public final class TableCatalog {
    private TableCatalog() { }

    public static final String CommonMaster = "common.master";
    public static final String CommonSystem = "common.system";
    public static final String CommonEvidence = "common.evidence";

    public static final CommonGroup[] CommonGroups = {
        new CommonGroup(CommonMaster,   "共通マスタ",   "管理"),
        new CommonGroup(CommonSystem,   "システム共通", "システム"),
        new CommonGroup(CommonEvidence, "証憑",         "申請"),
    };

    private static TableInfo t(String table, String featureKey, String role) {
        return new TableInfo(table, featureKey, role);
    }

    /**
     * テーブルの全量。データベースの全テーブルと一致していること
     * (<c>DbStatTests</c> が実データベースに対して確かめる)。
     */
    public static final TableInfo[] Tables = {
        /*--- 共通マスタ ---*/
        t("m_system_config",        CommonMaster,   "システム設定"),
        t("m_department",           CommonMaster,   "部門"),
        t("m_user",                 CommonMaster,   "利用者"),
        t("m_fiscal_year",          CommonMaster,   "会計年度"),
        t("m_fiscal_period",        CommonMaster,   "会計期間 (月次)"),
        t("m_account",              CommonMaster,   "勘定科目"),
        t("m_partner",              CommonMaster,   "取引先"),
        t("m_tax_class",            CommonMaster,   "税区分"),
        t("m_invoice_transition",   CommonMaster,   "インボイス経過措置の控除割合"),
        t("m_expense_category",     CommonMaster,   "経費費目"),
        t("m_approval_rule",        CommonMaster,   "承認ルート"),
        t("m_feature",              CommonMaster,   "機能 (メニューの単位)"),
        t("m_user_feature",         CommonMaster,   "利用者ごとの機能表示"),
        t("m_request_type",         CommonMaster,   "申請種別"),
        t("m_request_field",        CommonMaster,   "申請種別ごとの入力項目"),

        /*--- システム共通 ---*/
        t("t_number_sequence",      CommonSystem,   "伝票番号の採番"),
        t("t_db_snapshot",          "sys.dbusage",  "使用状況の記録"),
        t("t_db_snapshot_table",    "sys.dbusage",  "記録したテーブルごとの値"),

        /*--- 証憑 ---*/
        t("t_evidence",             CommonEvidence, "証憑の登録とハッシュ"),

        /*--- 経費精算 ---*/
        t("t_expense_request",      "expense.list", "経費申請"),
        t("t_expense_line",         "expense.list", "経費申請の明細"),

        /*--- 申請 (稟議など) ---*/
        t("t_general_request",      "general.list", "汎用申請"),
        t("t_general_request_value","general.list", "汎用申請の入力値"),

        /*--- 承認 ---*/
        t("t_approval_task",        "approval",     "承認待ち (経費)"),
        t("t_approval_history",     "approval",     "承認の履歴 (経費)"),
        t("t_general_approval_task","approval",     "承認待ち (汎用申請)"),
        t("t_general_approval_history", "approval", "承認の履歴 (汎用申請)"),

        /*--- 作業依頼 ---*/
        t("t_task",                 "task",         "作業依頼"),
        t("t_task_comment",         "task",         "対応履歴"),
        t("t_task_watcher",         "task",         "ウォッチャー"),

        /*--- 掲示板 ---*/
        t("t_bulletin",             "board",        "掲示"),
        t("t_bulletin_target",      "board",        "掲示の宛先"),
        t("t_bulletin_read",        "board",        "既読"),

        /*--- 購買 ---*/
        t("t_quotation",            "proc.quotation", "相見積"),
        t("t_quotation_line",       "proc.quotation", "相見積の明細"),
        t("t_purchase_order",       "proc.order",   "発注"),
        t("t_purchase_order_line",  "proc.order",   "発注の明細"),
        t("t_fax_log",              "proc.order",   "FAX 送信の記録"),
        t("m_edi_interface",        "proc.edi",     "EDI のインターフェース定義"),
        t("m_edi_field",            "proc.edi",     "EDI のファイルレイアウト"),
        t("t_edi_job_log",          "proc.edi",     "EDI ジョブの実行記録"),
        t("t_edi_file_log",         "proc.edi",     "EDI ファイルの取込記録"),
        t("t_edi_error",            "proc.edi",     "EDI 明細のエラー"),
        t("t_edi_notification",     "proc.edi",     "EDI 失敗の通知"),

        /*--- 販売 ---*/
        t("m_product",              "sales.product", "商品"),
        t("m_product_supplier",     "sales.product", "商品の仕入先"),
        t("m_product_component",    "sales.product", "セット品・加工品の構成"),
        t("t_sales_quotation",      "sales.quotation", "販売見積"),
        t("t_sales_quotation_line", "sales.quotation", "販売見積の明細"),
        t("t_invoice",              "ar.invoice",   "請求書"),
        t("t_invoice_line",         "ar.invoice",   "請求の明細"),
        t("t_receipt",              "ar.receipt",   "入金"),
        t("t_receipt_detail",       "ar.receipt",   "入金の消込明細"),
        t("m_partner_account",      "ar.ebimport",  "取引先の振込依頼人名・口座"),
        t("t_eb_import",            "ar.ebimport",  "EB 取込 1 回ぶん"),
        t("t_eb_line",              "ar.ebimport",  "EB 明細と突合の結果"),
        t("m_eb_format",            "ar.ebformat",  "EB の取込形式"),
        t("m_eb_field",             "ar.ebformat",  "EB 項目の割り付け"),

        /*--- 会計 ---*/
        t("t_journal",              "acc.journal",  "仕訳"),
        t("t_journal_line",         "acc.journal",  "仕訳の明細"),
        t("t_payable",              "acc.payable",  "債務 (未払金)"),
        t("t_payment",              "acc.payable",  "支払"),
        t("t_payment_detail",       "acc.payable",  "支払の消込明細"),
        t("t_note",                 "fin.note",     "手形・でんさい・ファクタリングの証書"),
        t("t_note_event",           "fin.note",     "証書に起きたこと"),
        t("t_note_application",     "fin.note",     "証書と請求書 / 債務の消し込み"),
        t("t_opening_balance",      "closing",      "期首残高"),
        t("t_audit_log",            "audit",        "操作の記録"),

        /*--- 税務 ---*/
        t("m_tax_adjust_item",      "tax.return",   "別表四の加算・減算項目"),
        t("t_tax_adjustment",       "tax.return",   "別表四の加算・減算額"),
        t("t_tax_return",           "tax.return",   "申告書"),
        t("t_tax_return_line",      "tax.return",   "申告書の明細"),

        /*--- 工事 ---*/
        t("m_project",              "const.project", "工事"),
        t("m_project_jv",           "const.project", "JV の構成員"),
        t("t_project_budget",       "const.project", "実行予算 (版)"),
        t("t_project_budget_line",  "const.project", "実行予算の明細"),
        t("t_project_labor",        "const.labor",  "工数"),
        t("t_project_progress",     "const.progress", "出来高査定"),
        t("t_project_revenue",      "const.progress", "工事進行基準の収益計上"),
        t("m_allocation_rule",      "const.cost",   "配賦基準"),
        t("t_allocation",           "const.cost",   "配賦の実行"),
        t("t_allocation_line",      "const.cost",   "配賦の明細"),
        t("m_cost_item",            "const.estimate", "積算科目"),
        t("m_unit_price",           "const.estimate", "単価"),
        t("m_composite_price",      "const.estimate", "複合単価 (歩掛)"),
        t("m_composite_line",       "const.estimate", "複合単価の構成"),
        t("t_estimate",             "const.estimate", "積算書"),
        t("t_estimate_line",        "const.estimate", "積算の明細"),
        t("m_construction_type",    "const.keishin", "建設業の許可業種"),
        t("m_engineer",             "const.keishin", "技術職員名簿"),
        t("m_keishin_score_rule",   "const.keishin", "評点の換算表"),
        t("t_keishin",              "const.keishin", "経審の申請"),
        t("t_keishin_work",         "const.keishin", "業種別・年度別の完成工事高"),
        t("t_keishin_engineer",     "const.keishin", "技術職員の区分別人数"),
        t("t_order_acceptance",     "const.acceptance", "発注書・請書の受領状況"),

        /*--- 製造 ---*/
        t("m_process",              "mfg.process",  "工程"),
        t("m_product_process",      "mfg.process",  "製品ごとの標準工順"),
        t("t_lot",                  "mfg.lot",      "製造ロット"),
        t("t_lot_process",          "mfg.lot",      "ロットの工程実績"),
        t("t_lot_material",         "mfg.lot",      "ロットへの材料投入"),
        t("t_inventory",            "mfg.inventory", "在庫"),
        t("t_inventory_move",       "mfg.inventory", "入出庫"),
        t("t_production_plan",      "mfg.plan",     "生産計画"),
        t("t_production_plan_line", "mfg.plan",     "生産計画の明細"),
        t("t_mrp_run",              "mfg.mrp",      "所要量計算の実行"),
        t("t_mrp_result",           "mfg.mrp",      "所要量計算の結果"),
        t("m_workcenter",           "mfg.load",     "作業区 (設備・ライン)"),
        t("t_workcenter_load",      "mfg.load",     "作業区の負荷 (山積み)"),
        t("t_subcontract_order",    "mfg.subcontract", "外注加工の委託"),
        t("t_subcontract_line",     "mfg.subcontract", "外注加工の支給明細"),

        /*--- 人事 ---*/
        t("m_position",             "hr.employee",  "役職"),
        t("m_employee",             "hr.employee",  "社員"),
        t("t_employee_history",     "hr.employee",  "人事異動の履歴"),
        t("m_pay_item",             "hr.payroll",   "支給控除項目"),
        t("m_employee_pay",         "hr.payroll",   "社員ごとの固定支給控除"),
        t("m_insurance_grade",      "hr.payroll",   "標準報酬月額の等級"),
        t("t_payroll",              "hr.payroll",   "給与計算 (年月)"),
        t("t_payroll_detail",       "hr.payroll",   "社員ごとの計算結果"),
        t("t_payroll_line",         "hr.payroll",   "支給控除の明細"),
        t("t_withholding_slip",     "hr.withholding", "源泉徴収票"),
        t("t_assignment",           "hr.assignment", "人員手配"),

        /*--- BI・帳票 ---*/
        t("t_budget",               "bi.budget",    "予算"),
        t("t_budget_line",          "bi.budget",    "予算の明細"),
        t("t_bi_snapshot",          "bi.export",    "分析用データのコピー"),
        t("t_bi_snapshot_table",    "bi.export",    "コピーしたテーブルごとの記録"),
        t("m_bi_layout",            "bi.dashboard", "BI 画面の表示設定"),
        t("m_bi_layout_card",       "bi.dashboard", "BI 画面のカード"),
        t("m_report_layout",        "rep.layout",   "帳票レイアウト"),
        t("m_report_layout_column", "rep.layout",   "帳票の列"),

        /*--- グループ・連結 ---*/
        t("m_consol_account",       "consol.package", "連結の勘定科目"),
        t("m_consol_mapping",       "consol.package", "各社科目 → 連結科目の対応"),
        t("t_consolidation",        "consol.package", "連結決算 1 回ぶん"),
        t("t_consol_company",       "consol.package", "連結の対象会社"),
        t("t_consol_balance",       "consol.package", "取り込んだ各社の残高"),
        t("t_consol_elimination",   "consol.worksheet", "消去仕訳"),
        t("t_consol_elim_line",     "consol.worksheet", "消去仕訳の明細"),
        t("t_consol_interco",       "consol.package", "内部取引の照合"),

        /*--- 製造小売 (SPA) ---*/
        t("m_store",                "spa.store",      "店舗"),
        t("t_store_stock",          "spa.store",      "店舗ごとの在庫と投入数・販売数"),
        t("t_store_move",           "spa.store",      "店舗在庫の動き (出荷・移動・売上・返品・調整)"),
        t("t_sales_plan",           "spa.salesplan",  "販売計画"),
        t("t_sales_plan_line",      "spa.salesplan",  "販売計画の明細 (店舗 × 商品 × 月)"),
        t("t_product_cost",         "spa.sellthrough","製造ロット原価を商品原価へ引き継いだ記録"),

        /*--- 導入残高 ---*/
        t("t_opening_batch",        "acc.opening",    "導入残高の登録 1 回ぶん"),
        t("t_opening_account",      "acc.opening",    "科目 × 部門の残高"),
        t("t_opening_ar",           "acc.opening",    "売掛金の取引先別明細"),
        t("t_opening_ap",           "acc.opening",    "買掛金の取引先別明細"),
        t("t_opening_stock",        "acc.opening",    "在庫の品目別明細"),
        t("t_opening_note",         "acc.opening",    "手形・でんさいの証書別明細"),
        t("t_opening_project",      "acc.opening",    "進行中の工事"),
        t("t_opening_lot",          "acc.opening",    "仕掛の製造ロット"),

        /*--- デモデータ ---*/
        t("t_demo_history",         "sys.demodata",   "デモデータを切り替えた記録"),
    };

    private static final Map<String, TableInfo> ByTable = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    private static final Map<String, CommonGroup> ByCommon = new LinkedHashMap<>();

    static {
        for (var t : Tables) {
            if (ByTable.putIfAbsent(t.table, t) != null)
                throw new IllegalArgumentException("同じキーを持つ項目が既に追加されています: " + t.table);
        }
        for (var g : CommonGroups) {
            if (ByCommon.putIfAbsent(g.key, g) != null)
                throw new IllegalArgumentException("同じキーを持つ項目が既に追加されています: " + g.key);
        }
    }

    public static TableInfo find(String table) {
        return table == null ? null : ByTable.get(table);
    }

    public static CommonGroup findCommon(String key) {
        return key == null ? null : ByCommon.get(key);
    }

    /** <c>m_feature</c> に載せない共通のキーかどうか。 */
    public static boolean isCommon(String featureKey) { return ByCommon.containsKey(featureKey); }
}
