# 全ソースをコンパイルして、エラーを表示する (他の人の作業中のファイルのエラーも出る)。
# 出力先は毎回別の一時フォルダなので、複数人が同時に動かしても target を壊さない。
#
#   pwsh -File tools\check.ps1                 … 全エラー
#   pwsh -File tools\check.ps1 -Filter Expense  … パスに Expense を含むファイルのエラーだけ
#   pwsh -File tools\check.ps1 -Tests           … テストのソースも含める
param(
    [string]$Filter = "",
    [switch]$Tests
)
$ErrorActionPreference = 'Stop'
$proj = Split-Path $PSScriptRoot -Parent
$cp = (Get-Content (Join-Path $PSScriptRoot 'classpath.txt') -Raw).Trim()
$out = Join-Path ([IO.Path]::GetTempPath()) ("kikan-check-" + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force $out | Out-Null

$roots = @(Join-Path $proj 'src\main\java')
if ($Tests) { $roots += (Join-Path $proj 'src\test\java') }
$files = foreach ($r in $roots) { Get-ChildItem $r -Recurse -Filter *.java | ForEach-Object { $_.FullName } }
$argFile = Join-Path $out 'files.txt'
$files | ForEach-Object { '"' + ($_ -replace '\\', '/') + '"' } | Set-Content $argFile -Encoding utf8

$javac = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\javac.exe' } else { 'javac' }
$log = & $javac -encoding UTF-8 --release 25 -Xmaxerrs 100000 -proc:none -nowarn -d (Join-Path $out 'classes') -cp $cp "@$argFile" 2>&1 | ForEach-Object { "$_" }
Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue

# エラーは「パス:行: error: 内容」から始まり、続く数行がその説明
$blocks = @()
$cur = $null
foreach ($line in $log) {
    if ($line -match '^[A-Za-z]:\\.*\.java:\d+: (error|エラー):' -or $line -match '^[A-Za-z]:/.*\.java:\d+: (error|エラー):') {
        if ($cur) { $blocks += ,$cur }
        $cur = @($line)
    } elseif ($cur) {
        $cur += $line
    }
}
if ($cur) { $blocks += ,$cur }
$all = $blocks.Count
if ($Filter) { $blocks = $blocks | Where-Object { $_[0] -like "*$Filter*" } }
foreach ($b in $blocks) { $b -join "`n" | Write-Output }
$files = ($blocks | ForEach-Object { ($_[0] -split ':\d+: ')[0] } | Sort-Object -Unique)
Write-Output ""
Write-Output ("エラー: 全体 {0} 件 / 対象 {1} 件 ({2} ファイル)" -f $all, @($blocks).Count, @($files).Count)
