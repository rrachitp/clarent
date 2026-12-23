# M05 Text and bubble detection checks. Dot-sourced by check.ps1; adds one result per claim in manifests/M05.json.

function Get-M05Json {
    param($Ctx, [string]$Name)
    $r = Invoke-AdbShell $Ctx ("cat /sdcard/Android/data/{0}/files/checker/{1}" -f $Ctx.Package, $Name)
    if ($r.ExitCode -ne 0 -or $r.Output -notmatch '^\s*\{') { return $null }
    try { return ($r.Output | ConvertFrom-Json) } catch { return $null }
}

function Format-M05Metrics {
    param($M)
    return ('bubbles P={0:N3} R={1:N3}, dialogue P={2:N3} R={3:N3}, free text P={4:N3} R={5:N3}, all P={6:N3} R={7:N3}' -f
        [double]$M.bubble.precision, [double]$M.bubble.recall, [double]$M.text_in_bubble.precision, [double]$M.text_in_bubble.recall,
        [double]$M.free_text.precision, [double]$M.free_text.recall, [double]$M.all.precision, [double]$M.all.recall)
}

function Invoke-MilestoneM05 {
    param($Ctx, $Manifest, [bool]$DeviceReady)

    # --- claims proven by CI on every push (JVM incl. the real detector, Robolectric, screenshots; emulators API 31 + 36) ---
    $ciProven = [ordered]@{
        'M05.model.pinned'       = 'ModelManifestTest#detectorEntryIsPinnedAndMatchesTheTestModelScript (pinned Hugging Face revision, Apache-2.0, SHA-256)'
        'M05.runtime.tensors'    = 'TensorTest + ModelRuntimeTest (named int64/float inputs and outputs, closed-session check)'
        'M05.tiling'             = 'GeometryAndTilesTest (one tile per page, 19 overlapping tiles for 1080 x 20000, wide spreads, subsampling, resize filter)'
        'M05.postprocess'        = 'PostProcessorTest (score threshold, NMS, cut pieces dropped or joined, text grouped into bubbles, free text in a bubble)'
        'M05.detector.strip-ci'  = 'TextDetectorTest (20000 px strip one tile at a time, every object once, subsampled pages, budget refusal, cancellation)'
        'M05.fixtures'           = 'DetectorAccuracyTest reads the fixture set (8 pages, 800 x 6000 strip, 1080 x 20000 strip, true boxes)'
        'M05.metrics.ci'         = 'DetectorAccuracyTest (real detector on the CI JVM: fixture set precision/recall, tall strip; artifact detection-metrics)'
        'M05.ui.overlay'         = 'OverlayTest + AppShell wiring (Settings > Advanced > Detection overlay)'
        'M05.screens.matrix'     = 'ScreenshotMatrixTest (4 new M05 screens x 18 = 72 renders, no clipped text)'
        'M05.ci.emulator'        = 'Emulator tests API 31 + 36 (DetectionDeviceTest with the detector from the test APK)'
        'M05.fix.overlay-test-scroll' = 'Emulator tests API 31 + 36 (DetectionDeviceTest#overlayShowsBoxesOnTheSamplePage checks the result before scrolling)'
        'M05.checker.m05'        = 'FakeDevice.Tests.ps1 runs 1 + 2 (M05 numbers, metric and memory failures)'
    }
    foreach ($id in $ciProven.Keys) {
        if ($Ctx.DryRun) { Add-Result $Ctx $id 'SKIP' 'dry run' }
        elseif ($null -eq $Ctx.CiRun) { Add-Result $Ctx $id 'SKIP' 'CI status not available' }
        elseif ($Ctx.CiRun.conclusion -eq 'success') { Add-Result $Ctx $id 'PASS' ('{0}: passed in CI run {1}' -f $ciProven[$id], $Ctx.CiRun.databaseId) }
        else { Add-Result $Ctx $id 'FAIL' ('{0}: CI run not green (see CI section)' -f $ciProven[$id]) }
    }

    $deviceClaims = @('M05.device.model', 'M05.device.metrics', 'M05.device.tall-strip', 'M05.device.overlay', 'M05.app.screens')
    if ($Ctx.DryRun) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'dry run' }; return }
    if (-not $DeviceReady) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'phone not ready (see environment problems)' }; return }

    $pkg = $Ctx.Package
    $shotDir = "/sdcard/Android/data/$pkg/files/checker"
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")

    # One instrumentation run for the class. A detector it downloads stays for the M06 and M07 tests; the last class that
    # needs models (M07) removes everything the tests installed. mtlNetwork lets it download from Hugging Face through the app.
    $cls = 'dev.rrachitp.mtl.DetectionDeviceTest'
    $res = Invoke-InstrumentedClass $Ctx $cls @{ mtlNetwork = 'true'; mtlKeepModels = 'true' }

    # --- where the model came from ---
    $model = Get-M05Json $Ctx 'M05-model.json'
    if ($null -eq $model) {
        Add-InstrumentedResult $Ctx 'M05.device.model' $cls 'fixturePagesMeetPrecisionAndRecall' 'detector available on the phone'
    } elseif ($model.source -eq 'download') {
        Add-Number $Ctx 'detectorDownloadMs' ([double]$model.downloadMs) 'ms'
        Add-Result $Ctx 'M05.device.model' 'PASS' ('downloaded the detector from {0} in {1} ms ({2} bytes), SHA-256 checked' -f $model.host, $model.downloadMs, $model.bytes)
    } else {
        Add-Result $Ctx 'M05.device.model' 'PASS' ('detector already on the phone ({0}, {1} bytes, SHA-256 current)' -f $model.source, $model.bytes)
    }

    # --- AC: detection metrics recorded (on the phone, the app's own path: BitmapRegionDecoder, XNNPACK) ---
    $det = Get-M05Json $Ctx 'M05-detect.json'
    $detOk = $res.ContainsKey('fixturePagesMeetPrecisionAndRecall') -and $res['fixturePagesMeetPrecisionAndRecall'].Status -eq 'PASS'
    if ($det) {
        Add-Number $Ctx 'detectPrecision' ([double]$det.metrics.all.precision) ''
        Add-Number $Ctx 'detectRecall' ([double]$det.metrics.all.recall) ''
        # Five looks at a page instead of one since 1.11.7 (ADR 0017): a new name, so that it is not compared with the old numbers.
        Add-Number $Ctx 'detectFiveLooksMsPerPage' ([double]$det.medianMsPerPage) 'ms'
        $detail = ('{0} fixture pages on {1}: {2}; median {3} ms/page (max {4})' -f $det.pages, $det.accelerator, (Format-M05Metrics $det.metrics), $det.medianMsPerPage, $det.maxMsPerPage)
        $okNumbers = [double]$det.metrics.all.precision -ge 0.9 -and [double]$det.metrics.all.recall -ge 0.9 -and [double]$det.metrics.bubble.recall -ge 0.95
        if ($detOk -and $okNumbers) { Add-Result $Ctx 'M05.device.metrics' 'PASS' $detail }
        else { Add-Result $Ctx 'M05.device.metrics' 'FAIL' ($detail + ' (limits: all P and R >= 0.9, bubble R >= 0.95)') }
    } else {
        Add-InstrumentedResult $Ctx 'M05.device.metrics' $cls 'fixturePagesMeetPrecisionAndRecall' 'fixture precision/recall'
    }

    # --- AC: a 1080 x 20000 strip processes without an out-of-memory error ---
    $tall = Get-M05Json $Ctx 'M05-tallstrip.json'
    $tallOk = $res.ContainsKey('aTallStripProcessesWithoutRunningOutOfMemory') -and $res['aTallStripProcessesWithoutRunningOutOfMemory'].Status -eq 'PASS'
    if ($tall) {
        $growth = [double]$tall.peakPssMb - [double]$tall.pssBeforeMb
        Add-Number $Ctx 'tallStripMs' ([double]$tall.totalMs) 'ms'
        Add-Number $Ctx 'tallStripPssGrowthMb' $growth 'MB'
        Add-Number $Ctx 'tallStripPeakMb' ([double]$tall.peakPssMb) 'MB'
        $detail = ('{0} x {1} strip in {2} tiles, {3} ms on {4}: peak tile {5} MB, PSS {6} -> peak {7} MB (+{8:N1}), {9} bubbles; {10}' -f
            $tall.width, $tall.height, $tall.tiles, $tall.totalMs, $tall.accelerator, $tall.peakTileMb, $tall.pssBeforeMb, $tall.peakPssMb, $growth, $tall.bubbles, (Format-M05Metrics $tall.metrics))
        if ($tallOk -and $growth -lt 500 -and [double]$tall.peakTileMb -le 6.3) { Add-Result $Ctx 'M05.device.tall-strip' 'PASS' $detail }
        else { Add-Result $Ctx 'M05.device.tall-strip' 'FAIL' ($detail + ' (limits: test passes, PSS growth < 500 MB, one tile <= 6.3 MB)') }
    } else {
        Add-InstrumentedResult $Ctx 'M05.device.tall-strip' $cls 'aTallStripProcessesWithoutRunningOutOfMemory' '1080 x 20000 strip without running out of memory'
    }

    Add-InstrumentedResult $Ctx 'M05.device.overlay' $cls 'overlayShowsBoxesOnTheSamplePage' 'Settings > Advanced > Detection overlay shows boxes on the sample page'

    # --- screenshots + JSON -> evidence zip ---
    $listing = Invoke-AdbShell $Ctx "ls $shotDir"
    $names = @($listing.Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match '^M05-[A-Za-z0-9._-]+\.(png|json)$' })
    $pulled = 0
    foreach ($n in $names) {
        $local = Join-Path $Ctx.EvidenceDir $n
        [void](Invoke-Adb $Ctx 'pull' "$shotDir/$n" $local)
        if ((Test-Path $local) -and $n.EndsWith('.png')) { $pulled++ }
    }
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")
    if ($pulled -ge 1) { Add-Result $Ctx 'M05.app.screens' 'PASS' ("{0} screenshot(s) in evidence zip (detection overlay)" -f $pulled) }
    else { Add-Result $Ctx 'M05.app.screens' 'FAIL' 'no M05 screenshot saved by the device tests (expected the detection overlay)' }
}
