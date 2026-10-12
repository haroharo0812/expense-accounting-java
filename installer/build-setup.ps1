# ワークフロー型基幹システム (Java版) のインストーラー EXE を作る
#
#   pwsh -File installer\build-setup.ps1            … EXE を package\ に作る
#   pwsh -File installer\build-setup.ps1 -SkipImage … 作成済みの app-image (target\dist) をそのまま使う
#
# 1. build.ps1 -ImageOnly で、Java の実行環境を同梱した app-image (target\dist\WorkflowKikanJava) を作る
# 2. それを payload.zip に圧縮する (開発機の設定 app\appsettings.json は入れない)
# 3. .NET Framework 4.8 のセットアップ (installer\setup) に埋め込んで WorkflowKikanJava_Setup_v<版>.exe にする
#
# できた EXE 1 つを配れば、導入先に Java が無くても入れられる。データベースは C# 版のセットアップが作る。
param([switch]$SkipImage)
$ErrorActionPreference = 'Stop'
$proj = Split-Path $PSScriptRoot -Parent
$name = 'WorkflowKikanJava'
$image = Join-Path $proj "target\dist\$name"
$work = Join-Path $proj 'target\setup'
$payload = Join-Path $work 'payload.zip'
$setupProj = Join-Path $PSScriptRoot 'setup\WorkflowKikanJava.Setup.csproj'
$outDir = Join-Path $proj 'package'

if (-not (Get-Command dotnet -ErrorAction SilentlyContinue)) { throw '.NET SDK が見つかりません。' }

Write-Host '[1/3] app-image (Java の実行環境を同梱) を作ります'
if (-not $SkipImage) {
    & pwsh -NoProfile -File (Join-Path $proj 'build.ps1') -ImageOnly
    if ($LASTEXITCODE -ne 0) { throw 'app-image の作成に失敗しました。' }
}
if (-not (Test-Path (Join-Path $image "$name.exe"))) { throw "app-image がありません : $image" }

Write-Host '[2/3] payload.zip に圧縮します'
if (Test-Path $work) { Remove-Item $work -Recurse -Force }
New-Item -ItemType Directory -Force $work | Out-Null
$stage = Join-Path $work 'stage'
Copy-Item $image $stage -Recurse
# 開発機の設定・作業フォルダは配らない
foreach ($f in 'appsettings.json', 'receipts', 'export', 'error.log') {
    $p = Join-Path $stage "app\$f"
    if (Test-Path $p) { Remove-Item $p -Recurse -Force }
}
Get-ChildItem $stage -Recurse -File | ForEach-Object { $_.IsReadOnly = $false }
Add-Type -AssemblyName System.IO.Compression.FileSystem
[System.IO.Compression.ZipFile]::CreateFromDirectory($stage, $payload, [System.IO.Compression.CompressionLevel]::Optimal, $false)
Write-Host ("      {0:N0} MB" -f ((Get-Item $payload).Length / 1MB))

Write-Host '[3/3] セットアップ EXE を組み立てます'
$build = Join-Path $work 'bin'
& dotnet build $setupProj -c Release -o $build --nologo -v q "-p:PayloadPath=$payload"
if ($LASTEXITCODE -ne 0) { throw 'セットアップのビルドに失敗しました。' }
$version = ([xml](Get-Content $setupProj -Raw)).Project.PropertyGroup.Version | Where-Object { $_ } | Select-Object -First 1
New-Item -ItemType Directory -Force $outDir | Out-Null
$exe = Join-Path $outDir "${name}_Setup_v$version.exe"
Copy-Item (Join-Path $build "${name}_Setup.exe") $exe -Force
Write-Host ("できました : {0} ({1:N0} MB)" -f $exe, ((Get-Item $exe).Length / 1MB))
