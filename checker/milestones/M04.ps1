# M04 Model manager and ML runtime checks. Dot-sourced by check.ps1; adds one result per claim in manifests/M04.json.

function Get-M04Json {
    param($Ctx, [string]$Name)
    $r = Invoke-AdbShell $Ctx ("cat /sdcard/Android/data/{0}/files/checker/{1}" -f $Ctx.Package, $Name)
    if ($r.ExitCode -ne 0 -or $r.Output -notmatch '^\s*\{') { return $null }
    try { return ($r.Output | ConvertFrom-Json) } catch { return $null }
}

function Invoke-MilestoneM04 {
    param($Ctx, $Manifest, [bool]$DeviceReady)

    # --- claims proven by CI on every push (JVM, Robolectric and screenshot tests; emulator jobs API 31 + 36) ---
    $ciProven = [ordered]@{
        'M04.manifest'              = 'ModelManifestTest (format, HTTPS/SHA-256 validation, override file, committed self-test model)'
        'M04.store'                 = 'ModelStoreTest (atomic install, delete, crash leftovers, disk use)'
        'M04.download.corrupt-redone' = 'ModelDownloaderTest#corruptedDownloadIsDetectedAndRedone (+ corrupted twice fails)'
        'M04.download.resume'       = 'ModelDownloaderTest (Range resume, cancel keeps bytes, server ignores range, other file never reused)'
        'M04.download.errors'       = 'ModelDownloaderTest (HTTP errors, short/long body, free space, plain http refused)'
        'M04.download.work'         = 'DownloadWorkTest (WorkManager state and failures to the screen; settings defaults)'
        'M04.runtime.fallback'      = 'ModelRuntimeTest (XNNPACK -> CPU fallback, one owner per session, 20x open/close)'
        'M04.memory.budget'         = 'MemoryPolicyTest + StorageScreenTest#refusalsExplainWhy'
        'M04.ui.storage'            = 'StorageScreenTest + AdaptiveShellTest'
        'M04.storage.usage'         = 'AppStorageTest'
        'M04.screens.matrix'        = 'ScreenshotMatrixTest (2 new M04 screens x 18 = 36 renders, no clipped text)'
        'M04.ci.emulator'           = 'Emulator tests API 31 + 36 (ModelRuntimeDeviceTest, ModelDownloadDeviceTest, StorageScreenDeviceTest)'
        'M04.checker.args'          = 'FakeDevice.Tests.ps1 run 1 (instrumentation arguments) + run 2 (leak and telemetry failures)'
        'M04.fix.windows-path'      = 'Build + unit tests (windows-latest): ModelStoreTest path check'
    }
    foreach ($id in $ciProven.Keys) {
        if ($Ctx.DryRun) { Add-Result $Ctx $id 'SKIP' 'dry run' }
        elseif ($null -eq $Ctx.CiRun) { Add-Result $Ctx $id 'SKIP' 'CI status not available' }
        elseif ($Ctx.CiRun.conclusion -eq 'success') { Add-Result $Ctx $id 'PASS' ('{0}: passed in CI run {1}' -f $ciProven[$id], $Ctx.CiRun.databaseId) }
        else { Add-Result $Ctx $id 'FAIL' ('{0}: CI run not green (see CI section)' -f $ciProven[$id]) }
    }

    $deviceClaims = @('M04.device.no-ort-telemetry', 'M04.device.ort-accelerators', 'M04.device.ort-broken-model', 'M04.device.load-unload-20',
        'M04.device.download-corrupt', 'M04.device.download-resume', 'M04.device.storage-screen', 'M04.device.e2e-download', 'M04.app.screens')
    if ($Ctx.DryRun) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'dry run' }; return }
    if (-not $DeviceReady) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'phone not ready (see environment problems)' }; return }

    $pkg = $Ctx.Package
    $shotDir = "/sdcard/Android/data/$pkg/files/checker"
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")

    # --- ONNX Runtime's start-up telemetry provider must not be in the installed app (DESIGN.md section 2, ADR 0008) ---
    $pkgInfo = (Invoke-AdbShell $Ctx "dumpsys package $pkg").Output
    if ($pkgInfo -match 'onnxruntime_telemetry|TelemetryInitializer') {
        Add-Result $Ctx 'M04.device.no-ort-telemetry' 'FAIL' 'the installed app still declares ONNX Runtime''s TelemetryInitializer provider'
    } else {
        Add-Result $Ctx 'M04.device.no-ort-telemetry' 'PASS' 'no ONNX Runtime telemetry provider in the installed app (dumpsys package)'
    }

    # --- real ONNX Runtime on the phone ---
    $rt = 'dev.rrachitp.mtl.ModelRuntimeDeviceTest'
    $acc = $null
    $res = Invoke-InstrumentedClass $Ctx $rt
    if ($res.ContainsKey('selftestModelIsCorrectOnEveryAccelerator') -and $res['selftestModelIsCorrectOnEveryAccelerator'].Status -eq 'PASS') { $acc = Get-M04Json $Ctx 'M04-accelerators.json' }
    if ($acc) { Add-Result $Ctx 'M04.device.ort-accelerators' 'PASS' ('self-test correct on automatic ({0}) and CPU only ({1}); ONNX Runtime {2}' -f $acc.auto, $acc.cpuOnly, $acc.ort) }
    else { Add-InstrumentedResult $Ctx 'M04.device.ort-accelerators' $rt 'selftestModelIsCorrectOnEveryAccelerator' 'self-test correct on every accelerator' }
    Add-InstrumentedResult $Ctx 'M04.device.ort-broken-model' $rt 'brokenModelFailsCleanly' 'a file that is not a model fails on both accelerators without a crash'

    # AC: 20 loads/unloads leak no native memory. The test asserts on allocated native heap; the checker also reads
    # the process's dumpsys meminfo Native Heap (recorded by the test before and after).
    $leak = Get-M04Json $Ctx 'M04-loadunload.json'
    $leakTest = $res.ContainsKey('loadUnloadTwentyTimesLeaksNoNativeMemory') -and $res['loadUnloadTwentyTimesLeaksNoNativeMemory'].Status -eq 'PASS'
    if ($leak) {
        $pssGrowth = [double]$leak.nativePssAfterMb - [double]$leak.nativePssBeforeMb
        Add-Number $Ctx 'ortLoadUnloadNativeGrowthMb' ([double]$leak.nativeGrowthMb) 'MB'
        Add-Number $Ctx 'ortLoadUnloadNativePssGrowthMb' $pssGrowth 'MB'
        Add-Number $Ctx 'ortLoadMs' ([double]$leak.meanLoadMs) 'ms'
        $detail = ('{0} rounds of a {1} MB model on {2}: native heap {3} -> {4} MB (growth {5} MB, peak {6} MB), dumpsys Native Heap {7} -> {8} MB, load {9} ms, {10} open after' -f
            $leak.rounds, $leak.modelMb, $leak.accelerator, $leak.nativeBeforeMb, $leak.nativeAfterMb, $leak.nativeGrowthMb, $leak.nativePeakMb,
            $leak.nativePssBeforeMb, $leak.nativePssAfterMb, $leak.meanLoadMs, $leak.openAfter)
        if ($leakTest -and [double]$leak.nativeGrowthMb -lt 8 -and $pssGrowth -lt 16 -and [int]$leak.openAfter -eq 0) { Add-Result $Ctx 'M04.device.load-unload-20' 'PASS' $detail }
        else { Add-Result $Ctx 'M04.device.load-unload-20' 'FAIL' ($detail + ' (limits: growth < 8 MB, dumpsys growth < 16 MB, 0 open)') }
    } else {
        Add-InstrumentedResult $Ctx 'M04.device.load-unload-20' $rt 'loadUnloadTwentyTimesLeaksNoNativeMemory' '20 loads/unloads'
    }

    # --- downloads against a local HTTPS server inside the test ---
    $dl = 'dev.rrachitp.mtl.ModelDownloadDeviceTest'
    $dres = Invoke-InstrumentedClass $Ctx $dl
    $dj = Get-M04Json $Ctx 'M04-download.json'
    if ($dres.ContainsKey('corruptedDownloadIsDetectedAndRedone') -and $dres['corruptedDownloadIsDetectedAndRedone'].Status -eq 'PASS' -and $dj) {
        Add-Result $Ctx 'M04.device.download-corrupt' 'PASS' ('corrupted file detected, downloaded again ({0} attempts, {1} requests, {2} ms); installed file passes the self-test' -f $dj.attempts, $dj.requests, $dj.ms)
    } else { Add-InstrumentedResult $Ctx 'M04.device.download-corrupt' $dl 'corruptedDownloadIsDetectedAndRedone' 'corrupted download redone' }
    Add-InstrumentedResult $Ctx 'M04.device.download-resume' $dl 'interruptedDownloadResumes' 'interrupted download resumed with a Range request'

    # --- the Storage screen; the second test downloads the real self-test model from GitHub (needs the network) ---
    $ui = 'dev.rrachitp.mtl.StorageScreenDeviceTest'
    $ures = Invoke-InstrumentedClass $Ctx $ui @{ mtlNetwork = 'true' }
    Add-InstrumentedResult $Ctx 'M04.device.storage-screen' $ui 'storageScreenShowsModelsSettingsAndUsage' 'Storage screen: model list, download settings and disk use'
    $e2e = Get-M04Json $Ctx 'M04-e2e.json'
    if ($ures.ContainsKey('downloadCheckAndDeleteTheSelftestModel') -and $ures['downloadCheckAndDeleteTheSelftestModel'].Status -eq 'PASS' -and $e2e) {
        Add-Number $Ctx 'selftestDownloadMs' ([double]$e2e.downloadMs) 'ms'
        Add-Result $Ctx 'M04.device.e2e-download' 'PASS' ('downloaded the self-test model from GitHub in {0} ms ({1} bytes), check: loaded on {2}, answer correct; deleted' -f $e2e.downloadMs, $e2e.bytes, $e2e.accelerator)
    } else {
        Add-InstrumentedResult $Ctx 'M04.device.e2e-download' $ui 'downloadCheckAndDeleteTheSelftestModel' 'download, check and delete'
    }

    # --- screenshots -> evidence zip ---
    $listing = Invoke-AdbShell $Ctx "ls $shotDir"
    $names = @($listing.Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match '^M04-[A-Za-z0-9._-]+\.(png|json)$' })
    $pulled = 0
    foreach ($n in $names) {
        $local = Join-Path $Ctx.EvidenceDir $n
        [void](Invoke-Adb $Ctx 'pull' "$shotDir/$n" $local)
        if ((Test-Path $local) -and $n.EndsWith('.png')) { $pulled++ }
    }
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")
    if ($pulled -ge 2) { Add-Result $Ctx 'M04.app.screens' 'PASS' ("{0} screenshots in evidence zip (storage, after check)" -f $pulled) }
    else { Add-Result $Ctx 'M04.app.screens' 'FAIL' ("only {0} M04 screenshot(s) saved by the device tests (expected 2)" -f $pulled) }
}
