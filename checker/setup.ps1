<#
.SYNOPSIS
  One-time PC setup for the output checker: installs Android platform-tools (adb), checks GitHub CLI and
  connects your phone over USB or wireless debugging. Safe to run again.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\checker\setup.ps1
  powershell -ExecutionPolicy Bypass -File .\checker\setup.ps1 -Wireless
#>
[CmdletBinding()]
param([switch]$Wireless)

$ErrorActionPreference = 'Continue'
. (Join-Path $PSScriptRoot 'lib\Common.ps1')

Write-Host "`n=== Checker setup ===" -ForegroundColor Cyan

# 1. adb
$adb = Find-Adb
if (-not $adb) {
    Write-Status 'INFO' 'adb not found; installing Google.PlatformTools with winget...'
    if (-not (Get-Command winget -ErrorAction SilentlyContinue)) { Write-Status 'FAIL' 'winget is not available. Install "App Installer" from the Microsoft Store, then run this again.'; exit 1 }
    winget install --id Google.PlatformTools -e --accept-source-agreements --accept-package-agreements
    $adb = Find-Adb
}
if (-not $adb) { Write-Status 'FAIL' 'adb still not found. Close and reopen PowerShell, then run this script again.'; exit 1 }
Write-Status 'PASS' ("adb: {0}" -f $adb)
& $adb version | Select-Object -First 1 | ForEach-Object { Write-Host "      $_" }

# 2. GitHub CLI (used to download the APK CI built)
if (Get-Command gh -ErrorAction SilentlyContinue) {
    & gh auth status *> $null
    if ($LASTEXITCODE -eq 0) { Write-Status 'PASS' 'GitHub CLI is signed in' } else { Write-Status 'FAIL' 'GitHub CLI is not signed in: run  gh auth login' }
} else { Write-Status 'FAIL' 'GitHub CLI not found: winget install GitHub.cli' }

# 3. Phone
if ($Wireless) {
    Write-Host "`nOn the phone: Settings > Developer options > Wireless debugging > 'Pair device with pairing code'." -ForegroundColor Yellow
    $pairAt = Read-Host 'Type the IP address and port shown under the pairing code (for example 192.168.1.20:37123)'
    Write-Host 'adb will now ask for the 6-digit pairing code shown on the phone.' -ForegroundColor Yellow
    & $adb pair $pairAt
    $connectAt = Read-Host "Type the IP address and port shown on the main 'Wireless debugging' screen (for example 192.168.1.20:41234)"
    & $adb connect $connectAt
} else {
    Write-Host "`nConnect the phone with a USB cable, unlock it and tap 'Allow' on the USB debugging prompt." -ForegroundColor Yellow
}

for ($i = 0; $i -lt 12; $i++) {
    $lines = (& $adb devices) -split "`n" | Where-Object { $_ -match '\t(device|unauthorized|offline)$' }
    if ($lines -match '\tdevice$') { break }
    Start-Sleep -Seconds 5
}
$ready = @((& $adb devices) -split "`n" | Where-Object { $_ -match '\tdevice$' })
if ($ready.Count -ge 1) {
    $serial = ($ready[0] -split "`t")[0]
    $model = (& $adb -s $serial shell getprop ro.product.model).Trim()
    Write-Status 'PASS' ("phone connected: {0} ({1})" -f $model, $serial)
    Write-Host "`nSetup done. After each chat run:  powershell -ExecutionPolicy Bypass -File .\checker\check.ps1" -ForegroundColor Green
} else {
    Write-Status 'FAIL' 'No authorised phone found. Check the cable/Wi-Fi, unlock the phone and accept the debugging prompt, then run this again.'
    exit 1
}
