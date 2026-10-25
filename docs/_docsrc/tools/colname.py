# 列名 (英語の CamelCase) から日本語の説明を組み立てる。作成スクリプトにコメントの無い列に使う。
import re

FULL = {
    "Remarks": "備考", "CreatedAt": "作成日時", "UpdatedAt": "更新日時", "CreatedByUserId": "作成者 (利用者 ID)",
    "UpdatedByUserId": "更新者 (利用者 ID)", "RowVer": "行バージョン (楽観的排他に使う)", "IsActive": "有効か", "LineNo": "行番号",
    "DisplayOrder": "表示順", "Status": "状態", "Description": "説明", "Title": "件名・題", "Spec": "規格・仕様", "Body": "本文",
    "Comment": "コメント", "Note": "メモ", "Message": "メッセージ", "Detail": "詳細", "Category": "分類", "Method": "方法",
    "DrCr": "貸借 (D=借方 C=貸方)", "Sha256": "ファイルの SHA-256", "Align": "寄せ", "Orientation": "用紙の向き",
    "Reads": "読み取り回数", "Writes": "更新回数", "Slope": "傾き", "Intercept": "切片", "Address": "住所", "Phone": "電話番号",
    "Email": "メールアドレス", "Priority": "優先順位", "Importance": "重要度", "Difference": "差額", "GridLines": "罫線を引くか",
    "M01": "1 月目の金額", "M02": "2 月目の金額", "M03": "3 月目の金額", "M04": "4 月目の金額", "M05": "5 月目の金額", "M06": "6 月目の金額",
    "M07": "7 月目の金額", "M08": "8 月目の金額", "M09": "9 月目の金額", "M10": "10 月目の金額", "M11": "11 月目の金額", "M12": "12 月目の金額",
    "PasswordHash": "パスワードのハッシュ (PBKDF2-HMAC-SHA256)", "PasswordSalt": "パスワードのソルト", "FailedLoginCount": "連続ログイン失敗回数",
    "LockedUntil": "ロックの解除日時", "ScoreX1": "評点 X1", "ScoreX2": "評点 X2", "ScoreY": "評点 Y", "ScoreZ": "評点 Z",
    "HasIso9001": "ISO 9001 を取得しているか", "HasIso14001": "ISO 14001 を取得しているか", "HasEcoAction21": "エコアクション 21 を取得しているか",
    "DataKb": "データの大きさ (KB)", "IndexKb": "索引の大きさ (KB)", "TotalKb": "合計の大きさ (KB)", "RowCnt": "行数",
    "ElapsedMs": "所要時間 (ミリ秒)", "LastNumber": "最後に採番した番号", "CompanyCodeB": "相手の会社コード", "NotifyOnSuccess": "成功時も通知するか", "HasHeaderLine": "見出し行があるか", "HasReceipt": "領収書があるか", "NonDeductibleTax": "控除対象外の消費税", "DeductibleTax": "控除対象の消費税", "RecognitionMethod": "収益認識の方法 (工事完成基準 / 工事進行基準)", "PaymentMethod": "支払方法", "RowCountTotal": "行数の合計", "RowCountCopied": "コピーした行数",
}
TOK = {
    "Id": "ID", "Code": "コード", "Name": "名", "No": "番号", "Kana": "カナ", "Amount": "金額", "Qty": "数量", "Quantity": "数量",
    "Date": "日", "At": "日時", "By": "者", "User": "利用者", "Type": "種別", "Count": "件数", "Total": "合計", "Rate": "率",
    "Price": "単価", "Cost": "原価", "Tax": "消費税", "Net": "税抜", "Gross": "総額", "Unit": "単位", "Line": "明細", "Header": "見出し",
    "Account": "勘定科目", "Dept": "部門", "Partner": "取引先", "Product": "商品", "Project": "工事", "Store": "店舗", "Employee": "社員",
    "Request": "申請", "Expense": "経費", "Journal": "仕訳", "Invoice": "請求", "Receipt": "入金", "Payment": "支払", "Payable": "債務",
    "Quotation": "見積", "Quote": "見積", "Purchase": "発注", "Order": "発注", "Sales": "販売", "Sale": "売上", "Budget": "予算",
    "Plan": "計画", "Lot": "ロット", "Process": "工程", "Workcenter": "作業区", "Subcontract": "外注", "Subcon": "外注",
    "Estimate": "積算", "Keishin": "経審", "Engineer": "技術職員", "Consol": "連結", "Consolidation": "連結", "Company": "会社",
    "Fiscal": "会計", "Year": "年度", "Period": "期間", "Month": "月", "Ym": "年月", "Day": "日", "Days": "日数", "Hours": "時間",
    "Start": "開始", "End": "終了", "From": "開始", "To": "終了", "Before": "変更前", "After": "変更後", "Step": "段階",
    "Approver": "承認者", "Applicant": "申請者", "Role": "ロール", "Rule": "ルール", "Group": "系統", "Feature": "機能",
    "Created": "作成", "Updated": "更新", "Fixed": "確定", "Closed": "締め", "Posted": "転記", "Issued": "発行", "Ordered": "発注",
    "Received": "受領", "Confirmed": "確定", "Applied": "適用", "Imported": "取込", "Released": "展開", "Published": "公開",
    "Submitted": "申請", "Completed": "完了", "Started": "開始", "Finished": "終了", "Decided": "判断", "Acted": "処理",
    "Registered": "登録", "Sent": "送信", "Taken": "記録", "Locked": "ロック", "Processed": "処理", "Calculated": "計算",
    "Assessed": "査定", "Settled": "決済", "Paid": "支払済", "Done": "完了", "Read": "既読", "Logged": "記録", "Run": "実行",
    "Last": "最終", "First": "最初", "Next": "次回", "Current": "現在", "Default": "既定", "Parent": "親", "Child": "子",
    "Source": "元", "Target": "対象", "Related": "関連", "Ref": "参照", "File": "ファイル", "Folder": "フォルダ", "Path": "パス",
    "Size": "サイズ", "Format": "形式", "Field": "項目", "Item": "項目", "Value": "値", "Key": "キー", "Label": "ラベル", "Text": "文言",
    "Hint": "入力の案内", "Choices": "選択肢", "Required": "必須", "Visible": "表示", "Show": "表示する", "Legend": "凡例",
    "Bank": "銀行", "Branch": "支店", "Self": "自社", "Remit": "仕向", "Payer": "振込依頼人", "Payee": "支払先", "Card": "カード",
    "Evidence": "証憑", "Bulletin": "掲示", "Task": "作業依頼", "Assignment": "手配", "Assignee": "担当者", "Labor": "労務",
    "Progress": "出来高・進捗", "Revenue": "収益", "Allocation": "配賦", "Material": "材料", "Overhead": "製造経費", "Machine": "機械",
    "Other": "その他", "Direct": "直接", "Common": "共通", "Temp": "仮設", "Site": "現場", "Mgmt": "管理", "General": "一般",
    "Admin": "管理", "Composite": "複合単価", "Component": "構成品", "Loss": "ロス", "Setup": "段取り", "Safety": "安全", "Stock": "在庫",
    "State": "状態", "Output": "出力", "Move": "移動", "Inventory": "在庫", "Supply": "支給", "Supplied": "支給", "Defect": "不良",
    "Mrp": "所要量計算", "Result": "結果", "Load": "負荷", "Note": "証書", "Instrument": "決済手段", "Event": "できごと", "App": "充当",
    "Bill": "手形", "Opening": "導入残高", "Acceptance": "請書", "Reminder": "督促", "Diff": "差", "Earning": "支給", "Deduction": "控除",
    "Payroll": "給与", "Overtime": "時間外", "Work": "勤務・作業", "Slip": "票", "Withholding": "源泉徴収", "Dependent": "扶養",
    "Pay": "給与", "Position": "役職", "Grade": "等級", "Birth": "生年月", "Hire": "入社", "Retire": "退職", "Retired": "退職",
    "Emergency": "緊急連絡先", "Last Name": "姓", "Employment": "雇用", "Valid": "有効", "Effective": "有効",
    "Score": "評点", "Lower": "下限", "Upper": "上限", "Bound": "境界", "Min": "最小", "Max": "最大", "Basis": "基準",
    "Settlement": "決済", "Cash": "現金", "Ratio": "比率", "Match": "一致", "Matched": "一致", "Calc": "計算", "Base": "基準",
    "Lead": "リード", "Time": "時間", "Primary": "主", "Supplier": "仕入先", "Contract": "契約", "Recognition": "認識", "Jv": "JV",
    "Public": "公共", "Chief": "責任", "Completion": "完成", "Sponsor": "幹事会社", "Margin": "余白", "Top": "上", "Bottom": "下",
    "Left": "左", "Right": "右", "Mm": "(mm)", "Font": "文字", "Footer": "脚注", "Printed": "出力", "Page": "ページ", "Number": "番号",
    "Prefix": "接頭辞", "Area": "エリア", "Open": "開店", "Close": "閉店", "Config": "設定", "Built": "組込", "In": "", "Price Code": "",
    "Login": "ログイン", "Password": "パスワード", "Parallel": "並列", "Table": "テーブル", "Rows": "行数", "Copied": "コピー",
    "Snapshot": "記録", "Publish": "掲載", "Ownership": "持株", "Scope": "範囲", "Elim": "消去", "Interco": "内部取引", "Counter": "相手",
    "Eliminated": "消去済み", "Data": "データ", "Used": "使用", "Kb": "(KB)", "Log": "ログ", "Writes": "更新", "Stats": "統計",
    "Since": "以降", "Available": "取得可", "Access": "アクセス", "Deleted": "削除", "Inserted": "追加", "Tran": "取引", "Raw": "元の",
    "Archived": "移動先の", "Notification": "通知", "Subject": "件名", "Address": "住所", "Fax": "FAX", "Document": "書類",
    "Action": "操作", "Interface": "連携", "Edi": "EDI", "Error": "エラー", "Success": "成功", "Record": "レコード", "Job": "ジョブ",
    "Kind": "種類", "Agency": "機関", "Analysis": "分析", "Person": "人", "Point": "点", "Finish": "完了", "Planned": "計画",
    "Price": "単価", "Statement": "帳票", "Normal": "正常", "Balance": "残高", "Bs": "BS", "Pl": "PL", "Requires": "必須", "Behavior": "性質",
    "Debit": "借方", "Credit": "貸方", "Short": "略", "License": "許可", "Data Type": "", "Encoding": "文字コード", "Skip": "読み飛ばし",
    "Lines": "行", "Len": "長さ", "Has": "あり", "Pattern": "パターン", "Notify": "通知", "On": "時", "Is": "", "Transition": "経過措置",
    "Business": "業態", "Roles": "ロール", "Only": "のみ", "Ack": "既読確認", "Pinned": "固定", "Spouse": "配偶者", "Commute": "通勤",
    "Allowance": "手当", "Salary": "給与", "Basic": "基本", "Gender": "性別", "Postal": "郵便番号", "Qualification": "資格",
    "Cpd": "CPD", "Units": "単位数", "Deductible": "控除対象", "Non": "対象外の", "Terms": "条件", "Delivery": "納品",
    "Place": "場所", "Supply Type": "", "Demand": "需要", "Version": "版", "Category Code": "", "Adjust": "調整", "Adjustment": "調整",
    "Up": "", "Sold": "販売", "Amount Label": "", "Store Code": "", "Return": "申告", "Sequence": "連番", "Equity": "純資産",
    "Years": "年数", "Points": "点数", "Kpi": "KPI", "Metric": "指標", "Chart": "グラフ", "Span": "列数", "Sort": "並び", "Section": "区分",
    "Height": "高さ", "Width": "幅", "Caption": "見出し", "Repeat": "繰り返し", "Zebra": "1 行おき", "Stripe": "色", "Paper": "用紙",
    "Report": "帳票", "Layout": "レイアウト", "Draft": "下書き", "Elapsed": "経過", "Actor": "操作者", "Auto": "自動", "Entra": "Entra",
    "Object": "オブジェクト", "Failed": "失敗", "Efficiency": "効率", "Server": "サーバー", "Database": "データベース", "Member": "構成員",
    "Transfer": "振替", "Closing": "締め", "Offset": "相殺", "Disposition": "処理", "Included": "含む", "Salt": "ソルト", "Hash": "ハッシュ",
    "National": "法人", "Reg": "登録", "Taxable": "課税", "Hourly": "時間", "Actual": "実績", "Reason": "理由", "Profit": "利益",
    "Fee": "手数料", "Owner": "所有者", "Top Level": "", "Mode": "モード", "Insured": "加入", "Insurance": "保険", "Health": "健康",
    "Pension": "年金", "Resident": "住民", "Index": "索引", "Pos": "位置", "Length": "長さ", "Deposit": "預り", "Manager": "責任者",
    "Level": "階層", "Daily": "日次", "Direction": "方向", "Delimiter": "区切り", "Char": "文字", "Machine Cost": "", "Issue": "発行",
    "Due": "期日", "Interval": "間隔", "Minutes": "分", "Schedule": "スケジュール", "Running": "実行中", "Post": "転記", "As": "として",
    "Withdraw": "出金", "Century": "世紀", "Pivot": "基準", "Specific": "個別", "Licensed": "許可", "Mapping": "対応", "Elimination": "消去",
    "Control": "集計専用", "Income": "所得", "Ordered Qty": "", "Previous": "前回", "Recognized": "計上済", "External": "外部",
    "Decision": "判断", "Production": "生産", "Expiry": "有効期限", "Requester": "依頼者", "Estimated": "見積", "Spent": "実績",
    "Local": "地方", "Box": "欄", "Social": "社会", "Capacity": "能力", "Overload": "超過", "Bucket": "期間の区切り",
    "Fb": "全銀", "Accepted": "受領", "Send": "送付", "Receive": "受領", "Custody": "保管", "Drawer": "振出人", "Settle": "決済",
    "Shortage": "不足", "Manual": "手入力", "Hand": "手持ち", "Scheduled": "予定", "Bom": "部品表", "Private": "民間",
    "Retirement": "退職金", "Legal": "法定", "Welfare": "福利", "Young": "若年", "Violation": "違反", "Calculated At": "",
    "Billed": "請求済", "New": "新", "Paid Amount": "", "Version No": "", "Assessment": "査定", "Advance": "前受", "Reversal": "取消",
    "Of": "の", "Storage": "保管", "Quoted": "見積", "Triggered": "契機", "Out": "出力", "Imported By": "", "Iso": "ISO", "X": "X",
    "Y": "Y", "Z": "Z", "W": "W", "P": "P", "A": "A", "B": "B", "N": "N", "Average": "平均", "Sub": "補助", "Archive": "保管先",
    "Gross Profit": "", "Non Deductible": "", "Prime": "元請", "Thing": "", "Dr": "借方", "Cr": "貸方", "Used Kb": "",
    "Arrival": "入荷", "Category": "分類", "Const": "工事", "Phone": "電話番号", "Body": "本文", "History": "履歴", "Message": "メッセージ", "Method": "方法", "Detail": "明細", "Comment": "コメント", "Status": "状態", "Import": "取込", "Row": "行", "Hint Text": "", "Floor": "売場", "Space": "面積", "Visible Flag": "",
}


def describe(col):
    if col in FULL:
        return FULL[col]
    toks = re.findall(r"[A-Z][a-z]+|[A-Z]+(?![a-z])|\d+", col)
    if not toks:
        return ""
    head = toks[0]
    flag = head in ("Is", "Has", "Requires", "Show", "Notify")
    if head in ("Is", "Has"):
        toks = toks[1:]
    out = []
    for t in toks:
        if t.isdigit():
            out.append(t)
            continue
        if t not in TOK:
            return ""
        out.append(TOK[t])
    s = "".join(out)
    if head == "Requires":
        return "".join(TOK[x] for x in toks[1:]) + "の入力が必須か"
    if head == "Show":
        return "".join(TOK[x] for x in toks[1:]) + "を表示するか"
    if flag:
        s = s + ("か" if head == "Is" else "があるか" if head == "Has" else "か")
    s = s.replace("者利用者ID", "者 (利用者 ID)").replace("利用者ID", "利用者 ID")
    return s
