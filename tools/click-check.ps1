# 起動中のメイン画面で、左メニューをマウスで押して画面が切り替わるか、閉じるとアプリが終わるかを確かめる (Windows PowerShell 5.1)。
param([string]$OutDir)
Add-Type -AssemblyName System.Drawing
Add-Type @"
using System;
using System.Runtime.InteropServices;
public static class M {
  [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr h, IntPtr dc, uint f);
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint f, uint x, uint y, uint d, IntPtr e);
  [DllImport("user32.dll")] public static extern IntPtr SendMessage(IntPtr h, uint m, IntPtr w, IntPtr l);
  [StructLayout(LayoutKind.Sequential)] public struct RECT { public int L, T, R, B; }
}
"@
$p = Get-Process WorkflowKikanJava | Where-Object { $_.MainWindowHandle -ne 0 } | Select-Object -First 1
$h = $p.MainWindowHandle
function Shot($name) {
  $r = New-Object M+RECT; [M]::GetWindowRect($h, [ref]$r) | Out-Null
  $bmp = New-Object System.Drawing.Bitmap ($r.R - $r.L), ($r.B - $r.T)
  $g = [System.Drawing.Graphics]::FromImage($bmp); $dc = $g.GetHdc(); [M]::PrintWindow($h, $dc, 2) | Out-Null; $g.ReleaseHdc($dc); $g.Dispose()
  $bmp.Save((Join-Path $OutDir $name), [System.Drawing.Imaging.ImageFormat]::Png); $bmp.Dispose()
}
function Click($x, $y) {
  $r = New-Object M+RECT; [M]::GetWindowRect($h, [ref]$r) | Out-Null
  [M]::SetForegroundWindow($h) | Out-Null; Start-Sleep -Milliseconds 300
  [M]::SetCursorPos($r.L + $x, $r.T + $y) | Out-Null; Start-Sleep -Milliseconds 200
  [M]::mouse_event(2, 0, 0, 0, [IntPtr]::Zero); [M]::mouse_event(4, 0, 0, 0, [IntPtr]::Zero)
}
# 撮影画像の座標 (窓の左上から) で押す
Click 108 339; Start-Sleep -Seconds 3; Shot '04_経費申請一覧.png'
Click 94 371;  Start-Sleep -Seconds 3; Shot '05_承認待ち.png'
Click 102 181; Start-Sleep -Seconds 3; Shot '06_ダッシュボード.png'
# 閉じる (WM_CLOSE) → アプリが終わるか
[M]::SendMessage($h, 0x0010, [IntPtr]::Zero, [IntPtr]::Zero) | Out-Null
Start-Sleep -Seconds 4
$alive = Get-Process -Id $p.Id -ErrorAction SilentlyContinue
Write-Output ("閉じた後のプロセス: {0}" -f $(if ($alive) { '残っている' } else { '終了した' }))
