# C# 版の不具合修正の指示 (取りまとめ役より)

ユーザーから「C# 版の不具合も同じように直してください」と指示があった。
あなたの班が **Java 版で直した不具合と画面の重なり・はみ出し** を、C# 版 (WinForms 版。ASP.NET 版にも同じ不具合があればそちらも) に同じように直す。

## 作業場所 (班ごとに分けてある。ほかの場所は触らない)

- C# リポジトリの班ごとの作業フォルダ (git worktree): `C:\Users\HideoA\Desktop\Calude\.claude\worktrees\expense-accounting-java-port-6281e2\cs-<班名>`
  ブランチは `fix/<班名>`。**このフォルダの中だけを編集・ビルドする** (元の `Desktop\Calude\expense-accounting-system` は触らない)。
- 参考: Java 版 (修正済み) は `...\expense-accounting-java-port-6281e2\expense-accounting-java`、修正前の Java 版は `C:\Users\HideoA\Desktop\Calude\expense-accounting-java` の最初のコミット (2265ae6) と比べると差分が分かる
  (`git -C C:\Users\HideoA\Desktop\Calude\expense-accounting-java diff 2265ae6 26c522e -- <パス>` で読める)。
- C# の構成: `src\ExpenseAccounting.Core` (サービス。WinForms 版・ASP.NET 版で共有)、`src\ExpenseAccounting.App` (WinForms)、
  `src\ExpenseAccounting.Web` (ASP.NET。Razor Pages)、`tests\ExpenseAccounting.Tests` (xUnit)、`tests\ExpenseAccounting.App.Tests` (画面のテスト。今回追加)。

## 直し方

- 業務の不具合 (計算・仕訳・保存できない・エラーで止まる): Java 版と同じ正しい動きにする。**DB のスキーマは変えない**。
  直した箇所には `// C# 版の不具合を修正: …` と理由のコメント。Core を直せば ASP.NET 版にも効く。
  画面側の不具合 (表に入力できない等) が ASP.NET 版のページにもあれば、そちらも直す。
- 画面の重なり・はみ出し (WinForms): **メイン画面の最小 (1180×720。中の画面はおよそ 890×610) から 1440 幅まで** で重ならず、文字が切れないように。
  広い窓では今の見た目を保ち、狭いときだけ折り返す・高さを配分する (Java 版でやったのと同じ考え方。FlowLayoutPanel の WrapContents・Resize での配置換えなど)。
  ダイアログは中身が収まる大きさにする。
- `src\ExpenseAccounting.App\Ui.cs`・`ViewBase.cs`・`MainForm.cs`・`Program.cs`・`Session.cs` と、ほかの班の担当ファイルは触らない
  (画面見出し `Ui.PageHeader` の説明文の折り返しは取りまとめ役が直す)。必要なものがあれば報告に書く。

## テスト (本番 DB に書き込まないこと)

- **必ず環境変数 `KIKAN_CS_TESTDB=ExpenseAccountingDb_CsTest_<班名>` を付けて** テストを動かす
  (テストの読み込み時に本番・子会社・統制 DB の複製を作り、すべてのテストをそちらへ向ける。`tests\ExpenseAccounting.Tests\TestDatabases.cs`)。
  PowerShell: `$env:KIKAN_CS_TESTDB='ExpenseAccountingDb_CsTest_G1a'; dotnet test tests\ExpenseAccounting.Tests\ExpenseAccounting.Tests.csproj --filter "FullyQualifiedName~Expense"`
- 直した不具合ごとに、正しい動きを確かめるテストを `tests\ExpenseAccounting.Tests` に足す。「不具合のとおりに動く」ことを確かめている既存のテストは正しい動きに書き換える。
- 画面は `tests\ExpenseAccounting.App.Tests\<班名>UiTests.cs` を作り、`UiHarness.OpenView(s, () => new XxxView(s), "名前", UiHarness.MinViewWidth, UiHarness.MinViewHeight)` と
  通常の大きさの両方で担当の全画面を開いて撮る (撮影は `tests\ExpenseAccounting.App.Tests\bin\Debug\net10.0-windows\ui-shots\`)。**Read で開いて目で確かめる。**
  直した操作 (表に入力して保存など) も、画面の部品を操作して DB で確かめる。
- ビルド・テストは自分のフォルダで `dotnet build` / `dotnet test` (ほかの班とビルド出力は分かれている)。SQL Server が混んでタイムアウトしたら流し直す。
- 終わったら担当分のテストがすべて通ることを確かめ、**自分の複製 DB を消す** (`ExpenseAccountingDb_CsTest_<班名>` と `_C002` `_C003` `_D004` `_Ctl`)。

## 記録と報告

- 自分のブランチ `fix/<班名>` に commit してよい (メッセージは日本語、最後に `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`)。push はしない。
- 報告: 直した内容 (WinForms / ASP.NET / Core のどこか)、テスト結果、目で確かめた画面、直せなかったもの・取りまとめ役に頼みたいこと。
