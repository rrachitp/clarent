# Shared helpers for the output checker. Works on Windows PowerShell 5.1 and PowerShell 7.
# Dot-sourced by check.ps1 and setup.ps1. Never prints secrets: every collected text goes through Protect-Text.

Set-StrictMode -Version 2.0

function Write-Status {
    param([string]$Status, [string]$Text)
    $color = switch ($Status) { 'PASS' { 'Green' } 'FAIL' { 'Red' } 'SKIP' { 'Yellow' } 'INFO' { 'Cyan' } 'WARN' { 'Yellow' } default { 'Gray' } }
    Write-Host ("[{0}] {1}" -f $Status, $Text) -ForegroundColor $color
}

function Read-Properties {
    param([string]$Path)
    $map = @{}
    foreach ($line in [IO.File]::ReadAllLines($Path)) {
        $t = $line.Trim()
        if ($t -eq '' -or $t.StartsWith('#')) { continue }
        $i = $t.IndexOf('=')
        if ($i -gt 0) { $map[$t.Substring(0, $i).Trim()] = $t.Substring($i + 1).Trim() }
    }
    return $map
}

# Same idea as the app's Redactor (core/logging): keys, tokens, e-mails and user paths.
function Protect-Text {
    param([AllowNull()][string]$Text)
    if ($null -eq $Text) { return '' }
    $t = $Text
    $t = [regex]::Replace($t, 'AIza[0-9A-Za-z_\-]{30,}', '[REDACTED]')
    $t = [regex]::Replace($t, '\bAQ\.[0-9A-Za-z_\-]{20,}', '[REDACTED]')
    $t = [regex]::Replace($t, '(?i)\bbearer\s+[A-Za-z0-9._~+/=\-]+', 'Bearer [REDACTED]')
    $t = [regex]::Replace($t, '(?i)("?\b(?:x-goog-api-key|api[_-]?key|key|access[_-]?token|refresh[_-]?token|token|secret|password|passwd)\b"?\s*[:=]\s*"?)([^\s"''&,;}]+)', '$1[REDACTED]')
    $t = [regex]::Replace($t, '(?i)([?&]key=)[^&\s"'']+', '$1[REDACTED]')
    $t = [regex]::Replace($t, '\beyJ[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}', '[REDACTED]')
    $t = [regex]::Replace($t, '[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}', '[email]')
    $t = [regex]::Replace($t, '/storage/emulated/\d+/', '<storage>/')
    # The whole user folder name, spaces included (checker 1.0.0 let the part after a space through).
    $t = [regex]::Replace($t, '(?i)C:\\Users\\[^\\\r\n]+', 'C:\Users\<you>')
    return $t
}

function Write-Utf8File {
    param([string]$Path, [string]$Text)
    $enc = New-Object System.Text.UTF8Encoding($false)
    [IO.File]::WriteAllText($Path, $Text, $enc)
}

# ---------- CI logs ----------

# Picks the useful lines out of `gh run view --log-failed` output (lines are "job<TAB>step<TAB>timestamp text").
# The tail of a Gradle log is mostly stack frames, so the real error ("What went wrong", "Caused by",
# "TEST FAILED", "##[error]") was cut off in the 13:14 run. This keeps those lines for EVERY failed job,
# drops "at ..." frames and duplicates, and falls back to a job's last lines if nothing matched.
function Select-CiErrorLines {
    param([AllowEmptyCollection()][string[]]$Lines, [int]$PerJob = 20, [int]$Total = 120)
    $jobs = [ordered]@{}
    foreach ($raw in @($Lines)) {
        if ($null -eq $raw) { continue }
        $parts = "$raw".Split("`t")
        if ($parts.Count -ge 3) { $job = $parts[0].Trim(); $text = ($parts[2..($parts.Count - 1)] -join ' ') }
        else { $job = '(log)'; $text = "$raw" }
        $text = [regex]::Replace($text, '^\uFEFF?\d{4}-\d\d-\d\dT[\d:.]+Z ?', '')
        $text = [regex]::Replace($text, '\x1B\[[0-9;]*m', '').TrimEnd()
        if (-not $jobs.Contains($job)) { $jobs[$job] = New-Object System.Collections.ArrayList }
        [void]$jobs[$job].Add($text)
    }
    $keep = '(?i)(What went wrong|^Caused by:|^##\[error\]|TEST FAILED:|ASSERT FAILED:|assertion\(s\) failed|^e: |: error:|^FAILURE:|^Execution failed|There were failing tests|BUILD FAILED|All checker tests passed)'
    $out = New-Object System.Collections.ArrayList
    foreach ($job in $jobs.Keys) {
        $all = $jobs[$job]
        $picked = New-Object System.Collections.ArrayList
        $seen = @{}
        for ($i = 0; $i -lt $all.Count -and $picked.Count -lt $PerJob; $i++) {
            $t = $all[$i]
            if ($t -match '^\s+at ' -or $t -notmatch $keep) { continue }
            $block = @($t)
            if ($t -match 'What went wrong') {   # Gradle prints the reason on the next lines
                $j = $i + 1
                while ($j -lt $all.Count -and $block.Count -lt 4 -and $all[$j].Trim() -ne '' -and $all[$j] -notmatch '^\* ') { $block += $all[$j]; $j++ }
            }
            foreach ($b in $block) {
                $k = $b.Trim()
                if ($k -ne '' -and -not $seen.ContainsKey($k) -and $picked.Count -lt $PerJob) { $seen[$k] = $true; [void]$picked.Add($k) }
            }
        }
        if ($picked.Count -eq 0) { $picked = @($all | Where-Object { $_.Trim() -ne '' -and $_ -notmatch '^\s+at ' } | Select-Object -Last 10) }
        [void]$out.Add("[$job]")
        foreach ($p in $picked) { [void]$out.Add("  " + $p) }
    }
    return @($out | Select-Object -First $Total)
}

# ---------- results ----------

function New-CheckContext {
    param([string]$RepoRoot, [hashtable]$Brand, [string]$Serial, [switch]$DryRun)
    $stamp = Get-Date -Format 'yyyy-MM-dd_HHmm'
    $evidence = Join-Path ([IO.Path]::GetTempPath()) ("{0}-evidence-{1}" -f $Brand['repoName'], $stamp)
    New-Item -ItemType Directory -Force -Path $evidence | Out-Null
    return [pscustomobject]@{
        RepoRoot     = $RepoRoot
        Brand        = $Brand
        Package      = $Brand['applicationId']
        TestPackage  = $Brand['applicationId'] + '.test'
        Serial       = $Serial
        DryRun       = [bool]$DryRun
        Stamp        = $stamp
        EvidenceDir  = $evidence
        Results      = New-Object System.Collections.ArrayList
        Numbers      = [ordered]@{}
        Info         = [ordered]@{}
        Warnings     = New-Object System.Collections.ArrayList
        EnvProblems  = New-Object System.Collections.ArrayList
        Crashes      = New-Object System.Collections.ArrayList
        Adb          = $null
        InstrumentCache = @{}
    }
}

function Add-Result {
    param(
        [Parameter(Mandatory)] $Ctx,
        [Parameter(Mandatory)][string]$Id,
        [Parameter(Mandatory)][ValidateSet('PASS', 'FAIL', 'SKIP')][string]$Status,
        [string]$Detail = '',
        [string[]]$Evidence = @()
    )
    $clean = @()
    foreach ($e in $Evidence) { if ($e) { $clean += (Protect-Text $e) } }
    [void]$Ctx.Results.Add([pscustomobject]@{
            Id = $Id; Status = $Status; Detail = (Protect-Text $Detail); Evidence = $clean
            Milestone = ($Id -split '\.')[0]
        })
    Write-Status $Status ("{0}  {1}" -f $Id, $Detail)
}

function Add-Number {
    param($Ctx, [string]$Name, [double]$Value, [string]$Unit = '')
    $Ctx.Numbers[$Name] = [pscustomobject]@{ Value = $Value; Unit = $Unit }
}

function Add-Warning { param($Ctx, [string]$Text) [void]$Ctx.Warnings.Add((Protect-Text $Text)); Write-Status 'WARN' $Text }
function Add-EnvProblem { param($Ctx, [string]$Text) [void]$Ctx.EnvProblems.Add((Protect-Text $Text)); Write-Status 'WARN' ("environment: " + $Text) }

# ---------- adb ----------

function Find-Adb {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $candidates = @(
        (Join-Path $env:LOCALAPPDATA 'Microsoft\WinGet\Links\adb.exe'),
        (Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe')
    )
    $pkgRoot = Join-Path $env:LOCALAPPDATA 'Microsoft\WinGet\Packages'
    if (Test-Path $pkgRoot) {
        $found = Get-ChildItem -Path $pkgRoot -Recurse -Filter adb.exe -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($found) { $candidates += $found.FullName }
    }
    foreach ($c in $candidates) { if ($c -and (Test-Path $c)) { return $c } }
    return $null
}

function Invoke-Adb {
    param([Parameter(Mandatory)] $Ctx, [Parameter(ValueFromRemainingArguments)][string[]]$AdbArgs)
    # Windows PowerShell 5.1 turns redirected stderr (adb progress text) into errors under 'Stop'.
    $ErrorActionPreference = 'Continue'
    $all = @()
    if ($Ctx.Serial) { $all += @('-s', $Ctx.Serial) }
    $all += $AdbArgs
    $out = & $Ctx.Adb @all 2>&1 | ForEach-Object { "$_" }
    return [pscustomobject]@{ ExitCode = $LASTEXITCODE; Output = ($out -join "`n") }
}

function Invoke-AdbShell {
    param([Parameter(Mandatory)] $Ctx, [Parameter(Mandatory)][string]$Command)
    return Invoke-Adb $Ctx 'shell' $Command
}

# Runs one instrumented test class (cached per class) and returns test-name -> result objects.
# -Arguments adds instrumentation arguments ("-e name value" pairs, e.g. @{ mtlNetwork = 'true' } since checker 1.4.0).
function Invoke-InstrumentedClass {
    param([Parameter(Mandatory)] $Ctx, [Parameter(Mandatory)][string]$Class, [hashtable]$Arguments = @{})
    if ($Ctx.InstrumentCache.ContainsKey($Class)) { return $Ctx.InstrumentCache[$Class] }
    $runner = "{0}/androidx.test.runner.AndroidJUnitRunner" -f $Ctx.TestPackage
    $extra = ''
    foreach ($k in ($Arguments.Keys | Sort-Object)) { $extra += ("-e {0} {1} " -f $k, $Arguments[$k]) }
    # The phone's lines are shown while they arrive, so a long test (a model download) never looks like a stuck checker.
    $short = $Class -replace '^.*\.', ''
    Write-Host ("  running {0} on the phone ..." -f $short) -ForegroundColor DarkGray
    # A long class before this one may have outlasted the screen timeout. This wakes the screen; it can't unlock it.
    [void](Invoke-AdbShell $Ctx 'input keyevent KEYCODE_WAKEUP')
    $adbArgs = @()
    if ($Ctx.Serial) { $adbArgs += @('-s', $Ctx.Serial) }
    $adbArgs += @('shell', "am instrument -w -r $extra-e class $Class $runner")
    $watch = [System.Diagnostics.Stopwatch]::StartNew()
    $test = ''
    $oldPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $out = & $Ctx.Adb @adbArgs 2>&1 | ForEach-Object {
        $l = ("$_").TrimEnd("`r")
        if ($l -match '^INSTRUMENTATION_STATUS: test=(.*)$') { $test = $Matches[1] }
        elseif ($l -match '^INSTRUMENTATION_STATUS: mtlProgress=(.*)$') { Write-Host ("    {0,4:n0} s  {1}" -f $watch.Elapsed.TotalSeconds, (Protect-Text $Matches[1])) -ForegroundColor DarkGray }
        elseif ($l -match '^INSTRUMENTATION_STATUS_CODE: 1$') { Write-Host ("    {0,4:n0} s  {1}" -f $watch.Elapsed.TotalSeconds, $test) -ForegroundColor DarkGray }
        $l
    }
    $ErrorActionPreference = $oldPreference
    Write-Host ("  {0} took {1:n0} s" -f $short, $watch.Elapsed.TotalSeconds) -ForegroundColor DarkGray
    $r = [pscustomobject]@{ Output = ($out -join "`n") }
    $results = @{}
    $current = @{}
    $inStack = $false
    foreach ($line in ($r.Output -split "`n")) {
        if ($line -match '^INSTRUMENTATION_STATUS: (\w+)=(.*)$') {
            $k = $Matches[1]; $v = $Matches[2]
            if ($k -eq 'stack') { $current['stack'] = $v } elseif ($k -eq 'test' -or $k -eq 'class') { $current[$k] = $v }
        } elseif ($line -match '^INSTRUMENTATION_STATUS_CODE: (-?\d+)') {
            $code = [int]$Matches[1]
            if ($code -eq 2) { continue }   # progress text from a running test, not a result
            if ($current.ContainsKey('test') -and $code -ne 1) {
                $status = switch ($code) { 0 { 'PASS' } -3 { 'SKIP' } -4 { 'SKIP' } default { 'FAIL' } }
                $stack = ''
                if ($current.ContainsKey('stack')) { $stack = $current['stack'] }
                $results[$current['test']] = [pscustomobject]@{ Status = $status; Stack = $stack }
            }
            if ($code -ne 1) { $current = @{} }
        } elseif ($line -notmatch '^INSTRUMENTATION_' -and $inStack -and $line.Trim()) {
            # Every line until the next field: an assertion explains itself on the lines after its first (M08.fix.failure-reason).
            $current['stack'] += "`n" + $line
        }
        if ($line -match '^INSTRUMENTATION_') { $inStack = ($line -match '^INSTRUMENTATION_STATUS: stack=') }
    }
    $raw = Join-Path $Ctx.EvidenceDir ("instrument-{0}.txt" -f ($Class -replace '[^A-Za-z0-9]', '_'))
    Write-Utf8File $raw (Protect-Text $r.Output)
    if ($results.Count -eq 0) {
        $results['__run__'] = [pscustomobject]@{ Status = 'FAIL'; Stack = ($r.Output -split "`n" | Select-Object -Last 15) -join "`n" }
    }
    $Ctx.InstrumentCache[$Class] = $results
    return $results
}

# Adds one result for a claim backed by an instrumented test method.
function Add-InstrumentedResult {
    param($Ctx, [string]$Id, [string]$Class, [string]$Method, [string]$PassDetail)
    if ($Ctx.DryRun) { Add-Result $Ctx $Id 'SKIP' 'dry run'; return }
    $res = Invoke-InstrumentedClass $Ctx $Class
    if ($res.ContainsKey($Method)) {
        $t = $res[$Method]
        if ($t.Status -eq 'PASS') { Add-Result $Ctx $Id 'PASS' $PassDetail }
        else {
            $lines = @(($t.Stack -split "`n") | Select-Object -First 12)
            Add-Result $Ctx $Id $t.Status ("{0}#{1} failed" -f $Class, $Method) $lines
        }
    } elseif ($res.ContainsKey('__run__')) {
        Add-Result $Ctx $Id 'FAIL' ("could not run {0}" -f $Class) @(($res['__run__'].Stack -split "`n"))
    } else {
        Add-Result $Ctx $Id 'FAIL' ("test {0}#{1} not found in run" -f $Class, $Method)
    }
}

function Get-RunAsText {
    param($Ctx, [string]$Path)
    $r = Invoke-Adb $Ctx 'shell' ("run-as {0} cat {1}" -f $Ctx.Package, $Path)
    if ($r.ExitCode -ne 0) { return $null }
    return $r.Output
}

function Get-RunAsList {
    param($Ctx, [string]$Dir)
    $r = Invoke-Adb $Ctx 'shell' ("run-as {0} ls {1}" -f $Ctx.Package, $Dir)
    if ($r.ExitCode -ne 0 -or $r.Output -match 'No such file') { return @() }
    return @($r.Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -ne '' })
}

# Reads "dumpsys meminfo <pkg>": total PSS plus the App Summary rows. EGL mtrack is the window's frame buffers,
# allocated by the graphics driver: 2 full-screen buffers on a still screen, up to 4 after animation (S25 2026-12-20
# 22:51: 20 -> 41 MB while the startup scan's progress bar ran). AppMb = total minus EGL mtrack is the app's own
# memory and is what the regression check follows (M03.fix.memory-breakdown).
function Get-MemInfoMb {
    param($Ctx)
    $r = Invoke-AdbShell $Ctx ("dumpsys meminfo {0}" -f $Ctx.Package)
    $o = $r.Output
    $kb = { param([string]$pattern) if ($o -match $pattern) { return [double]$Matches[1] / 1024 } else { return $null } }
    $pss = & $kb 'TOTAL PSS:\s+(\d+)'
    if ($null -eq $pss) { $pss = & $kb '(?m)^\s*TOTAL\s+(\d+)' }
    $egl = & $kb '(?m)^\s*EGL mtrack\s+(\d+)'
    $app = $null
    if ($null -ne $pss) { if ($null -ne $egl) { $app = $pss - $egl } else { $app = $pss } }
    return [pscustomobject]@{
        PssMb = $pss; NativeMb = (& $kb '(?m)^\s*Native Heap\s+(\d+)'); EglMb = $egl; AppMb = $app
        JavaMb = (& $kb '(?m)^\s*Java Heap:\s+(\d+)'); CodeMb = (& $kb '(?m)^\s*Code:\s+(\d+)')
        GraphicsMb = (& $kb '(?m)^\s*Graphics:\s+(\d+)'); Raw = $o
    }
}

function Save-Screenshot {
    param($Ctx, [string]$Name)
    $remote = "/sdcard/Download/_checker_$Name.png"
    [void](Invoke-AdbShell $Ctx "screencap -p $remote")
    $local = Join-Path $Ctx.EvidenceDir "$Name.png"
    [void](Invoke-Adb $Ctx 'pull' $remote $local)
    [void](Invoke-AdbShell $Ctx "rm -f $remote")
    return (Test-Path $local)
}

# Groups StrictMode logcat lines into violations and says who caused each one (M02.fix.strictmode-attribution).
#  - FromApp: one of our frames (dev.rrachitp.*) is on the stack, except the "handoff" case below.
#  - Handoff: the innermost frame outside Android/Java is a Hilt-generated Hilt_*.onCreate. That method only calls
#    hiltInternalInject() (which runs our Dagger component, so reads there have our component frames on top) and
#    super.onCreate(); so a read below it happens inside Android's own Application.onCreate (S25 run 2026-12-20 16:11:
#    40 of these, one per process start). Reported under WARNINGS, not counted against the app.
#  - Read: the frame that touched the disk (first frame below StrictMode/BlockGuard), so the next chat can see it.
function Get-StrictModeViolations {
    param([string[]]$Lines)
    $platform = '^(android\.|java\.|javax\.|libcore\.|dalvik\.|com\.android\.|sun\.|kotlin\.|jdk\.)'
    $plumbing = '^(android\.os\.StrictMode|android\.os\.BlockGuard|libcore\.io\.BlockGuardOs|libcore\.io\.ForwardingOs)'
    $found = @()
    $current = $null
    foreach ($line in $Lines) {
        $i = $line.IndexOf('StrictMode: ')
        if ($i -lt 0) { continue }
        $text = $line.Substring($i + 12)
        if ($text -match 'policy violation.*?([A-Za-z]+Violation)') {
            if ($current) { $found += $current }
            $current = [pscustomobject]@{ Type = $Matches[1]; Frames = New-Object System.Collections.ArrayList }
        } elseif ($current -and $text -match '^\s*at\s+(\S+)') {
            [void]$current.Frames.Add($Matches[1])
        }
    }
    if ($current) { $found += $current }
    return @($found | ForEach-Object {
        $frames = @($_.Frames)
        $app = $frames | Where-Object { $_ -match '^dev\.rrachitp\.' } | Select-Object -First 1
        $innerIndex = -1
        for ($k = 0; $k -lt $frames.Count; $k++) { if ($frames[$k] -notmatch $platform) { $innerIndex = $k; break } }
        $inner = $null; $called = $null
        if ($innerIndex -ge 0) { $inner = $frames[$innerIndex]; if ($innerIndex -gt 0) { $called = $frames[$innerIndex - 1] } }
        $read = $frames | Where-Object { $_ -notmatch $plumbing } | Select-Object -First 1
        $handoff = [bool]($inner -and $inner -match '^dev\.rrachitp\.[\w.$]*\.Hilt_\w+\.onCreate\(')
        $readText = ''
        if ($read) { $readText = " (read: $read)" }
        if ($handoff) { $s = "{0} inside Android's Application.onCreate, reached from {1} via {2}{3}" -f $_.Type, $inner, $called, $readText }
        elseif ($app) { $s = "{0} at {1}{2}" -f $_.Type, $app, $readText }
        elseif ($inner) { $s = "{0} (no app frame; first frame {1}){2}" -f $_.Type, $inner, $readText }
        else { $s = "{0} (no app frame){1}" -f $_.Type, $readText }
        [pscustomobject]@{ Summary = $s; FromApp = ([bool]$app -and -not $handoff); Frames = $frames }
    })
}
