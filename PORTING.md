# C# → Java 移植ルール (全員共通)

元: `C:\Users\HideoA\Desktop\Calude\expense-accounting-system` (C# WinForms / .NET 10)
先: `C:\Users\HideoA\Desktop\Calude\.claude\worktrees\expense-accounting-java-port-6281e2\expense-accounting-java` (Java 25 / Swing / Maven)

**目的は「C# 版と同じもの」。** 画面・機能・計算結果・DB への書き込み内容を C# 版と一致させる。
DB は C# 版の SQL Server をそのまま共有する (スキーマは変えない。`db/*.sql` が正)。
SQL 文は C# 版の文字列を **そのまま** 使う (`@名前` パラメータも同じ)。書き換えない。
コメント (日本語の /// 説明) も意味を保って移す。勝手に機能を省略・簡略化しない。どうしても移せないものは
`// TODO(移植):` と理由を残し、最終報告に書く。

## 1. パッケージと名前

| C# | Java |
| --- | --- |
| `ExpenseAccounting.Core.Data` | `kikan.core.data` (作成済み: Database / DbTx / Row / Conv / ConnectionStrings / AppSettings / AppPaths / DbException) |
| `ExpenseAccounting.Core.Models` | `kikan.core.models` |
| `ExpenseAccounting.Core.Services` | `kikan.core.services` (BusinessException は作成済み) |
| `ExpenseAccounting.Core.Navigation` | `kikan.core.navigation` |
| `ExpenseAccounting.App` | `kikan.app` |
| `ExpenseAccounting.App.Forms` | `kikan.app.forms` |
| `ExpenseAccounting.App.Controls` | `kikan.app.controls` |
| `ExpenseAccounting.App.Printing` | `kikan.app.printing` |
| (共通) | `kikan.core.Fmt` (書式) / `kikan.core.Dec` (BigDecimal 計算) |

- クラス名は C# と同じ。Java は 1 ファイル 1 public クラスなので、C# の 1 ファイルに複数クラスがあれば分ける
  (入れ子にしない。ただし C# で入れ子のクラスは入れ子のまま)。
- **メソッド名とプロパティ由来のメソッドは camelCase** (`ListDepartments` → `listDepartments`)。
- **定数 (const / static readonly) は C# と同じ名前のまま** (`Codes.ReqDraft`, `Codes.Features.ExpenseList`, `TaxCodes.Standard10`)。
- 自動プロパティ (`{ get; set; }` / `{ get; init; }`) → **public フィールド** (camelCase: `RequestId` → `requestId`)。
  既定値 (`= ""`, `= new()`, `= DateTime.Today`) も同じに初期化する。
- 計算プロパティ (`=>` や get だけのもの) → **同名 camelCase のメソッド** (`StatusName` → `statusName()`, `IsEditable` → `isEditable()`)。
- static の計算プロパティ → static メソッド camelCase。
- 名前が Java の予約語になるもの: `For` → `forServer` 等、近い名前にしてコメントで元の名前を書く。
- C# の省略可能引数 (`bool activeOnly = true`) → **オーバーロードを用意する** (呼び出し側が省略していても通るように)。
  名前付き引数での呼び出しは、位置引数に直す。
- `out` / `ref` 引数 → 戻り値を record にする (または 1 要素配列)。
- タプル `(int A, string B)` → record (使う場所の近くに `public record Xxx(...)`)。
- C# の `record` → Java の `record` (不変なら)。`with` で使うなら class + コピー用メソッド。
- `MemberwiseClone()` を使う `Clone()` → `copy()` ではなく **`clone()` の名前のまま** フィールドを全部写す public メソッドを書く。
- C# の enum → Java の enum。`(int)e` で数値として使うなら `value()` を持たせる。
- 拡張メソッド → static メソッド (呼び出しは `XxxExtensions.method(x, ...)`)。
- `event Action<T>` → `java.util.function.Consumer<T>` などのリスナーを登録できる形 (`onXxx(Consumer<T>)`)。

## 2. 型

| C# | Java |
| --- | --- |
| `int` / `int?` | `int` / `Integer` |
| `long` / `long?` | `long` / `Long` |
| `decimal` / `decimal?` | `BigDecimal` (非 null は `BigDecimal.ZERO` で初期化) / `BigDecimal` (null 可) |
| `double` / `float` | `double` |
| `bool` / `bool?` | `boolean` / `Boolean` |
| `byte` (TINYINT) | `int` |
| `char` | `char` (DB に渡すときは自動で NVARCHAR) |
| `string` / `string?` | `String` (非 null は `""` で初期化) |
| `DateTime` (DB が DATE の列 / 日付だけの値) | `LocalDate` |
| `DateTime` (DB が DATETIME / DATETIME2 の列 / 時刻を持つ値) | `LocalDateTime` |
| `DateTime?` | 上と同じ型で null 可 |
| `TimeSpan` | `java.time.Duration` |
| `Guid` | `java.util.UUID` |
| `byte[]` | `byte[]` |
| `List<T>` | `List<T>` (`new ArrayList<>()`) |
| `Dictionary<K,V>` | `Map<K,V>` (`new LinkedHashMap<>()` … C# と同じく追加順で回るように) |
| `Dictionary(StringComparer.OrdinalIgnoreCase)` | `new TreeMap<>(String.CASE_INSENSITIVE_ORDER)` |
| `HashSet<T>` | `Set<T>` (`new LinkedHashSet<>()`、大文字小文字無視なら `TreeSet<>(String.CASE_INSENSITIVE_ORDER)`) |
| `IReadOnlyList<T>` / `IEnumerable<T>` | `List<T>` |
| `object` | `Object` |

**日付の型の決め方**: モデルのプロパティが DB のどの列に対応するかを `db/*.sql` で確かめる。DATE → LocalDate、DATETIME2/DATETIME → LocalDateTime。
DB に無い値は使われ方で決める (時刻を表示・計算するなら LocalDateTime)。`Row.getDate()` と `Row.getDateTime()` は
DATE/DATETIME2 どちらの列からでも読めるので、読み出し側はモデルの型に合わせて選ぶ。

## 3. 計算

- **decimal**: `+ - *` → `add / subtract / multiply`。割り算は `Dec.div(a, b)` (28 桁)。
  - `Math.Round(x)` / `Math.Round(x, n)` → `Dec.round(x)` / `Dec.round(x, n)` (**C# の既定は偶数丸め**)。
  - `Math.Round(x, MidpointRounding.AwayFromZero)` → `Dec.roundHalfUp(x)`。
  - `Math.Floor` / `Math.Ceiling` / `Math.Truncate` → `Dec.floor` / `Dec.ceiling` / `Dec.truncate`。
  - 比較は **`compareTo` / `signum()` / `Dec.eq(a, b)`**。`equals` は桁数 (scale) まで比べるので使わない。
  - `Sum(x => x.Amount)` → `Dec.sum(list, x -> x.amount)`。
  - `(int)x` → `x.intValue()`、`(decimal)i` → `BigDecimal.valueOf(i)`、`0m` → `BigDecimal.ZERO`、`1.08m` → `new BigDecimal("1.08")`。
  - `x ?? 0m` → `Dec.nz(x)`。
- double → そのまま。`Math.Round(double)` は C# では偶数丸め → `Math.rint(x)` (偶数丸め)。
- int の割り算・剰余は同じ。

## 4. 文字列・書式 (表示を C# と一致させる)

C# は日本語 Windows (ja-JP) で動く。表示文字列は `kikan.core.Fmt` で作る。

| C# | Java |
| --- | --- |
| `x.ToString("N0")` / `$"{x:N0}"` | `Fmt.n0(x)` |
| `"N1"` / `"N2"` / `"N" + n` | `Fmt.n1(x)` / `Fmt.n2(x)` / `Fmt.nd(x, n)` |
| `"P1"` | `Fmt.p(x, 1)` |
| `"#,##0;△#,##0"` などのカスタム書式 | `Fmt.n(x, "#,##0;△#,##0")` (同じ書式文字列が使える) |
| `"F1"` | `Fmt.f(x, 1)` |
| `d.ToString("yyyy/MM/dd")` / `$"{d:yyyy/MM/dd}"` | `Fmt.d(d, "yyyy/MM/dd")` または `Fmt.date(d)` (C# の書式文字列がそのまま使える。`ddd` は曜日) |
| `$"{d:yyyy/MM/dd HH:mm}"` | `Fmt.dateTime(d)` |
| `x.ToString("D3")` / `$"{n:000}"` | `String.format("%03d", n)` |
| `$"..."` 補間 | 文字列連結 または `String.format` (`.formatted`) |
| `string.IsNullOrWhiteSpace(s)` | `s == null \|\| s.isBlank()` |
| `string.IsNullOrEmpty(s)` | `s == null \|\| s.isEmpty()` |
| `s.Trim()` | `s.trim()` ※全角空白は C# の Trim は消す → `s.strip()` を使う |
| `string.Equals(a, b, OrdinalIgnoreCase)` | `a.equalsIgnoreCase(b)` |
| `s[..3]` / `s.Substring(i, n)` | `s.substring(0, 3)` / `s.substring(i, i + n)` |
| `string.Join(",", xs)` | `String.join(",", xs)` |
| Shift_JIS | `Charset.forName("windows-31j")` (C# の 932 と同じ) |
| `Encoding.UTF8` (BOM 付きで書く) | 先頭に `\uFEFF` を書く |
| `Regex` | `java.util.regex` (名前付きグループ `(?<x>)` は同じ) |

## 5. データベース (kikan.core.data)

```java
import static kikan.core.data.Database.p;

// C#: _db.Query(sql, r => new X { A = Database.GetString(r, "A") }, ("@Id", id));
db.query(sql, r -> { var x = new X(); x.a = r.getString("A"); return x; }, p("@Id", id));

// C#: _db.QueryFirst(...)   → db.queryFirst(...)  (無ければ null)
// C#: _db.Execute(...)      → db.execute(...)     (影響行数の合計)
// C#: _db.Scalar(...)       → db.scalar(...)      (Object。Conv.toInt / Conv.toDecimal / Conv.asString で変換)
// C#: (int)_db.Scalar(...)! → Conv.toInt(db.scalar(...))
// C#: _db.InTransaction((con, tx) => { ... })            → db.inTransaction(tx -> { ... })
// C#: Database.Query(con, tx, sql, map, prms)            → Database.query(tx, sql, map, prms)  または tx.query(...)
// C#: メソッドの引数 (SqlConnection con, SqlTransaction? tx) → (DbTx tx)
// C#: using var con = _db.OpenConnection(); ... (con, null) → try (var con = db.openConnection()) { ... Database.query(con, ...) }
```

- 読み出し: `Database.GetString(r, "X")` → `r.getString("X")`。`GetStringOrNull / GetInt / GetIntOrNull / GetLong /
  GetDecimal / GetDecimalOrNull / GetBool / GetDate / GetDateOrNull / GetByte / GetBytes / GetChar` も同名 camelCase。
  `GetDate` は LocalDate を返す。日時が要るなら `r.getDateTime("X")` / `r.getDateTimeOrNull("X")` (LocalDateTime)。
  `r.GetString(0)` (列番号) → `r.getString(0)` (**0 始まりのまま**)。`r.IsDBNull(i)` → `r.isDBNull(i)`。`r.GetInt32(i)` → `r.getInt(i)`。
  `r.GetDateTime(i)` → `r.getDateTime(i)` または `r.getDate(i)`。`r.GetBoolean(i)` → `r.getBool(i)`。
- マッピングのラムダ・メソッドは `throws SQLException` を宣言してよい (`Database.RowMapper`)。
- パラメータの値: null / String / Integer / Long / BigDecimal / Boolean / LocalDate / LocalDateTime / byte[] / Character がそのまま渡せる。
  VARBINARY の列に NULL を入れるときは `new Database.Varbinary(null)` を渡す (型付き NULL)。
- `SqlException` → `DbException` (非検査例外)。`ex.Number` → `ex.getNumber()`。
  `catch (SqlException ex) when (ex.Number == 2627)` → `catch (DbException ex) { if (ex.getNumber() != 2627) throw ex; ... }`
- `SqlConnection.ClearAllPools()` → `Database.clearAllPools()`。
- `SqlConnectionStringBuilder` → `ConnectionStrings` (`withDatabase / withServer / forServer(=C#のFor) / databaseOf / serverOf / describe / parse`)。
- 生の `SqlCommand` → `Database.prepare(tx.connection(), sql, prms)` (戻り値 `Database.Cmd`) か JDBC を直接。
- `SqlBulkCopy` → `com.microsoft.sqlserver.jdbc.SQLServerBulkCopy`。
- パラメータを渡さない SQL は素のバッチとして流れる (C# と同じく `#一時表` が接続の間残る)。

## 6. 例外

| C# | Java |
| --- | --- |
| `BusinessException` | `kikan.core.services.BusinessException` (作成済み・非検査) |
| `InvalidOperationException` | `IllegalStateException` |
| `ArgumentException` / `ArgumentNullException` / `ArgumentOutOfRangeException` | `IllegalArgumentException` |
| `IOException` | `java.io.UncheckedIOException` で包んで投げる (検査例外を外に出さない) |
| `catch (Exception ex)` | `catch (Exception ex)` (RuntimeException も含め拾う) |

## 7. LINQ など

- `Where/Select/OrderBy/ThenBy/GroupBy/Any/All/Count/First/FirstOrDefault/ToList/ToDictionary/Distinct/Max/Min`
  → `stream()` (`filter/map/sorted(Comparator.comparing(...).thenComparing(...))/collect(Collectors.groupingBy(..., LinkedHashMap::new, toList()))`/
  `anyMatch/allMatch/count/findFirst().orElse(null)/toList()`)。
  ※ `stream().toList()` は変更不可のリスト。後で add/remove/sort するなら `new ArrayList<>(...)`。
- `OrderBy` は安定ソート (Java の sorted も安定)。文字列の並びは `String::compareTo` (C# の Ordinal と同じ)。
  C# の `OrderBy(x => x.Name)` (カルチャ依存の比較) も原則 `compareTo` でよい。
- `DateTime.Today` → `LocalDate.now()`、`DateTime.Now` → `LocalDateTime.now()`、`AddDays/AddMonths/AddYears` → `plusDays/plusMonths/plusYears`、
  `new DateTime(y, m, d)` → `LocalDate.of(y, m, d)`、`d.Date` → `d.toLocalDate()`、`DateTime.DaysInMonth(y, m)` → `YearMonth.of(y, m).lengthOfMonth()`、
  `(a - b).Days` → `ChronoUnit.DAYS.between(b, a)`、`DayOfWeek.Sunday` → `DayOfWeek.SUNDAY` (並びが違うので数値で比べない)。
- `Path.Combine` → `Path.of(a, b)` / `resolve`、`File.ReadAllText` → `Files.readString`、`Directory.CreateDirectory` → `Files.createDirectories`。
- `AppContext.BaseDirectory` → `AppPaths.baseDirectory()`。
- 暗号: `SHA256` → `MessageDigest.getInstance("SHA-256")`、`Rfc2898DeriveBytes(SHA256)` → `SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")`。
  **DB に入っている C# 版のハッシュと同じ値になること** (パスワード・整合性チェック)。
- `Parallel.ForEach` → `ExecutorService` か parallel stream。`lock` → `synchronized`。

## 8. テスト

- JUnit 5 (`src/test/java/...`)。C# の `tests/ExpenseAccounting.Tests/*.cs` のうち担当分を移す (テスト名の日本語もそのまま)。
- DB に書き込むテストは **本番 DB (ExpenseAccountingDb) を使わない**。テスト用 DB `ExpenseAccountingDb_JavaTest`
  (本番の複製。`TestDb.database()` で得る) を使う。読むだけのテストは本番 DB でもよい。
- **テストの実行は `pwsh -File tools\test.ps1 -Classes kikan.xxx.YyyTest[,…]`** (`-Package kikan.core.services` も可、
  `-ShowErrors Expense` でパスに Expense を含むファイルのコンパイルエラーも表示)。
  Eclipse のコンパイラで、他の人のファイルにエラーが残っていてもコンパイルして動かす。**mvn は使わない** (並行作業中は target を壊し合う)。
- コンパイルエラーの確認だけなら `pwsh -File tools\check.ps1 -Filter <自分のファイル名の一部>` (javac。エラーが多いと途中で止まることがあるので、
  そのときは test.ps1 の `-ShowErrors` を使う)。

## 9. モデル移植で決まったこと (他の人が使うとき)

- `Codes.xxxName(s)` は null を受け付ける。`Codes.DetailSources` / `Codes.StoreTypes` は `List<Codes.ValueLabel>` (`.value()` / `.label()`)。
- 配列のまま: `BiMetricCatalog.All` / `ReportCatalog.All` (`.length`)、`ReportDef.columns`、`BudgetLine.months` (`BigDecimal[12]`)、
  `TableCatalog.Tables`、`PaperSize.All`、`ChartKinds.All` など。`RequestField.choiceList()` は `String[]`。
- 日付: C# の既定値 (0001-01-01) のある非 null の DateTime は、Java では null から始まる。`*At` は LocalDateTime、他は LocalDate
  (例外: `StoreStock.firstReceivedAt / lastSoldAt` は LocalDate)。`EdiInterface.dailyTime` は Duration。
- `EdiCodes.Target.For(...)` → `EdiCodes.Target.forDataType(...)`。`ReportTable.TryDecimal(v, out d)` → `ReportTable.tryDecimal(v, BigDecimal[] result)`。
- record: `EbCodes.Target(key, name)`、`EdiCodes.Target.Entry(field, name, required)`、`KeishinBreakdown.Weight(key, name, weight)`、
  `ConstructionDemoProject(name, contract, budget)` / `.BudgetLine(...)` → 読むときは `x.key()` のようにメソッド。
- **`kikan.core.models.Process` は `java.lang.Process` と名前がぶつかる。使うファイルでは `import kikan.core.models.Process;` を明示する。**
- `clone()` を持つ: ExpenseLine / JournalLine / EbField / EbFormat / BiLayoutCard / BiLayout / ReportLayoutColumn / ReportLayout。

## 10. 画面 (Swing) の移植

土台は作成済み: `kikan.app.Ui` (C# の Ui と同じ部品生成・色・フォント)、`kikan.app.Session`、
`kikan.app.forms.ViewBase`、`kikan.app.win.*` (WinForms 互換の部品)。各クラスの Javadoc に C# との対応表がある。**まず読むこと。**

### 10.1 画面の器

| C# | Java |
| --- | --- |
| `class XxxView : ViewBase` | `public final class XxxView extends ViewBase` (package `kikan.app.forms`) |
| `Session.Expense` (ViewBase 内) | `session.expense` (Session のプロパティは **public フィールド camelCase**) |
| `Session.CurrentUser` / `CanSee(k)` / `Config` / `CompanyName` / `CurrentFiscalYear` / `IsParentCompany` | `session.currentUser()` / `canSee(k)` / `config()` / `companyName()` / `currentFiscalYear()` / `isParentCompany()` |
| `Session.Settings.ExportFolder` | `session.settings.exportFolder` |
| `public override void ReloadData()` | `@Override public void reloadData()` |
| `Run(() => ...)` / `TryRun(...)` / `RequestNavigate(k)` | `run(() -> ...)` / `tryRun(...)` / `requestNavigate(k)` |
| `class XxxForm : Form` (ダイアログ) | `public final class XxxForm extends FormBase` (`kikan.app.win.FormBase`) |
| `Text = "..."` / `ClientSize = new Size(w, h)` / `MinimumSize = ...` | `setText("...")` / `clientSize(w, h)` / `minimumSize(w, h)` |
| `Padding = new Padding(l,t,r,b)` / `BackColor` / `Font` | `padding(l,t,r,b)` / `backColor(c)` / `font(f)` |
| `FormBorderStyle = FixedDialog` / `MaximizeBox = false` | `sizable(false)` / (不要) |
| `StartPosition` / `Ui.ApplyIcon(this)` | (不要。親の中央に出し、アイコンは FormBase が付ける) |
| `AcceptButton = b` / `CancelButton = b` | `acceptButton(b)` / `cancelButton(b)` |
| `Controls.Add(x)` (Form 直下) | `add(x)` (中身は WPanel なので Dock / Location が効く) |
| `DialogResult = DialogResult.OK; Close();` | `setDialogResult(DialogResult.OK);` (設定すると閉じる。close() は不要) |
| `using var f = new X(...); if (f.ShowDialog(this) == DialogResult.OK) ...` | `var f = new X(...); if (f.showDialog(this) == DialogResult.OK) ...` |
| `Shown += ...` / `FormClosing += (_, e) => e.Cancel = true` | `onShown(() -> ...)` / `onFormClosing(e -> e.cancel = true)` |
| `KeyPreview = true; KeyDown += ... Keys.F2 ...` | `onKey(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), () -> ...)` |

### 10.2 配置 (WinForms と同じ並び方をする)

`WPanel` / FormBase の中身 / ViewBase は `WinLayout`。**Controls.Add の順番を C# と同じにすれば、同じ配置になる**
(Dock は後から加えたものから順に端へ沿う。Fill を先、Top を後に Add する C# の書き方そのまま)。

| C# | Java |
| --- | --- |
| `new Panel { Dock = DockStyle.Top, Height = 60, BackColor = Color.White, Padding = new Padding(12,8,12,8) }` | `new WPanel().dock(Dock.TOP).height(60).back(Color.WHITE).padding(12, 8, 12, 8)` |
| `x.Dock = DockStyle.Fill` (Panel 以外) | `Win.dock(x, Dock.FILL)` |
| `x.Location = new Point(10, 20); p.Controls.Add(x);` | `Win.add(p, x, 10, 20);` |
| `x.Size = new Size(w, h)` / `x.Width = w` / `x.Height = h` | `Win.size(x, w, h)` / `Win.width(x, w)` / `Win.height(x, h)` |
| `x.Bounds = new Rectangle(...)` | `Win.bounds(x, ...)` |
| `x.Margin = new Padding(...)` | `Win.margin(x, l, t, r, b)` |
| `x.Anchor = Top or Right` | `Win.anchor(x, Win.Anchor.TOP, Win.Anchor.RIGHT)` |
| `x.BringToFront()` / `x.SendToBack()` | `Win.bringToFront(x)` / `Win.sendToBack(x)` |
| `new FlowLayoutPanel { Dock = Left, AutoSize = true, WrapContents = false }` + `Controls.AddRange(...)` | `new FlowPanel().dock(Dock.LEFT).wrap(false)` + `.addAll(...)` (AutoSize は既定) |
| `FlowDirection = TopDown` / `RightToLeft` | `.direction(FlowPanel.Direction.TOP_DOWN)` / `RIGHT_TO_LEFT` |
| `TableLayoutPanel` | `new WPanel(new GridBagLayout())` 等で同じ見た目に (または WPanel + 座標) |
| `p.Paint += (s, e) => { ... }` | `p.onPaint((panel, g) -> { ... })` (Graphics2D) |
| `GroupBox` | `WPanel` + `setBorder(BorderFactory.createTitledBorder(...))` |
| `TabControl` / `TabPage` | `JTabbedPane` / `WPanel` (`tabs.addTab("名前", page)`、SelectedIndexChanged → `addChangeListener`) |
| `SplitContainer` | `JSplitPane` |
| `Label { AutoSize = true }` | `JLabel` (`Ui.caption / value / heading / label(text, font, color)`)。改行入りは `Ui.multiline(...)` |
| Label の `BackColor` | `setOpaque(true); setBackground(c)` |
| Label の `TextAlign = MiddleLeft` 等 | `setHorizontalAlignment(...)` / `setVerticalAlignment(...)` |
| `Button` + `Click +=` | `JButton` (`Ui.primaryButton / normalButton / dangerButton`) + `addActionListener(e -> ...)` |
| `TextBox` / `PlaceholderText` / `ReadOnly` / `TextChanged` | `TextBox` (`Ui.text(w)`) / `setPlaceholderText` / `setReadOnly` / `onTextChanged` |
| `TextBox { Multiline = true }` | `TextArea` (スクロール付き。`getText()` は C# と同じ \r\n 改行) |
| `UseSystemPasswordChar = true` | `JPasswordField` (`new String(pw.getPassword())`) |
| `ComboBox` | `ComboBox` (`Ui.combo(w)`)。`Items.AddRange` → `addItems`、`DataSource` → `setItems`、`DisplayMember`/`ValueMember` → 関数で、`SelectedValue` → `getSelectedValue/setSelectedValue`、`Text` → `getText()`、`SelectedIndexChanged` → `onSelectedIndexChanged` |
| `DateTimePicker` | `DatePicker` (`Ui.datePicker(w)`、値は LocalDate。`ValueChanged` → `onValueChanged`、`ShowCheckBox` → `setShowCheckBox` / `isChecked`) |
| `NumericUpDown` | `NumericUpDown` (`Ui.money(w)`、値は BigDecimal。`Minimum/Maximum/DecimalPlaces/Increment/ThousandsSeparator` → setter) |
| `CheckBox` / `CheckedChanged` | `JCheckBox` / `addItemListener(e -> ...)` (`Checked` → `isSelected/setSelected`) |
| `RadioButton` | `JRadioButton` (**C# は同じ親の中で自動的に排他。Java は `ButtonGroup` に入れる**) |
| `ListBox` | `JList<Object>` + `DefaultListModel` を `JScrollPane` に入れる |
| `LinkLabel` | JLabel を青・手の形のカーソル・MouseListener で |
| `ToolTip.SetToolTip(x, "...")` | `x.setToolTipText("...")` |
| `Timer` (WinForms) | `javax.swing.Timer` |
| `ProgressBar` / `PictureBox` | `JProgressBar` / `JLabel` + `ImageIcon` |
| `SaveFileDialog` / `OpenFileDialog` / `FolderBrowserDialog` | `FileDialogs.save / open / openMany / folder` (選ばなければ null) |
| `MessageBox.Show(...)` | `Ui.info / warn / error / confirm / ask` |
| `Process.Start(file)` (開く) | `java.awt.Desktop.getDesktop().open(file)` / URL は `browse(uri)` |
| `Clipboard.SetText` | `Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(s), null)` |
| `Cursor = Cursors.WaitCursor` | `Ui.busy(this, () -> ...)` |
| `BeginInvoke` / `Invoke` / `Task.Run` | `SwingUtilities.invokeLater` / `SwingWorker` |
| `S(px)` (DPI 換算) / `DeviceDpi` | そのままの値 (Java が自動で拡大する) |

### 10.3 表 (DataGridView)

`kikan.app.win.DataGridView` は C# と同じ考え方で使える (`Ui.grid()` で作る)。対応表は DataGridView.java の先頭。要点:
- 列: `Ui.col(...)` / `Ui.moneyCol(...)` / `GridColumn.text|combo|check|button(name, header, width)`。`columns.addRange(...)`。
  `col.defaultCellStyle.alignment = CellStyle.Align.RIGHT` / `.format = "N0"` / `.font = ...`、`col.readOnly = true`、`col.setVisible(false)`、`col.fill()` (AutoSizeMode = Fill)。
  コンボ列の DataSource / DisplayMember / ValueMember → `.items(list).displayMember(x -> ...).valueMember(x -> ...)`。
- 行: `rows.clear()` / `rows.add(v...)` (戻り値は行番号) / `rows.get(i)` / `rows.count()` / `for (var r : grid.rows)` / `rows.remove(r)`。
  `row.tag`、`row.cells("Name").getValue()` / `.setValue(v)` / `.style().foreColor`、`row.defaultCellStyle.backColor`、`row.isNewRow()`、`row.index()`。
- 現在行: `grid.getCurrentRow()` (null 可)、`grid.currentTag()`、`grid.selectedRows()`、`grid.selectRow(i)`、`grid.setCurrentCell(cell)`。
- イベント: `onCellDoubleClick(e -> ...)` (`e.rowIndex` / `e.columnIndex`)、`onSelectionChanged(() -> ...)`、`onCellValueChanged(e -> ...)`、
  `onCellEndEdit`、`onCellClick` / `onCellContentClick`、`onKeyDown(ke -> ...)`、`onCurrentCellDirtyStateChanged`、`onDataError` (何もしない)。
- 編集: `setReadOnly(false)`、`setAllowUserToAddRows(true)`、`commitEdit()` / `endEdit()`。編集した値は **文字列** で入る (C# の非連結の列と同じ)。
- 見た目を後から変えたら `grid.refresh()`。

### 10.4 描画 (Paint / OnPaint)

- 自作コントロール (`class X : Control` / `Panel` で OnPaint) → `JComponent` / `WPanel` を継承して `paintComponent(Graphics g)`。
- `e.Graphics.DrawString(s, font, brush, x, y)` → `g.setFont(f); g.setColor(c); g.drawString(s, x, y + g.getFontMetrics().getAscent())`
  (**C# の y は文字の上端、Java は基線**)。矩形に寄せて書くなら `Ui.drawString(g, s, font, color, rect, CellStyle.Align.X, true)`。
- `MeasureString` / `TextRenderer.MeasureText` → `g.getFontMetrics(f).stringWidth(s)` か `Ui.measure(s, f)`。
- `FillRectangle` → `fillRect`、`DrawRectangle(pen, x, y, w, h)` → `drawRect(x, y, w, h)`、`DrawLine` → `drawLine`、`FillEllipse` → `fillOval`、
  `FillPath(Ui.RoundedRect(r, rad))` → `g.fill(Ui.roundedRect(r, rad))`、Pen の太さ → `g.setStroke(new BasicStroke(w))`、
  `SmoothingMode.AntiAlias` → `g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)`、
  `LinearGradientBrush` → `GradientPaint`、`Color.FromArgb(a, r, g, b)` → `new Color(r, g, b, a)`、`Ui.DrawGlyph(...)` → `Ui.drawGlyph(...)`。
- **フォントは必ず `Ui.font("Yu Gothic UI", 12.5f, Font.BOLD)` で作る** (C# と同じポイント数を渡す。Java の大きさに直してくれる)。
- `Invalidate()` → `repaint()`、`OnMouseEnter/Leave/Click` → `MouseListener`、`Cursor = Cursors.Hand` → `setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR))`。

### 10.5 画面の動作確認 (必須)

`src/test/java/kikan/app/UiHarness.java` を使って、**自分が移した画面はすべて実際に開いて確かめる**テストを書く
(`src/test/java/kikan/app/forms/<担当>UiTest.java`):
```java
var s = UiHarness.session("admin");                      // テスト用 DB (本番の複製) にログインした状態
assertEquals(List.of(), UiHarness.openView(s, () -> new ExpenseListView(s), "経費申請一覧"));   // reloadData まで実行して撮影
assertEquals(List.of(), UiHarness.openDialog(() -> new ExpenseEditForm(s, req), "経費申請の作成"));
```
撮影した PNG (`target/ui-shots/`) を **Read ツールで開いて目で確かめ**、C# 版と同じ並び・文言になっているかを見る
(C# 版の画面の見た目は C# のソースの座標・大きさから判断する)。ボタン操作などの動きもできる範囲でテストする
(テスト中はメッセージ画面を出さずに `UiHarness.messages()` に記録される。`Ui.testConfirmAnswer` で確認の答えを決められる)。

### 10.6 共有部品の持ち主 (自分の担当でなければ、C# と同じ名前・引数で呼ぶだけでよい。後でつながる)

| 部品 | 担当 |
| --- | --- |
| `CommentForm`、`LoginForm`、`MainForm`、`SideNav`、`MenuBoard`、`BusinessMenuView`、`ConnectionSettingsForm`、`ChangePasswordForm`、`EntraLinkForm` | 取りまとめ役 |
| `ReportOutput` / `ReportPrinter` (`kikan.app.printing`)、`DetailDrillForm` | G2 (レポート・決算) |
| `ChartPanel` | G8 (BI) |
| `CodePickerBox`、`JournalPreviewForm`、`VoucherEntryForm` | G1b (仕訳・支払) |
| `EvidencePanel`、`ExpenseDetailForm`、`GeneralRequestDetailForm` | G1a (経費・申請) |
| `ReportLayoutEditor` / `ReportLayoutForm` / `BiLayoutForm` | G8 (BI) |

`ReportOutput.Buttons(this, Session, _grid, ReportCatalog.X, () => "題", () => "副題")` → `ReportOutput.buttons(this, session, grid, ReportCatalog.X, () -> "題", () -> "副題")`
(戻り値 `JComponent[]` を `flow.addAll(...)`)。`ChartPanel` は `new ChartPanel()` + C# と同じメソッド名 (camelCase)。
`CommentForm(title, message, required)` の入力は `f.comment()`。

### 10.7 スタブ

まだ移していないサービスと画面には「STUB: 移植待ち」の空クラスがある (全体をコンパイルできるようにするため)。
自分の担当のスタブは Read してから丸ごと上書きする。他人のスタブには触らない
(他人のサービスのメソッドが足りなくてエラーになるのは、その人が移し終わるまで待つ = 無視してよい)。
