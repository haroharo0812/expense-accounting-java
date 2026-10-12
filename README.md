# ワークフロー型基幹システム (Java版)

C# (WinForms) で作った「ワークフロー型基幹システム」(`expense-accounting-system`) を、
**Java 25 + Swing** で同じものとして作り直したものです。
**データベースは C# 版の SQL Server をそのまま共有**します (スキーマ・データとも共通。どちらの版で入力しても、もう一方から見えます)。

```
 申請 → 承認 ─┬─ 経費精算 / 稟議 ─────────────┐
              ├─ 購買 : 見積 → 発注 → 検収 ────┤→ 仕訳 → 転記 →┬→ 債務 → 支払 (全銀)
              └─ 販売 : 請求 → 発行 → 入金 ────┘                └→ 売掛金 → 入金 (EB 取込)
                                                                    ↓
                                           月次締め → 試算表・財務諸表 → 決算確定 → 税務
   + 工事 (案件・実行予算・積算・経審) / 製造 (ロット・MRP・外注) / 製造小売 (SPA) / 人事・給与
   + グループ会社 (会社ごとの DB)・連結決算・統合 BI / 期日管理 (手形・でんさい) / 分散処理
```

## ダウンロード

インストーラー (セットアップ EXE) は GitHub の Releases から取れます。どれも Windows 10 / 11 (64 ビット) 用で、
実行環境 (.NET・Java・Node.js) を同梱しているため、PC に入れておくものはありません。

| 入れるもの | ダウンロード先 | ファイル |
| --- | --- | --- |
| 統合版セットアップ (Windows フォーム版・ASP.NET 版・ブラウザ版をまとめて導入。DB も作成) | [v2.6.0](https://github.com/haroharo0812/expense-accounting-system/releases/tag/v2.6.0) | `WorkflowKikan_Setup_v2.6.exe` (148 MB) |
| ASP.NET 版だけ | [aspnet-v1.0.0](https://github.com/haroharo0812/expense-accounting-system/releases/tag/aspnet-v1.0.0) | `WorkflowKikanAspNet_Setup_v1.0.0.exe` (53 MB) |
| **Java 版** (このリポジトリ) | [v1.0.0](https://github.com/haroharo0812/expense-accounting-java/releases/tag/v1.0.0) | `WorkflowKikanJava_Setup_v1.0.0.exe` (57 MB) |
| ブラウザ版 (React + Node.js) | [v1.0.0](https://github.com/haroharo0812/workflow-kikan-web/releases/tag/v1.0.0) | `WorkflowKikanWeb_Setup_v1.0.0.exe` (37 MB) |

- **初めて入れるときは統合版から。** データベースは統合版のセットアップが作ります。ASP.NET 版・Java 版・ブラウザ版だけのインストーラーはデータベースを作らず、
  統合版で作ったものを共有します (セットアップの「環境の確認」で有無を表示します)
- リポジトリは非公開のため、ダウンロードには GitHub のアカウントとリポジトリへのアクセス権が要ります
- 各リリースの説明に SHA-256 を載せています。ダウンロードしたファイルは `Get-FileHash <ファイル>` で照合できます

## 1. 動作環境

| 項目 | 内容 |
| --- | --- |
| OS | Windows 10 / 11 (x64) |
| 実行環境 | 不要 (配置した EXE に Java 実行環境を同梱) |
| ビルドする場合 | JDK 25 / Maven 3.9 |
| データベース | C# 版と同じ SQL Server (既定 `.\SQLEXPRESS`)。**TCP/IP 有効** と **SQL Server Browser の起動** が必要 (JDBC は TCP でしか繋がらないため) |
| 認証 | Windows 統合認証 (C# 版と同じ接続文字列)。統合認証用の `mssql-jdbc_auth-*.x64.dll` を同梱 |

## 2. 起動

デスクトップの **「ワークフロー型基幹システム (Java版)」** から起動します。

- 設定ファイルは `%LOCALAPPDATA%\Programs\WorkflowKikanJava\app\appsettings.json` (書式は C# 版と同じ)。
  初回起動時に無ければ、**インストール済みの C# 版の設定 (接続先・Entra ID・証憑フォルダ) を引き継いで**作ります。
- 接続できないときは C# 版と同じ「データベース接続設定」画面が出ます。
- ログイン・メニュー・各画面の使い方は C# 版と同じです (同じ利用者・同じパスワード)。

## 3. ビルドと配置

```
pwsh -File build.ps1            # JAR → jpackage で EXE → %LOCALAPPDATA%\Programs\WorkflowKikanJava へ配置 → ショートカット
pwsh -File build.ps1 -RunTests  # テストも流す
```

EDI 連携の常駐実行 (C# 版の EdiRunner と同じ) は、配置先の `EdiRunner.exe` をタスクスケジューラに登録します。

### インストーラー (配布用の EXE)

```
pwsh -File installer/build-setup.ps1             # package/WorkflowKikanJava_Setup_v1.0.0.exe を作る (約 57 MB)
pwsh -File installer/build-setup.ps1 -SkipImage  # 作成済みの app-image (target/dist) をそのまま使う
```

- Java の実行環境ごと jpackage で作った app-image を、.NET Framework 4.8 のセットアップ (`installer/setup`、C# 版のセットアップと同じ作り) に埋め込む。導入先に Java は要らない
- ウィザード: ようこそ → 設定 (インストール先・ショートカット) → 環境の確認 (Windows・共有 DB の有無・空き容量・既存の版) → インストール → 完了 (起動)
- インストール先は `%LOCALAPPDATA%\Programs\WorkflowKikanJava` (管理者権限は不要)。更新では `app/appsettings.json`・証憑・出力のフォルダを残して入れ替える
- **データベースは作らない** (C# 版と共有。C# 版のセットアップが作る)。設定は初回起動時に C# 版から引き継ぐ
- 「インストールされているアプリ」に登録し、そこから削除できる (`uninstall.ps1`。データベースは消さない)
- 画面を出さずに入れる: `WorkflowKikanJava_Setup_v1.0.0.exe /S [--dir パス] [--no-shortcut] [--launch]` (ログは `%TEMP%\WorkflowKikanJava_Setup.log`)
- 動作確認: `powershell -File installer/setup-check.ps1 -OutDir <撮影先>` … デスクトップのショートカットからウィザードを最後まで操作し、各画面と起動した Java 版を撮る

## 4. 構成

| パッケージ | 内容 (C# 版との対応) |
| --- | --- |
| `kikan.core.data` | DB 接続 (C# の Data。`@名前` パラメータの SQL をそのまま使う JDBC ラッパー、接続プール、設定ファイル) |
| `kikan.core.models` | データの型 (C# の Models) |
| `kikan.core.services` | 業務ロジック (C# の Services。SQL 文は C# 版と同一) |
| `kikan.core.navigation` | メニュー構成 (C# の Navigation) |
| `kikan.app` | 起動・セッション・画面共通部品 (C# の App) |
| `kikan.app.forms` / `controls` / `printing` | 画面・自作部品・帳票出力 (C# の Forms / Controls / Printing) |
| `kikan.app.win` | WinForms と同じ配置 (Dock / Location) と部品 (DataGridView・DateTimePicker・NumericUpDown など) を Swing で再現する土台 |

移植の決まりは [PORTING.md](PORTING.md)。

## 5. C# 版との違い (Java 版で直した不具合)

画面・機能・計算は C# 版と同じにしてあるが、C# 版にあった次の不具合は Java 版で直している
(DB のスキーマは変えていない。直した箇所には `C# 版の不具合を修正` のコメントがある)。

| 区分 | 内容 |
| --- | --- |
| 経費・稟議 | 同じ画面から 2 回保存すると「他の利用者が更新しました」になる / 下書きを消しても証憑の登録が残る / 証憑のボタンが選択に追従しない |
| 仕訳 | 振替伝票が明細の消費税額を 0 で保存し、伝票単位の税計算で税額全体が調整額になる |
| 帳票・決算 | 試算表の印刷・Excel で合計が二重になる / 明細ドリルダウンに未転記・損益振替・繰越の仕訳が混じり「集計との差」が出る / 副題の「年度」が二重 |
| 購買・請求・入金 | 仕訳が下書きのままの検収・発行・入金確定を取り消すと外部キーエラーになる |
| EDI・EB | 並べ替えた後に別の行を処理してしまう / 実行者がいないと EDI の実行が「実行中」のまま残る / 勘定日を読めない行を取り込む / 入金口座が未設定でも空のまま入金を作る |
| 製品・在庫 | 使用中の商品を消すと SQL のエラーがそのまま出る / 在庫の無い商品の棚卸で在庫行ができない / 見積一覧の「期限切れ」が常に 0 件 |
| 工事 | JV の表に入力できない / 取り消した月の配賦を再実行できない / 積算の保存で複合単価コードが落ちる |
| 人事・給与 | その他控除があると給与を確定できない (貸借不一致) / 掲示の宛先・固定手当の表に入力できない |
| BI・連結 | 全社共通 (*) の予算を開くと部門が変わる / 連結精算表が PL を先に並べる / 折れ線のはずのグラフが棒で描かれる |
| 期日・明細検索 | 明細検索で検索のたびに種類が勝手に絞られる / 仕訳以外を選ぶと SQL エラー / ドリルダウンの既定件数が効かない |
| システム管理 | デモデータの切替が外部キー・存在しない列で止まる / 同じ秒に取った DB 使用状況の比較が逆になる |
| 画面 | 窓を小さくするとボタンと集計が重なる・文字や入力欄が切れる・ダイアログの最後の行がはみ出す (最小の窓 1180×720 でも重ならないようにした) |

## 6. テスト

```
pwsh -File tools\test.ps1 -Package kikan          # すべて
pwsh -File tools\test.ps1 -Classes kikan.app.forms.AllScreensSmokeTest
```

- 書き込みを伴うテストは、本番 DB (`ExpenseAccountingDb`) の複製 `ExpenseAccountingDb_JavaTest` を毎回作り直して使います
  (C# 版と共有している本番データは書き換えません)。
- 画面のテストは実際に画面を組み立てて開き、`target\ui-shots\` に PNG を撮ります。
