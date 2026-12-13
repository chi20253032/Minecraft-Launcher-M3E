# Builds "M3E Launcher-<version>-setup.exe": the bootstrapper (SetupStub.cs) with the app zip appended.
# Usage: build-setup.ps1 -AppZip <app folder zip> -Out <setup exe>
param([Parameter(Mandatory)] [string] $AppZip, [Parameter(Mandatory)] [string] $Out)
$ErrorActionPreference = 'Stop'
$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
$stub = Join-Path $env:RUNNER_TEMP 'SetupStub.exe'
$fw = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319'
& $csc /nologo /optimize /target:winexe /codepage:65001 "/out:$stub" `
    "/r:$fw\System.IO.Compression.dll" "/r:$fw\System.IO.Compression.FileSystem.dll" `
    /r:System.Windows.Forms.dll /r:System.Drawing.dll (Join-Path $PSScriptRoot 'SetupStub.cs')
if ($LASTEXITCODE -ne 0) { throw "csc failed" }
$payload = [IO.File]::ReadAllBytes((Resolve-Path $AppZip))
$o = [IO.File]::Create($Out)
try {
    $s = [IO.File]::ReadAllBytes($stub); $o.Write($s, 0, $s.Length)
    $o.Write($payload, 0, $payload.Length)
    $len = [BitConverter]::GetBytes([long]$payload.Length); $o.Write($len, 0, 8)
    $m = [Text.Encoding]::ASCII.GetBytes('M3ESETUP'); $o.Write($m, 0, 8)
} finally { $o.Close() }
Write-Host "Built $Out ($((Get-Item $Out).Length) bytes)"
