# Starts the built program, plays a short film with it, and leaves screenshots in desktop/build/check.
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot
$exe = "$root\build\installer\image\StreamHub\StreamHub.exe"
$film = "$root\src\test\resources\testfilm.mkv"
$out = "$root\build\check"
$data = "$out\data"
New-Item -ItemType Directory -Force $data | Out-Null
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
Add-Type -Namespace Native -Name Gdi -MemberDefinition '
[DllImport("gdi32.dll")] public static extern bool BitBlt(IntPtr to, int x, int y, int w, int h, IntPtr from, int fx, int fy, int op);
[DllImport("user32.dll")] public static extern IntPtr GetDC(IntPtr window);
[DllImport("user32.dll")] public static extern int ReleaseDC(IntPtr window, IntPtr dc);'

trap {
  Get-Content "$data\streamhub.log" -ErrorAction SilentlyContinue
  break
}

function Shot($name) {
  $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
  $image = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  $g = [System.Drawing.Graphics]::FromImage($image)
  $to = $g.GetHdc()
  $screen = [Native.Gdi]::GetDC([IntPtr]::Zero)
  # SRCCOPY + CAPTUREBLT: with see-through windows (the player's controls).
  [Native.Gdi]::BitBlt($to, 0, 0, $b.Width, $b.Height, $screen, 0, 0, 0x40CC0020) | Out-Null
  [Native.Gdi]::ReleaseDC([IntPtr]::Zero, $screen) | Out-Null
  $g.ReleaseHdc($to)
  $image.Save("$out\$name.png")
}

function WaitForLog($text, $seconds) {
  for ($i = 0; $i -lt $seconds; $i++) {
    if ((Test-Path "$data\streamhub.log") -and (Select-String -Path "$data\streamhub.log" -Pattern $text -Quiet)) { return }
    Start-Sleep 1
  }
  Shot "failed"
  throw "Not seen in the log: $text"
}

Start-Process -FilePath $exe -ArgumentList "--data=`"$data`""
WaitForLog "StreamHub .* started" 60
Start-Sleep 15
Shot "1-home"

# A second start hands the film to the window that is already open.
Start-Process -FilePath $exe -ArgumentList "--data=`"$data`"", "`"$film`""
WaitForLog "Playing testfilm: 640" 60
Start-Sleep 4
Shot "2-playing"
[System.Windows.Forms.SendKeys]::SendWait("c")
Start-Sleep 2
Shot "3-languages"
[System.Windows.Forms.SendKeys]::SendWait("{ESC}")
Start-Sleep 1
Shot "4-controls"
[System.Windows.Forms.SendKeys]::SendWait("{ESC}")
Start-Sleep 1
[System.Windows.Forms.SendKeys]::SendWait("{ESC}")
Start-Sleep 4
Shot "5-back"

# Temporary: which setting makes the controls visible?
$variants = @{ soft = "-Dskiko.renderApi=SOFTWARE"; noj2d = "-Dsun.java2d.d3d=false -Dsun.java2d.noddraw=true"; noflip = "-Dstreamhub.mpv=d3d11-flip=no" }
foreach ($name in $variants.Keys) {
  Get-Content "$data\streamhub.log"
  Stop-Process -Name StreamHub
  Start-Sleep 2
  Remove-Item -Recurse -Force $data; New-Item -ItemType Directory -Force $data | Out-Null
  $env:JAVA_TOOL_OPTIONS = $variants[$name]
  Start-Process -FilePath $exe -ArgumentList "--data=`"$data`"", "`"$film`""
  WaitForLog "Playing testfilm: 640" 60
  Start-Sleep 3
  [System.Windows.Forms.SendKeys]::SendWait("c")
  Start-Sleep 4
  Shot "v-$name"
}

$log = Get-Content "$data\streamhub.log"
$log
if (-not (Get-Process StreamHub -ErrorAction SilentlyContinue)) { throw "StreamHub closed by itself" }
if ($log -match "warm-up failed|UnsatisfiedLinkError|Exception") { throw "Errors in the log" }
Stop-Process -Name StreamHub
throw "Diagnosing: nothing to publish yet"
