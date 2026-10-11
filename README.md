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

## 5. テスト

```
pwsh -File tools\test.ps1 -Package kikan          # すべて
pwsh -File tools\test.ps1 -Classes kikan.app.forms.AllScreensSmokeTest
```

- 書き込みを伴うテストは、本番 DB (`ExpenseAccountingDb`) の複製 `ExpenseAccountingDb_JavaTest` を毎回作り直して使います
  (C# 版と共有している本番データは書き換えません)。
- 画面のテストは実際に画面を組み立てて開き、`target\ui-shots\` に PNG を撮ります。
