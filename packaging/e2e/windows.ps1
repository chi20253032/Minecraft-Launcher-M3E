# End-to-end test on Windows: old MSI -> setup (migration) -> update in place -> failed update -> uninstall.
# Usage: windows.ps1 -Msi <msi> -Setup <setup exe> -Zip <app zip of version B> -VersionA <a> -VersionB <b>
param([string] $Msi, [string] $Setup, [string] $Zip, [string] $VersionA, [string] $VersionB)
$ErrorActionPreference = 'Stop'
$T = Join-Path $env:RUNNER_TEMP 'e2e'; New-Item -ItemType Directory -Force $T | Out-Null
$key = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\M3ELauncher'
$desktop = Join-Path ([Environment]::GetFolderPath('Desktop')) 'M3E Launcher.lnk'
$start = Join-Path ([Environment]::GetFolderPath('Programs')) 'M3E Launcher.lnk'
# A folder with other files in it, a space and a non-ASCII letter. (The runner's code page has no Japanese:
# Windows itself would turn those letters into ? before the launcher sees them.)
$parent = Join-Path $T 'Jeux été folder'; New-Item -ItemType Directory -Force $parent | Out-Null
Set-Content (Join-Path $parent 'other.txt') 'mine'
$dir = Join-Path $parent 'M3E Launcher'; $exe = Join-Path $dir 'M3E Launcher.exe'

function Check($ok, $what) { if (-not $ok) { throw "FAIL: $what" }; Write-Host "ok $what" }
function Until([scriptblock] $cond, $what) {
  for ($i = 0; $i -lt 90; $i++) { if (& $cond) { Write-Host "ok $what"; return }; Start-Sleep 1 }
  throw "FAIL (timeout): $what"
}
function Run($file, $argList) {
  $p = Start-Process -FilePath $file -ArgumentList $argList -PassThru -Wait
  if ($p.ExitCode -ne 0) { Get-Content (Join-Path $env:TEMP 'm3e-launcher-setup.log') -ErrorAction SilentlyContinue | Write-Host; throw "FAIL: $file $argList exited with $($p.ExitCode)" }
}
function Info { $f = Join-Path $T 'v.txt'; Remove-Item $f -ErrorAction SilentlyContinue; Run $exe "`"--version-file=$f`""; Get-Content $f -Encoding UTF8 }
function MsiEntries {
  @(Get-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*', 'HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*' -ErrorAction SilentlyContinue |
    Where-Object { $_.PSObject.Properties['WindowsInstaller'] -and $_.DisplayName -eq 'M3E Launcher' })
}
function Helpers { @(Get-CimInstance Win32_Process -Filter "Name='powershell.exe'" | Where-Object { $_.CommandLine -like '*m3e-*' }).Count }

Run 'msiexec.exe' "/i `"$Msi`" /qn /norestart"
Check ((MsiEntries).Count -eq 1) 'old MSI installed'

Run $Setup "--silent `"--dir=$parent`""
Check (Test-Path -LiteralPath $exe) 'setup used its own subfolder'
Until { (MsiEntries).Count -eq 0 -and (Helpers) -eq 0 } 'old MSI removed'
Check (Test-Path -LiteralPath $exe) 'new copy survived the MSI removal'
Check ((Test-Path -LiteralPath $desktop) -and (Test-Path -LiteralPath $start)) 'shortcuts exist after the MSI removal'
$target = (New-Object -ComObject WScript.Shell).CreateShortcut($desktop).TargetPath
Check ($target -eq $exe) "shortcut points to the new copy ($target)"
$i = Info
Check ($i[0] -eq $VersionA -and $i[1] -eq 'NEW') "version $($i[0]), format $($i[1])"

# An update that cannot replace a file must leave the old version working
$lib = (Get-ChildItem -LiteralPath (Join-Path $dir 'app') -Filter '*.cfg')[0].FullName
$lock = [IO.File]::Open($lib, 'Open', 'Read', 'Read')
Run $exe "`"--apply-update=$Zip`" --silent"
Until { (Helpers) -eq 0 -and -not (Test-Path -LiteralPath (Join-Path $dir '.update')) } 'blocked update gave up'
$lock.Close()
Check ((Info)[0] -eq $VersionA) 'old version still starts after a failed update'
Check (-not (Test-Path -LiteralPath (Join-Path $dir 'app\e2e-added.txt'))) 'half-applied files were taken back'

Run $exe "`"--apply-update=$Zip`" --silent"
Until { (Helpers) -eq 0 -and (Test-Path -LiteralPath (Join-Path $dir 'app\e2e-added.txt')) } 'update applied'
Check ((Info)[0] -eq $VersionB) 'new version starts'

# A normal start corrects the version shown in "Installed apps"
$p = Start-Process -FilePath $exe -PassThru
Until { (Get-ItemProperty $key).DisplayVersion -eq $VersionB } 'Installed apps shows the new version'
Start-Sleep 5
Check (-not $p.HasExited) 'the launcher window stays open'
Get-Process 'M3E Launcher' -ErrorAction SilentlyContinue | Where-Object { $_.Path -eq $exe } | Stop-Process -Force
Start-Sleep 2

Set-Content -LiteralPath (Join-Path $dir 'my-file.txt') 'mine'
Run $exe '--uninstall --silent'
Until { (Helpers) -eq 0 -and -not (Test-Path -LiteralPath $exe) } 'uninstalled'
Check (-not (Test-Path -LiteralPath (Join-Path $dir 'runtime'))) 'app files removed'
Check ((Test-Path -LiteralPath (Join-Path $dir 'my-file.txt')) -and (Test-Path -LiteralPath (Join-Path $parent 'other.txt'))) 'user files kept'
Check (-not (Test-Path $key) -and -not (Test-Path -LiteralPath $desktop)) 'registry entry and shortcut removed'
Write-Host 'all passed'
