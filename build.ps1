# ワークフロー型基幹システム (Java版) : ビルド → EXE (実行環境同梱) → 配置 → デスクトップのショートカット
#
#   pwsh -File build.ps1              … テストを飛ばして作る
#   pwsh -File build.ps1 -RunTests    … mvn のテストも流す
#   pwsh -File build.ps1 -ImageOnly   … app-image (target\dist) を作るだけ。配置・ショートカットはしない (installer\build-setup.ps1 が使う)
#
# 配置先 : %LOCALAPPDATA%\Programs\WorkflowKikanJava (管理者権限は不要)
# 設定   : 配置先の app\appsettings.json。無ければ初回起動時に C# 版 (インストール済み) の設定を引き継いで作る。
param([switch]$RunTests, [switch]$ImageOnly)
$ErrorActionPreference = 'Stop'
$proj = $PSScriptRoot

if (-not $env:JAVA_HOME) { $env:JAVA_HOME = [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Machine') }
$mvn = if ($env:MAVEN_HOME) { "$env:MAVEN_HOME\bin\mvn.cmd" } else { 'mvn.cmd' }
$jpackage = Join-Path $env:JAVA_HOME 'bin\jpackage.exe'
$name = 'WorkflowKikanJava'

# 1) JAR と依存ライブラリ
# jpackage の EXE は読み取り専用になり mvn clean が消せないので、先に強制削除しておく
foreach ($d in 'target\dist', 'target\jpackage-input') {
    $p = Join-Path $proj $d
    if (Test-Path $p) { Remove-Item $p -Recurse -Force }
}
$mvnArgs = @('-B', '-q', '-f', "$proj\pom.xml", 'clean', 'package')
if (-not $RunTests) { $mvnArgs += '-DskipTests' }
& $mvn @mvnArgs
if ($LASTEXITCODE -ne 0) { throw 'Maven のビルドに失敗しました' }

# 2) jpackage に渡すフォルダ : JAR・lib・統合認証の DLL・DB スクリプト
$stage = Join-Path $proj 'target\jpackage-input'
New-Item -ItemType Directory -Force $stage | Out-Null
Copy-Item "$proj\target\workflow-kikan.jar" $stage
Copy-Item "$proj\target\lib" "$stage\lib" -Recurse
Copy-Item "$proj\native\*.dll" $stage
if (Test-Path "$proj\db") { Copy-Item "$proj\db" "$stage\db" -Recurse }

$javaOptions = @(
    '--enable-native-access=ALL-UNNAMED',
    '-Djava.library.path=$APPDIR',
    '-Dfile.encoding=UTF-8',
    '-Dsun.java2d.uiScale.enabled=true'
)

# EDI の常駐実行 (タスクスケジューラ用) : コンソールの EXE を足す
$ediProps = Join-Path $proj 'target\edi-runner.properties'
@(
    'main-class=kikan.app.EdiRunner',
    'win-console=true',
    "java-options=$($javaOptions -join ' ')"
) | Set-Content $ediProps -Encoding ascii

$out = Join-Path $proj 'target\dist'
$jpArgs = @('--type', 'app-image', '--name', $name, '--app-version', '1.0.0',
    '--input', $stage, '--main-jar', 'workflow-kikan.jar', '--main-class', 'kikan.app.Program',
    '--icon', "$proj\src\main\resources\app.ico", '--vendor', 'local',
    '--description', 'ワークフロー型基幹システム (Java版)',
    '--dest', $out)
foreach ($o in $javaOptions) { $jpArgs += @('--java-options', $o) }
# 既定の実行環境には入らないモジュールを足す
#   jdk.localedata : 日本語の曜日・書式 (入れないと「(Sun)」のように英語になる)
#   jdk.charsets   : Shift_JIS (windows-31j) … 全銀・EB・EDI の固定長ファイル
#   jdk.crypto.mscapi / jdk.crypto.cryptoki : Windows の証明書ストア・暗号 (Entra ID・SMTP の TLS)
#   jdk.naming.dns : 接続先の名前解決
$jpArgs += @('--add-modules', 'java.base,java.compiler,java.datatransfer,java.xml,java.prefs,java.desktop,java.instrument,java.logging,java.management,java.security.sasl,java.naming,java.rmi,java.management.rmi,java.net.http,java.scripting,java.security.jgss,java.smartcardio,java.transaction.xa,java.sql,java.sql.rowset,java.xml.crypto,jdk.accessibility,jdk.zipfs,jdk.dynalink,jdk.httpserver,jdk.management,jdk.net,jdk.security.auth,jdk.security.jgss,jdk.unsupported,jdk.unsupported.desktop,jdk.xml.dom,jdk.jsobject,jdk.localedata,jdk.charsets,jdk.crypto.mscapi,jdk.crypto.cryptoki,jdk.naming.dns,jdk.compiler')
if (Test-Path "$proj\src\main\java\kikan\app\EdiRunner.java") { $jpArgs += @('--add-launcher', "EdiRunner=$ediProps") }
& $jpackage @jpArgs
if ($LASTEXITCODE -ne 0) { throw 'jpackage に失敗しました' }

if ($ImageOnly) {
    Write-Host "app-image: $out\$name"
    return
}

# 3) 消えない場所へ配置 (既存の設定ファイル・証憑フォルダは引き継ぐ)
$installDir = Join-Path $env:LOCALAPPDATA "Programs\$name"
Get-Process $name -ErrorAction SilentlyContinue | Stop-Process -Force
$keep = Join-Path ([IO.Path]::GetTempPath()) "$name-keep"
if (Test-Path $keep) { Remove-Item $keep -Recurse -Force }
New-Item -ItemType Directory -Force $keep | Out-Null
foreach ($f in 'appsettings.json', 'receipts', 'export', 'error.log') {
    $p = Join-Path $installDir "app\$f"
    if (Test-Path $p) { Copy-Item $p $keep -Recurse -Force }
}
if (Test-Path $installDir) { Remove-Item $installDir -Recurse -Force }
Copy-Item "$out\$name" $installDir -Recurse
Get-ChildItem $keep | ForEach-Object { Copy-Item $_.FullName (Join-Path $installDir 'app') -Recurse -Force }
Remove-Item $keep -Recurse -Force
$exe = Join-Path $installDir "$name.exe"

# 4) デスクトップとスタートメニューにショートカット
$shell = New-Object -ComObject WScript.Shell
$targets = @(
    (Join-Path ([Environment]::GetFolderPath('Desktop')) 'ワークフロー型基幹システム (Java版).lnk'),
    (Join-Path ([Environment]::GetFolderPath('Programs')) 'ワークフロー型基幹システム (Java版).lnk')
)
foreach ($t in $targets) {
    $lnk = $shell.CreateShortcut($t)
    $lnk.TargetPath = $exe
    $lnk.WorkingDirectory = $installDir
    $lnk.IconLocation = "$exe,0"
    $lnk.Description = 'ワークフロー型基幹システム (Java / Swing 版。C# 版と同じデータベースを使う)'
    $lnk.Save()
}

Write-Host "配置先: $exe"
Write-Host "ショートカット: $($targets[0])"

