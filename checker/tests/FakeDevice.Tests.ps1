# Tests the checker end to end against a fake adb (Linux/macOS only; used by CI).
# Run: pwsh -File checker/tests/FakeDevice.Tests.ps1
$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$check = Join-Path $here '..\check.ps1'
$out = Join-Path ([IO.Path]::GetTempPath()) ("checker-test-" + [guid]::NewGuid())
New-Item -ItemType Directory -Path $out | Out-Null
$fakeAdb = Join-Path $here 'fake-adb'
# Files uploaded from Windows lose the executable bit, so set it here (Linux/macOS only).
if ($IsLinux -or $IsMacOS) { & chmod +x (Join-Path $fakeAdb 'adb') }
$env:PATH = $fakeAdb + [IO.Path]::PathSeparator + $env:PATH
$baselines = Join-Path $here '..\baselines'
$backup = $null
if (Test-Path $baselines) { $backup = "$baselines.bak-test"; Move-Item $baselines $backup }
$failures = @()
function Assert([bool]$cond, [string]$msg) { if (-not $cond) { $script:failures += $msg; Write-Host "ASSERT FAILED: $msg" -ForegroundColor Red } else { Write-Host "ok: $msg" -ForegroundColor Green } }
function Run-Check([string]$sub) {
    $dir = Join-Path $out $sub; New-Item -ItemType Directory -Path $dir | Out-Null
    & pwsh -NoProfile -File $check -SkipInstall -NoOpen -OutDir $dir | Out-Host
    $code = $LASTEXITCODE
    $file = Get-ChildItem $dir -Filter '*-response-*.txt' | Select-Object -First 1
    return [pscustomobject]@{ Code = $code; Text = (Get-Content -Raw -Encoding UTF8 $file.FullName); Dir = $dir }
}
try {
    # 1) healthy phone
    $env:FAKE_FAIL = ''; $env:FAKE_PSS_KB = '102400'; $env:FAKE_CRASH = ''; $env:FAKE_KEY_IN_LOG = ''
    $r1 = Run-Check 'run1'
    Assert ($r1.Code -eq 0) 'healthy run exits 0'
    Assert ($r1.Text -match 'RESULT: ALL GOOD') 'healthy run says ALL GOOD'
    Assert ($r1.Text -match '\[PASS\] M01\.app\.tabs') 'tabs claim passes'
    Assert ($r1.Text -match 'coldStartMs = 612') 'cold start parsed'
    Assert ($r1.Text -match 'pssIdleMb = 100') 'PSS parsed'
    Assert ($r1.Text -match 'StrictMode violation') 'StrictMode warning reported'
    Assert ($r1.Text -match 'device: SM-S931B, Android 16 \(API 36\)') 'device info'

    # 2) a test that used to pass now fails, memory grows 60%, a crash file and a leaked key
    $env:FAKE_FAIL = 'survivesRotationAndKeepsTab'; $env:FAKE_PSS_KB = '163840'; $env:FAKE_CRASH = '1'; $env:FAKE_KEY_IN_LOG = '1'
    $r2 = Run-Check 'run2'
    Assert ($r2.Code -eq 1) 'failing run exits 1'
    Assert ($r2.Text -match '\[REGRESSION\] M01\.app\.rotation') 'rotation marked as REGRESSION'
    Assert ($r2.Text -match 'AssertionError: node screen_queue not displayed') 'failure stack included'
    Assert ($r2.Text -match 'pssIdleMb = 160.*REGRESSED') 'memory regression flagged'
    Assert ($r2.Text -match '\[REGRESSION\] M01\.logging\.pulled') 'API key in logs is a failure'
    Assert ($r2.Text -match '\[REGRESSION\] M01\.app\.no-crashes') 'crash file is a failure (was PASS, so REGRESSION)'
    Assert ($r2.Text -match 'crash-20261220') 'crash contents included'
    Assert ($r2.Text -notmatch 'supersecret') 'secrets redacted in response'
    Assert ($r2.Text -notmatch 'AIzaSyLEAKED') 'API key never copied into response'
    Assert ($r2.Text -match 'RESULT: NEEDS FIXES') 'says NEEDS FIXES'
} finally {
    $gen = Join-Path $here '..\baselines'
    if (Test-Path $gen) { Remove-Item -Recurse -Force $gen }
    if ($backup) { Move-Item $backup $baselines }
    Remove-Item -Recurse -Force $out
}
if ($failures.Count -gt 0) { Write-Host "$($failures.Count) assertion(s) failed" -ForegroundColor Red; exit 1 }
Write-Host 'All checker tests passed' -ForegroundColor Green
