# 1 回だけコンパイル (ecj) して、ファイルごとのエラー件数と、指定したファイルのエラー内容を出す。
#   pwsh -File tools\errors.ps1                         … ファイルごとの件数
#   pwsh -File tools\errors.ps1 -Show MainForm,LoginForm … 名前を含むファイルのエラー内容も
param([string]$Show = "")
$proj = Split-Path $PSScriptRoot -Parent
$cp = (Get-Content (Join-Path $PSScriptRoot 'classpath.txt') -Raw).Trim()
$out = Join-Path ([IO.Path]::GetTempPath()) ("kikan-err-" + [Guid]::NewGuid().ToString('N'))
$log = & java -jar (Join-Path $PSScriptRoot 'ecj.jar') --release 25 -encoding UTF-8 -proceedOnError -nowarn `
    -d $out -cp $cp (Join-Path $proj 'src\main\java') (Join-Path $proj 'src\test\java') 2>&1 | ForEach-Object { "$_" }
Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue
$counts = @{}
$blocks = @(); $cur = $null
foreach ($line in $log) {
    if ($line -match '^\d+\. ERROR in (.*) \(at line') {
        $f = $Matches[1]; $counts[$f] = 1 + [int]$counts[$f]
        if ($cur) { $blocks += ,$cur }; $cur = @($line)
    } elseif ($line -match '^\d+\. WARNING in ') { if ($cur) { $blocks += ,$cur }; $cur = $null }
    elseif ($cur) { $cur += $line }
}
if ($cur) { $blocks += ,$cur }
$counts.GetEnumerator() | Sort-Object Name | ForEach-Object { "{0,5}  {1}" -f $_.Value, ($_.Name -replace '^.*\\src\\(main|test)\\java\\', '') }
"合計: {0} 件 / {1} ファイル" -f ($counts.Values | Measure-Object -Sum).Sum, $counts.Count
if ($Show) {
    foreach ($s in $Show -split ',') {
        foreach ($b in $blocks) { if ($b[0] -like "*$s*") { $b -join "`n" } }
    }
}
