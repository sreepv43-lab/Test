# Installs the program with the finished installer, twice (the second time as an update would), and
# checks that it starts from where it was installed and keeps its settings.
param([string]$installer)
$ErrorActionPreference = "Stop"
$exe = "$env:LOCALAPPDATA\StreamHub\StreamHub.exe"
$data = "$env:LOCALAPPDATA\StreamHub Data"
foreach ($round in 1, 2) {
  $setup = Start-Process -FilePath $installer -ArgumentList "/quiet", "/norestart", "REINSTALLMODE=amus" -Wait -PassThru
  "Round ${round}: installer finished with $($setup.ExitCode)"
  if (-not (Test-Path $exe)) { throw "Not installed: $exe" }
  if ($round -eq 2 -and -not (Test-Path "$data\settings\settings.json")) { throw "The settings are gone after installing again" }
  Remove-Item "$data\streamhub.log" -ErrorAction SilentlyContinue
  Start-Process -FilePath $exe
  for ($i = 0; $i -lt 60 -and -not ((Test-Path "$data\streamhub.log") -and (Select-String -Path "$data\streamhub.log" -Pattern "started" -Quiet)); $i++) { Start-Sleep 1 }
  Start-Sleep 6
  Get-Content "$data\streamhub.log"
  if (-not (Select-String -Path "$data\streamhub.log" -Pattern "started" -Quiet)) { throw "The installed program didn't start" }
  Stop-Process -Name StreamHub
  Start-Sleep 2
}
Get-ChildItem "$env:APPDATA\Microsoft\Windows\Start Menu\Programs", ([Environment]::GetFolderPath("Desktop")) -Recurse -Filter "StreamHub*" | ForEach-Object FullName
