using System;
using System.Collections.Generic;
using System.Data.SqlClient;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Reflection;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using Microsoft.Win32;

namespace WorkflowKikanJava.Setup;

internal enum SetupOutcome { Succeeded, Failed, Canceled }

/// <summary>インストールの指定 (画面またはコマンドラインから)。</summary>
internal sealed class SetupOptions
{
    public string InstallDir = SetupEngine.DefaultInstallDir;
    public bool DesktopShortcut = true;
    public bool StartMenuShortcut = true;
    public bool Silent;
    public bool LaunchAfter;

    public static SetupOptions Parse(string[] args)
    {
        var o = new SetupOptions();
        for (var i = 0; i < args.Length; i++)
        {
            var a = args[i];
            switch (a.ToLowerInvariant())
            {
                case "/s": case "/silent": case "--silent": o.Silent = true; break;
                case "--dir":
                    if (i + 1 >= args.Length) throw new ArgumentException("--dir の後にフォルダを指定してください。");
                    o.InstallDir = args[++i];
                    break;
                case "--no-shortcut": o.DesktopShortcut = false; o.StartMenuShortcut = false; break;
                case "--no-desktop": o.DesktopShortcut = false; break;
                case "--launch": o.LaunchAfter = true; break;
                default: throw new ArgumentException("知らない指定です : " + a);
            }
        }
        return o;
    }

    public string? Validate()
    {
        if (string.IsNullOrWhiteSpace(InstallDir)) return "インストール先を指定してください。";
        try
        {
            var full = Path.GetFullPath(InstallDir);
            if (Path.GetPathRoot(full)!.TrimEnd('\\').Length == full.TrimEnd('\\').Length)
                return "ドライブの直下にはインストールできません。フォルダを指定してください。";
        }
        catch (Exception ex)
        {
            return "インストール先が正しくありません : " + ex.Message;
        }
        return null;
    }
}

/// <summary>
/// インストールの本体 (画面を持たない)。
///   1. 起動中の Java 版を止める
///   2. 前の版のファイルを片付ける (設定・証憑・出力フォルダは残す)
///   3. 配布物 (jpackage の app-image。Java の実行環境を同梱) を展開する
///   4. ショートカット・アンインストーラー・「アプリと機能」への登録
/// データベースは C# 版と共有するため、ここでは作らない (C# 版のセットアップが作る)。
/// </summary>
internal sealed class SetupEngine
{
    public const string AppName = "ワークフロー型基幹システム (Java版)";
    public const string AppExe = "WorkflowKikanJava.exe";
    public const string Publisher = "ワークフロー型基幹システム";
    public const string UninstallKeyName = "WorkflowKikanJava";
    public const string LinkName = "ワークフロー型基幹システム (Java版).lnk";
    public const string SettingsRelative = @"app\appsettings.json";

    /// <summary>更新しても残すもの (app フォルダの中)。接続先の設定・証憑・出力・エラーログ。</summary>
    public static readonly string[] PreservedInApp = { "appsettings.json", "receipts", "export", "error.log" };

    public static string DefaultInstallDir =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Programs", "WorkflowKikanJava");

    /// <summary>C# 版 (インストール済み) の設定。Java 版は初回起動時にここから接続先を引き継ぐ。</summary>
    public static string CSharpSettingsPath =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Programs", "WorkflowKikan", "appsettings.json");

    public static string Version
    {
        get
        {
            var v = Assembly.GetExecutingAssembly().GetName().Version;
            return v is null ? "1.0.0" : $"{v.Major}.{v.Minor}.{v.Build}";
        }
    }

    public static Stream? OpenEmbeddedPayload() =>
        Assembly.GetExecutingAssembly().GetManifestResourceStream("payload.zip");

    public static bool HasEmbeddedPayload
    {
        get
        {
            using var s = OpenEmbeddedPayload();
            return s is not null;
        }
    }

    private readonly SetupOptions _o;
    public event Action<int, string>? Progress;
    public event Action<string>? Log;

    public SetupEngine(SetupOptions options) => _o = options;

    private void Report(int percent, string step)
    {
        Progress?.Invoke(percent, step);
        Write("== " + step);
    }

    private void Write(string line) => Log?.Invoke(line);

    public SetupOutcome Run(CancellationToken cancel)
    {
        try
        {
            var dir = Path.GetFullPath(_o.InstallDir);
            Write("インストール先 : " + dir);

            Report(3, "起動中の Java 版を確認しています");
            StopRunningApp(dir);

            Report(8, "前の版のファイルを片付けています");
            CleanPrevious(dir);

            Report(12, "ファイルを展開しています");
            ExtractPayload(dir, cancel, (done, total) =>
            {
                if (done % 50 == 0 || done == total)
                    Progress?.Invoke(12 + (int)(76.0 * done / Math.Max(1, total)), $"ファイルを展開しています ({done:N0} / {total:N0})");
            });

            Report(90, "ショートカットを作成しています");
            CreateShortcuts(dir);

            Report(95, "アンインストールの登録をしています");
            WriteUninstaller(dir);
            RegisterUninstall(dir);

            Report(100, "完了しました");
            return SetupOutcome.Succeeded;
        }
        catch (OperationCanceledException)
        {
            Write("取り消しました。");
            return SetupOutcome.Canceled;
        }
        catch (Exception ex)
        {
            Write("[エラー] " + ex.Message);
            return SetupOutcome.Failed;
        }
    }

    /*================================================================
     * 1. 起動中のアプリ
     *==============================================================*/

    private static readonly string[] ProcessNames = { "WorkflowKikanJava", "EdiRunner" };

    private static List<(Process Process, string Path)> RunningFromInstallDir(string installDir)
    {
        var dir = Path.GetFullPath(installDir).TrimEnd('\\') + "\\";
        var found = new List<(Process, string)>();
        foreach (var name in ProcessNames)
        {
            foreach (var p in Process.GetProcessesByName(name))
            {
                string path;
                try { path = p.MainModule?.FileName ?? ""; }
                catch { p.Dispose(); continue; }   // 権限の無いプロセスは無視

                if (path.StartsWith(dir, StringComparison.OrdinalIgnoreCase)) found.Add((p, path));
                else p.Dispose();
            }
        }
        return found;
    }

    public static bool IsAppRunning(string installDir)
    {
        var list = RunningFromInstallDir(installDir);
        foreach (var p in list) p.Process.Dispose();
        return list.Count > 0;
    }

    private void StopRunningApp(string dir)
    {
        foreach (var p in RunningFromInstallDir(dir))
        {
            try
            {
                Write("起動中のため終了します : " + p.Path);
                p.Process.Kill();
                p.Process.WaitForExit(5000);
            }
            catch { /* 終了できなくても展開で分かる */ }
            finally { p.Process.Dispose(); }
        }
    }

    /*================================================================
     * 2. 前の版の片付け
     *==============================================================*/

    /// <summary>
    /// Java の実行環境 (runtime) やライブラリ (app\lib) は版で中身が変わるため、上書きでなく入れ替える。
    /// app フォルダの設定・証憑・出力 (<see cref="PreservedInApp"/>) だけは残す。
    /// </summary>
    private void CleanPrevious(string dir)
    {
        if (!Directory.Exists(dir)) return;
        if (!File.Exists(Path.Combine(dir, AppExe)))
        {
            if (Directory.EnumerateFileSystemEntries(dir).Any())
                Write("インストール先にほかのファイルがあります。上書きします (消しはしません)。");
            return;
        }

        foreach (var entry in Directory.EnumerateFileSystemEntries(dir))
        {
            var name = Path.GetFileName(entry);
            if (name.Equals("app", StringComparison.OrdinalIgnoreCase)) continue;
            Delete(entry);
        }

        var app = Path.Combine(dir, "app");
        if (!Directory.Exists(app)) return;
        foreach (var entry in Directory.EnumerateFileSystemEntries(app))
        {
            var name = Path.GetFileName(entry);
            if (PreservedInApp.Contains(name, StringComparer.OrdinalIgnoreCase))
            {
                Write("引き継ぎます : app\\" + name);
                continue;
            }
            Delete(entry);
        }
    }

    private static void Delete(string path)
    {
        if (Directory.Exists(path))
        {
            foreach (var f in Directory.EnumerateFiles(path, "*", SearchOption.AllDirectories))
                File.SetAttributes(f, FileAttributes.Normal);
            Directory.Delete(path, true);
        }
        else if (File.Exists(path))
        {
            File.SetAttributes(path, FileAttributes.Normal);
            File.Delete(path);
        }
    }

    /*================================================================
     * 3. 展開
     *==============================================================*/

    public void ExtractPayload(string dir, CancellationToken cancel, Action<int, int>? onEntry = null)
    {
        using var stream = OpenEmbeddedPayload()
            ?? throw new InvalidOperationException("インストーラーに配布物が含まれていません。installer\\build-setup.ps1 で作り直してください。");
        using var zip = new ZipArchive(stream, ZipArchiveMode.Read);

        Directory.CreateDirectory(dir);
        var root = Path.GetFullPath(dir).TrimEnd('\\') + "\\";
        var files = zip.Entries.Where(e => !string.IsNullOrEmpty(e.Name)).ToList();
        var done = 0;
        foreach (var entry in files)
        {
            cancel.ThrowIfCancellationRequested();
            var relative = entry.FullName.Replace('/', '\\');
            var target = Path.GetFullPath(Path.Combine(dir, relative));
            if (!target.StartsWith(root, StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("配布物に不正なパスが含まれています : " + entry.FullName);

            // 引き継いだ設定は上書きしない (配布物には入れていないが念のため)
            if (relative.Equals(SettingsRelative, StringComparison.OrdinalIgnoreCase) && File.Exists(target)) continue;

            Directory.CreateDirectory(Path.GetDirectoryName(target)!);
            if (File.Exists(target)) File.SetAttributes(target, FileAttributes.Normal);
            entry.ExtractToFile(target, overwrite: true);
            done++;
            onEntry?.Invoke(done, files.Count);
        }
        Write($"{done:N0} 個のファイルを展開しました。");
    }

    /*================================================================
     * 4. ショートカット
     *==============================================================*/

    public static string DesktopLinkPath =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory), LinkName);

    public static string StartMenuLinkPath =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), LinkName);

    private void CreateShortcuts(string dir)
    {
        var exe = Path.Combine(dir, AppExe);
        const string description = "ワークフロー型基幹システム (Java / Swing 版。C# 版と同じデータベースを使う)";
        if (_o.DesktopShortcut)
        {
            CreateShortcut(DesktopLinkPath, exe, dir, description, exe + ",0");
            Write("デスクトップ : " + DesktopLinkPath);
        }
        if (_o.StartMenuShortcut)
        {
            CreateShortcut(StartMenuLinkPath, exe, dir, description, exe + ",0");
            Write("スタートメニュー : " + StartMenuLinkPath);
        }
    }

    /// <summary>WScript.Shell でショートカットを作る (参照を足さないよう遅延バインドで呼ぶ)。</summary>
    private static void CreateShortcut(string path, string target, string workDir, string description, string icon)
    {
        var type = Type.GetTypeFromProgID("WScript.Shell") ?? throw new InvalidOperationException("WScript.Shell が使えません。");
        var shell = Activator.CreateInstance(type)!;
        try
        {
            var link = type.InvokeMember("CreateShortcut", BindingFlags.InvokeMethod, null, shell, new object[] { path })!;
            var lt = link.GetType();
            lt.InvokeMember("TargetPath", BindingFlags.SetProperty, null, link, new object[] { target });
            lt.InvokeMember("WorkingDirectory", BindingFlags.SetProperty, null, link, new object[] { workDir });
            lt.InvokeMember("Description", BindingFlags.SetProperty, null, link, new object[] { description });
            lt.InvokeMember("IconLocation", BindingFlags.SetProperty, null, link, new object[] { icon });
            lt.InvokeMember("Save", BindingFlags.InvokeMethod, null, link, null);
            System.Runtime.InteropServices.Marshal.FinalReleaseComObject(link);
        }
        finally
        {
            System.Runtime.InteropServices.Marshal.FinalReleaseComObject(shell);
        }
    }

    /*================================================================
     * 5. アンインストーラーと「アプリと機能」
     *==============================================================*/

    /// <summary>uninstall.ps1 / uninstall.cmd を置く。</summary>
    private static void WriteUninstaller(string dir)
    {
        File.WriteAllText(Path.Combine(dir, "uninstall.ps1"), BuildUninstallScript(), new UTF8Encoding(true));
        // uninstall.ps1 はこのフォルダごと消すため、cmd が終わるのを待たずに別に起動する
        // (cmd の実行中にバッチファイルが消えると「指定されたパスが見つかりません」が出る)。
        // uninstall.ps1 は始めに少し待ってから消す。
        File.WriteAllText(Path.Combine(dir, "uninstall.cmd"),
            "@start \"\" powershell -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File \"%~dp0uninstall.ps1\" %*\r\n", Encoding.ASCII);
    }

    /// <summary>「アプリと機能」から呼ぶコマンド (cmd を挟まず PowerShell で直接動かす)。</summary>
    private static string UninstallCommand(string dir, bool silent) =>
        "powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File \"" + Path.Combine(dir, "uninstall.ps1") + "\""
        + (silent ? " -Silent" : "");

    /// <summary>
    /// アンインストールの処理。データベースは C# 版と共有のため消さない。
    /// 設定・証憑を残したいときは確認で「いいえ」を選ぶ (-Silent のときはすべて消す)。
    /// </summary>
    public static string BuildUninstallScript() => @"# ワークフロー型基幹システム (Java版) のアンインストール
# データベースは C# 版と共有しているため消しません。
param([switch]$Silent)
$ErrorActionPreference = 'Continue'
$dir = $PSScriptRoot
Start-Sleep -Seconds 1   # uninstall.cmd から呼ばれたとき、cmd が終わるのを待つ
$name = '" + AppName + @"'
if (-not $Silent) {
    Add-Type -AssemblyName System.Windows.Forms
    $r = [System.Windows.Forms.MessageBox]::Show(""$name を削除します。`n`nデータベース (C# 版と共有) は削除しません。`n設定ファイル (app\appsettings.json) と証憑フォルダも削除しますか?`n`n[はい] すべて削除 / [いいえ] 設定と証憑は残す / [キャンセル] 中止"", $name, 'YesNoCancel', 'Question')
    if ($r -eq 'Cancel') { exit 1 }
    $keepData = ($r -eq 'No')
} else { $keepData = $false }

Get-Process WorkflowKikanJava, EdiRunner -ErrorAction SilentlyContinue |
    Where-Object { $_.Path -and $_.Path.StartsWith($dir, [StringComparison]::OrdinalIgnoreCase) } |
    Stop-Process -Force -ErrorAction SilentlyContinue
Start-Sleep -Milliseconds 500

foreach ($l in @([IO.Path]::Combine([Environment]::GetFolderPath('DesktopDirectory'), '" + LinkName + @"'),
                 [IO.Path]::Combine([Environment]::GetFolderPath('Programs'), '" + LinkName + @"'))) {
    $sh = New-Object -ComObject WScript.Shell
    if ((Test-Path -LiteralPath $l) -and ($sh.CreateShortcut($l).TargetPath -like ""$dir\*"")) { Remove-Item -LiteralPath $l -Force }
}
Remove-Item 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\" + UninstallKeyName + @"' -Recurse -ErrorAction SilentlyContinue

Set-Location $env:TEMP
if ($keepData) {
    Get-ChildItem -LiteralPath $dir -Force | Where-Object { $_.Name -ne 'app' } | Remove-Item -Recurse -Force
    Get-ChildItem -LiteralPath (Join-Path $dir 'app') -Force |
        Where-Object { @('appsettings.json', 'receipts', 'export') -notcontains $_.Name } | Remove-Item -Recurse -Force
    $msg = ""削除しました。設定と証憑は次のフォルダに残しています。`n$dir\app""
} else {
    Remove-Item -LiteralPath $dir -Recurse -Force
    $msg = '削除しました。'
}
if (-not $Silent) { [System.Windows.Forms.MessageBox]::Show($msg, $name) | Out-Null }
";

    private void RegisterUninstall(string dir)
    {
        long kb = 0;
        try { kb = new DirectoryInfo(dir).EnumerateFiles("*", SearchOption.AllDirectories).Sum(f => f.Length) / 1024; }
        catch { /* 目安なので取れなくてもよい */ }

        using var key = Registry.CurrentUser.CreateSubKey(@"Software\Microsoft\Windows\CurrentVersion\Uninstall\" + UninstallKeyName);
        key.SetValue("DisplayName", AppName);
        key.SetValue("DisplayVersion", Version);
        key.SetValue("Publisher", Publisher);
        key.SetValue("InstallLocation", dir);
        key.SetValue("DisplayIcon", Path.Combine(dir, AppExe) + ",0");
        key.SetValue("UninstallString", UninstallCommand(dir, false));
        key.SetValue("QuietUninstallString", UninstallCommand(dir, true));
        key.SetValue("InstallDate", DateTime.Today.ToString("yyyyMMdd"));
        key.SetValue("EstimatedSize", (int)Math.Min(int.MaxValue, kb), RegistryValueKind.DWord);
        key.SetValue("NoModify", 1, RegistryValueKind.DWord);
        key.SetValue("NoRepair", 1, RegistryValueKind.DWord);
        Write("登録しました (設定 → アプリ → インストールされているアプリ から削除できます)。");
    }

    /*================================================================
     * 環境の確認 (画面用)
     *==============================================================*/

    public static string DescribeWindows()
    {
        try
        {
            using var key = Registry.LocalMachine.OpenSubKey(@"SOFTWARE\Microsoft\Windows NT\CurrentVersion");
            var build = int.TryParse(key?.GetValue("CurrentBuildNumber") as string, out var b) ? b : 0;
            var edition = key?.GetValue("EditionID") as string ?? "";
            var name = build >= 22000 ? "Windows 11" : build >= 10240 ? "Windows 10" : "Windows";
            return (name + " " + edition).Trim() + (build > 0 ? " (ビルド " + build + ")" : "");
        }
        catch
        {
            return "Windows";
        }
    }

    public static long GetFreeBytes(string dir)
    {
        try
        {
            var root = Path.GetPathRoot(Path.GetFullPath(dir));
            return string.IsNullOrEmpty(root) ? -1 : new DriveInfo(root).AvailableFreeSpace;
        }
        catch
        {
            return -1;
        }
    }

    public static string FormatBytes(long b) =>
        b >= 1L << 30 ? $"{b / (double)(1L << 30):0.0} GB" : $"{b / (double)(1L << 20):0} MB";

    /// <summary>展開後のおおよその大きさ (配布物の各項目の展開後サイズの合計)。</summary>
    public static long PayloadExpandedBytes()
    {
        try
        {
            using var s = OpenEmbeddedPayload();
            if (s is null) return 0;
            using var zip = new ZipArchive(s, ZipArchiveMode.Read);
            return zip.Entries.Sum(e => e.Length);
        }
        catch
        {
            return 0;
        }
    }

    /// <summary>
    /// 使う予定の設定ファイル (既存の Java 版 → C# 版 の順)。どちらも無ければ null (既定の .\SQLEXPRESS)。
    /// </summary>
    public static string? FindSettings(string installDir)
    {
        var own = Path.Combine(installDir, SettingsRelative);
        if (File.Exists(own)) return own;
        return File.Exists(CSharpSettingsPath) ? CSharpSettingsPath : null;
    }

    /// <summary>接続先 (サーバー・データベース・統制データベース)。設定ファイルが無ければ既定。</summary>
    public sealed class DbTarget
    {
        public string Server = @".\SQLEXPRESS";
        public string Database = "ExpenseAccountingDb";
        public string ControlDatabase = "ExpenseAccountingCtlDb";
    }

    /// <summary>
    /// 設定ファイル (Java 版・C# 版とも同じ形の JSON) から接続先を読む。
    /// 接続文字列そのものは使わない (.NET Framework の SqlClient は "Trust Server Certificate" のような
    /// 空白入りのキーを受け付けないため)。サーバー名とデータベース名だけを取り出す。
    /// </summary>
    public static DbTarget TargetFrom(string? settingsPath)
    {
        var t = new DbTarget();
        if (settingsPath is null) return t;
        try
        {
            var json = File.ReadAllText(settingsPath);
            string? Value(string key)
            {
                var m = Regex.Match(json, "\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"", RegexOptions.IgnoreCase);
                return m.Success ? Regex.Unescape(m.Groups[1].Value) : null;
            }
            string? Part(string cs, string names)
            {
                var m = Regex.Match(cs, "(?:^|;)\\s*(?:" + names + ")\\s*=\\s*([^;]*)", RegexOptions.IgnoreCase);
                return m.Success && m.Groups[1].Value.Trim().Length > 0 ? m.Groups[1].Value.Trim() : null;
            }

            var cs = Value("connectionString") ?? "";
            t.Server = Part(cs, "Data Source|Server|Address|Addr|Network Address") ?? t.Server;
            t.Database = Part(cs, "Initial Catalog|Database") ?? t.Database;
            t.ControlDatabase = Value("controlDatabase") is { Length: > 0 } c ? c : t.ControlDatabase;
        }
        catch
        {
            // 読めなければ既定で確かめる
        }
        return t;
    }

    /// <summary>
    /// 共有するデータベースがあるか。戻り値は (あったか, 説明)。
    /// Java 版はデータベースを作らないので、無ければ C# 版のセットアップで作るよう案内する。
    /// </summary>
    public static (bool Ok, string Text) CheckDatabase(DbTarget t)
    {
        try
        {
            var b = new SqlConnectionStringBuilder
            {
                DataSource = t.Server, InitialCatalog = "master", IntegratedSecurity = true,
                ConnectTimeout = 5, Encrypt = false, TrustServerCertificate = true,
            };
            using var cn = new SqlConnection(b.ConnectionString);
            cn.Open();
            using var cmd = new SqlCommand("SELECT DB_ID(@n), DB_ID(@c);", cn);
            cmd.Parameters.AddWithValue("@n", t.Database);
            cmd.Parameters.AddWithValue("@c", t.ControlDatabase);
            using var r = cmd.ExecuteReader();
            r.Read();
            var main = !r.IsDBNull(0);
            var ctl = !r.IsDBNull(1);
            return main && ctl
                ? (true, t.Server + " の " + t.Database + " と " + t.ControlDatabase + " (C# 版と共有) を使います。")
                : (false, t.Server + " に " + (main ? t.ControlDatabase : t.Database) + " がありません。"
                          + "先に C# 版のセットアップでデータベースを作成してください (アプリは入れられます)。");
        }
        catch (Exception ex)
        {
            return (false, "SQL Server に接続できませんでした (" + ex.Message.Split('\n')[0].Trim()
                           + ")。アプリは入れられます。起動前に SQL Server と C# 版のデータベースを用意してください。");
        }
    }

    public static void LaunchApp(string installDir)
    {
        var exe = Path.Combine(Path.GetFullPath(installDir), AppExe);
        if (!File.Exists(exe)) return;
        Process.Start(new ProcessStartInfo(exe) { UseShellExecute = true, WorkingDirectory = Path.GetDirectoryName(exe)! });
    }
}
