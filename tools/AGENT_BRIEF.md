# 担当班への共通指示 (取りまとめ役より)

C# WinForms の業務アプリ「ワークフロー型基幹システム」を Java 25 + Swing へ「同じもの」として移植している。
あなたはその中の 1 班。担当のサービス・画面・テストを、**C# 版と同じ動き・同じ見た目・同じ文言**で移し、動作確認まで終える。

- Java プロジェクト: `C:\Users\HideoA\Desktop\Calude\.claude\worktrees\expense-accounting-java-port-6281e2\expense-accounting-java`
- C# 版: `C:\Users\HideoA\Desktop\Calude\expense-accounting-system` (src\ExpenseAccounting.Core\Services、src\ExpenseAccounting.App\Forms / Controls / Printing、tests\ExpenseAccounting.Tests、db\*.sql)
- DB: SQL Server `.\SQLEXPRESS` を C# 版と共有。**本番 DB (ExpenseAccountingDb ほか) に書き込むテストは禁止**。書き込みは自分の班のテスト用 DB だけ。

## 進め方

1. `PORTING.md` を **全部** 読む (型・名前・DB・画面・表・描画・テストの決まり)。`src/main/java/kikan/app/win/*.java`、`kikan/app/Ui.java`、
   `kikan/app/Session.java`、`kikan/app/forms/ViewBase.java`、`kikan/core/data/*.java`、`src/test/java/kikan/app/UiHarness.java` も読む。
   モデル (`kikan/core/models`) は移植済み。
2. 担当の C# ファイルを読み、Java へ移す。**省略・簡略化しない** (メソッド・SQL・メッセージ・画面の部品と座標・ボタン・ショートカットキー・ツールチップまで)。
   担当のファイルの中には「STUB: 移植待ち」の空クラスがあることがある → Read してから丸ごと上書き。
3. 他の班のクラス (サービス・画面・共有部品) を使うところは、PORTING の命名規則どおりの名前で呼ぶ (まだ無くてもよい。後でつながる)。
   **他の班のファイルは書き換えない。** 足りないものに気づいたら最終報告に書く。
4. コンパイル確認: `pwsh -File tools\test.ps1 -ShowErrors <自分のファイル名の一部>` (テスト指定なしでもエラーは出る)。
   **自分のファイルのコンパイルエラーは 0 にする** (他の班の未完成部分を呼んでいるためのエラーだけは残ってよい。報告に書く)。
5. テスト:
   - C# の `tests\ExpenseAccounting.Tests\*.cs` のうち担当サービスを使うテストを JUnit 5 に移す (`src/test/java/kikan/core/services/...`、テスト名の日本語はそのまま)。
   - 担当の **画面はすべて** `UiHarness` で実際に開くテストを書く (`src/test/java/kikan/app/forms/<班名>UiTest.java`)。一覧画面は reloadData まで、
     編集画面は新規と既存データの両方。主要な操作 (保存・申請・承認・計算など) も、ボタンの処理を呼んで結果を DB で確かめる。
   - 実行: `pwsh -File tools\test.ps1 -Classes <テストクラス,...> -TestDb ExpenseAccountingDb_JavaTest_<班名>`
     (テスト用 DB は JVM ごとに本番の複製で作り直される。**-TestDb は必ず自分の班の名前で**。他班とぶつけない)。**mvn は使わない。**
   - 撮影された `target\ui-shots\*.png` を **Read ツールで開いて目で確認** し、C# のソースの座標・文言と照らして、
     ずれ・文字切れ・空白の画面・重なりがあれば直して撮り直す。
   - 不具合を見つけたら直して、もう一度テストして確かめる (直した後の確認まで)。
6. 終わったら報告: 作ったファイル、テスト結果 (件数・合否)、目視で確かめた画面、移せなかったもの (理由)、
   他班・取りまとめ役に必要な情報 (C# と違う名前にした公開メソッド、他班のクラスで足りなかったもの)。

## 注意

- 並行して他の班が同じフォルダで作業している。`git` の操作 (commit / stash / checkout) はしない。`mvn clean` もしない。
- 1 ファイル 1 public クラス。C# の 1 ファイルに複数の画面がある場合 (EstimateViews.cs など) は分ける。
- 時間がかかってもよいので、**全部** 移すこと。
