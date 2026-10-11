# デスクトップのショートカットから起動して、ログイン → メイン画面まで操作し、画面を撮る (Windows PowerShell 5.1 で実行)。
#   powershell -NoProfile -File tools\shortcut-check.ps1 -OutDir <撮影先> -LoginId admin -Password ...
param([string]$OutDir, [string]$LoginId = 'admin', [string]$Password)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
Add-Type -AssemblyName System.Windows.Forms
Add-Type @"
using System;
using System.Runtime.InteropServices;
public static class W {
  [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr h, IntPtr dc, uint f);
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int c);
  [StructLayout(LayoutKind.Sequential)] public struct RECT { public int L, T, R, B; }
}
"@
New-Item -ItemType Directory -Force $OutDir | Out-Null

function Shot($h, $name) {
  $r = New-Object W+RECT; [W]::GetWindowRect($h, [ref]$r) | Out-Null
  $w = $r.R - $r.L; $hh = $r.B - $r.T
  $bmp = New-Object System.Drawing.Bitmap $w, $hh
  $g = [System.Drawing.Graphics]::FromImage($bmp); $dc = $g.GetHdc()
  [W]::PrintWindow($h, $dc, 2) | Out-Null
  $g.ReleaseHdc($dc); $g.Dispose()
  $p = Join-Path $OutDir $name; $bmp.Save($p, [System.Drawing.Imaging.ImageFormat]::Png); $bmp.Dispose()
  Write-Output "撮影: $p ($w x $hh)"
}
function WaitWindow($pattern, $sec) {
  $end = (Get-Date).AddSeconds($sec)
  while ((Get-Date) -lt $end) {
    $p = Get-Process WorkflowKikanJava -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 -and $_.MainWindowTitle -like $pattern } | Select-Object -First 1
    if ($p) { return $p }
    Start-Sleep -Milliseconds 500
  }
  return $null
}

Get-Process WorkflowKikanJava -ErrorAction SilentlyContinue | Stop-Process -Force
$lnk = Join-Path ([Environment]::GetFolderPath('Desktop')) 'ワークフロー型基幹システム (Java版).lnk'
Write-Output "ショートカット: $lnk (存在: $(Test-Path $lnk))"
$t0 = Get-Date
Start-Process $lnk

$login = WaitWindow 'ログイン*' 90
if (-not $login) { Write-Output "NG: ログイン画面が出ない"; exit 1 }
Write-Output ("ログイン画面: {0} ({1:N1} 秒)" -f $login.MainWindowTitle, ((Get-Date) - $t0).TotalSeconds)
Start-Sleep -Seconds 2
Shot $login.MainWindowHandle '01_ログイン画面.png'

[W]::SetForegroundWindow($login.MainWindowHandle) | Out-Null
Start-Sleep -Milliseconds 700
# 会社が複数あるときは会社の欄から始まる → Tab でログインID へ
[System.Windows.Forms.SendKeys]::SendWait('{TAB}')
Start-Sleep -Milliseconds 300
[System.Windows.Forms.SendKeys]::SendWait($LoginId)
[System.Windows.Forms.SendKeys]::SendWait('{TAB}')
$escaped = ($Password -replace '([+^%~(){}\[\]])', '{$1}')
[System.Windows.Forms.SendKeys]::SendWait($escaped)
Start-Sleep -Milliseconds 300
Shot $login.MainWindowHandle '02_ログイン入力.png'
[System.Windows.Forms.SendKeys]::SendWait('{ENTER}')

$main = WaitWindow 'ワークフロー型基幹システム - *' 90
if (-not $main) {
  $still = WaitWindow 'ログイン*' 1
  if ($still) { Shot $still.MainWindowHandle '03_ログイン失敗.png' }
  Write-Output "NG: メイン画面が出ない"; exit 1
}
Write-Output "メイン画面: $($main.MainWindowTitle)"
Start-Sleep -Seconds 4
Shot $main.MainWindowHandle '03_メイン画面.png'
Write-Output "OK"
