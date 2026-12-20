# M01 Foundation checks. Dot-sourced by check.ps1; adds one result per claim in manifests/M01.json.

function Invoke-MilestoneM01 {
    param($Ctx, $Manifest, [bool]$DeviceReady)

    # --- CI ---
    if ($Ctx.DryRun) { Add-Result $Ctx 'M01.ci.green' 'SKIP' 'dry run' }
    elseif ($null -eq $Ctx.CiRun) { Add-Result $Ctx 'M01.ci.green' 'SKIP' 'CI status not available (local APKs or gh problem)' }
    elseif ($Ctx.CiRun.conclusion -eq 'success') { Add-Result $Ctx 'M01.ci.green' 'PASS' ("run {0}" -f $Ctx.CiRun.databaseId) }
    else { Add-Result $Ctx 'M01.ci.green' 'FAIL' ("latest run {0} is '{1}' (error lines in CI section)" -f $Ctx.CiRun.databaseId, $Ctx.CiRun.conclusion) }

    # --- fixes proven by CI on every push (the checker job runs checker/tests/FakeDevice.Tests.ps1, the emulator
    #     jobs run LoggingDeviceTest on API 31 + 36), so they pass exactly when the CI run is green ---
    $ciProven = [ordered]@{
        'M01.fix.all-skip-not-good'   = 'fake-phone runs 1b (gh 404) + 1c (no phone)'
        'M01.fix.checker-exit-code'   = 'checker job exits 0 when all assertions pass'
        'M01.fix.ci-error-lines'      = 'fake-phone run 3 (failed CI #1 log)'
        'M01.fix.logging-entry-point' = 'LoggingDeviceTest on emulators API 31 + 36'
    }
    foreach ($id in $ciProven.Keys) {
        if ($Ctx.DryRun) { Add-Result $Ctx $id 'SKIP' 'dry run' }
        elseif ($null -eq $Ctx.CiRun) { Add-Result $Ctx $id 'SKIP' 'CI status not available' }
        elseif ($Ctx.CiRun.conclusion -eq 'success') { Add-Result $Ctx $id 'PASS' ('{0}: passed in CI run {1}' -f $ciProven[$id], $Ctx.CiRun.databaseId) }
        else { Add-Result $Ctx $id 'FAIL' ('{0}: CI run not green (see CI section)' -f $ciProven[$id]) }
    }

    $deviceClaims = @('M01.brand.package', 'M01.app.cold-start', 'M01.app.tabs', 'M01.app.rotation', 'M01.app.screens',
        'M01.logging.file-redacted', 'M01.logging.crash-file', 'M01.logging.pulled', 'M01.app.no-crashes', 'M01.memory.idle')
    if ($Ctx.DryRun) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'dry run' }; return }
    if (-not $DeviceReady) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'phone not ready (see environment problems)' }; return }

    $pkg = $Ctx.Package
    $activity = "$pkg/dev.rrachitp.mtl.ui.MainActivity"
    $exp = (Get-Content -Raw -Encoding UTF8 (Join-Path $PSScriptRoot '..\expectations.json') | ConvertFrom-Json).numbers

    # --- package id from brand.properties ---
    $path = Invoke-AdbShell $Ctx "pm path $pkg"
    if ($path.Output -match 'package:') { Add-Result $Ctx 'M01.brand.package' 'PASS' $pkg }
    else { Add-Result $Ctx 'M01.brand.package' 'FAIL' "package $pkg not installed" @($path.Output) }

    # --- cold start (best of 3) ---
    $times = @()
    for ($i = 0; $i -lt 3; $i++) {
        [void](Invoke-AdbShell $Ctx "am force-stop $pkg")
        Start-Sleep -Milliseconds 800
        $r = Invoke-AdbShell $Ctx "am start -W -n $activity"
        if ($r.Output -match 'TotalTime:\s+(\d+)') { $times += [int]$Matches[1] }
    }
    if ($times.Count -gt 0) {
        $best = ($times | Measure-Object -Minimum).Minimum
        Add-Number $Ctx 'coldStartMs' $best 'ms'
        if ($best -le [double]$exp.coldStartMs.max) { Add-Result $Ctx 'M01.app.cold-start' 'PASS' ("best of 3: {0} ms ({1})" -f $best, ($times -join ', ')) }
        else { Add-Result $Ctx 'M01.app.cold-start' 'FAIL' ("{0} ms > {1} ms" -f $best, $exp.coldStartMs.max) }
    } else { Add-Result $Ctx 'M01.app.cold-start' 'FAIL' 'am start -W gave no TotalTime' @($r.Output) }

    # --- idle memory (5 s after launch) ---
    Start-Sleep -Seconds 5
    $mem = Get-MemInfoMb $Ctx
    Write-Utf8File (Join-Path $Ctx.EvidenceDir 'meminfo-idle.txt') $mem.Raw
    if ($null -ne $mem.PssMb) {
        Add-Number $Ctx 'pssIdleMb' $mem.PssMb 'MB'
        if ($null -ne $mem.NativeMb) { Add-Number $Ctx 'nativeHeapIdleMb' $mem.NativeMb 'MB' }
        # Breakdown (M03.fix.memory-breakdown): the regression check follows pssAppIdleMb (total minus window buffers).
        if ($null -ne $mem.AppMb) { Add-Number $Ctx 'pssAppIdleMb' $mem.AppMb 'MB' }
        if ($null -ne $mem.EglMb) { Add-Number $Ctx 'windowBuffersIdleMb' $mem.EglMb 'MB' }
        if ($null -ne $mem.JavaMb) { Add-Number $Ctx 'javaHeapIdleMb' $mem.JavaMb 'MB' }
        if ($null -ne $mem.CodeMb) { Add-Number $Ctx 'codeIdleMb' $mem.CodeMb 'MB' }
        if ($null -ne $mem.GraphicsMb) { Add-Number $Ctx 'graphicsIdleMb' $mem.GraphicsMb 'MB' }
        if ($mem.PssMb -le [double]$exp.pssIdleMb.max) { Add-Result $Ctx 'M01.memory.idle' 'PASS' ("PSS {0:N0} MB" -f $mem.PssMb) }
        else { Add-Result $Ctx 'M01.memory.idle' 'FAIL' ("PSS {0:N0} MB > {1} MB" -f $mem.PssMb, $exp.pssIdleMb.max) }
    } else { Add-Result $Ctx 'M01.memory.idle' 'FAIL' 'could not read meminfo' }

    # --- screenshots light + dark (restore the phone's setting afterwards) ---
    $night = (Invoke-AdbShell $Ctx 'cmd uimode night').Output
    $original = 'auto'
    if ($night -match 'Night mode: (\w+)') { $original = $Matches[1] }
    try {
        [void](Invoke-AdbShell $Ctx 'cmd uimode night no'); Start-Sleep -Seconds 2
        [void](Invoke-AdbShell $Ctx "am start -n $activity"); Start-Sleep -Seconds 2
        $okLight = Save-Screenshot $Ctx 'M01-library-light'
        [void](Invoke-AdbShell $Ctx 'cmd uimode night yes'); Start-Sleep -Seconds 3
        $okDark = Save-Screenshot $Ctx 'M01-library-dark'
    } finally {
        [void](Invoke-AdbShell $Ctx "cmd uimode night $original")
    }
    if ($okLight -and $okDark) { Add-Result $Ctx 'M01.app.screens' 'PASS' 'light + dark screenshots in evidence zip' }
    else { Add-Result $Ctx 'M01.app.screens' 'FAIL' 'screenshot capture failed' }

    # --- instrumented tests on the phone ---
    Add-InstrumentedResult $Ctx 'M01.app.tabs' 'dev.rrachitp.mtl.SmokeTest' 'launchesAndEveryTabOpens' 'all 4 tabs open'
    Add-InstrumentedResult $Ctx 'M01.app.rotation' 'dev.rrachitp.mtl.SmokeTest' 'survivesRotationAndKeepsTab' 'tab kept after recreate'
    Add-InstrumentedResult $Ctx 'M01.logging.file-redacted' 'dev.rrachitp.mtl.LoggingDeviceTest' 'logFileIsWrittenAndRedacted' 'marker logged, key redacted'
    Add-InstrumentedResult $Ctx 'M01.logging.crash-file' 'dev.rrachitp.mtl.LoggingDeviceTest' 'crashReporterWritesRedactedFile' 'crash file written and redacted'

    # --- the checker can read the app's own log files (debug build, run-as) ---
    $files = @(Get-RunAsList $Ctx 'files/logs')
    if ($files.Count -eq 0) { Add-Result $Ctx 'M01.logging.pulled' 'FAIL' 'no files in files/logs (run-as)' }
    else {
        $all = ($files | ForEach-Object { Get-RunAsText $Ctx "files/logs/$_" }) -join "`n"
        if ($all -match 'AIza[0-9A-Za-z_\-]{30,}') { Add-Result $Ctx 'M01.logging.pulled' 'FAIL' 'an API-key-shaped string was found in the log files' }
        elseif ($all -match 'app started') { Add-Result $Ctx 'M01.logging.pulled' 'PASS' ("{0} log file(s), {1:N0} KB" -f $files.Count, ($all.Length / 1024)) }
        else { Add-Result $Ctx 'M01.logging.pulled' 'FAIL' "log files exist but contain no 'app started' line" }
    }

    # --- no crash files left ---
    $crashes = @(Get-RunAsList $Ctx 'files/crashes')
    if ($crashes.Count -eq 0) { Add-Result $Ctx 'M01.app.no-crashes' 'PASS' 'none' }
    else { Add-Result $Ctx 'M01.app.no-crashes' 'FAIL' ("{0} crash file(s); contents in CRASHES section" -f $crashes.Count) }
}
