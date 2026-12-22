# M09 Text removal checks. Dot-sourced by check.ps1; adds one result per claim in manifests/M09.json.

function Get-M09Json {
    param($Ctx, [string]$Name)
    $r = Invoke-AdbShell $Ctx ("cat /sdcard/Android/data/{0}/files/checker/{1}" -f $Ctx.Package, $Name)
    if ($r.ExitCode -ne 0 -or $r.Output -notmatch '^\s*\{') { return $null }
    try { return ($r.Output | ConvertFrom-Json) } catch { return $null }
}

function Format-M09Score {
    param([string]$Label, $S)
    return ('{0} ({1} texts): {2}% of the lettering left, average error {3} of 255' -f $Label, $S.texts, $S.leftPct, $S.error)
}

function Invoke-MilestoneM09 {
    param($Ctx, $Manifest, [bool]$DeviceReady)

    # --- claims proven by CI on every push (JVM incl. the real model, Robolectric, screenshots; emulators API 31 + 36) ---
    $ciProven = [ordered]@{
        'M09.model.pinned'   = 'ModelManifestTest#inpaintingEntryIsPinnedAndMatchesTheTestModelScript (pinned Hugging Face revision, Apache-2.0, SHA-256)'
        'M09.mask'           = 'TextMaskerTest: letters, furigana, outline kept, plain ground against artwork'
        'M09.fill.flat'      = 'TextMaskerTest#plainGroundComesBackExactly + InpaintAccuracyTest: white, grey, black, tinted, shaded'
        'M09.fill.pattern'   = 'PageCleanerTest: screentone and hatching continued exactly, smooth transition elsewhere'
        'M09.windows'        = 'PageCleanerTest: tiles with context, shared windows, half size for large pages, mirrored small ones, a 12000 px strip never decoded whole'
        'M09.cleaner'        = 'PageCleanerTest: model only for artwork that does not repeat, grey pages stay grey, memory refusal, cancellation'
        'M09.service'        = 'InpaintServiceTest: a page is cleaned also when the model is missing, refused or broken; the model is always closed'
        'M09.quality.ci'     = 'InpaintAccuracyTest: both settings on the fixture set, compared with pages drawn without text (artifact inpaint-metrics)'
        'M09.before-after'   = 'BeforeAfterTest: 4 fixture pages before and after (artifact screenshots, M09_before_after_*)'
        'M09.setting'        = 'PipelineSettingsTest: Fast by default since M10 (Best before), choice remembered'
        'M09.ui.pipeline'    = 'PipelineScreenTest: Settings > Pipeline'
        'M09.ui.overlay'     = 'CleaningTest: remove the text, before and after, why the model was not used'
        'M09.screens.matrix' = 'ScreenshotMatrixTest (54 renders): 3 new M09 screens x 18, no clipped text'
        'M09.ci.emulator'    = 'InpaintDeviceTest: API 31 + 36'
        'M09.checker.m09'    = 'FakeDevice.Tests.ps1 runs 1 and 2: M09 numbers, bad quality and memory failures'
    }
    foreach ($id in $ciProven.Keys) {
        if ($Ctx.DryRun) { Add-Result $Ctx $id 'SKIP' 'dry run' }
        elseif ($null -eq $Ctx.CiRun) { Add-Result $Ctx $id 'SKIP' 'CI status not available' }
        elseif ($Ctx.CiRun.conclusion -eq 'success') { Add-Result $Ctx $id 'PASS' ('{0}: passed in CI run {1}' -f $ciProven[$id], $Ctx.CiRun.databaseId) }
        else { Add-Result $Ctx $id 'FAIL' ('{0}: CI run not green (see CI section)' -f $ciProven[$id]) }
    }

    $deviceClaims = @('M09.device.model', 'M09.device.fast', 'M09.device.best', 'M09.device.memory', 'M09.device.accelerator', 'M09.device.setting', 'M09.device.overlay', 'M09.app.screens')
    if ($Ctx.DryRun) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'dry run' }; return }
    if (-not $DeviceReady) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'phone not ready (see environment problems)' }; return }

    $shotDir = "/sdcard/Android/data/$($Ctx.Package)/files/checker"
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")

    # This class gets (or downloads) three models and removes the ones it installed itself.
    $cls = 'dev.rrachitp.mtl.InpaintDeviceTest'
    $res = Invoke-InstrumentedClass $Ctx $cls @{ mtlNetwork = 'true' }
    $fastTest = 'fastSettingOnTheFixturePages'
    $bestTest = 'bestSettingOnTheFixturePages'

    $model = Get-M09Json $Ctx 'M09-model.json'
    if ($null -eq $model) {
        Add-InstrumentedResult $Ctx 'M09.device.model' $cls $bestTest 'text removal model available on the phone'
    } elseif ($model.source -eq 'download') {
        Add-Number $Ctx 'inpaintDownloadMs' ([double]$model.downloadMs) 'ms'
        Add-Result $Ctx 'M09.device.model' 'PASS' ('downloaded the text removal model from {0} in {1} ms ({2} bytes), SHA-256 checked' -f $model.host, $model.downloadMs, $model.bytes)
    } else {
        Add-Result $Ctx 'M09.device.model' 'PASS' ('text removal model already on the phone ({0}, {1} bytes, SHA-256 current)' -f $model.source, $model.bytes)
    }

    # --- AC: speed per page for both paths ---
    $fast = Get-M09Json $Ctx 'M09-fast.json'
    if ($fast) {
        Add-Number $Ctx 'inpaintPlainMsPerPage' ([double]$fast.plainMsPerPage) 'ms'
        Add-Number $Ctx 'inpaintPatternMsPerPage' ([double]$fast.artworkMsPerPage) 'ms'
        Add-Number $Ctx 'inpaintPlainError' ([double]$fast.plain.error) ''
        Add-Number $Ctx 'inpaintFastError' ([double]$fast.artwork.error) ''
        $detail = ('{0} fixture pages without a model: plain bubbles {1} ms a page, artwork {2} ms a page; {3}; {4}' -f
            $fast.pages, $fast.plainMsPerPage, $fast.artworkMsPerPage, (Format-M09Score 'plain' $fast.plain), (Format-M09Score 'artwork' $fast.artwork))
        Add-InstrumentedResult $Ctx 'M09.device.fast' $cls $fastTest $detail
    } else {
        Add-InstrumentedResult $Ctx 'M09.device.fast' $cls $fastTest 'speed and quality without a model'
    }

    $best = Get-M09Json $Ctx 'M09-best.json'
    if ($best) {
        Add-Number $Ctx 'inpaintModelMsPerPage' ([double]$best.artworkMsPerPage) 'ms'
        Add-Number $Ctx 'inpaintMsPerWindow' ([double]$best.msPerWindow) 'ms'
        Add-Number $Ctx 'inpaintBestError' ([double]$best.artwork.error) ''
        Add-Number $Ctx 'inpaintPeakMb' ([double]$best.peakMb) 'MB'
        $bestOk = $res.ContainsKey($bestTest) -and $res[$bestTest].Status -eq 'PASS'
        $detail = ('{0} fixture pages with {1} on {2}: {3} ms a page for artwork ({4} model windows, {5} ms each), {6} ms a page in all, loaded in {7} ms; {8}; {9}' -f
            $best.pages, $best.modelId, $best.accelerator, $best.artworkMsPerPage, $best.windows, $best.msPerWindow, $best.totalMsPerPage, $best.loadMs, (Format-M09Score 'plain' $best.plain), (Format-M09Score 'artwork' $best.artwork))
        if ($bestOk) { Add-Result $Ctx 'M09.device.best' 'PASS' $detail }
        else {
            $lines = @()
            if ($res.ContainsKey($bestTest) -and $res[$bestTest].Stack) { $lines = @(($res[$bestTest].Stack -split "`n") | Select-Object -First 8) }
            Add-Result $Ctx 'M09.device.best' 'FAIL' ($detail + ' (limits: plain 0.5% left, artwork 6% left and error 18, model closed, the test passes)') $lines
        }
        $kept = [double]$best.afterMb - [double]$best.startMb
        $mem = ('PSS {0} MB at the start, {1} MB peak, {2} MB after the pages ({3:N1} MB more)' -f $best.startMb, $best.peakMb, $best.afterMb, $kept)
        if ([double]$best.peakMb -le 1800 -and $kept -le 150) { Add-Result $Ctx 'M09.device.memory' 'PASS' $mem }
        else { Add-Result $Ctx 'M09.device.memory' 'FAIL' ($mem + ' (limits: 1800 MB peak, 150 MB kept)') }
    } else {
        Add-InstrumentedResult $Ctx 'M09.device.best' $cls $bestTest 'speed and quality with the model'
        Add-InstrumentedResult $Ctx 'M09.device.memory' $cls $bestTest 'memory with the model'
    }

    # --- which processor path is faster for this model (decides fasterOnCpu in the model list) ---
    $acc = Get-M09Json $Ctx 'M09-accelerators.json'
    $accDetail = 'the model paints the same picture on both'
    if ($acc -and $acc.PSObject.Properties['XNNPACK'] -and $acc.PSObject.Properties['CPU']) {
        Add-Number $Ctx 'inpaintXnnpackMs' ([double]$acc.XNNPACK) 'ms'
        Add-Number $Ctx 'inpaintCpuMs' ([double]$acc.CPU) 'ms'
        $accDetail = ('one window: XNNPACK {0} ms, CPU {1} ms; both paint the same picture' -f $acc.XNNPACK, $acc.CPU)
    } elseif ($acc) { $accDetail = 'only one of XNNPACK and CPU could load the model' }
    Add-InstrumentedResult $Ctx 'M09.device.accelerator' $cls 'theModelOnXnnpackAndOnTheCpu' $accDetail

    Add-InstrumentedResult $Ctx 'M09.device.setting' $cls 'theQualityIsChosenAndSaved' 'Settings > Pipeline: Fast chosen on the screen and saved (then your own choice restored)'
    Add-InstrumentedResult $Ctx 'M09.device.overlay' $cls 'overlayRemovesTheTextOfTheSamplePage' 'Detection overlay: found, read and removed the text of the sample page'

    # --- screenshots + JSON -> evidence zip ---
    $listing = Invoke-AdbShell $Ctx "ls $shotDir"
    $names = @($listing.Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match '^M09-[A-Za-z0-9._-]+\.(png|json)$' })
    $pulled = 0
    foreach ($n in $names) {
        $local = Join-Path $Ctx.EvidenceDir $n
        [void](Invoke-Adb $Ctx 'pull' "$shotDir/$n" $local)
        if ((Test-Path $local) -and $n.EndsWith('.png')) { $pulled++ }
    }
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")
    if ($pulled -ge 3) { Add-Result $Ctx 'M09.app.screens' 'PASS' ("{0} screenshots in evidence zip (Pipeline settings, text removal, cleaned page)" -f $pulled) }
    else { Add-Result $Ctx 'M09.app.screens' 'FAIL' ("{0} of 3 M09 screenshots saved by the device tests" -f $pulled) }
}
