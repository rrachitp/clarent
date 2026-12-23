<#
.SYNOPSIS
  Output checker: installs the latest CI build on your phone, verifies the last chat's claims, regression-tests
  every earlier milestone and writes a response .txt for the next chat. See docs/TESTING.md.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\checker\check.ps1
#>
[CmdletBinding()]
param(
    [string]$Milestone = '',      # newest milestone to verify (default: newest manifest)
    [switch]$NoRegression,        # run only -Milestone
    [switch]$SkipInstall,         # use the app already installed
    [string]$ApkDir = '',         # folder with app-debug.apk + app-debug-androidTest.apk instead of CI
    [switch]$WithCloud,           # also use Gemini with the key saved in the app: one line (M07) and the evaluation set (M08)
    [switch]$Quick,               # skip long tests
    [switch]$CleanInstall,        # uninstall first (wipes app data)
    [string]$Serial = '',         # adb device serial if several are connected
    [string]$OutDir = '',         # where to save the response (default: Downloads)
    [switch]$DryRun,              # no phone/GitHub: exercise the report pipeline only (used by CI)
    [switch]$NoOpen,              # don't open Explorer at the end
    [switch]$NoPrompt             # never wait for input (CI, scripts); one-time phone steps are then skipped
)

$ErrorActionPreference = 'Stop'
$checkerVersion = '1.11.7'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
. (Join-Path $PSScriptRoot 'lib\Common.ps1')

$brand = Read-Properties (Join-Path $repoRoot 'brand.properties')
$appName = $brand['appName']
$ctx = New-CheckContext -RepoRoot $repoRoot -Brand $brand -Serial $Serial -DryRun:$DryRun
$ctx | Add-Member -NotePropertyName Quick -NotePropertyValue ([bool]$Quick)
$ctx | Add-Member -NotePropertyName WithCloud -NotePropertyValue ([bool]$WithCloud)
$ctx | Add-Member -NotePropertyName Commit -NotePropertyValue ''
$ctx | Add-Member -NotePropertyName CiRun -NotePropertyValue $null
# One-time steps on the phone (M03: picking the Mihon folder) ask in the console only when someone can answer.
$canAsk = -not $NoPrompt -and -not $DryRun -and [Environment]::UserInteractive -and -not [Console]::IsInputRedirected
$ctx | Add-Member -NotePropertyName Interactive -NotePropertyValue ([bool]$canAsk)

if (-not $OutDir) {
    $OutDir = Join-Path $env:USERPROFILE 'Downloads'
    if (-not $env:USERPROFILE -or -not (Test-Path $OutDir)) { $OutDir = [IO.Path]::GetTempPath() }
}
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

Write-Host ("`n=== {0} output checker {1} ===" -f $appName, $checkerVersion) -ForegroundColor Cyan

# ---------- manifests ----------
$manifestDir = Join-Path $PSScriptRoot 'manifests'
$manifests = @()
foreach ($f in (Get-ChildItem -Path $manifestDir -Filter 'M*.json' | Sort-Object Name)) {
    $m = Get-Content -Raw -Encoding UTF8 -Path $f.FullName | ConvertFrom-Json
    $manifests += $m
}
if ($manifests.Count -eq 0) { throw 'No manifests found in checker\manifests.' }
if (-not $Milestone) { $Milestone = $manifests[-1].milestone }
$target = $manifests | Where-Object { $_.milestone -eq $Milestone }
if (-not $target) { throw "No manifest for milestone $Milestone." }
if ($NoRegression) { $toRun = @($target) } else { $toRun = @($manifests | Where-Object { $_.milestone -le $Milestone }) }
$mode = "verify $Milestone"
if (-not $NoRegression -and $toRun.Count -gt 1) { $mode += " + regression " + (($toRun | Where-Object { $_.milestone -ne $Milestone } | ForEach-Object { $_.milestone }) -join ', ') }
Write-Status 'INFO' $mode

# ---------- preflight ----------
function Invoke-Preflight {
    $ErrorActionPreference = 'Continue'
    if ($ctx.DryRun) { $ctx.Info['device'] = 'dry run'; return $true }
    $ctx.Adb = Find-Adb
    if (-not $ctx.Adb) { Add-EnvProblem $ctx 'adb not found. Run: powershell -ExecutionPolicy Bypass -File .\checker\setup.ps1'; return $false }
    $devices = (& $ctx.Adb devices) -split "`n" | Where-Object { $_ -match '\tdevice$' }
    $unauth = (& $ctx.Adb devices) -split "`n" | Where-Object { $_ -match '\tunauthorized$' }
    if ($unauth) { Add-EnvProblem $ctx 'Phone shows "unauthorized": unlock it and accept the USB debugging prompt.' }
    if (-not $ctx.Serial) {
        if (@($devices).Count -eq 0) { Add-EnvProblem $ctx 'No phone connected (adb devices is empty).'; return $false }
        if (@($devices).Count -gt 1) { Add-EnvProblem $ctx 'Several devices connected; pass -Serial <id>.'; return $false }
        $ctx.Serial = (@($devices)[0] -split "`t")[0]
    }
    $model = (Invoke-AdbShell $ctx 'getprop ro.product.model').Output.Trim()
    $release = (Invoke-AdbShell $ctx 'getprop ro.build.version.release').Output.Trim()
    $sdk = [int]((Invoke-AdbShell $ctx 'getprop ro.build.version.sdk').Output.Trim())
    $ctx.Info['device'] = "$model, Android $release (API $sdk)"
    if ($sdk -lt 31) { Add-EnvProblem $ctx "Android 12+ needed, phone has API $sdk."; return $false }
    $battery = (Invoke-AdbShell $ctx 'dumpsys battery').Output
    if ($battery -match 'level: (\d+)') { $ctx.Info['battery'] = "$($Matches[1])%"; if ([int]$Matches[1] -lt 30) { Add-EnvProblem $ctx "Battery is $($Matches[1])% (30%+ recommended)." } }
    if ($battery -match 'temperature: (\d+)') { Add-Number $ctx 'batteryTempC' ([double]$Matches[1] / 10) 'C' }
    [void](Invoke-AdbShell $ctx 'input keyevent KEYCODE_WAKEUP')
    for ($i = 0; $i -lt 12; $i++) {
        $win = (Invoke-AdbShell $ctx 'dumpsys window').Output
        if ($win -notmatch 'isKeyguardShowing=true|mShowingLockscreen=true|mDreamingLockscreen=true') { break }
        if ($i -eq 0) { Write-Status 'WARN' 'Unlock the phone screen (waiting up to 60 s)...' }
        Start-Sleep -Seconds 5
    }
    if ($win -match 'isKeyguardShowing=true|mShowingLockscreen=true') { Add-EnvProblem $ctx 'Phone stayed locked; UI tests may fail.' }
    return $true
}

# ---------- install ----------
function Get-CiApks {
    $ErrorActionPreference = 'Continue'   # gh writes progress to stderr (see Invoke-Adb)
    $owner = $brand['githubOwner']; $repo = $brand['repoName']
    $gh = Get-Command gh -ErrorAction SilentlyContinue
    if (-not $gh) { Add-EnvProblem $ctx 'GitHub CLI (gh) not found.'; return $null }
    $json = & gh run list -R "$owner/$repo" --workflow ci.yml --branch main --limit 1 --json databaseId,headSha,conclusion,status,url 2>&1
    if ($LASTEXITCODE -ne 0) { Add-EnvProblem $ctx ("gh run list failed: " + ($json -join ' ')); return $null }
    $runs = $json | ConvertFrom-Json
    if (@($runs).Count -eq 0) { Add-EnvProblem $ctx 'No CI runs found on main yet.'; return $null }
    $run = @($runs)[0]
    $ctx.CiRun = $run
    $ctx.Commit = $run.headSha
    $ctx.Info['ciRun'] = "$($run.databaseId) ($($run.status)/$($run.conclusion)) $($run.url)"
    if ($run.conclusion -ne 'success') {
        $log = @(& gh run view $run.databaseId -R "$owner/$repo" --log-failed 2>&1 | ForEach-Object { "$_" })
        Write-Utf8File (Join-Path $ctx.EvidenceDir 'ci-failed-log.txt') (Protect-Text ($log -join "`n"))
        $ctx | Add-Member -NotePropertyName CiFailedLog -NotePropertyValue @(Select-CiErrorLines -Lines $log | ForEach-Object { Protect-Text $_ }) -Force
        $ok = (& gh run list -R "$owner/$repo" --workflow ci.yml --branch main --status success --limit 1 --json databaseId,headSha | ConvertFrom-Json)
        if (@($ok).Count -eq 0) {
            Add-EnvProblem $ctx "Latest CI run on main is '$($run.conclusion)' and no green CI run exists yet, so nothing was installed."
            return $null
        }
        Add-EnvProblem $ctx "Latest CI run on main is '$($run.conclusion)'; using the last successful build for the phone tests."
        $runId = @($ok)[0].databaseId; $ctx.Commit = @($ok)[0].headSha
    } else { $runId = $run.databaseId }
    $dir = Join-Path $ctx.EvidenceDir 'apks'
    & gh run download $runId -R "$owner/$repo" -n debug-apks -D $dir 2>&1 | Out-Null
    if ($LASTEXITCODE -ne 0) { Add-EnvProblem $ctx 'Could not download the debug-apks artifact.'; return $null }
    return $dir
}

function Install-App {
    if ($ctx.DryRun) { return $true }
    if ($SkipInstall) { Write-Status 'INFO' 'Skipping install (-SkipInstall).'; return $true }
    $dir = $ApkDir
    if (-not $dir) { $dir = Get-CiApks }
    if (-not $dir) { return $false }
    $app = Get-ChildItem -Path $dir -Recurse -Filter '*debug.apk' | Where-Object { $_.Name -notmatch 'androidTest' } | Select-Object -First 1
    $test = Get-ChildItem -Path $dir -Recurse -Filter '*androidTest.apk' | Select-Object -First 1
    if (-not $app -or -not $test) { Add-EnvProblem $ctx "APKs not found in $dir"; return $false }
    if ($CleanInstall) {
        [void](Invoke-Adb $ctx 'uninstall' $ctx.Package)
        [void](Invoke-Adb $ctx 'uninstall' $ctx.TestPackage)
    }
    $r1 = Invoke-Adb $ctx 'install' '-r' '-t' $app.FullName
    $r2 = Invoke-Adb $ctx 'install' '-r' '-t' $test.FullName
    # The test package only runs the device tests and holds no user data, so an old signature on it (left by an
    # earlier build or by -CleanInstall in checker 1.0.0) is fixed here by reinstalling it (M02.fix.test-apk-signature).
    if ($r2.Output -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE') {
        Add-Warning $ctx ("test package {0} had an old signature; it was uninstalled and installed again" -f $ctx.TestPackage)
        [void](Invoke-Adb $ctx 'uninstall' $ctx.TestPackage)
        $r2 = Invoke-Adb $ctx 'install' '-r' '-t' $test.FullName
    }
    if ($r1.ExitCode -ne 0 -or $r1.Output -notmatch 'Success') {
        if ($r1.Output -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE') { Add-EnvProblem $ctx 'Installed app has a different signature; rerun with -CleanInstall (wipes app data).' }
        Add-Result $ctx 'CORE.install' 'FAIL' 'app install failed' @($r1.Output); return $false
    }
    if ($r2.ExitCode -ne 0 -or $r2.Output -notmatch 'Success') { Add-Result $ctx 'CORE.install' 'FAIL' 'test APK install failed' @($r2.Output); return $false }
    $ver = (Invoke-AdbShell $ctx ("dumpsys package {0}" -f $ctx.Package)).Output
    if ($ver -match 'versionName=(\S+)') { $ctx.Info['appVersion'] = $Matches[1] }
    Add-Result $ctx 'CORE.install' 'PASS' ("installed {0}" -f $app.Name)
    return $true
}

# ---------- run ----------
$ready = Invoke-Preflight
if ($ready) {
    if (-not $ctx.DryRun) { [void](Invoke-Adb $ctx 'logcat' '-c') }
    $installed = Install-App
} else { $installed = $false }

# Questions a milestone has for the user come first, before the long tests (M08: the model download).
if ($installed -and -not $ctx.DryRun) {
    foreach ($m in $toRun) {
        $script = Join-Path $PSScriptRoot ("milestones\{0}.ps1" -f $m.milestone)
        if (-not (Test-Path $script)) { continue }
        . $script
        $prepare = "Invoke-Prepare{0}" -f $m.milestone
        if (Get-Command $prepare -ErrorAction SilentlyContinue) { & $prepare -Ctx $ctx }
    }
}

foreach ($m in $toRun) {
    $script = Join-Path $PSScriptRoot ("milestones\{0}.ps1" -f $m.milestone)
    Write-Host ("`n--- {0} ---" -f $m.milestone) -ForegroundColor Cyan
    if (-not (Test-Path $script)) { Add-Result $ctx ("{0}.script" -f $m.milestone) 'FAIL' "missing $script"; continue }
    . $script
    $fn = "Invoke-Milestone{0}" -f $m.milestone
    try { & $fn -Ctx $ctx -Manifest $m -DeviceReady ($installed -or $ctx.DryRun) }
    catch { Add-Result $ctx ("{0}.script" -f $m.milestone) 'FAIL' ("checker script error: " + $_.Exception.Message) @($_.ScriptStackTrace) }
}

# ---------- collect ----------
if ($installed -and -not $ctx.DryRun) {
    $lc = (Invoke-Adb $ctx 'logcat' '-d' '-t' '4000').Output
    $mine = @($lc -split "`n" | Where-Object { $_ -match [regex]::Escape($brand['logFilePrefix']) -or $_ -match 'AndroidRuntime|StrictMode|LeakCanary|ANR in' })
    Write-Utf8File (Join-Path $ctx.EvidenceDir 'logcat.txt') (Protect-Text ($mine -join "`n"))
    # StrictMode stacks are read from their own buffer: the last 4000 lines above often no longer hold them.
    $strictLog = (Invoke-Adb $ctx 'logcat' '-d' '-s' 'StrictMode:*').Output
    $strict = @(Get-StrictModeViolations -Lines @($strictLog -split "`n"))
    if ($strict.Count -gt 0) {
        $kinds = @($strict | Group-Object Summary | Sort-Object Count -Descending | Select-Object -First 6 | ForEach-Object { "{0}x {1}" -f $_.Count, $_.Name })
        Add-Warning $ctx ("{0} StrictMode violation(s) in logcat: {1} (stacks in evidence strictmode.txt)" -f $strict.Count, ($kinds -join '; '))
    }
    $leaks = @($mine | Where-Object { $_ -match 'LeakCanary.*(\d+) (APPLICATION|retained)' })
    if ($leaks.Count -gt 0) { Add-Warning $ctx ('LeakCanary: ' + $leaks[-1]) }
    if (@($mine | Where-Object { $_ -match 'ANR in' }).Count -gt 0) { [void]$ctx.Crashes.Add('ANR reported in logcat (see logcat.txt)') }
    foreach ($f in (Get-RunAsList $ctx 'files/crashes')) {
        $text = Get-RunAsText $ctx "files/crashes/$f"
        if ($text) { [void]$ctx.Crashes.Add(("{0}:`n{1}" -f $f, ((Protect-Text $text) -split "`n" | Select-Object -First 25) -join "`n")) }
    }
    foreach ($f in (Get-RunAsList $ctx 'files/logs')) {
        $text = Get-RunAsText $ctx "files/logs/$f"
        if ($text) { Write-Utf8File (Join-Path $ctx.EvidenceDir "applog-$f") (Protect-Text $text) }
    }
}

# ---------- claims coverage + baseline ----------
$baselineDir = Join-Path $PSScriptRoot 'baselines'
New-Item -ItemType Directory -Force -Path $baselineDir | Out-Null
$baselineFile = Join-Path $baselineDir 'latest.json'
$previous = $null
if (Test-Path $baselineFile) { $previous = Get-Content -Raw -Encoding UTF8 $baselineFile | ConvertFrom-Json }

$claimsMissing = @()
foreach ($m in $toRun) {
    foreach ($c in $m.claims) {
        if (-not ($ctx.Results | Where-Object { $_.Id -eq $c.id })) {
            Add-Result $ctx $c.id 'FAIL' 'no result: the milestone script has no check for this claim'
            $claimsMissing += $c.id
        }
    }
}

$regressions = @()
if ($previous -and $previous.results) {
    foreach ($r in $ctx.Results) {
        $old = $previous.results | Where-Object { $_.id -eq $r.Id } | Select-Object -First 1
        if ($old -and $old.status -eq 'PASS' -and $r.Status -eq 'FAIL') { $regressions += $r.Id }
    }
}

$expectations = Get-Content -Raw -Encoding UTF8 (Join-Path $PSScriptRoot 'expectations.json') | ConvertFrom-Json
$numberLines = @()
foreach ($name in $ctx.Numbers.Keys) {
    $n = $ctx.Numbers[$name]
    $line = "{0} = {1:N1} {2}" -f $name, $n.Value, $n.Unit
    if ($previous -and $previous.numbers -and ($previous.numbers.PSObject.Properties.Name -contains $name)) {
        $prev = [double]$previous.numbers.$name
        $line += (" (prev {0:N1})" -f $prev)
        $exp = $null
        if ($expectations.numbers.PSObject.Properties.Name -contains $name) { $exp = $expectations.numbers.$name }
        # Entries may have only a limit (no regressPct, e.g. pssIdleMb since checker 1.3.1); strict mode throws on a
        # missing property, so look the keys up instead of reading them.
        $keys = @()
        if ($exp) { $keys = @($exp.PSObject.Properties.Name) }
        if (($keys -contains 'regressPct') -and $prev -gt 0) {
            $pct = (($n.Value - $prev) / $prev) * 100
            if (($keys -contains 'higherIsBetter') -and $exp.higherIsBetter) { $pct = -$pct }
            if ($pct -gt [double]$exp.regressPct) { $line += ' REGRESSED'; $regressions += "number:$name" }
        }
    }
    $numberLines += $line
}

$pass = @($ctx.Results | Where-Object { $_.Status -eq 'PASS' }).Count
$fail = @($ctx.Results | Where-Object { $_.Status -eq 'FAIL' }).Count
$skip = @($ctx.Results | Where-Object { $_.Status -eq 'SKIP' }).Count

# ---------- verdict ----------
# NEEDS FIXES (exit 1): any FAIL, REGRESSION or crash.
# NOT VERIFIED (exit 2): the target milestone was not really tested: dry run, the app was not installed,
#   no target claim passed, or a target claim that needs the phone was skipped. A run where nothing could
#   be checked must never read as ALL GOOD (M01.fix.all-skip-not-good).
# ALL GOOD (exit 0): otherwise.
$targetIds = @($target.claims | ForEach-Object { $_.id })
# Phone claims of every milestone that ran count (checker 1.4.0): a skipped earlier-milestone phone check (e.g. M03's
# real Mihon folder before it is picked) is untested too, so it can't be ALL GOOD.
$deviceIds = @($toRun | ForEach-Object { $_.claims } | Where-Object { ($_.PSObject.Properties.Name -contains 'needsDevice') -and $_.needsDevice } | ForEach-Object { $_.id })
$targetResults = @($ctx.Results | Where-Object { $targetIds -contains $_.Id })
$targetPass = @($targetResults | Where-Object { $_.Status -eq 'PASS' }).Count
$unverified = @($ctx.Results | Where-Object { $_.Status -eq 'SKIP' -and $deviceIds -contains $_.Id } | ForEach-Object { $_.Id })
$notVerifiedReasons = @()
if ($ctx.DryRun) { $notVerifiedReasons += 'dry run (no phone, no CI)' }
elseif (-not $installed) { $notVerifiedReasons += 'the app was not installed on the phone (see ENVIRONMENT PROBLEMS)' }
if ($targetPass -eq 0) { $notVerifiedReasons += "no $Milestone claim passed" }
if ($unverified.Count -gt 0) { $notVerifiedReasons += ("{0} phone claim(s) skipped: {1}" -f $unverified.Count, ($unverified -join ', ')) }
if ($fail -gt 0 -or $regressions.Count -gt 0 -or $ctx.Crashes.Count -gt 0) { $verdict = 'NEEDS FIXES'; $exitCode = 1 }
elseif ($notVerifiedReasons.Count -gt 0) { $verdict = 'NOT VERIFIED'; $exitCode = 2 }
else { $verdict = 'ALL GOOD'; $exitCode = 0 }

# ---------- response file ----------
$sb = New-Object System.Text.StringBuilder
function L { param([string]$s = '') [void]$sb.AppendLine($s) }
L ("{0} CHECKER RESPONSE" -f $appName.ToUpperInvariant())
L ("checker {0} | {1} | PC: {2} | PowerShell {3}" -f $checkerVersion, (Get-Date -Format 'yyyy-MM-dd HH:mm zzz'), $env:COMPUTERNAME, $PSVersionTable.PSVersion)
foreach ($k in $ctx.Info.Keys) { L ("{0}: {1}" -f $k, $ctx.Info[$k]) }
if ($ctx.Commit) { L ("commit: {0}" -f $ctx.Commit) } else { L 'commit: unknown (local APKs or dry run)' }
L ("mode: {0}" -f $mode)
L ''
L '== SUMMARY =='
L ("PASS {0} | FAIL {1} | SKIP {2} | REGRESSIONS {3} | MISSING CHECKS {4}" -f $pass, $fail, $skip, $regressions.Count, $claimsMissing.Count)
L ("RESULT: {0}" -f $verdict)
if ($verdict -eq 'NOT VERIFIED') { foreach ($why in $notVerifiedReasons) { L ("  - " + $why) } }
L ''
function Write-Section { param([string]$Title, $Items)
    L $Title
    foreach ($r in $Items) {
        $tag = $r.Status
        if ($regressions -contains $r.Id) { $tag = 'REGRESSION' }
        L ("[{0}] {1}  {2}" -f $tag, $r.Id, $r.Detail)
        if ($r.Status -ne 'PASS') { foreach ($e in $r.Evidence) { foreach ($ln in ($e -split "`n")) { L ("       | " + $ln) } } }
    }
    L ''
}
Write-Section ("== CLAIMS FROM LAST CHAT ({0} manifest, {1} claims, chat {2}) ==" -f $Milestone, $targetIds.Count, $target.chatDate) @($ctx.Results | Where-Object { $targetIds -contains $_.Id })
$core = @($ctx.Results | Where-Object { $_.Id -like 'CORE.*' -or $_.Id -like '*.script' })
if ($core.Count -gt 0) { Write-Section '== CHECKER CORE ==' $core }
$other = @($ctx.Results | Where-Object { $targetIds -notcontains $_.Id -and $_.Id -notlike 'CORE.*' -and $_.Id -notlike '*.script' })
if ($other.Count -gt 0) { Write-Section '== REGRESSION (earlier milestones) ==' $other }
L '== NUMBERS vs BASELINE =='
if ($numberLines.Count -eq 0) { L '(none)' } else { foreach ($n in $numberLines) { L $n } }
L ''
L '== CI =='
if ($ctx.CiRun) { L ("latest run on main: {0} {1} {2}" -f $ctx.CiRun.databaseId, $ctx.CiRun.conclusion, $ctx.CiRun.url) } else { L '(not checked)' }
if ($ctx.PSObject.Properties.Name -contains 'CiFailedLog') { L 'failed jobs (error lines; full log in the evidence zip as ci-failed-log.txt):'; foreach ($ln in $ctx.CiFailedLog) { L ("  | " + $ln) } }
L ''
L '== CRASHES / ANR =='
if ($ctx.Crashes.Count -eq 0) { L 'none' } else { foreach ($c in $ctx.Crashes) { L $c; L '' } }
L ''
L '== WARNINGS =='
if ($ctx.Warnings.Count -eq 0) { L 'none' } else { foreach ($w in $ctx.Warnings) { L ("- " + $w) } }
L ''
L '== ENVIRONMENT PROBLEMS (not app bugs) =='
if ($ctx.EnvProblems.Count -eq 0) { L 'none' } else { foreach ($p in $ctx.EnvProblems) { L ("- " + $p) } }
L ''
L ("evidence zip: {0}-evidence-{1}.zip (attach only if a chat asks for it)" -f $brand['repoName'], $ctx.Stamp)

$responseName = "{0}-response-{1}-{2}.txt" -f $brand['repoName'], $Milestone, $ctx.Stamp
$responsePath = Join-Path $OutDir $responseName
Write-Utf8File $responsePath (Protect-Text $sb.ToString())

$zipPath = Join-Path $OutDir ("{0}-evidence-{1}.zip" -f $brand['repoName'], $ctx.Stamp)
Write-Utf8File (Join-Path $ctx.EvidenceDir 'response.txt') (Protect-Text $sb.ToString())
if (Test-Path $zipPath) { Remove-Item $zipPath -Force }
Compress-Archive -Path (Join-Path $ctx.EvidenceDir '*') -DestinationPath $zipPath -Force

# A run that tested nothing must not replace the last real baseline, or the next run could not spot regressions.
if (-not $ctx.DryRun -and $verdict -ne 'NOT VERIFIED') {
    $save = [ordered]@{
        date    = (Get-Date -Format 'o'); commit = $ctx.Commit; milestone = $Milestone
        results = @($ctx.Results | ForEach-Object { [ordered]@{ id = $_.Id; status = $_.Status } })
        numbers = [ordered]@{}
    }
    foreach ($k in $ctx.Numbers.Keys) { $save.numbers[$k] = $ctx.Numbers[$k].Value }
    if (Test-Path $baselineFile) { Copy-Item $baselineFile (Join-Path $baselineDir ("previous-{0}.json" -f $ctx.Stamp)) }
    Write-Utf8File $baselineFile ($save | ConvertTo-Json -Depth 6)
}

Write-Host ''
$verdictColor = switch ($verdict) { 'ALL GOOD' { 'Green' } 'NOT VERIFIED' { 'Yellow' } default { 'Red' } }
Write-Host ("PASS {0} | FAIL {1} | SKIP {2} | REGRESSIONS {3}" -f $pass, $fail, $skip, $regressions.Count) -ForegroundColor $verdictColor
Write-Host ("RESULT: {0}" -f $verdict) -ForegroundColor $verdictColor
if ($verdict -eq 'NOT VERIFIED') { foreach ($why in $notVerifiedReasons) { Write-Host ("  - " + $why) -ForegroundColor Yellow } }
Write-Host ("Response file: {0}   <- attach this in the next chat" -f $responsePath) -ForegroundColor Green
Write-Host ("Evidence zip:  {0}   (only if asked)" -f $zipPath)
if (-not $NoOpen -and -not $DryRun -and $env:OS -eq 'Windows_NT') { Start-Process explorer.exe "/select,`"$responsePath`"" }
# Dry runs (CI) only exercise the report pipeline, so they exit 0 even though they say NOT VERIFIED.
if ($ctx.DryRun -and $exitCode -eq 2) { $exitCode = 0 }
exit $exitCode
