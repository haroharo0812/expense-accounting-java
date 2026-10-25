# システム仕様書.json を作る (ソース・DDL・稼働中の DB の定義から)
import glob, json, os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from screens_data import V, D, CHAPTERS, VIEW_CLASS
from colname import describe

P = r"C:\Users\HideoA\Desktop\Calude\expense-accounting-java"
SRC = os.path.join(P, "docs", "_docsrc")
WORK = os.path.join(SRC, "work")
MAIN = os.path.join(P, "src", "main", "java", "kikan")
TEST = os.path.join(P, "src", "test", "java", "kikan")
UI = json.load(open(os.path.join(SRC, "ui.json"), encoding="utf-8"))
ROLE = {"EMPLOYEE": "一般", "MANAGER": "部門長", "ACCOUNTING": "経理", "EXECUTIVE": "役員", "ADMIN": "システム管理者"}

FEAT = {}
for line in open(os.path.join(WORK, "features.tsv"), encoding="utf-8-sig"):
    c = line.rstrip("\r\n").split("\t")
    if len(c) >= 8 and c[0].strip():
        FEAT[c[0].strip()] = dict(name=c[1].strip(), cat=c[2].strip(), desc=c[3].strip(), roles=c[4].strip(), bt=c[5].strip(), parent=c[7].strip() == "1")
FEAT["home.menu"] = dict(name="業務メニュー", cat="ホーム", desc="使える機能を業務の流れの順にアイコンで一覧する", roles="", bt="", parent=False)


def jdoc(path):
    t = open(path, encoding="utf-8").read()
    m = re.search(r"/\*\*((?:(?!\*/).)*)\*/\s*(?:@\w+(?:\([^)]*\))?\s*)*(?:public\s+|final\s+|abstract\s+|sealed\s+)*(?:class|enum|record|interface)\s", t, re.S)
    if not m:
        return ""
    s = re.sub(r"\s*\*\s?", " ", m.group(1))
    s = re.sub(r"\{@\w+ ([^}]*)\}", r"\1", s)
    s = re.sub(r"<[^>]+>", "", s)
    s = re.sub(r"\s+", " ", s).strip()
    first = re.split(r"(?<=。)", s)[0]
    return first[:160]


# ---------------- DDL のコメント ----------------
def ddl_comments():
    tables, cols = {}, {}
    for f in sorted(glob.glob(os.path.join(P, "db", "*.sql"))):
        lines = open(f, encoding="utf-8-sig").read().split("\n")
        last_sec = ""
        cur = None
        prev_comment = ""
        for ln in lines:
            s = ln.strip()
            m = re.match(r"/\*-{2,}\s*(.*?)\s*-*(\*/)?$", s) or (re.match(r"\*\s+(\d+[\d\-]*\.\s*.+)$", s) if not cur else None)
            if m and not cur:
                last_sec = re.sub(r"^[\dA-Za-z\-\.]+\s+", "", m.group(1)).strip(" -*/")
                continue
            m = re.match(r"CREATE TABLE\s+(?:dbo\.)?\[?(\w+)\]?", s, re.I)
            if m:
                cur = m.group(1)
                tables[cur] = last_sec
                prev_comment = ""
                continue
            if cur:
                if s.startswith(");"):
                    cur = None
                    continue
                mc = re.match(r"/\*\s*(.*?)\s*\*/$", s)
                if mc:
                    prev_comment = mc.group(1)
                    continue
                m = re.match(r"\[?(\w+)\]?\s+[A-Za-z]", s)
                if m and not s.upper().startswith(("CONSTRAINT", "PRIMARY", "INDEX", "UNIQUE")):
                    cm = re.search(r"--\s*(.*)$", s)
                    text = cm.group(1).strip() if cm else prev_comment
                    cols[(cur, m.group(1))] = text
                    prev_comment = ""
    return tables, cols


TCOM, CCOM = ddl_comments()


def load_cols(db):
    out = {}
    for line in open(os.path.join(WORK, f"cols_{db}.tsv"), encoding="utf-8-sig"):
        c = line.rstrip("\r\n").split("\t")
        if len(c) < 6 or c[0].strip() in ("", "sysdiagrams"):
            continue
        out.setdefault(c[0].strip(), []).append([x.strip() for x in c[1:6]])
    return out


COLS = {db: load_cols(db) for db in ("ExpenseAccountingDb", "ExpenseAccountingCtlDb", "ExpenseAccountingBiDb")}


def table_blocks(db, tname, cols):
    title = TCOM.get(tname, "")
    rows = []
    for no, name, typ, null, key in cols:
        key = key.replace("FK→", "FK → ").replace(" ID", " 自動採番").strip()
        rows.append([no, name, typ, "可" if null == "NULL" else "不可", key, CCOM.get((tname, name)) or describe(name)])
    blocks = [{"h3": f"{tname}" + (f" ({title})" if title else "")},
              {"table": {"head": ["No", "列名", "型", "NULL", "キー", "説明"], "rows": rows,
                         "widths": ["9mm", "38mm", "26mm", "14mm", "36mm", ""]}}]
    return blocks


# 表を区分ごとに分ける (先頭の名前で)
GROUPS = [
    ("マスタ (m_)", lambda t: t.startswith("m_")),
    ("申請・承認・経費 (t_expense / t_general / t_approval など)", lambda t: re.match(r"t_(expense|general|approval|request|evidence|task|bulletin)", t)),
    ("会計・支払・決算・税務", lambda t: re.match(r"t_(journal|payable|payment|closing|tax|opening|fiscal|carry|note|due)", t)),
    ("購買・販売・EDI・EB", lambda t: re.match(r"t_(quotation|purchase|invoice|receipt|edi|eb_|sales|product|order)", t)),
    ("工事", lambda t: re.match(r"t_(project|estimate|keishin|labor|progress|alloc|acceptance|engineer|jv|unit|composite)", t)),
    ("製造・在庫・製造小売", lambda t: re.match(r"t_(lot|process|inventory|production|mrp|load|subcontract|workcenter|store|spa)", t)),
    ("人事・給与", lambda t: re.match(r"t_(employee|payroll|withholding|assignment)", t)),
    ("BI・連結・帳票・システム", lambda t: True),
]


def ch_data():
    secs = []
    biz = COLS["ExpenseAccountingDb"]
    tbls = sorted(t for t in biz if not t.startswith("v_"))
    done = set()
    summary = []
    for gname, pred in GROUPS:
        ts = [t for t in tbls if t not in done and pred(t)]
        if not ts:
            continue
        done.update(ts)
        for t in ts:
            summary.append([gname.split(" (")[0], t, TCOM.get(t, ""), str(len(biz[t]))])
    secs.append({"title": "データベースの構成", "break": True, "blocks": [
        {"p": "データベースは SQL Server で、C# 版と共有する (スキーマ・データとも共通。Java 版はスキーマを変えない)。定義の正は db フォルダの作成スクリプト (00〜12) で、本章の列は稼働中の DB (2026-10-25 時点) の定義から取り、説明は作成スクリプトのコメントから付け、コメントの無い列は列名 (英語) の意味から補った。"},
        {"table": {"head": ["データベース", "役割", "テーブル数"], "widths": ["52mm", "", "22mm"], "rows": [
            ("ExpenseAccountingDb", "業務データ (親会社 C001)。マスタ・伝票・設定のすべて。作成は 01_schema.sql ほか", str(len(tbls))),
            ("ExpenseAccountingDb_C002 など", "グループ会社ごとの業務データ。ExpenseAccountingDb と同じスキーマ (CompanyProvisioner が作る)", "同上"),
            ("ExpenseAccountingCtlDb", "統制データベース。グループ会社の一覧と、分散処理のノード・ジョブ・シャード (00_control.sql)", str(len(COLS['ExpenseAccountingCtlDb']))),
            ("ExpenseAccountingBiDb", "分析用データのコピー先 (BI_TARGET_DATABASE)。コピーのたびに作り直す", str(len(COLS['ExpenseAccountingBiDb']))),
        ]}},
        {"h3": "業務データベースのテーブル一覧"},
        {"table": {"head": ["区分", "テーブル", "名前 (作成スクリプトの見出し)", "列数"], "rows": summary, "widths": ["34mm", "50mm", "", "12mm"]}},
        {"h3": "ビュー"},
        {"table": {"head": ["ビュー", "内容"], "widths": ["50mm", ""], "rows": [
            ("v_journal_line_ext", "仕訳明細に仕訳の見出し・科目・部門・取引先の属性を付けたもの (帳票・BI の基礎)"),
            ("v_trial_balance", "科目・期間ごとの借方・貸方の集計 (試算表)"),
            ("v_sales_profit", "販売見積ごとの予定粗利と、請求・検収済み発注からの実績粗利"),
            ("v_project_cost", "工事ごとの実行予算と実際原価"),
        ]}},
    ]})
    done = set()
    for gname, pred in GROUPS:
        ts = [t for t in tbls if t not in done and pred(t)]
        if not ts:
            continue
        done.update(ts)
        blocks = []
        for t in ts:
            blocks.extend(table_blocks("ExpenseAccountingDb", t, biz[t]))
        secs.append({"title": "テーブル定義 : " + gname, "break": True, "blocks": blocks})
    blocks = [{"p": "統制データベース (ExpenseAccountingCtlDb) のテーブル。会社を切り替えても変わらない。"}]
    for t in sorted(COLS["ExpenseAccountingCtlDb"]):
        blocks.extend(table_blocks("ExpenseAccountingCtlDb", t, COLS["ExpenseAccountingCtlDb"][t]))
    secs.append({"title": "テーブル定義 : 統制データベース", "break": True, "blocks": blocks})
    bi = COLS["ExpenseAccountingBiDb"]
    secs.append({"title": "分析用データベース", "blocks": [
        {"p": "分析用データのコピー先 (ExpenseAccountingBiDb) には、システム設定 BI_TARGET_TABLES のテーブル・ビューを同じ名前で写す (ビューは表として写る)。列は業務データベースの同名のものと同じである。"},
        {"table": {"head": ["テーブル", "列数"], "widths": ["70mm", ""], "rows": [(t, str(len(c))) for t, c in sorted(bi.items())]}},
    ]})
    # 外部キー
    fk = []
    for db in ("ExpenseAccountingDb", "ExpenseAccountingCtlDb"):
        for t, cs in sorted(COLS[db].items()):
            for no, name, typ, null, key in cs:
                m = re.search(r"FK→(\w+)", key)
                if m:
                    fk.append((t, name, m.group(1)))
    secs.append({"title": "テーブルの関係 (外部キー)", "break": True, "blocks": [
        {"p": f"外部キー制約の一覧 ({len(fk)} 件)。参照先は主キー (またはコード) である。"},
        {"table": {"head": ["テーブル", "列", "参照先テーブル"], "rows": fk, "widths": ["60mm", "50mm", ""]}},
    ]})
    secs.append({"title": "ファイルの形式", "blocks": [
        {"h3": "設定ファイル appsettings.json"},
        {"table": {"head": ["キー", "内容", "既定"], "widths": ["52mm", "", "40mm"], "rows": [
            ("connectionString", "業務データベースへの接続文字列 (C# 版と同じ書式。Data Source / Initial Catalog / Integrated Security など)", ".\\SQLEXPRESS / ExpenseAccountingDb / 統合認証"),
            ("controlDatabase", "統制データベースの名前", "ExpenseAccountingCtlDb"),
            ("defaultCompanyCode", "ログイン画面で最初に選ぶ会社コード", "(空)"),
            ("clusterMaxParallel", "分散処理で 1 つの PC が同時に処理するシャード数 (0 は自動)", "0"),
            ("receiptFolder", "証憑保管フォルダ", "(C# 版から引き継ぐ)"),
            ("exportFolder", "出力ファイルの既定のフォルダ", "(C# 版から引き継ぐ)"),
            ("entraId.enabled / tenantId / clientId / scopes", "Entra ID サインインの有効化とアプリ登録の情報", "無効 / User.Read"),
            ("entraId.allowPasswordLogin / autoLinkByEmail", "パスワードでのログインを許すか / メールアドレスで利用者に自動で紐づけるか", "true / true"),
            ("entraId.linkLoginId / linkUserPrincipalName / linkObjectId", "初回に特定の利用者と紐づける指定", "(空)"),
            ("smtp.enabled / host / port / useSsl", "EDI の失敗通知に使うメール送信 (SMTP)", "無効 / 25"),
            ("smtp.fromAddress / fromName / userName / password / defaultNotifyTo / timeoutSeconds", "差出人・認証・既定の通知先・タイムアウト", "—, 30 秒"),
        ]}},
        {"note": "接続文字列・Entra ID のテナントやクライアントの ID・SMTP のパスワードの実際の値は本書に載せない。"},
        {"h3": "全銀データ (総合振込)"},
        {"p": "種別コード 21 の総合振込。レコードはすべて 120 バイト固定長 (Shift_JIS) で、ヘッダ (1) → データ (2) × n → トレーラ (8) → エンド (9) の順。依頼人コード・依頼人名・仕向銀行/支店・預金種目・口座番号はシステム設定 FB_* から取り、受取人の振込先は利用者 (立替精算) または取引先の口座を使う (ZenginWriter)。"},
        {"h3": "EB データ (入出金明細)"},
        {"p": "取込形式 (m_eb_format と項目の割り付け) で読み方を決める。固定長は「開始位置 + 長さ」(桁はバイトまたは文字で数える)、CSV は「列の位置」で項目を割り付け、レコード区分・入金/出金の値・日付の書式・和暦 2 桁年の基準を指定する。既定の形式は全銀の入出金取引明細 (200 バイト固定長、ZENGIN200) と一般的な CSV (CSV_STD)。"},
        {"h3": "EDI ファイル"},
        {"p": "連携ごとに形式 (CSV / 固定長)・文字コード・区切りと囲み・先頭と末尾の読み飛ばし・見出し行の有無と、項目ごとの取り込み先・位置 (CSV は列、固定長は開始位置と長さ)・型・書式・必須・既定値を定義する (m_edi_interface と項目の表)。取得元フォルダのファイル名のパターンに合うファイルを読み、取得後は処理済みフォルダへ移動などを行う。"},
        {"h3": "証憑ファイル"},
        {"p": "証憑保管フォルダへ取り込む場合はコピーして読み取り専用にし、パスを登録する場合はその場所を記録する。どちらも登録時に SHA-256 を記録し、整合性チェックで差し替え・破損を検知する。「フォルダをロック」は対象フォルダに書き込み・削除の拒否 ACL を設定する (解除は経理・管理者のみ)。"},
    ]})
    return {"title": "データ仕様", "sections": secs}


# ---------------- 機能 ----------------
SERVICE = {
    "home.menu": "FeatureService", "dashboard": "ReportService", "board": "BulletinService", "expense.new": "ExpenseService", "expense.list": "ExpenseService",
    "approval": "ExpenseService / GeneralRequestService", "general.new": "GeneralRequestService", "general.list": "GeneralRequestService", "task": "TaskService",
    "sales.product": "ProductService", "sales.quotation": "SalesQuotationService", "proc.quotation": "QuotationService", "proc.order": "PurchaseOrderService",
    "proc.edi": "EdiService", "ar.invoice": "InvoiceService", "ar.receipt": "ReceiptService", "ar.ebimport": "EbImportService", "sales.profit": "SalesQuotationService",
    "const.project": "ProjectService / ProjectBudgetService", "const.estimate": "EstimateService", "const.acceptance": "OrderAcceptanceService",
    "const.labor": "ProjectLaborService", "const.progress": "ProjectService", "const.cost": "AllocationService", "const.keishin": "KeishinService",
    "mfg.process": "ManufacturingService", "mfg.plan": "ProductionService", "mfg.mrp": "ProductionService", "mfg.load": "ProductionService",
    "mfg.lot": "ManufacturingService", "mfg.subcontract": "ProductionService", "mfg.inventory": "InventoryService",
    "spa.store": "SpaService", "spa.salesplan": "SpaService", "spa.sellthrough": "SpaService",
    "acc.opening": "OpeningService", "acc.journalize": "ExpenseJournalService", "acc.voucher": "JournalService", "acc.journal": "JournalService",
    "acc.payable": "PaymentService", "closing": "ClosingService", "tax.return": "TaxReturnService",
    "fin.note": "NoteService", "fin.duesched": "DueScheduleService", "ar.ebformat": "EbImportService",
    "hr.employee": "EmployeeService", "hr.assignment": "AssignmentService", "hr.payroll": "PayrollService", "hr.withholding": "PayrollService",
    "rep.detail": "DetailSearchService", "rep.ledger": "ReportService", "rep.trial": "ReportService", "rep.statement": "ReportService",
    "rep.expense": "ReportService", "rep.layout": "LayoutService",
    "bi.budget": "BudgetService", "bi.variance": "BudgetService", "bi.management": "ManagementAccountingService", "bi.dashboard": "ManagementAccountingService / LayoutService",
    "bi.export": "BiExportService", "group.company": "CompanyService / CompanyProvisioner", "consol.package": "ConsolidationService",
    "consol.worksheet": "ConsolidationService", "consol.bi": "GroupBiService", "consol.tax": "GroupBiService",
    "master": "MasterService / FeatureService / AuthService", "audit": "AuditService",
    "cluster.monitor": "ClusterService / DistributedJobRunner", "sys.dbload": "DbStatService", "sys.dbusage": "DbStatService", "sys.demodata": "DemoDataService",
}


def all_keys():
    for cht, _, keys in CHAPTERS:
        for k in keys:
            yield cht, k


def ch_functions():
    rows = []
    fid = {}
    for i, (cht, k) in enumerate(all_keys(), 1):
        fid[k] = f"F-{i:02d}"
        f = FEAT[k]
        roles = "すべて" if not f["roles"] else "・".join(ROLE[r] for r in f["roles"].split(","))
        rows.append([fid[k], cht.replace("業種別業務 ", ""), f["name"], k, f["desc"], SERVICE.get(k, ""), roles])
    proc = [
        ("経費精算の申請 (F-04・F-05)", "件名・負担部門・支払方法・明細 (発生日・費目・部門・取引先・税込金額・税区分・領収書・登録番号)・証憑",
         "明細ごとに消費税を計算 (税込 × 税率 ÷ (1 + 税率) を端数処理。適格請求書が無い仕入は経過措置の控除割合を適用し、控除できない分を費用へ)。入力チェックで費目の上限・領収書必須の超過額・必須項目 (取引先・参加者)・申請期限 (EXPENSE_DEADLINE_DAYS) を確かめる。申請で承認ルートを組み立て (m_approval_rule を系統と金額で絞り StepNo 順に展開、申請者自身が承認者のステップは飛ばす)、状態を PENDING にする。",
         "t_expense_request・明細・承認タスク・処理履歴・証憑。監査ログ。", "エラーのある入力チェック、状態が下書き/差戻し以外、他の利用者の更新 (rowversion 不一致) は保存しない。"),
        ("承認 (F-06)", "申請・承認の操作 (承認・差戻し・却下)・コメント",
         "自分が承認者の WAITING のタスクだけを処理できる。承認で次の段階へ進め、最終段階なら APPROVED。差戻しは RETURNED (申請者が直して再申請)、却下は REJECTED。まとめて承認は選んだ申請を順に承認する。",
         "承認タスクと申請の状態・処理履歴の更新。", "自分自身の申請は承認できない。状態が変わっていれば再表示を求める。"),
        ("経費の仕訳起票 (F-36)", "承認済みの申請・計上日", "費目の科目へ借方、仮払消費税、貸方に未払金 (立替)・仮払金 (仮払精算の差額は未収入金/未払金)・カード会社への未払金で仕訳を作り、申請を JOURNALIZED にする。同時に転記も選べる。債務 (t_payable) を作る。",
         "t_journal・t_journal_line・t_payable。", "計上日の会計期間が無い・締め済みなら起票しない。"),
        ("仕訳の入力・転記・赤伝 (F-37・F-38)", "計上日・種別・摘要・明細 (貸借・科目・部門・取引先・金額・税区分)", "貸借の一致・科目ごとの部門/取引先の必須・会計期間の状態を確かめて保存 (DRAFT)。転記で POSTED にし試算表へ反映。転記済みは取消 (赤伝) で逆仕訳を作り REVERSED にする。振替伝票は伝票単位の消費税計算 (税区分ごとに税抜合計 × 税率を 1 回だけ端数処理し、差額を最大金額の明細に寄せる) を選べる。",
         "t_journal・t_journal_line。採番は NumberGenerator (MERGE + HOLDLOCK)。", "貸借不一致・締め済み期間・集計専用科目は保存しない。"),
        ("債務と支払 (F-39)", "未払の債務・支払日・出金元科目", "選んだ債務から支払データを作り、全銀データ (総合振込) を出力する。確定で支払の仕訳を起票し債務を消し込む (一部支払は PARTIAL)。",
         "t_payment・明細・仕訳・全銀ファイル。", "確定済みは削除できない。"),
        ("月次締め・決算 (F-40)", "会計期間・会計年度", "締め前チェック (未転記の仕訳・貸借など) の後に期間を CLOSED にする。決算確定は全期間の締めを前提に、収益・費用を損益 (ACC_INCOME_SUMMARY) へ振り替え、繰越利益剰余金へ振り替え、次年度の期首残高を作る (第 13 期間は決算整理期間)。",
         "m_fiscal_period・m_fiscal_year・決算振替仕訳・期首残高。", "未締めの期間がある・決算確定済みの年度は解除できないなど。"),
        ("請求と入金 (F-11・F-12)", "請求書 (得意先・請求日・明細)・入金 (入金日・口座・金額・手数料・充当)", "請求の発行で売掛金 / 売上・仮受消費税の仕訳を作る。入金の確定で預金・支払手数料 / 売掛金の仕訳を作り、請求書を PARTIAL/PAID にする。過入金は仮受金。",
         "t_invoice・t_receipt と充当・仕訳。", "仕訳が下書きのままの発行・入金を取り消すと仕訳も取り消す。"),
        ("EB 入金取込 (F-13)", "銀行の入出金明細ファイル・取込形式", "取込形式で読み、入金の明細ごとに振込依頼人名を正規化 (半角カナ化・法人格と記号の除去) して登録済みの名義・取引先名/カナ・同額の未入金と照合し、似ている度合いで取引先を判定する。判定できた明細から入金伝票を作り、設定 (EB_AUTO_APPLY) により金額の合う請求書へ充当する。",
         "t_eb_import・明細・m_partner_account・入金。", "勘定日を読めない行は取り込まない。入金口座が未設定なら作らない。"),
        ("EDI 連携 (F-10)", "連携の設定 (取得元・レイアウト・スケジュール)", "予定の時刻が来た連携を DB 側で 1 件ずつ確保して実行し (二重実行しない)、取得 → 読込 → 転記 (発注・検収など) を行う。結果を実行ログに残し、失敗時は SMTP で通知する (設定が無ければログだけ)。アプリ内の 1 分ごとのタイマー (経理担当のログイン中) と EdiRunner.exe から動く。",
         "t_edi_job_log ほか、取り込んだ伝票。", "行単位のエラーは明細のエラーとして記録し、残りを続ける。"),
        ("在庫と製造原価 (F-26〜F-32)", "入庫・出庫・ロットの工程・完成", "在庫は商品 × 状態で持ち、移動平均 (新単価 = (評価額 + 入庫額) ÷ (数量 + 入庫数量)) で評価する。ロットは材料費 + 労務費 + 製造経費で原価を積み、労務費・製造経費は賃率・製造経費率 × 実績時間。所要量計算は部品表を展開し、総所要から在庫・入荷予定を引き安全在庫を足して正味所要を求め、製造・購買・外注へ振り分ける。設備負荷は計画を工順に展開して作業区・日ごとの時間を積む。",
         "t_inventory・入出庫・ロット・MRP 結果。", "在庫不足など。"),
        ("工事原価と配賦 (F-19〜F-25)", "工数・発注・経費・配賦基準", "工数の労務費 (時間 × 単価) を月末に工事原価へ振り替える。配賦は配賦元の科目の当月発生額 × (工事の基準値 ÷ 基準値の合計) で配り、端数は基準値の最大の工事へ寄せる。工事進行基準は確定した進捗率で当期の収益と原価を計上する。経審は完成工事高・技術職員から X1・X2・Y・Z・W を換算表で求め P = 0.25×X1 + 0.15×X2 + 0.20×Y + 0.25×Z + 0.15×W を試算する。",
         "配賦・振替の仕訳、t_progress、経審の結果。", "取り消した月の配賦は再実行できる。"),
        ("給与計算 (F-46)", "社員の給与情報・勤怠 (勤務日数・時間外)・その他控除", "支給 (基本給・手当・時間外 = 時間単価 × 割増率) から社会保険 (健康保険・厚生年金は料率の半分、介護保険は 40 歳以上、雇用保険は本人負担率) を引き、所得税は年間の税額を求めて 12 で割る概算、住民税は登録額。確定で給与の仕訳 (給料手当・役員報酬 / 預り金・普通預金) を起票する。",
         "t_payroll・明細・仕訳。", "所得税は税額表と 1 円単位では一致しない (近似)。"),
        ("連結 (F-61〜F-65)", "連結パッケージ・対象会社", "各社の DB から試算表の残高を会社ごとに並行で取り込み、内部取引を抽出・照合して消去仕訳を作り、個別合算 → 消去 → 連結の精算表を作る。統合 BI と連結税務は各社の DB に接続して集計する。",
         "t_consolidation ほか。", "確定済みの連結は変更できない。"),
        ("分散処理 (F-68)", "ジョブ (所要量計算などの重い集計)", "ジョブをシャードに分けて統制 DB の t_job_shard に並べ、各ノードが UPDATE ... OUTPUT の 1 文で待機中のシャードを 1 件ずつ確保して処理する。失敗したシャードは記録して他を続け、再実行できる。中止すると未処理のシャードは対象なしになる。30 日を過ぎたジョブは消せる。",
         "統制 DB の t_job・t_job_shard・t_job_log・ノード。", "1 つのシャードは 1 つのノードしか掴めない。"),
        ("デモデータの切替 (F-71)", "業種・確認の語", "伝票データを消してから選んだ建設業の業種のデモデータを入れる。データ無しへの切替もできる。消す前に機能・テーブルごとの行数を示し、確認の語 (DEMO_CLEAR_KEYWORD) の入力を求める。マスタは消さない。",
         "伝票のテーブル・t_demo_switch_log。", "外部キーの順に消す。"),
    ]
    blocks = []
    for t, i, p, o, e in proc:
        blocks.append({"h3": t})
        blocks.append({"table": {"head": ["区分", "内容"], "widths": ["22mm", ""], "rows": [("入力", i), ("処理", p), ("出力", o), ("例外", e)]}})
    return {"title": "機能仕様", "sections": [
        {"title": "機能一覧", "break": True, "blocks": [
            {"p": "メニューの機能 (m_feature の 71 件 + 業務メニュー) を、メニューの並びの順に機能 ID を振って示す。処理の中身は表のサービス (kikan.core.services) が受け持つ。SQL 文は C# 版と同一である。"},
            {"table": {"head": ["ID", "区分", "機能名", "機能キー", "概要", "主なサービス", "ロール (既定)"], "rows": rows,
                       "widths": ["11mm", "18mm", "24mm", "22mm", "", "30mm", "24mm"]}},
        ]},
        {"title": "主な機能の処理概要", "break": True, "blocks": blocks},
    ]}, fid


def ch_screens(fid):
    rows = [["SCR-00", "ログイン画面", "LoginForm", "起動時の認証 (会社・ログインID・パスワード / Entra ID)"],
            ["SCR-01", "メイン画面", "MainForm", "上部バー・左メニュー (SideNav)・中央の画面・状態表示の枠"]]
    n = 1
    for cht, k in all_keys():
        cls = VIEW_CLASS[k]
        if not cls:
            continue
        n += 1
        h = UI.get(cls, {}).get("header")
        rows.append([f"SCR-{n:02d}", FEAT[k]["name"], cls, (h[0][1] if h else FEAT[k]["desc"])])
    drows = []
    seen = set()
    m = 0
    for cht, k in all_keys():
        for c in V[k]["dialogs"]:
            if c in seen:
                continue
            seen.add(c)
            m += 1
            callers = sorted({FEAT[kk]["name"] for _, kk in all_keys() if c in V[kk]["dialogs"]})
            drows.append([f"DLG-{m:02d}", D[c]["title"], c, "・".join(callers)])
    for c, t, by in [("ConnectionSettingsForm", "データベース接続設定", "起動時 (Program)・ログイン画面"), ("EntraLinkForm", "Microsoft アカウントの紐づけ", "ログイン画面"),
                     ("ChangePasswordForm", "パスワード変更", "メイン画面"), ("ReportPrinter.PreviewForm", "帳票の印刷プレビュー", "Excel出力・印刷のある 9 画面"),
                     ("Prompt", "1 行入力 (確定解除の理由)", "予算入力")]:
        m += 1
        drows.append([f"DLG-{m:02d}", t, c, by])
    rules = [
        ("パスワード", "8 文字以上で、英大文字・英小文字・数字・記号のうち 3 種類以上。変更時は現在のパスワードを確かめる。"),
        ("ログイン", "5 回続けて失敗すると 15 分間ロック。無効な利用者はログイン不可。"),
        ("必須項目", "画面の項目名に * が付いたもの (取引先・件名・日付など)。空なら保存しない。経費明細は費目・部門・税区分・摘要・金額。"),
        ("金額・数量", "数値欄 (NumericUpDown) は範囲と小数桁を持つ。0 以下を許さない項目 (計画数量など) は保存時に確かめる。"),
        ("日付", "期間の終了日は開始日以降。計上日は登録済みでオープンの会計期間に含まれること。"),
        ("貸借", "仕訳・振替伝票・消去仕訳は借方合計と貸方合計が一致すること。"),
        ("科目の属性", "部門必須・取引先必須の科目は、その欄が空なら保存しない。集計専用の科目には直接仕訳できない。"),
        ("状態", "操作できる状態が決まっている (例 : 編集は下書き・差戻しのみ、転記済みの仕訳は参照のみ)。状態が変わっていれば再表示を求める。"),
        ("同時更新", "主要な伝票・マスタは rowversion 列で楽観的排他を行い、開いた後に他の利用者が更新していれば保存しない。"),
        ("経費の規程", "費目の 1 件上限・領収書必須の超過額・取引先/参加者の必須・申請期限 (発生日から EXPENSE_DEADLINE_DAYS 日) を入力チェックで確かめる。"),
        ("発注", "ORDER_REQUEST_REQUIRED_AMOUNT 以上の発注は承認済みの申請への紐づけを必須にする。"),
        ("導入残高", "OPENING_STRICT=1 のとき、科目残高と補助明細の差が OPENING_TOLERANCE を超えると確定させない。"),
        ("確認の語", "伝票データを消すときは DEMO_CLEAR_KEYWORD の語を入力させる。"),
    ]
    return {"title": "画面仕様", "sections": [
        {"title": "画面一覧", "break": True, "blocks": [
            {"p": "画面はすべて Swing で作り、kikan.app.forms にある。機能の画面は ViewBase (JPanel) の派生で、メイン画面の中央に表示する。ダイアログは FormBase (JDialog) の派生である。配置は WinForms と同じ Dock / Location の決まり (kikan.app.win.WinLayout) で行う。ログイン画面とメイン画面を除く機能画面は 68 (うち業務メニュー 1)。"},
            {"table": {"head": ["画面 ID", "画面名", "クラス", "役割"], "rows": rows, "widths": ["16mm", "34mm", "44mm", ""]}},
        ]},
        {"title": "ダイアログ一覧", "break": True, "blocks": [
            {"table": {"head": ["ID", "ダイアログ", "クラス", "呼び出し元"], "rows": drows, "widths": ["16mm", "44mm", "48mm", ""]}},
        ]},
        {"title": "画面遷移", "blocks": [
            {"ul": ["Program.main → 設定読込 → 接続確認 (失敗時は ConnectionSettingsForm を繰り返す) → ShellContext がログイン画面を開く。",
                    "LoginForm が OK で閉じると MainForm を開く。MainForm のログアウトで MainForm を閉じて LoginForm に戻る。どちらかを閉じるとアプリ終了。",
                    "MainForm.navigate(機能キー) で画面を切り替える。画面は初回に MainForm.createView で作ってキャッシュし、切り替えのたびに reloadData を呼ぶ。expense.new・general.new・acc.voucher はダイアログを開く。",
                    "画面から別の画面へ移るときは ViewBase.onNavigateRequested 経由で MainForm.navigate を呼ぶ。"]},
        ]},
        {"title": "入力の検証規則", "blocks": [{"items": rules, "head": "規則"}]},
    ]}


def ch_overview():
    return {"title": "システム概要", "sections": [
        {"title": "目的", "blocks": [
            {"p": "C# (WinForms) で作った「ワークフロー型基幹システム」(expense-accounting-system) を、Java 25 + Swing で同じものとして作り直す。画面・機能・計算結果・DB への書き込み内容を C# 版と一致させ、データベースは C# 版の SQL Server をそのまま共有する (どちらの版で入力しても、もう一方から見える)。ただし C# 版にあった不具合の一部は Java 版で直している (12 章)。"},
        ]},
        {"title": "対象業務", "blocks": [
            {"ul": ["申請・承認 : 経費精算、稟議・購買・出張・押印・休暇の汎用申請、作業依頼、掲示板",
                    "購買・販売 : 商品、販売見積、相見積、発注・検収、EDI、請求・入金、EB 入金取込、粗利",
                    "工事 : 工事・JV・実行予算、積算、発注書・請書、工数、出来高、原価・配賦、経営事項審査",
                    "製造・製造小売 : 工程、生産計画、所要量計算、設備負荷、製造ロット、外注、在庫、店舗、販売計画、店舗売上",
                    "経理・財務 : 導入残高、仕訳、支払、締め・決算、税務申告、手形・でんさい、期日管理",
                    "人事総務 : 社員・異動、人員手配、給与、源泉徴収票",
                    "検索・帳票・BI : 明細検索、元帳・試算表・財務諸表・経費集計、帳票レイアウト、予算・予実・管理会計・ダッシュボード、分析用データのコピー",
                    "グループ : グループ会社、連結パッケージ・精算表、統合 BI、連結税務",
                    "管理・システム : マスタ保守、監査ログ、分散処理、DB の負荷と使用状況、デモデータの切替"]},
        ]},
        {"title": "利用者", "blocks": [
            {"table": {"head": ["ロール", "コード", "主な利用"], "widths": ["30mm", "30mm", ""], "rows": [
                ("一般", "EMPLOYEE", "申請・承認待ちの確認・作業依頼・業種別業務の入力"),
                ("部門長", "MANAGER", "承認・部門の申請の確認・予算・BI・工事/製造の管理"),
                ("経理", "ACCOUNTING", "仕訳・支払・請求・入金・締め・決算・税務・給与・帳票"),
                ("役員", "EXECUTIVE", "承認・BI・連結・グループの確認"),
                ("システム管理者", "ADMIN", "すべての機能と、マスタ保守・監査ログ・システムの機能"),
            ]}},
            {"p": "デモデータの利用者は admin・yamada・suzuki・tanaka・ito・kobayashi・keiri・kbucho・yakuin (パスワードは本書に載せない)。"},
        ]},
        {"title": "範囲", "blocks": [
            {"h3": "対象"},
            {"p": "Windows のデスクトップアプリ (WorkflowKikanJava.exe) と、EDI 連携のスケジュール実行用のコンソールアプリ (EdiRunner.exe)、配布用のセットアップ (WorkflowKikanJava_Setup_v1.0.0.exe)。"},
            {"h3": "対象外"},
            {"ul": ["データベースの作成 (C# 版の統合版セットアップと DbSetup が作る。Java 版はグループ会社の DB を画面から作る機能だけを持つ)",
                    "Web 版 (ASP.NET 版・ブラウザ版は別のリポジトリ)",
                    "年末調整 (源泉徴収票は確定した給与の集計のみ)・源泉徴収税額表による月額の税額 (年額 ÷ 12 の概算)",
                    "マイナンバー (社員の画面では持たない)",
                    "銀行・取引先とのオンライン接続 (全銀・EB・EDI はファイルで受け渡す)"]},
        ]},
        {"title": "前提", "blocks": [
            {"ul": ["SQL Server (Express 可) に C# 版のスキーマとデータがあること。TCP/IP が有効で SQL Server Browser が起動していること。",
                    "接続は Windows 統合認証 (または SQL Server 認証)。",
                    "Entra ID のサインインを使う場合は、アプリ登録の「モバイル アプリケーションとデスクトップ アプリケーション」に http://localhost を登録していること。",
                    "EDI の失敗通知を送る場合は SMTP の設定があること。"]},
        ]},
    ]}


def pkg_rows():
    rows = []
    for d, label in [("app", "起動・セッション・画面共通 (C# の App)"), ("app/forms", "画面とダイアログ (C# の Forms)"), ("app/controls", "自作の部品 (C# の Controls)"),
                     ("app/printing", "帳票の出力 (C# の Printing)"), ("app/win", "WinForms 互換の配置と部品を Swing で再現する土台"), ("core", "書式 (Fmt)・金額計算 (Dec)"),
                     ("core/data", "DB 接続 (JDBC ラッパー・接続プール・設定ファイル) (C# の Data)"), ("core/models", "データの型 (C# の Models)"),
                     ("core/navigation", "メニュー構成 (C# の Navigation)"), ("core/services", "業務ロジック (C# の Services。SQL 文は C# と同一)")]:
        fs = glob.glob(os.path.join(MAIN, d.replace("/", os.sep), "*.java"))
        lines = sum(open(f, encoding="utf-8").read().count("\n") for f in fs)
        rows.append(["kikan." + d.replace("/", "."), label, str(len(fs)), f"{lines:,}"])
    return rows


def ch_architecture():
    svg = """<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 720 330' width='680'>
<defs><marker id='b' markerWidth='8' markerHeight='8' refX='7' refY='4' orient='auto'><path d='M0,0 L8,4 L0,8 z' fill='#52606d'/></marker></defs>
<style>text{font-family:'Yu Gothic UI',Meiryo,sans-serif;font-size:11.5px;fill:#1f2933}.t{font-weight:bold}.a{fill:#eef3fa;stroke:#4a6fa5}.c{fill:#f3f7f2;stroke:#5b8a5a}.d{fill:#fbf6ec;stroke:#a7864a}.l{stroke:#52606d;stroke-width:1.2;fill:none;marker-end:url(#b)}</style>
<rect class='a' x='10' y='10' width='420' height='200' rx='8'/><text class='t' x='22' y='30'>PC (Windows 10/11) WorkflowKikanJava.exe (jpackage・Java 25 同梱)</text>
<rect class='c' x='25' y='42' width='190' height='46' rx='5'/><text x='35' y='60'>画面 kikan.app.forms / controls</text><text x='35' y='77'>Swing + WinForms 互換 (app.win)</text>
<rect class='c' x='225' y='42' width='190' height='46' rx='5'/><text x='235' y='60'>帳票 app.printing</text><text x='235' y='77'>印刷 (Java2D)・Excel (XlsxWriter)</text>
<rect class='c' x='25' y='100' width='390' height='40' rx='5'/><text x='35' y='124'>業務ロジック kikan.core.services (Session がまとめて保持)</text>
<rect class='c' x='25' y='150' width='390' height='46' rx='5'/><text x='35' y='168'>DB アクセス kikan.core.data (JDBC mssql-jdbc 13.6 + HikariCP 7.1)</text><text x='35' y='186'>@名前 パラメータの SQL (C# と同一)・統合認証 DLL</text>
<rect class='a' x='10' y='222' width='200' height='44' rx='8'/><text x='20' y='240'>EdiRunner.exe (コンソール)</text><text x='20' y='257'>タスクスケジューラから実行</text>
<rect class='d' x='470' y='10' width='240' height='196' rx='8'/><text class='t' x='482' y='30'>SQL Server (.\\SQLEXPRESS, TCP)</text>
<rect class='d' x='485' y='42' width='210' height='34' rx='5' fill='#fff'/><text x='495' y='63'>ExpenseAccountingDb (業務・C001)</text>
<rect class='d' x='485' y='82' width='210' height='34' rx='5' fill='#fff'/><text x='495' y='103'>ExpenseAccountingDb_C002 … (各社)</text>
<rect class='d' x='485' y='122' width='210' height='34' rx='5' fill='#fff'/><text x='495' y='143'>ExpenseAccountingCtlDb (統制)</text>
<rect class='d' x='485' y='162' width='210' height='34' rx='5' fill='#fff'/><text x='495' y='183'>ExpenseAccountingBiDb (分析用)</text>
<rect class='c' x='250' y='222' width='200' height='44' rx='8'/><text x='260' y='240'>C# 版 (WinForms・ASP.NET)</text><text x='260' y='257'>同じ DB を共有</text>
<rect class='a' x='470' y='222' width='240' height='96' rx='8'/><text class='t' x='482' y='240'>外部</text><text x='482' y='258'>Microsoft Entra ID (MSAL4J・ブラウザー)</text><text x='482' y='276'>SMTP サーバー (EDI 失敗通知)</text><text x='482' y='294'>ファイル : 全銀・EB・EDI・証憑フォルダ</text><text x='482' y='312'>プリンター</text>
<rect class='a' x='10' y='276' width='200' height='44' rx='8'/><text x='20' y='294'>appsettings.json</text><text x='20' y='311'>(インストール先\\app)</text>
<path class='l' d='M415,170 L483,110'/><path class='l' d='M210,244 L483,64'/><path class='l' d='M450,244 L483,150'/><path class='l' d='M430,200 L470,262'/>
</svg>"""
    stack = [
        ("言語・実行環境", "Java 25 (maven.compiler.release 25)。配置する EXE は jpackage の app-image で Java 実行環境を同梱"),
        ("画面", "Swing (javax.swing)。WinForms と同じ配置 (Dock / Location) を kikan.app.win で再現。グラフは Java2D で自前描画 (ChartPanel)"),
        ("DB ドライバー", "Microsoft JDBC Driver for SQL Server 13.6.0 (mssql-jdbc 13.6.0.jre11) と統合認証用 mssql-jdbc_auth-13.6.0.x64.dll"),
        ("接続プール", "HikariCP 7.1.0 (取り出し時に SET NOCOUNT OFF を流す)"),
        ("JSON", "Jackson Databind 2.22.3 (appsettings.json)"),
        ("認証 (Entra ID)", "MSAL for Java (msal4j) 1.26.0"),
        ("メール", "Eclipse Angus Mail 2.0.4 (SMTP)"),
        ("ログ", "slf4j-nop 2.0.17 (ライブラリのログは出さない)"),
        ("テスト", "JUnit Jupiter 5.13.4。tools/test.ps1 は Eclipse コンパイラー (ecj.jar) と JUnit Console Launcher で実行"),
        ("ビルド", "Maven 3.9 (pom.xml : groupId local.kikan、artifactId workflow-kikan-java、版 1.0.0)、jpackage、PowerShell (build.ps1)"),
        ("セットアップ", ".NET Framework 4.8 の WinForms セットアップ (installer/setup) に app-image を payload.zip で埋め込む"),
        ("データベース", "SQL Server 2019 以降 (Express 可)。照合順序 Japanese_CI_AS、金額 DECIMAL(18,2)、READ_COMMITTED_SNAPSHOT ON、AUTO_CLOSE OFF"),
    ]
    folders = [
        ("src/main/java/kikan", "本体のソース (パッケージは下表)"), ("src/main/resources", "アイコン (app.ico・icons)"), ("src/test/java/kikan", "テスト"),
        ("db", "DB の作成スクリプト 00〜12 (C# 版と同じ。正の定義)"), ("native", "統合認証の DLL"), ("installer", "セットアップの作成 (build-setup.ps1)・動作確認 (setup-check.ps1)・セットアップ本体のソース (setup)"),
        ("package", "作成したセットアップ EXE"), ("tools", "テスト実行 (test.ps1)・ecj.jar・junit-console.jar・確認用スクリプト"), ("verification", "画面の撮影結果 (ui-shots・shortcut) とテスト結果のログ"),
        ("build.ps1", "ビルド → jpackage → 配置 → ショートカット"), ("pom.xml", "Maven の定義"), ("appsettings.json", "開発用の設定ファイル"), ("README.md / PORTING.md", "説明と C# → Java の移植の決まり"),
    ]
    return {"title": "システム構成", "sections": [
        {"title": "構成図", "blocks": [
            {"diagram": svg, "cap": "システム構成", "desc": "PC で動く Java 版のデスクトップアプリ (と EDI 用のコンソールアプリ) が、TCP で SQL Server の業務 DB・各社の DB・統制 DB・分析用 DB に接続する。C# 版とは同じ DB を共有する。外部には Entra ID・SMTP・ファイル・プリンターがある。"},
        ]},
        {"title": "技術スタックと版", "blocks": [{"table": {"head": ["区分", "内容"], "rows": stack, "widths": ["32mm", ""]}}]},
        {"title": "動作環境", "blocks": [{"table": {"head": ["項目", "内容"], "widths": ["32mm", ""], "rows": [
            ("OS", "Windows 10 / 11 (x64)"), ("実行環境", "不要 (EXE に同梱)。ビルドには JDK 25 と Maven 3.9"),
            ("DB", "SQL Server (既定 .\\SQLEXPRESS)。TCP/IP 有効・SQL Server Browser 起動"),
            ("画面", "メイン画面の最小 1180 × 720。フォントは Yu Gothic UI 系 (pt × 96/72 で C# と同じ大きさ)"),
            ("権限", "インストールは利用者の権限で可 (%LOCALAPPDATA%\\Programs\\WorkflowKikanJava)"),
        ]}}]},
        {"title": "フォルダとパッケージの構成", "blocks": [
            {"table": {"head": ["フォルダ・ファイル", "内容"], "rows": folders, "widths": ["50mm", ""]}},
            {"table": {"head": ["パッケージ", "内容", "ファイル数", "行数"], "rows": pkg_rows(), "widths": ["44mm", "", "18mm", "18mm"]}},
        ]},
    ]}


def ch_interfaces():
    return {"title": "外部インターフェース", "sections": [
        {"title": "コマンドライン", "blocks": [
            {"h3": "WorkflowKikanJava.exe"},
            {"p": "引数は取らない (kikan.app.Program)。起動時の Java オプションは --enable-native-access=ALL-UNNAMED・-Djava.library.path=$APPDIR・-Dfile.encoding=UTF-8・-Dsun.java2d.uiScale.enabled=true。システムプロパティ kikan.home を与えると設定ファイルの場所 (基準フォルダ) を変えられる。"},
            {"h3": "EdiRunner.exe (EDI 連携のスケジュール実行)"},
            {"table": {"head": ["引数", "動作"], "widths": ["50mm", ""], "rows": [
                ("(なし)", "実行予定の時刻が来ている連携をすべて実行して終了する"),
                ("--interface 連携コード", "指定した連携を 1 件だけ、予定に関係なく実行する"),
                ("--loop 秒", "指定した秒ごとに予定分を実行し続ける (常駐)"),
                ("--list", "登録されている連携を一覧表示する"),
            ]}},
            {"p": "終了コード : 0 = 正常 / 1 = 一部エラー / 2 = 失敗 / 3 = 起動エラー。Windows のタスクスケジューラに登録して使う。"},
            {"h3": "セットアップ WorkflowKikanJava_Setup_v1.0.0.exe"},
            {"p": "引数なしでウィザード。/S で画面を出さずに入れる (--dir パス・--no-shortcut・--launch を併用可、ログは %TEMP%\\WorkflowKikanJava_Setup.log)。"},
        ]},
        {"title": "外部サービス", "blocks": [
            {"table": {"head": ["相手", "方式", "用途・内容"], "widths": ["32mm", "40mm", ""], "rows": [
                ("SQL Server", "JDBC (TCP)・統合認証", "業務・各社・統制・分析用の DB。SQL は @名前 パラメータで渡し、文字列を連結しない"),
                ("Microsoft Entra ID", "MSAL4J のパブリッククライアント、既定のブラウザーで対話サインイン (リダイレクト http://localhost)", "サインインした本人の識別情報 (オブジェクト ID・UPN) だけを取得し、m_user.EntraObjectId / Email と突き合わせる。業務データの参照には使わない"),
                ("SMTP サーバー", "Angus Mail", "EDI 連携の失敗通知。未設定・送信失敗でも例外にせず結果を記録する"),
                ("ファイル", "ファイルの読み書き", "全銀データの出力、EB データ・EDI ファイルの取込、証憑の保管 (ACL によるロック)、CSV・Excel の出力"),
                ("プリンター", "java.awt.print", "帳票・給与明細・源泉徴収票・発注書の印刷"),
                ("C# 版", "DB の共有", "同じテーブルを読み書きする。設定は初回起動時に C# 版の appsettings.json から引き継ぐ"),
            ]}},
            {"p": "Web API の提供は無い。"},
        ]},
    ]}


def ch_processing():
    items = [
        ("消費税 (明細単位)", "税抜経理方式・税込入力。税額 = 税込額 × 税率 ÷ (1 + 税率) を明細ごとに端数処理 (TAX_ROUNDING : FLOOR / ROUND / CEILING)。適格請求書発行事業者以外からの課税仕入は経過措置の控除割合を適用し、控除できない部分は費用に算入する (TaxCalculator)。"),
        ("消費税 (伝票単位)", "税区分ごとに floor(税抜の合計 × 税率) を求めて合計し、明細単位との差額はその税区分で金額が最も大きい明細に寄せる (VoucherTaxCalculator)。"),
        ("採番", "伝票番号は種類・年月ごとの連番 (例 EXP-202610-0001)。MERGE + HOLDLOCK で同時実行でも重複しない。業務処理と同じトランザクション内で呼ぶ (NumberGenerator)。"),
        ("承認ルート", "m_approval_rule を系統 (RuleGroup) と金額で絞り、StepNo 順に承認ステップを展開する。承認者は部門長・ロール・利用者の指定。申請者自身が承認者になるステップは自動的に飛ばす (ApprovalRouteBuilder)。"),
        ("在庫の評価", "移動平均。新単価 = (これまでの評価額 + 入庫額) ÷ (これまでの数量 + 入庫数量)。出庫はその時点の単価。入出庫は必ず履歴に残し、残高は履歴から再計算できる (InventoryService)。"),
        ("製造原価", "材料費 + 労務費 + 製造経費。労務費・製造経費は工程マスタの賃率・製造経費率 × 実績時間。工程の完了時の状態 (仕掛品・半製品・製品) でロットの状態が変わる (ManufacturingService)。"),
        ("配賦", "配賦元の科目の当月発生額 × (工事の基準値 ÷ 基準値の合計)。端数は基準値の最大の工事へ寄せ、合計を発生額と一致させる (AllocationService)。"),
        ("給与", "所得税は源泉徴収税額表を持たず、年間の税額を求めて 12 で割る概算。社会保険は料率 (PAY_HEALTH_RATE・PAY_PENSION_RATE は労使折半、PAY_CARE_RATE は 40 歳以上、PAY_EMPLOYMENT_RATE は本人分)。時間外は時間単価 (月額 ÷ PAY_MONTHLY_HOURS) × PAY_OVERTIME_RATE (PayrollCalculator)。"),
        ("振込依頼人名の照合", "比べる前に全角・ひらがなを半角カナに直し、法人格の表記 (ｶﾌﾞｼｷｶﾞｲｼｬ・ｶ) など) と空白・記号・長音を落とす。部署名などは残す。登録済みの名義・取引先名/カナ・同額の未入金で似ている度合いを出し、EB_CANDIDATE_MIN_SCORE 以上を候補にする (PayerNameMatcher)。"),
        ("分散処理", "ジョブをシャードに分けて統制 DB に並べ、ノードが UPDATE ... OUTPUT の 1 文で 1 件ずつ確保する。同じ PC 内では MaxParallel の数だけ並行 (ClusterService・DistributedJobRunner)。"),
        ("経営事項審査", "P = 0.25 × X1 + 0.15 × X2 + 0.20 × Y + 0.25 × Z + 0.15 × W。各評点は評点の換算表 (区間ごとの傾きと切片) で求める (KeishinService)。"),
        ("管理会計", "限界利益 = 売上高 − 変動費、営業利益 = 限界利益 − 固定費、損益分岐点売上高 = 固定費 ÷ 限界利益率、安全余裕率 = (売上高 − 損益分岐点売上高) ÷ 売上高。費用の性質は勘定科目の CostBehavior (ManagementAccountingService)。"),
        ("決算", "月次締めをすべて終えた年度について、収益・費用を損益勘定 (ACC_INCOME_SUMMARY) へ振り替え、当期純利益を繰越利益剰余金 (ACC_RETAINED_EARNINGS) へ振り替え、BS 科目の残高を次年度の期首残高にする。試算表のドリルダウンは会計年度と期間番号で仕訳を絞る (第 13 期間の決算振替の日付が期末でないため)。"),
    ]
    states = [
        ("経費精算・汎用申請", "DRAFT (下書き) → PENDING (承認待ち) → APPROVED (承認済) → JOURNALIZED (仕訳起票済) → PAID (支払済)。分岐 : RETURNED (差戻し → 再申請で PENDING)、REJECTED (却下)、CANCELED (取下げ)"),
        ("承認タスク", "WAITING → APPROVED / RETURNED / REJECTED、申請者自身の段階は SKIPPED"),
        ("仕訳", "DRAFT (未転記) → POSTED (転記済) → REVERSED (取消済。赤伝を作る)"),
        ("債務", "OPEN → PARTIAL → PAID、CANCELED"),
        ("支払データ・入金", "DRAFT → CONFIRMED、CANCELED"),
        ("見積 (購買)", "DRAFT / RECEIVED → ADOPTED (採用) / REJECTED (不採用)"),
        ("発注", "DRAFT → ORDERED (発注確定) → RECEIVED (検収済)、CANCELED"),
        ("請求", "DRAFT → ISSUED (発行済) → PARTIAL (一部入金) → PAID (入金済)、CANCELED"),
        ("販売見積", "DRAFT → SUBMITTED (提出済) → ACCEPTED (受注) / LOST (失注) / EXPIRED (期限切れ)、CANCELED"),
        ("会計期間・年度", "OPEN → CLOSED (年度は OPEN → CLOSING → CLOSED)"),
    ]
    return {"title": "処理仕様", "sections": [
        {"title": "主な計算と判定", "break": True, "blocks": [{"items": items, "head": "処理"}]},
        {"title": "状態遷移", "blocks": [
            {"table": {"head": ["対象", "状態の遷移 (コード値は DB の CHECK 制約と一致)"], "rows": states, "widths": ["36mm", ""]}},
        ]},
        {"title": "バッチ・定期の処理", "blocks": [
            {"ul": ["EDI 連携 : アプリのメイン画面で経理担当がログインしている間、1 分ごとに予定分を実行する。常時動かす場合は EdiRunner.exe をタスクスケジューラに登録する。複数の端末で動いても、実行対象は DB 側で 1 件ずつ確保するため二重処理にならない。",
                    "分散処理 : 所要量計算などで分散処理を選ぶと、ジョブをシャードに分けて並べ、この PC と他のノードで処理する。",
                    "DB 使用状況の記録 : 手動で記録し、DBSTAT_KEEP_MONTHS を過ぎた記録は消す。",
                    "分析用データのコピー : 手動で実行し、コピー先を毎回作り直す。"]},
        ]},
    ]}


def ch_nonfunc():
    return {"title": "非機能", "sections": [
        {"title": "性能", "blocks": [{"ul": [
            "DB 接続は HikariCP で接続を使い回す (C# の SqlClient の接続プールと同じ動き)。",
            "一覧の表示件数に上限を設けた画面がある (監査ログは最新 2,000 件、明細検索は最大件数を指定)。",
            "連結の残高取込は会社ごとに並行で実行する。重い集計は分散処理でノードを増やせる。",
            "画面は初回の表示時に作り、以後は切り替えのたびにデータだけを読み込み直す。",
            "SQL Server Express は新しい DB を AUTO_CLOSE ON で作るため、作成スクリプトで OFF にして起動の遅れを防ぐ。"]}]},
        {"title": "セキュリティ", "blocks": [{"items": [
            ("認証", "ログインID とパスワード (PBKDF2-HMAC-SHA256・反復 100,000 回・ソルト 16 バイト・鍵 32 バイト) または Entra ID。5 回続けて失敗すると 15 分ロック。"),
            ("パスワードの規則", "8 文字以上・英大文字/英小文字/数字/記号のうち 3 種類以上。"),
            ("権限", "メニューの表示はロールの既定と利用者ごとの個別設定で決まる。表示は導線の制御であり、操作の可否は各サービスが利用者のロールで判定する (例 : 機能の表示設定・業態の変更はシステム管理者のみ)。"),
            ("SQL インジェクション", "SQL は @名前 のパラメータで値を渡し、入力値を SQL 文に連結しない。"),
            ("同時更新", "主要な表は rowversion で楽観的排他を行う。"),
            ("証憑の改ざん防止", "登録時に SHA-256 を記録して整合性チェックで検知。フォルダのロックは書き込み・削除の拒否 ACL。"),
            ("監査ログ", "ログイン・ログイン失敗・ロック・承認・仕訳・締め・設定の変更などを t_audit_log に残す。"),
            ("秘密情報", "接続は統合認証を既定とする。SMTP のパスワードは appsettings.json に、BI のコピー先のパスワードはシステム設定に保存する (平文)。"),
            ("個人情報", "マイナンバーは持たない。"),
        ], "head": "項目"}]},
        {"title": "ログとエラー処理", "blocks": [{"ul": [
            "業務上できない操作は BusinessException として画面にメッセージを出す。",
            "想定外の例外は画面に内容を表示する (Ui.showException)。起動時など画面に出せない段階の例外はインストール先の error.log に追記する。",
            "EDI の実行結果・エラー・通知は実行ログ (t_edi_job_log ほか) に、分散処理の結果は統制 DB のジョブのログに残す。",
            "EDI のスケジュール実行の失敗は画面を止めず、状態表示に出す。"]}]},
        {"title": "可用性・保守", "blocks": [{"ul": [
            "データは SQL Server にあり、バックアップは SQL Server の機能で行う (アプリにバックアップの機能は無い)。",
            "アプリの更新はセットアップで行い、appsettings.json・証憑・出力のフォルダを残して入れ替える。",
            "C# 版と同じ DB を使うため、スキーマを変えない (変える場合は C# 版と揃える)。"]}]},
    ]}


def ch_settings():
    cfg = []
    for line in open(os.path.join(WORK, "config.tsv"), encoding="utf-8-sig"):
        c = line.rstrip("\r\n").split("\t")
        if len(c) >= 3 and c[0].strip():
            v = c[1].strip()
            if "PASSWORD" in c[0]:
                v = "(伏せる)" if v else ""
            cfg.append((c[0].strip(), v, c[2].strip()))
    return {"title": "設定", "sections": [
        {"title": "設定ファイル", "blocks": [
            {"p": "設定ファイルはインストール先の app\\appsettings.json (開発中はプロジェクト直下)。項目は 5.7 節。初回起動時に無ければ、インストール済みの C# 版の設定を引き継いで作る。新しいセクション (entraId・smtp) が無い古い設定ファイルは、読み込み時に 1 度だけ書き戻してキーを足す。"},
        ]},
        {"title": "システム設定 (m_system_config)", "break": True, "blocks": [
            {"p": "業務の既定値・勘定科目・税・給与の料率などはデータベースの m_system_config に持ち、マスタ保守のシステム設定タブで変更する。値はデモデータのものである。"},
            {"table": {"head": ["設定キー", "値", "説明"], "rows": cfg, "widths": ["52mm", "38mm", ""]}},
        ]},
    ]}


def ch_build():
    return {"title": "ビルド・配置・運用", "sections": [
        {"title": "ビルドと配置", "blocks": [
            {"code": "pwsh -File build.ps1              # JAR → jpackage で EXE → %LOCALAPPDATA%\\Programs\\WorkflowKikanJava へ配置 → ショートカット\npwsh -File build.ps1 -RunTests    # mvn のテストも流す\npwsh -File build.ps1 -ImageOnly   # app-image (target\\dist) を作るだけ"},
            {"ul": ["mvn clean package で target/workflow-kikan.jar と lib を作り、統合認証の DLL・db フォルダとともに jpackage の app-image (名前 WorkflowKikanJava、版 1.0.0) にする。",
                    "jpackage には --add-modules で必要なモジュールを明示する (jdk.localedata : 日本語の曜日・書式、jdk.charsets : Shift_JIS、jdk.crypto.mscapi など)。ALL-DEFAULT にすると java.sql まで抜ける。",
                    "EdiRunner をコンソールの追加ランチャーとして入れる。",
                    "配置では既存の設定ファイル・証憑フォルダを引き継ぎ、デスクトップに「ワークフロー型基幹システム (Java版)」のショートカットを作る。",
                    "mvn clean は target を消すため、target\\ui-shots は先に退避する。"]},
        ]},
        {"title": "セットアップの作成", "blocks": [
            {"code": "pwsh -File installer/build-setup.ps1             # package/WorkflowKikanJava_Setup_v1.0.0.exe (約 57 MB)\npwsh -File installer/build-setup.ps1 -SkipImage  # 作成済みの app-image を使う\npowershell -File installer/setup-check.ps1 -OutDir <撮影先>  # ウィザードを最後まで操作して撮影"},
            {"ul": ["データベースは作らず、共有 DB の有無を環境の確認で表示する。",
                    "「インストールされているアプリ」に登録 (HKCU\\...\\Uninstall\\WorkflowKikanJava) し、uninstall.ps1 で削除する (DB は消さない)。"]},
        ]},
        {"title": "運用", "blocks": [{"ul": [
            "起動はデスクトップのショートカット。EDI の常時実行は EdiRunner.exe をタスクスケジューラに登録する。",
            "データのバックアップは SQL Server のバックアップで行う。テストは本番 DB を BACKUP/RESTORE で複製した ExpenseAccountingDb_JavaTest を使い、本番は書き換えない。",
            "グループ会社の DB はグループ会社の画面の「データベースを作成」で作る。",
            "デモデータの切替・伝票データの消去はシステム管理者がデモデータ切替で行う。"]}]},
    ]}


def ch_tests():
    rows = []
    total = 0
    for f in sorted(glob.glob(os.path.join(TEST, "**", "*.java"), recursive=True)):
        t = open(f, encoding="utf-8").read()
        n = len(re.findall(r"@(?:Test|ParameterizedTest|RepeatedTest)\b", t))
        if n == 0:
            continue
        total += n
        rel = os.path.relpath(f, TEST).replace(os.sep, ".")[:-5]
        rows.append(["kikan." + rel, str(n), jdoc(f)])
    return {"title": "テスト", "sections": [
        {"title": "テストの種類と実行方法", "blocks": [
            {"code": "pwsh -File tools\\test.ps1 -Package kikan          # すべて\npwsh -File tools\\test.ps1 -Classes kikan.app.forms.AllScreensSmokeTest"},
            {"items": [
                ("単体・結合テスト (サービス)", "kikan.core.services のテスト。計算 (税・給与・配賦など) と、DB を使う業務処理を確かめる。"),
                ("画面テスト", "kikan.app.forms のテスト。実際に画面を組み立てて開き、例外・エラーが出ないことを確かめ、PNG に撮る (target\\ui-shots)。全画面を admin・keiri・yamada・suzuki で開くテストと、最小の大きさ (890 × 610) で開くテストを含む。"),
                ("DB を使うテスト", "書き込みを伴うテストは本番 DB の複製 ExpenseAccountingDb_JavaTest (統制 DB も複製) を毎回作り直して使う。"),
                ("実行", "tools\\test.ps1 が Eclipse コンパイラー (-proceedOnError) でコンパイルし、JUnit Console Launcher で実行する。"),
            ], "head": "種類"},
            {"p": f"テストのファイル {len(rows)} 本、テストメソッド {total} 個 (ソースの @Test 等の数)。パラメーター化テストを展開した実行件数は 1,150 件で、2026-10-11 の全件実行ですべて合格している (verification/テスト結果_全件.log : 1150 tests successful / 0 failed)。"},
        ]},
        {"title": "テストクラス一覧", "break": True, "blocks": [
            {"table": {"head": ["テストクラス", "件数", "内容 (クラスの説明)"], "rows": rows, "widths": ["70mm", "12mm", ""]}},
        ]},
    ]}


def ch_issues():
    fixed = [
        ("経費・稟議", "同じ画面から 2 回保存すると「他の利用者が更新しました」になる / 下書きを消しても証憑の登録が残る / 証憑のボタンが選択に追従しない"),
        ("仕訳", "振替伝票が明細の消費税額を 0 で保存し、伝票単位の税計算で税額全体が調整額になる"),
        ("帳票・決算", "試算表の印刷・Excel で合計が二重になる / 明細ドリルダウンに未転記・損益振替・繰越の仕訳が混じる / 副題の「年度」が二重"),
        ("購買・請求・入金", "仕訳が下書きのままの検収・発行・入金確定を取り消すと外部キーエラーになる"),
        ("EDI・EB", "並べ替えた後に別の行を処理する / 実行者がいないと「実行中」のまま残る / 勘定日を読めない行を取り込む / 入金口座が未設定でも入金を作る"),
        ("製品・在庫", "使用中の商品を消すと SQL のエラーが出る / 在庫の無い商品の棚卸で在庫行ができない / 見積一覧の「期限切れ」が常に 0 件"),
        ("工事", "JV の表に入力できない / 取り消した月の配賦を再実行できない / 積算の保存で複合単価コードが落ちる"),
        ("人事・給与", "その他控除があると給与を確定できない / 掲示の宛先・固定手当の表に入力できない"),
        ("BI・連結", "全社共通の予算を開くと部門が変わる / 連結精算表が PL を先に並べる / 折れ線のはずのグラフが棒になる"),
        ("期日・明細検索", "検索のたびに種類が絞られる / 仕訳以外を選ぶと SQL エラー / ドリルダウンの既定件数が効かない"),
        ("システム管理", "デモデータの切替が外部キー・存在しない列で止まる / 同じ秒の DB 使用状況の比較が逆になる"),
        ("画面", "窓を小さくするとボタンと集計が重なる・文字が切れる (最小 1180 × 720 で重ならないようにした)"),
    ]
    return {"title": "制約事項・既知の課題", "sections": [
        {"title": "制約事項", "blocks": [{"ul": [
            "データベースは作らない (C# 版のセットアップが作る)。スキーマは C# 版と共有のため変えない。",
            "所得税は年額 ÷ 12 の概算で、源泉徴収税額表と 1 円単位で一致しない。源泉徴収票は年末調整の控除を含まない。",
            "マイナンバーは扱わない。",
            "連結税務はグループ通算を前提とした試算である (画面にも注記がある)。",
            "メールは EDI の失敗通知だけで、SMTP が未設定なら実行ログに残すだけになる。",
            "Entra ID を使うにはアプリ登録 (リダイレクト http://localhost) が必要。",
            "帳票の Excel 出力・印刷は 9 画面に限る (他の一覧は CSV 出力)。"]}]},
        {"title": "C# 版との違い (Java 版で直した不具合)", "blocks": [
            {"p": "画面・機能・計算は C# 版と同じだが、C# 版にあった次の不具合は Java 版で直している (DB のスキーマは変えていない。ソースには「C# 版の不具合を修正」のコメントがある)。2026-10-11 に C# 版にも同じ修正を入れている。"},
            {"table": {"head": ["区分", "内容"], "rows": fixed, "widths": ["30mm", ""]}},
        ]},
        {"title": "既知の課題", "blocks": [{"ul": [
            "コメント入力 (CommentForm) は、コメント欄 (縦 132 から高さ 120) と OK・キャンセルのボタン (縦 228) の配置座標が重なっており、ボタンの大部分がコメント欄に隠れて表示される (本書の作成時に画面を撮影して確認)。Enter では確定しない (既定のボタンが未設定)。Esc ではキャンセルできる。確定するにはボタンの見えている部分を押す。",
            "SMTP のパスワードとシステム設定 BI_TARGET_PASSWORD は平文で保存される。",
            "連結精算表の画面は、取込の済んだ連結パッケージが無いと空のまま表示される。"]}]},
    ]}


def appendix_sources():
    rows = []
    for d in ["app", "app/forms", "app/controls", "app/printing", "app/win", "core", "core/data", "core/navigation", "core/services"]:
        for f in sorted(glob.glob(os.path.join(MAIN, d.replace("/", os.sep), "*.java"))):
            n = open(f, encoding="utf-8").read().count("\n")
            doc = jdoc(f)
            name = os.path.basename(f)[:-5]
            if not doc and name in UI and UI[name].get("header"):
                doc = UI[name]["header"][0][0] + " の画面"
            if not doc:
                for dc, dd in D.items():
                    if dc == name:
                        doc = dd["title"]
            rows.append(["kikan." + d.replace("/", "."), name + ".java", str(n), doc])
    models = sorted(os.path.basename(f)[:-5] for f in glob.glob(os.path.join(MAIN, "core", "models", "*.java")))
    return {"title": "ソースファイル一覧", "appendix": True, "sections": [
        {"title": "本体のソース (models 以外)", "blocks": [
            {"p": "src/main/java/kikan 以下のファイルと、その役割 (クラスの説明コメントの先頭の文。無いものは空欄または画面名)。"},
            {"table": {"head": ["パッケージ", "ファイル", "行数", "役割"], "rows": rows, "widths": ["30mm", "48mm", "12mm", ""]}},
        ]},
        {"title": "データの型 (kikan.core.models)", "blocks": [
            {"p": f"データの型 {len(models)} ファイル。C# の Models に対応し、テーブルの行や画面の表示用の値を持つ (自動プロパティは public フィールド)。"},
            {"p": " / ".join(models)},
        ]},
    ]}


def build():
    fch, fid = ch_functions()
    chapters = [ch_overview(), ch_architecture(), fch, ch_screens(fid), ch_data(), ch_interfaces(), ch_processing(), ch_nonfunc(),
                ch_settings(), ch_build(), ch_tests(), ch_issues(), appendix_sources()]
    spec = {
        "system": "ワークフロー型基幹システム (Java版)",
        "doc": "システム仕様書",
        "subtitle": "申請・承認から会計・決算、購買・販売・工事・製造・人事・BI・連結までを扱う Java Swing 製の業務システム (C# 版と SQL Server を共有)",
        "out": "../システム仕様書.pdf",
        "cover": [["版数", "第 1.0 版"], ["発行日", "2026-10-25"], ["対象", "workflow-kikan-java 1.0.0 (Java 25 / Swing)"],
                  ["動作環境", "Windows 10 / 11 (64 ビット)・SQL Server (C# 版と共有)"]],
        "history": [["第 1.0 版", "2026-10-25", "初版"]],
        "chapters": chapters,
    }
    json.dump(spec, open(os.path.join(SRC, "システム仕様書.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    nt = sum(1 for t in COLS["ExpenseAccountingDb"] if not t.startswith("v_"))
    print("tables biz", nt, "ctl", len(COLS["ExpenseAccountingCtlDb"]), "bi", len(COLS["ExpenseAccountingBiDb"]))
    nocom = sum(1 for db in ("ExpenseAccountingDb",) for t, cs in COLS[db].items() if not t.startswith("v_") for c in cs if not CCOM.get((t, c[1])))
    print("cols without comment", nocom, "tables without title", [t for t in COLS["ExpenseAccountingDb"] if not t.startswith("v_") and not TCOM.get(t)][:20])


if __name__ == "__main__":
    build()
