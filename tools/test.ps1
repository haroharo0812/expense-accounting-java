# テストを動かす (他の人のファイルにコンパイルエラーが残っていても動く)。
#
# Eclipse のコンパイラ (tools\ecj.jar) は、エラーのあるファイルがあっても残りをコンパイルできる
# (-proceedOnError。エラーの箇所は実行すると例外になる)。並行して移植している間はこれを使う。
#
#   pwsh -File tools\test.ps1 -Classes kikan.core.data.DatabaseTest
#   pwsh -File tools\test.ps1 -Classes kikan.app.forms.ExpenseUiTest,kikan.core.services.ExpenseServiceTest
#   pwsh -File tools\test.ps1 -Package kikan.core.services          … パッケージ内の全テスト
#   pwsh -File tools\test.ps1 -Classes X -ShowErrors Expense          … パスに Expense を含むファイルのコンパイルエラーも表示
#
# 画面の撮影は target\ui-shots\ に出る。
param(
    [string]$Classes = "",
    [string]$Package = "",
    [string]$Methods = "",
    [string]$ShowErrors = "",
    # テスト用 DB の名前 (並行作業する人ごとに分ける。本番の複製を毎回作り直す)
    [string]$TestDb = "ExpenseAccountingDb_JavaTest"
)
$ErrorActionPreference = 'Stop'
$proj = Split-Path $PSScriptRoot -Parent
$cp = (Get-Content (Join-Path $PSScriptRoot 'classpath.txt') -Raw).Trim()
$work = Join-Path ([IO.Path]::GetTempPath()) ("kikan-test-" + [Guid]::NewGuid().ToString('N'))
$outDir = Join-Path $work 'classes'
New-Item -ItemType Directory -Force $outDir | Out-Null

$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { 'java' }
$srcMain = Join-Path $proj 'src\main\java'
$srcTest = Join-Path $proj 'src\test\java'

$log = & $java -jar (Join-Path $PSScriptRoot 'ecj.jar') --release 25 -encoding UTF-8 -proceedOnError -nowarn -g `
    -d $outDir -cp $cp $srcMain $srcTest 2>&1 | ForEach-Object { "$_" }

# コンパイルエラーの件数 (と、指定があれば該当ファイルの内容)
$errCount = ($log | Where-Object { $_ -match '^\d+\. ERROR in ' }).Count
Write-Output ("コンパイルエラー (全体): {0} 件" -f $errCount)
if ($ShowErrors) {
    $show = $false
    foreach ($line in $log) {
        if ($line -match '^\d+\. (ERROR|WARNING) in (.*) \(at line') { $show = ($Matches[1] -eq 'ERROR' -and $Matches[2] -like "*$ShowErrors*") }
        if ($show) { Write-Output $line }
    }
}

foreach ($res in @('src\main\resources', 'src\test\resources')) {
    $r = Join-Path $proj $res
    if (Test-Path $r) { Copy-Item (Join-Path $r '*') $outDir -Recurse -Force }
}

$select = @()
foreach ($c in ($Classes -split ',' | Where-Object { $_.Trim() })) { $select += @('--select-class', $c.Trim()) }
foreach ($m in ($Methods -split ',' | Where-Object { $_.Trim() })) { $select += @('--select-method', $m.Trim()) }
if ($Package) { $select += @('--select-package', $Package) }
if ($select.Count -eq 0) { Write-Output "テストの指定がありません (-Classes / -Package / -Methods)"; exit 0 }

Push-Location $proj
try {
    & $java --enable-native-access=ALL-UNNAMED "-Djava.library.path=$proj\native" "-Dfile.encoding=UTF-8" "-Dstdout.encoding=UTF-8" "-Dkikan.test=true" "-Dkikan.testdb=$TestDb" `
        -jar (Join-Path $PSScriptRoot 'junit-console.jar') execute --disable-banner --details=tree `
        -cp "$outDir;$cp" @select 2>&1 | ForEach-Object { "$_" }
    $code = $LASTEXITCODE
} finally {
    Pop-Location
    Remove-Item $work -Recurse -Force -ErrorAction SilentlyContinue
}
exit $code


