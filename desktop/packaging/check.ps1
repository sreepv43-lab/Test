# Starts the built program, plays a short film with it, and leaves screenshots in desktop/build/check.
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot
$exe = "$root\build\installer\image\StreamHub\StreamHub.exe"
$film = "$root\src\test\resources\testfilm.mkv"
$out = "$root\build\check"
$data = "$out\data"
New-Item -ItemType Directory -Force $data | Out-Null
Add-Type -AssemblyName System.Windows.Forms, System.Drawing

function Shot($name) {
  $b = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
  $image = New-Object System.Drawing.Bitmap $b.Width, $b.Height
  $g = [System.Drawing.Graphics]::FromImage($image)
  $op = [System.Drawing.CopyPixelOperation]::SourceCopy -bor [System.Drawing.CopyPixelOperation]::CaptureBlt
  $g.CopyFromScreen(0, 0, 0, 0, $image.Size, $op)
  $image.Save("$out\$name.png")
}

function WaitForLog($text, $seconds) {
  for ($i = 0; $i -lt $seconds; $i++) {
    if ((Test-Path "$data\streamhub.log") -and (Select-String -Path "$data\streamhub.log" -Pattern $text -Quiet)) { return }
    Start-Sleep 1
  }
  Shot "failed"
  Get-Content "$data\streamhub.log" -ErrorAction SilentlyContinue
  throw "Not seen in the log: $text"
}

Start-Process -FilePath $exe -ArgumentList "--data=`"$data`""
WaitForLog "StreamHub .* started" 60
Start-Sleep 15
Shot "1-home"

# A second start hands the film to the window that is already open.
Start-Process -FilePath $exe -ArgumentList "--data=`"$data`"", "`"$film`""
WaitForLog "Playing testfilm: 640" 60
Start-Sleep 1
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

$log = Get-Content "$data\streamhub.log"
$log
if (-not (Get-Process StreamHub -ErrorAction SilentlyContinue)) { throw "StreamHub closed by itself" }
if ($log -match "warm-up failed|UnsatisfiedLinkError|Exception") { throw "Errors in the log" }
Stop-Process -Name StreamHub
