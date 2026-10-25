# 機能説明書.json を作る (ソースから抜き出した画面要素 + screens_data.py の記述)
import json, os, re, shutil, sys
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from screens_data import V, D, CHAPTERS, VIEW_CLASS
from btn_data import BTN

P = r"C:\Users\HideoA\Desktop\Calude\expense-accounting-java"
SRC = os.path.join(P, "docs", "_docsrc")
SH = os.path.join(P, "verification", "ui-shots")
SC = os.path.join(P, "verification", "shortcut")
DS = os.path.join(SRC, "work", "target", "ui-shots")
IMG = os.path.join(SRC, "img")
UI = json.load(open(os.path.join(SRC, "ui.json"), encoding="utf-8"))

ROLE = {"EMPLOYEE": "一般", "MANAGER": "部門長", "ACCOUNTING": "経理", "EXECUTIVE": "役員", "ADMIN": "システム管理者"}
BT = {"CONSTRUCTION": "工事", "MANUFACTURING": "製造", "RETAIL": "物販", "MANUFACTURING+RETAIL": "製造と物販 (製造小売)"}
FEAT = {}
for line in open(os.path.join(SRC, "work", "features.tsv"), encoding="utf-8-sig"):
    c = line.rstrip("\r\n").split("\t")
    if len(c) < 8 or not c[0].strip():
        continue
    FEAT[c[0].strip()] = dict(name=c[1].strip(), cat=c[2].strip(), desc=c[3].strip(), roles=c[4].strip(), bt=c[5].strip(), order=c[6], parent=c[7].strip() == "1")
FEAT["home.menu"] = dict(name="業務メニュー", cat="ホーム", desc="使える機能を、業務の流れの順にアイコンで一覧する (m_feature には無く、すべての利用者に出る)", roles="", bt="", order="0", parent=False)

used_imgs = []
missing_btn = set()


def img(name, cap, desc):
    if name.startswith("D:"):
        src = os.path.join(DS, name[2:] + ".png"); fn = name[2:] + ".png"
    elif name.startswith("S:"):
        src = os.path.join(SC, name[2:] + ".png"); fn = "S_" + name[2:] + ".png"
    else:
        src = os.path.join(SH, name + ".png"); fn = name + ".png"
    fn = fn.replace("・", "_")
    if not os.path.exists(src):
        raise SystemExit("画像が無い: " + src)
    os.makedirs(IMG, exist_ok=True)
    dst = os.path.join(IMG, fn)
    if not os.path.exists(dst):
        shutil.copyfile(src, dst)
    used_imgs.append(fn)
    from PIL import Image
    w, h = Image.open(src).size
    b = {"img": "img/" + fn, "cap": cap, "desc": desc}
    if w < 900:
        b["width"] = f"{max(45, min(100, int(w / 1440 * 100 * 1.25)))}%"
    return b


def roles_text(key):
    f = FEAT.get(key)
    if not f or not f["roles"]:
        return "すべての利用者"
    return "・".join(ROLE.get(r, r) for r in f["roles"].split(","))


def chk_desc(c):
    if c.endswith("だけ") or c.endswith("のみ"):
        return f"チェックすると「{c}」に絞って表示する。"
    return f"チェックの有無で「{c}」を切り替える。"


def btn_desc(b, local):
    if b in local:
        return local[b]
    if b in BTN:
        return BTN[b]
    missing_btn.add(b)
    return f"「{b}」を実行する。"


def element_items(cls, local_btn=None, tabs_desc=None, skip_cols=False):
    u = UI.get(cls, {})
    local_btn = local_btn or {}
    tabs_desc = tabs_desc or {}
    items = []
    for t in u.get("tab", []):
        items.append((f"タブ「{t}」", tabs_desc.get(t, f"{t}の内容を表示する。")))
    for t, d in tabs_desc.items():
        if t not in u.get("tab", []):
            items.append((f"タブ「{t}」", d))
    caps = [c for c in u.get("caption", []) if c.strip()]
    if caps:
        items.append(("入力欄・検索条件", " / ".join(c.strip() for c in caps)))
    for c in u.get("check", []):
        if c in ("Visible", "Total", "Legend", "Value", "Required", "Primary", "Active", "Self", "Sponsor", "Use"):
            continue
        items.append((f"チェック「{c}」", chk_desc(c)))
    for b in u.get("button", []):
        items.append((f"ボタン「{b}」", btn_desc(b, local_btn)))
    if u.get("col") and not skip_cols:
        items.append(("一覧・表の列", " / ".join(u["col"])))
    if u.get("card"):
        items.append(("表示領域 (枠の見出し)", " / ".join(u["card"])))
    return items


def header_of(cls):
    h = UI.get(cls, {}).get("header")
    return h[0] if h else None


described = {}  # dialog class -> section title


def dialog_blocks(cls, sec_title):
    d = D[cls]
    blocks = [{"h3": f"関連する画面 : {d['title']}"}]
    if cls in described:
        blocks.append({"p": f"この画面は「{described[cls]}」で説明している。"})
        return blocks
    described[cls] = sec_title
    doc = UI.get(cls, {}).get("doc", "")
    doc = re.sub(r"\{@link [^}]*\}", "", doc)
    doc = re.sub(r"<[^>]+>", "", doc)
    doc = re.sub(r"\(C# では[^)]*\)", "", doc)
    doc = re.sub(r"\s+", " ", doc).strip()
    if d.get("intro"):
        blocks.append({"p": d["intro"]})
    elif doc:
        blocks.append({"p": doc})
    for (n, cap, desc) in d["imgs"]:
        blocks.append(img(n, cap, desc))
    items = element_items(cls, d.get("btn"))
    if cls == "UserEditForm" or cls.endswith("EditForm") and UI.get(cls, {}).get("extends") == "MasterEditFormBase":
        items.append(("ボタン「保存」", BTN["保存"]))
        items.append(("ボタン「キャンセル」", BTN["キャンセル"]))
    if items:
        blocks.append({"items": items, "head": "項目"})
    if d.get("note"):
        blocks.append({"note": d["note"]})
    return blocks


def feature_section(key):
    f = FEAT[key]
    cls = VIEW_CLASS[key]
    v = V[key]
    title = f["name"]
    blocks = []
    h = header_of(cls) if cls else None
    lead = f["desc"]
    para = (lead + "。" if lead and not lead.endswith("。") else lead)
    if h and h[1]:
        para = (para + " " if para else "") + h[1]
    if v.get("intro"):
        para = (para + " " if para else "") + v["intro"]
    if para:
        blocks.append({"p": para})
    info = [("機能キー", key), ("利用できるロール (既定)", roles_text(key))]
    if f.get("bt"):
        info.append(("業態", BT.get(f["bt"], f["bt"]) + " が有効なときだけ表示 (システム設定 BUSINESS_TYPES)"))
    if f.get("parent"):
        info.append(("表示の条件", "親会社 (連結の頂点) でログインしたときだけ表示"))
    info.append(("画面のクラス", (cls + ".java") if cls else "独立した画面なし (ダイアログを開く)"))
    blocks.append({"table": {"head": ["項目", "内容"], "rows": info, "widths": ["48mm", ""]}})
    for (n, cap, desc) in v["imgs"]:
        blocks.append(img(n, cap, desc))
    if cls:
        items = element_items(cls, v.get("btn"), v.get("tabs"))
        if items:
            blocks.append({"h3": "画面の項目と操作"})
            blocks.append({"items": items, "head": "項目"})
    if v.get("steps"):
        blocks.append({"h3": "操作の手順"})
        blocks.append({"ul": [f"{i}. {s}" for i, s in enumerate(v["steps"], 1)]})
    if v.get("note"):
        blocks.append({"note": v["note"]})
    for dc in v["dialogs"]:
        blocks.extend(dialog_blocks(dc, title))
    return {"title": title, "break": True, "blocks": blocks}


# ------------------------------------------------------------------
def ch_intro():
    return {"title": "はじめに", "sections": [
        {"title": "本書の目的", "blocks": [
            {"p": "本書は「ワークフロー型基幹システム (Java版)」の利用者向けに、すべての画面の表示内容と操作を説明するものである。画面ごとに画面イメージ・表示項目・ボタンの働きと、その画面から開くダイアログをまとめる。"},
            {"p": "本書の画面イメージは、アプリに含まれる画面テスト (src/test/java/kikan/app/forms の G1a〜G9b・AllScreensSmokeTest) が実際に画面を組み立てて撮影したもの (verification/ui-shots、2026-10-11 撮影) と、配置した EXE をデスクトップのショートカットから起動して撮影したもの (verification/shortcut) を使う。テストで撮っていなかった 4 つのダイアログ (データベース接続設定・パスワード変更・コメント入力・Microsoft アカウントの紐づけ) は本書のために同じ方法で撮影した。撮影後の変更はサービス層の 2 ファイル (明細検索・分析用データのコピー) だけで、画面の配置は変わっていない。"},
            {"note": "画面イメージのデータは、デモデータ (サンプル空調設備株式会社) と、画面テスト用に複製したデータベースのものである。実在の取引・人物ではない。"},
        ]},
        {"title": "システムの概要", "blocks": [
            {"p": "C# (WinForms) で作った「ワークフロー型基幹システム」(expense-accounting-system) を、Java 25 + Swing で同じものとして作り直した業務システムである。データベースは C# 版の SQL Server をそのまま共有し、どちらの版で入力しても、もう一方から見える。申請 → 承認 → 仕訳 → 転記 → 支払・入金 → 締め → 決算・税務の流れを中心に、業種別の業務 (購買・販売・工事・製造・製造小売)、人事・給与、BI 分析、グループ会社の連結、システム管理の機能を持つ。"},
            {"items": [
                ("申請・承認", "経費精算 (明細・証憑・規程チェック)、稟議・購買・出張・押印・休暇などの汎用申請、多段階の承認ルート、作業依頼。"),
                ("購買・販売", "商品マスタ、販売見積と粗利、購買の相見積・発注・検収、EDI 連携、請求 (売上計上)・入金 (消込)、EB データの入金取込。"),
                ("工事", "工事マスタ・JV・実行予算、積算 (単価マスタ・複合単価)、発注書と請書、工数、出来高査定と工事進行基準、工事原価と配賦、経営事項審査。"),
                ("製造・製造小売", "工程と標準工順、生産計画、所要量計算 (MRP)、設備負荷、製造ロット、外注加工、在庫 (移動平均)、店舗と店舗在庫、販売計画、店舗売上と消化率。"),
                ("経理・財務", "導入残高、経費の仕訳起票、振替伝票、仕訳の転記と赤伝、債務と支払 (全銀データ)、月次締め・決算確定、消費税・法人税の申告、手形・でんさい、期日管理と資金繰り。"),
                ("人事総務", "社員マスタと人事異動、人員手配、給与計算と給与仕訳、源泉徴収票。"),
                ("検索・帳票・BI", "明細の横断検索、総勘定元帳・試算表・財務諸表・経費集計、帳票レイアウト (Excel・印刷)、予算・予実対比・管理会計・経営ダッシュボード、分析用データのコピー。"),
                ("グループ・システム", "グループ会社ごとの DB、連結パッケージ・連結精算表・統合 BI・連結税務、マスタ保守・監査ログ、分散処理、DB の負荷と使用状況、デモデータの切替。"),
            ], "head": "区分"},
        ]},
        {"title": "動作環境", "blocks": [
            {"table": {"head": ["項目", "内容"], "widths": ["40mm", ""], "rows": [
                ("OS", "Windows 10 / 11 (64 ビット)"),
                ("実行環境", "不要 (配置した EXE に Java 25 の実行環境を同梱)"),
                ("データベース", "C# 版と同じ SQL Server (既定 .\\SQLEXPRESS、業務 DB ExpenseAccountingDb・統制 DB ExpenseAccountingCtlDb)。TCP/IP が有効で SQL Server Browser が起動していること (JDBC は TCP でしか繋がらない)"),
                ("認証", "Windows 統合認証 (C# 版と同じ接続文字列。統合認証用の mssql-jdbc_auth-13.6.0.x64.dll を同梱)。アプリのログインはログインID とパスワード、または Microsoft アカウント (Entra ID、設定で有効なとき)"),
                ("画面の大きさ", "メイン画面の最小は 1180 × 720 (それより小さくはならない)。中の画面は幅に合わせて検索条件やボタンを折り返す"),
                ("インストール先", "%LOCALAPPDATA%\\Programs\\WorkflowKikanJava (管理者権限は不要)"),
            ]}},
        ]},
        {"title": "起動と終了", "blocks": [
            {"h3": "インストール"},
            {"ul": ["データベースは C# 版の統合版セットアップ (WorkflowKikan_Setup_v2.6.exe) が作る。初めて入れるときは統合版から入れる。",
                    "Java 版はセットアップ WorkflowKikanJava_Setup_v1.0.0.exe を実行する。ウィザードは ようこそ → 設定 (インストール先・ショートカット) → 環境の確認 (Windows・共有 DB の有無・空き容量・既存の版) → インストール → 完了 の順に進む。",
                    "画面を出さずに入れるときは「WorkflowKikanJava_Setup_v1.0.0.exe /S [--dir パス] [--no-shortcut] [--launch]」(ログは %TEMP%\\WorkflowKikanJava_Setup.log)。",
                    "削除は Windows の「インストールされているアプリ」から行う (データベースは消さない)。"]},
            {"h3": "初回の設定"},
            {"p": "設定ファイルは インストール先\\app\\appsettings.json である。初回起動時に無ければ、インストール済みの C# 版の設定 (接続先・Entra ID・証憑フォルダ) を引き継いで作る。データベースに接続できないときは「データベース接続設定」の画面が出る (3.2 節)。"},
            {"h3": "起動・ログイン・終了"},
            {"ul": ["デスクトップの「ワークフロー型基幹システム (Java版)」から起動する。",
                    "ログイン画面で会社・ログインID・パスワードを入れてログインする (3.1 節)。ログインするとメイン画面が開き、業務メニューが表示される。",
                    "上部の「ログアウト」を押すと確認の後にメイン画面を閉じ、ログイン画面に戻る。",
                    "ログイン画面またはメイン画面を閉じるとアプリが終了する。"]},
        ]},
        {"title": "用語", "blocks": [
            {"items": [
                ("ロール", "利用者の役割。一般 (EMPLOYEE)・部門長 (MANAGER)・経理 (ACCOUNTING)・役員 (EXECUTIVE)・システム管理者 (ADMIN) の 5 つ。メニューに出る機能の既定を決める。"),
                ("機能キー", "メニューの機能を表す文字列 (expense.list など)。m_feature に登録され、表示の可否はロールの既定と利用者ごとの個別設定で決まる。"),
                ("業態", "物販 (RETAIL)・工事 (CONSTRUCTION)・製造 (MANUFACTURING)。システム設定 BUSINESS_TYPES に無い業態の機能はメニューに出ない。"),
                ("承認ルート", "申請の種類と金額で決まる承認の段階と承認者の並び。"),
                ("証憑", "領収書・請求書・見積書などの添付ファイル。証憑保管フォルダへ取り込むか、ファイルパスを登録する。"),
                ("転記", "未転記の仕訳を確定し、試算表・元帳・財務諸表に反映すること。転記した仕訳は取消 (赤伝) でしか訂正できない。"),
                ("赤伝", "転記済みの仕訳を打ち消すために作る逆の仕訳。"),
                ("月次締め", "会計期間 (月) を締め、その月の仕訳を登録・変更できなくすること。第 13 期間は決算整理期間。"),
                ("全銀データ", "全国銀行協会の総合振込の固定長ファイル。支払データから出力する。"),
                ("EB データ", "銀行の入出金明細ファイル。EB 入金取込で読み込み、振込依頼人名から取引先を判定する。"),
                ("統制データベース", "グループ会社の一覧と分散処理の情報を持つ DB (ExpenseAccountingCtlDb)。業務データは会社ごとの DB に分かれる。"),
                ("シャード", "分散処理で重い集計を分けた単位。複数のノード (プロセス) が手分けして処理する。"),
            ], "head": "用語"},
        ]},
    ]}


def ch_screens():
    rows = []
    no = 0
    rows.append((str(no := no + 1), "ログイン", "ログイン画面", "(起動時)", "すべての利用者", "3.1"))
    secmap = {}
    for ci, (cht, _, keys) in enumerate(CHAPTERS):
        for si, k in enumerate(keys, 1):
            secmap[k] = f"{ci + 4}.{si}"
    for cht, _, keys in CHAPTERS:
        for k in keys:
            if VIEW_CLASS[k] is None:
                continue
            rows.append((str(no := no + 1), cht.replace("業種別業務 ", ""), FEAT[k]["name"], k, roles_text(k), secmap[k]))
    dlg_rows = []
    for cht, _, keys in CHAPTERS:
        for k in keys:
            if VIEW_CLASS[k] is None:
                dlg_rows.append((FEAT[k]["name"], k, " → ".join(D[c]["title"] for c in V[k]["dialogs"]), secmap[k]))
    # ダイアログ一覧
    drows = []
    seen = set()
    for cht, _, keys in CHAPTERS:
        for k in keys:
            for c in V[k]["dialogs"]:
                if c in seen:
                    continue
                seen.add(c)
                drows.append((D[c]["title"], c + ".java", FEAT[k]["name"], secmap[k]))
    for c, t, s in [("ConnectionSettingsForm", "データベース接続設定", "3.2"), ("EntraLinkForm", "Microsoft アカウントの紐づけ", "3.3"),
                    ("ChangePasswordForm", "パスワード変更", "3.5"), ("PreviewForm", "印刷プレビュー (帳票)", "18.1")]:
        drows.append((t, ("ReportPrinter.PreviewForm" if c == "PreviewForm" else c) + ".java", "起動時・メイン画面・帳票", s))
    nav = """<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 720 300' width='680'>
<defs><marker id='a' markerWidth='8' markerHeight='8' refX='7' refY='4' orient='auto'><path d='M0,0 L8,4 L0,8 z' fill='#52606d'/></marker></defs>
<style>text{font-family:'Yu Gothic UI',Meiryo,sans-serif;font-size:12px;fill:#1f2933}.b{fill:#eef3fa;stroke:#4a6fa5;stroke-width:1.2}.g{fill:#f3f7f2;stroke:#5b8a5a;stroke-width:1.2}.l{stroke:#52606d;stroke-width:1.3;fill:none;marker-end:url(#a)}</style>
<rect class='b' x='10' y='20' width='130' height='44' rx='6'/><text x='75' y='40' text-anchor='middle'>起動 (Program)</text><text x='75' y='56' text-anchor='middle'>接続を確かめる</text>
<rect class='g' x='10' y='110' width='130' height='44' rx='6'/><text x='75' y='130' text-anchor='middle'>データベース</text><text x='75' y='146' text-anchor='middle'>接続設定</text>
<rect class='b' x='200' y='20' width='130' height='44' rx='6'/><text x='265' y='47' text-anchor='middle'>ログイン画面</text>
<rect class='g' x='200' y='110' width='130' height='44' rx='6'/><text x='265' y='130' text-anchor='middle'>Microsoft</text><text x='265' y='146' text-anchor='middle'>アカウントの紐づけ</text>
<rect class='b' x='390' y='20' width='150' height='44' rx='6'/><text x='465' y='40' text-anchor='middle'>メイン画面</text><text x='465' y='56' text-anchor='middle'>(業務メニューを表示)</text>
<rect class='b' x='390' y='110' width='150' height='70' rx='6'/><text x='465' y='132' text-anchor='middle'>各機能の画面 (68)</text><text x='465' y='150' text-anchor='middle'>左のメニュー・</text><text x='465' y='166' text-anchor='middle'>業務メニューのタイル</text>
<rect class='g' x='590' y='110' width='120' height='70' rx='6'/><text x='650' y='132' text-anchor='middle'>ダイアログ</text><text x='650' y='150' text-anchor='middle'>(作成・編集・</text><text x='650' y='166' text-anchor='middle'>確認・印刷)</text>
<rect class='g' x='590' y='20' width='120' height='44' rx='6'/><text x='650' y='47' text-anchor='middle'>パスワード変更</text>
<rect class='g' x='390' y='230' width='150' height='44' rx='6'/><text x='465' y='250' text-anchor='middle'>新規申請・振替伝票</text><text x='465' y='266' text-anchor='middle'>(ダイアログを直接開く)</text>
<path class='l' d='M140,42 L198,42'/><path class='l' d='M75,64 L75,108'/><path class='l' d='M140,132 C170,132 170,60 198,52'/>
<path class='l' d='M330,42 L388,42'/><path class='l' d='M265,64 L265,108'/><path class='l' d='M330,132 C360,132 360,60 388,52'/>
<path class='l' d='M465,64 L465,108'/><path class='l' d='M540,145 L588,145'/><path class='l' d='M540,42 L588,42'/><path class='l' d='M465,180 L465,228'/>
<path class='l' d='M390,30 C350,0 300,0 280,18'/><text x='335' y='12' text-anchor='middle'>ログアウト</text>
</svg>"""
    return {"title": "画面構成", "sections": [
        {"title": "画面一覧", "blocks": [
            {"p": "本システムの画面は、ログイン画面と、メイン画面の中に切り替えて表示する 68 の機能画面の、合わせて 69 画面である (メイン画面は枠であり、この数に含めない)。機能のうち 3 つ (経費の新規申請・新規申請 (稲議など)・振替伝票入力) は独立した画面を持たず、ダイアログを直接開く。".replace("稲", "稟")},
            {"table": {"head": ["No", "区分", "画面名", "機能キー", "利用できるロール (既定)", "節"], "rows": rows,
                       "widths": ["9mm", "26mm", "40mm", "30mm", "", "12mm"]}},
            {"h3": "画面を持たずにダイアログを開く機能"},
            {"table": {"head": ["機能", "機能キー", "開くダイアログ", "節"], "rows": dlg_rows, "widths": ["36mm", "26mm", "", "12mm"]}},
        ]},
        {"title": "ダイアログ一覧", "blocks": [
            {"p": "機能画面から開くダイアログ (作成・編集・確認・選択・印刷の画面) の一覧である。複数の画面から開くものは、最初に説明する節を示す。"},
            {"table": {"head": ["ダイアログ", "クラス", "主に開く画面", "節"], "rows": drows, "widths": ["48mm", "52mm", "", "12mm"]}},
        ]},
        {"title": "画面遷移", "blocks": [
            {"diagram": nav, "cap": "画面遷移の概要", "desc": "起動時に接続を確かめ、繋がらなければデータベース接続設定を出す。ログインに成功するとメイン画面が開き、左のメニューか業務メニューのタイルで機能の画面を切り替える。新規申請と振替伝票はダイアログを直接開く。ログアウトでログイン画面に戻る。"},
            {"ul": ["機能の画面は、メニューで初めて選んだときに作られ、以後は切り替えるたびに最新のデータを読み込み直す。",
                    "画面の中から別の画面へ移るリンク (ダッシュボードの「経費申請一覧へ」など) もある。",
                    "ダイアログは画面の上に開き、閉じるまで元の画面は操作できない。"]},
        ]},
        {"title": "共通の操作", "blocks": [
            {"h3": "メイン画面の構成"},
            {"items": [
                ("上部のバー", "左から、メニューの幅の切り替え (≡)、システム名、いま開いている会社 (親会社なら「(親会社)」)、ログイン中の利用者 (氏名・部門・ロール)、「パスワード変更」「ログアウト」のボタン。"),
                ("左のメニュー", "区分 (見出し) → 流れ (小見出し) → 機能 の 3 段。見出しを押すと区分を折りたたむ。≡ を押すとアイコンだけの細い表示になり、名前はツールチップで出る。承認待ちには件数のバッジが付く。"),
                ("中央", "選んだ機能の画面。上に画面名と説明、その下に検索条件、一覧、操作のボタンが並ぶ。"),
                ("下の状態表示", "会社 | 会計年度 | いまの会計期間とその状態 (オープン/締め済み) | 接続先のサーバーとデータベース。EDI 連携を自動で実行したときは、その結果もここに出る。"),
            ], "head": "部分"},
            {"h3": "一覧と入力の共通の操作"},
            {"items": [
                ("一覧の行の選択", "行を押して選び、下のボタン (編集・削除など) で操作する。多くの一覧は行のダブルクリックで詳細・編集の画面が開く。"),
                ("一覧の並べ替え", "列の見出しを押すとその列で並べ替える。"),
                ("日付の入力", "yyyy/MM/dd で表示する。右の ▼ でカレンダーを開く。↑↓ キーで日を 1 日ずつ増減できる。"),
                ("コードの入力 (科目・取引先など)", "コードを入れると前方一致で確定する (例: 6210 → 旅費交通費)。名称・カナの一部を入れると候補を出す。▼ または Alt+↓ で全件を出し、Enter / Tab で確定、Esc で取り消す。"),
                ("金額・数量の入力", "右の ▲▼ または直接入力。桁区切りで表示する。"),
                ("ダイアログのキー", "Enter で既定のボタン (保存・確定など)、Esc で閉じる (キャンセル)。"),
                ("処理中の表示", "時間のかかる読み込みの間はマウスカーソルが待ちの形になる。"),
                ("エラーの表示", "入力の誤りや業務上できない操作はメッセージの画面で知らせる。思わぬエラーは内容を表示し、起動時のエラーはインストール先の error.log に残す。"),
            ], "head": "操作"},
            {"h3": "帳票の出力 (Excel出力・印刷・レイアウト)"},
            {"p": "経費申請一覧・請求業務・仕訳一覧・総勘定元帳・合計残高試算表・損益計算書/貸借対照表・期日管理・手形・債権管理・明細検索の 9 画面には「Excel出力」「印刷」「レイアウト」のボタンがある。値は画面の表から取るため、画面に出ている数字と出力した数字は一致する。列・用紙・余白は帳票レイアウト設定 (13.6 節) に従う。詳しくは 18 章。"},
            {"h3": "証憑 (添付ファイル)"},
            {"p": "経費申請・汎用申請・見積・発注・請求の画面には証憑の欄があり、ファイル名・登録方法・サイズ・フォルダ・登録者・登録日時・保存先・状態を一覧する。「証憑を添付」で登録方法 (証憑保管フォルダへ取り込む / ファイルパスを登録する) を選んで添付し、「開く」「フォルダを開く」「登録解除」「フォルダをロック」「ロック解除」「整合性チェック」を行える。申請を保存する前に添付したものは、保存したときにまとめて登録される。"},
            {"h3": "コメント入力"},
            img("D:D_コメント入力", "コメント入力", "承認・差戻し・却下・取消などの理由を入れる汎用のダイアログ。題と案内文、ボタンの名前は呼び出した操作によって変わる。理由が必須の操作では空のまま確定できない。なお、コメント欄とボタン (OK・キャンセル) の配置座標が重なっており、ボタンの大部分がコメント欄に隠れて表示される (ソースの座標どおりの表示)。"),
            {"h3": "ロールとメニューの表示"},
            {"p": "メニューに出る機能は、ロールの既定 (m_feature の DefaultRoles) と、マスタ保守の機能表示設定で利用者ごとに付けた個別設定で決まる。業態 (BUSINESS_TYPES) に無い業態の機能と、子会社でログインしたときの連結の機能は出ない。表示の制御は導線の制御であり、実際に操作できるかどうかは各機能の権限判定で確かめる。ロール別の既定は付録 A。"},
        ]},
    ]}


def ch_login():
    secs = []
    secs.append({"title": "ログイン画面", "break": True, "blocks": [
        {"p": "起動すると最初に出る画面である。会社を選び、ログインID とパスワードを入れてログインする。設定で Entra ID が有効なときは「Microsoft アカウントでサインイン」も使える。"},
        img("S:01_ログイン画面", "ログイン画面", "会社・ログインID・パスワードの欄と「ログイン」ボタン、Entra ID が有効なときは「Microsoft アカウントでサインイン」のボタンが並ぶ。会社の選択肢は統制データベースのグループ会社 (親会社には「(親会社)」が付く)。"),
        img("S:03_ログイン失敗", "ログイン画面 (ログインに失敗したとき)", "ログインID またはパスワードが違うと、欄の下に理由と、あと何回失敗するとロックされるかを赤字で出す。5 回続けて失敗すると 15 分間ロックされる。"),
        {"items": element_items("LoginForm") + [
            ("リンク「終了」", "アプリを終了する。"),
            ("リンク「接続設定」", "データベース接続設定の画面 (3.2 節) を開く。保存した場合は「接続設定を保存しました。アプリケーションを再起動してください。」と出るので、アプリを起動し直す。"),
            ("ロック", "パスワードを 5 回続けて間違えると 15 分間ログインできない。システム管理者はマスタ保守の「ロック解除」で解除できる。"),
            ("無効な利用者", "無効にした利用者はログインできない (「このアカウントは無効です」と出る)。"),
            ("監査ログ", "ログイン・ログイン失敗・ロックは監査ログに残る。"),
        ], "head": "項目"},
    ]})
    secs.append({"title": "データベース接続設定", "break": True, "blocks": [
        {"p": "起動時にデータベースへ接続できなかったときに出る。サーバー・データベース・認証の方法を直し、「接続テスト」で確かめてから「保存して続行」を押す。設定は appsettings.json の接続文字列に保存される。"},
        img("D:D_データベース接続設定", "データベース接続設定", "サーバー (既定 .\\SQLEXPRESS)・データベース (ExpenseAccountingDb)・Windows 認証を使うか (使わないときはログインID とパスワード) を入れる。下に前回のエラーの内容を赤字で出す。撮影のため、エラーの文言は見本を表示している。"),
        {"items": element_items("ConnectionSettingsForm") + [("入力欄", "サーバー / データベース / ログインID / パスワード")], "head": "項目"},
    ]})
    secs.append({"title": "Microsoft アカウントの紐づけ", "break": True, "blocks": [
        {"p": "Entra ID のサインインには成功したが、対応する利用者がまだ登録されていないときに出る。ログインID とパスワードで本人であることを確かめてから紐づけるため、管理者を待たずに利用者自身で復旧できる。"},
        img("D:D_Microsoftアカウントの紐づけ", "Microsoft アカウントの紐づけ", "サインインしたアカウント名と、紐づける利用者のログインID・パスワードの欄を出す。撮影は実際のサインインを行わず、見本のアカウント名 (user@example.com) を渡して画面を表示したもの。"),
        {"items": element_items("EntraLinkForm"), "head": "項目"},
        {"note": "Entra ID のサインインそのもの (ブラウザーで開く Microsoft のサインイン画面) は外部のサービスの画面のため本書には載せない。"},
    ]})
    secs.append({"title": "メイン画面", "break": True, "blocks": [
        {"p": "ログインすると開く画面である。上部のバー・左のメニュー・中央の画面・下の状態表示からなる (2.4 節)。窓の題は「ワークフロー型基幹システム - 会社名」。経理のロールでログインした場合は、アプリを開いている間、1 分ごとに実行予定の EDI 連携を実行し、結果を状態表示に出す。"},
        img("S:03_メイン画面", "メイン画面 (業務メニューを表示)", "デスクトップのショートカットから起動し、経理担当でログインした直後の画面。左のメニューで機能を選ぶと中央の画面が切り替わる。"),
        img("メイン画面_細いメニュー", "メイン画面 (細いメニュー)", "上部の ≡ を押して左のメニューをアイコンだけの細い表示にした状態。中央の画面が広くなる。"),
        img("S:06_ダッシュボード", "メイン画面 (ダッシュボードを表示)", "左のメニューでダッシュボードを選んだ状態。選んだ機能はメニューで強調表示される。"),
    ]})
    secs.append({"title": "パスワード変更", "break": True, "blocks": [
        {"p": "上部のバーの「パスワード変更」で開く。現在のパスワードを確かめ、新しいパスワードに変える。"},
        img("D:D_パスワード変更", "パスワード変更", "現在のパスワード・新しいパスワード・確認のための再入力を入れる。新しいパスワードは 8 文字以上で、英大文字・英小文字・数字・記号のうち 3 種類以上を含める。"),
        {"items": element_items("ChangePasswordForm") + [("入力欄", "現在のパスワード / 新しいパスワード / 確認のため再入力")], "head": "項目"},
    ]})
    return {"title": "ログインとメイン画面", "sections": secs}


def ch_output():
    return {"title": "帳票とファイルの出力", "sections": [
        {"title": "帳票の印刷と Excel 出力", "break": True, "blocks": [
            {"p": "「印刷」は帳票レイアウトの設定 (用紙・向き・余白・列の幅・見出し・合計) どおりに印刷プレビューを開く。プレビューでページを送り、倍率を変え、「印刷...」でプリンターを選んで出力する。「Excel出力」は同じ設定の列・見出し・合計で .xlsx を作る。"},
            img("G2_印刷プレビュー", "印刷プレビュー (合計残高試算表)", "帳票の印刷プレビュー。上の「< 前」「次 >」でページを送り、倍率を選び、「印刷...」でプリンターへ出す。"),
            img("G2_印刷ページ1", "印刷の 1 ページ目 (合計残高試算表)", "印刷される 1 ページ目の見本。表題・副題 (期間や条件)・会社名・出力日時・ページ番号と、設定した列が並ぶ。"),
            {"items": element_items("ReportPrinter") + [("倍率", "プレビューの拡大・縮小")], "head": "項目"},
        ]},
        {"title": "出力するファイル", "blocks": [
            {"table": {"head": ["出力物", "出す画面", "形式・内容"], "widths": ["38mm", "48mm", ""], "rows": [
                ("CSV", "一覧を持つほとんどの画面の「CSV出力」", "画面の一覧の列をそのまま CSV に保存する。保存先は都度選ぶ。"),
                ("Excel (.xlsx)", "Excel出力のある 9 画面", "帳票レイアウトの設定どおりの列・見出し・合計。"),
                ("全銀データ", "債務・支払管理 (支払データタブ)", "総合振込の固定長ファイル (Shift_JIS)。依頼人・仕向銀行はシステム設定 FB_*。"),
                ("給与明細・源泉徴収票", "給与計算・源泉徴収票", "1 人 1 枚で既定のプリンターへ印刷する (印刷プレビューあり)。"),
                ("発注書", "発注書・請書", "選んだ発注の発注書を印刷する。"),
                ("経審の提出資料", "経営事項審査", "工事経歴・技術職員名簿などを出力する。"),
                ("EB の見本ファイル", "EB 入金取込", "選んだ取込形式の見本を作る (動作確認用)。"),
                ("分析用データ", "分析用データのコピー", "対象のテーブル・ビューを別インスタンスの DB (既定 ExpenseAccountingBiDb) へコピーする。"),
            ]}},
            {"h3": "読み込むファイル"},
            {"table": {"head": ["入力物", "読む画面", "形式・内容"], "widths": ["38mm", "48mm", ""], "rows": [
                ("EB データ (入出金明細)", "EB 入金取込", "全銀の固定長 (200 バイト) や CSV。読み方は EB データ形式設定で決める。"),
                ("EDI ファイル", "EDI 連携 (と EdiRunner.exe)", "CSV / 固定長。取得元のフォルダから取得し、レイアウトどおりに読んで発注・検収などへ転記する。"),
                ("証憑ファイル", "経費申請などの証憑の欄", "任意のファイル (PDF・画像など)。証憑保管フォルダへ取り込むか、パスを登録する。"),
            ]}},
        ]},
    ]}


def ch_messages():
    rows = [
        ("ログインIDまたはパスワードが正しくありません。(あと N 回失敗するとロックされます)", "ログイン", "入力を確かめる。忘れた場合はシステム管理者にパスワードの初期化を依頼する。"),
        ("連続してログインに失敗したため、アカウントがロックされています。", "ログイン", "表示された時刻以降に再試行するか、システム管理者にロック解除を依頼する。"),
        ("このアカウントは無効です。システム管理者に連絡してください。", "ログイン", "システム管理者に利用者の有効化を依頼する。"),
        ("データベースに接続できません", "起動時", "SQL Server の起動・TCP/IP の有効化・SQL Server Browser の起動を確かめ、接続設定を直して「接続テスト」する。"),
        ("新しいパスワードが一致しません。", "パスワード変更", "新しいパスワードと確認の入力を同じにする。"),
        ("他の利用者がこの○○を更新しました。画面を再表示してからやり直してください。", "各編集画面", "別の利用者が先に更新している。画面を開き直して最新の内容から操作する。"),
        ("○○ は月次締めが完了しているため、仕訳を登録・変更できません。", "仕訳・起票の画面", "計上日を締めていない期間にするか、経理担当に締めの解除を依頼する。"),
        ("○○ を含む会計期間が登録されていません。会計期間マスタを確認してください。", "仕訳・起票の画面", "計上日を確かめる。会計年度が未登録なら決算確定で次年度を作る。"),
        ("ステータスが「○○」の申請は…できません。", "申請・伝票の画面", "状態によってできない操作である。一覧で状態を確かめる。"),
        ("自分自身の申請は承認できません。", "承認待ち", "別の承認者に承認を依頼する。"),
        ("対象の申請を選択してください。など", "一覧の画面", "一覧で対象の行を選んでからボタンを押す。"),
        ("○○を入力してください。/ ○○を選択してください。", "入力の画面", "必須の項目を入れる。"),
        ("貸借が一致しません (借方合計と貸方合計の差)", "仕訳・振替伝票", "借方と貸方の合計を合わせる (振替伝票は「差額を入れる」で調整できる)。"),
        ("取消理由を入力してください。/ 取り消す理由を入力してください。", "取消の操作", "理由の欄に入力する。"),
        ("機能の表示設定を変更する権限がありません。", "マスタ保守", "システム管理者で操作する。"),
        ("出力する明細がありません。", "CSV出力", "検索条件を見直し、一覧にデータがある状態で出力する。"),
    ]
    # 画面ごとのメッセージ (ソースから抜き出したもの)
    by = []
    for cls in sorted(UI):
        ms = [m for m in UI[cls].get("msg", []) if len(m) >= 6 and "「" not in m[-2:]]
        if ms and (cls.endswith("View") or cls.endswith("Form")):
            by.append((cls, " / ".join(x.replace("\\n", " ") for x in ms[:12])))
    return {"title": "メッセージとエラー時の対処", "sections": [
        {"title": "主なメッセージと対処", "break": True, "blocks": [
            {"p": "業務上できない操作や入力の誤りは、メッセージの画面で知らせる。主なものと対処を示す (○○ には対象の名前や日付が入る)。"},
            {"table": {"head": ["メッセージ", "出る場面", "対処"], "rows": rows, "widths": ["72mm", "30mm", ""]}},
        ]},
        {"title": "画面ごとのメッセージ", "break": True, "blocks": [
            {"p": "各画面のソースコードにある、画面から出すメッセージの文言 (先頭の 12 件まで) を画面のクラスごとに示す。サービス (業務ロジック) が出すメッセージは画面の操作に応じて表示される。"},
            {"table": {"head": ["画面のクラス", "メッセージ"], "rows": by, "widths": ["45mm", ""]}},
        ]},
    ]}


def appendix():
    roles = ["EMPLOYEE", "MANAGER", "ACCOUNTING", "EXECUTIVE", "ADMIN"]
    rows = []
    for cht, _, keys in CHAPTERS:
        for k in keys:
            f = FEAT[k]
            rs = f["roles"].split(",") if f["roles"] else roles
            rows.append([f["name"], k] + ["○" if r in rs else "" for r in roles] + [("親会社のみ" if f["parent"] else "") + (BT.get(f["bt"], f["bt"]) if f["bt"] else "")])
    keys = [
        ("Enter", "ダイアログの既定のボタン (保存・確定・ログインなど) を押す"),
        ("Esc", "ダイアログを閉じる (キャンセル)。コード入力の候補を閉じる"),
        ("F2", "請求書・発注・見積・振替伝票の入力で明細の行を追加する"),
        ("F5", "工数入力で入力した工数を登録する"),
        ("Ctrl+Enter", "振替伝票を保存する"),
        ("↑ / ↓ (日付の欄)", "日付を 1 日ずつ増減する"),
        ("Alt+↓ / ▼ (コードの欄)", "候補の全件を表示する"),
        ("Enter / Tab (コードの欄)", "候補を確定する"),
    ]
    cfg = []
    for line in open(os.path.join(SRC, "work", "config.tsv"), encoding="utf-8-sig"):
        c = line.rstrip("\r\n").split("\t")
        if len(c) >= 3 and c[0].strip():
            val = c[1].strip()
            if "PASSWORD" in c[0]:
                val = "(伏せる)" if val else ""
            cfg.append((c[0].strip(), val, c[2].strip()))
    return [
        {"title": "ロール別の利用できる機能 (既定)", "appendix": True, "sections": [
            {"title": "機能とロールの対応", "blocks": [
                {"p": "m_feature の DefaultRoles による既定である。利用者ごとの個別設定 (マスタ保守の機能表示設定) があれば、それが優先される。業務メニュー (home.menu) はすべての利用者に出る。"},
                {"table": {"head": ["機能", "機能キー", "一般", "部門長", "経理", "役員", "管理者", "条件"], "rows": rows,
                           "widths": ["40mm", "30mm", "11mm", "13mm", "11mm", "11mm", "13mm", ""]}},
            ]}]},
        {"title": "キー操作一覧", "appendix": True, "sections": [
            {"title": "キー操作", "blocks": [{"items": keys, "head": "キー"}]}]},
        {"title": "システム設定の項目", "appendix": True, "sections": [
            {"title": "システム設定 (m_system_config)", "blocks": [
                {"p": "マスタ保守のシステム設定タブで変更できる項目である。値は撮影に使ったデモデータの値である。"},
                {"table": {"head": ["設定キー", "値", "説明"], "rows": cfg, "widths": ["52mm", "40mm", ""]}},
            ]}]},
    ]


def build():
    if os.path.isdir(IMG):
        shutil.rmtree(IMG)
    chapters = [ch_intro(), ch_screens(), ch_login()]
    for cht, lead, keys in CHAPTERS:
        secs = [feature_section(k) for k in keys]
        secs[0]["blocks"].insert(0, {"note": lead})
        chapters.append({"title": cht, "sections": secs})
    chapters.append(ch_output())
    chapters.append(ch_messages())
    chapters.extend(appendix())
    spec = {
        "system": "ワークフロー型基幹システム (Java版)",
        "doc": "機能説明書",
        "subtitle": "申請・承認から会計・決算、購買・販売・工事・製造・人事・BI・連結までを扱う Java Swing 製の業務システム (C# 版と SQL Server を共有)",
        "out": "../機能説明書.pdf",
        "cover": [["版数", "第 1.0 版"], ["発行日", "2026-10-25"], ["対象", "workflow-kikan-java 1.0.0 (Java 25 / Swing)"],
                  ["動作環境", "Windows 10 / 11 (64 ビット)・SQL Server (C# 版と共有)"]],
        "history": [["第 1.0 版", "2026-10-25", "初版"]],
        "chapters": chapters,
    }
    json.dump(spec, open(os.path.join(SRC, "機能説明書.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print("images", len(used_imgs), "unique", len(set(used_imgs)))
    print("missing_btn", sorted(missing_btn))
    print("dialogs described", len(described), "of", len(D))


if __name__ == "__main__":
    build()
