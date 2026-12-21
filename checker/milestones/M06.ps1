# M06 OCR and reading order checks. Dot-sourced by check.ps1; adds one result per claim in manifests/M06.json.

function Get-M06Json {
    param($Ctx, [string]$Name)
    $r = Invoke-AdbShell $Ctx ("cat /sdcard/Android/data/{0}/files/checker/{1}" -f $Ctx.Package, $Name)
    if ($r.ExitCode -ne 0 -or $r.Output -notmatch '^\s*\{') { return $null }
    try { return ($r.Output | ConvertFrom-Json) } catch { return $null }
}

function Format-M06Rate {
    param([string]$Label, $R)
    return ('{0} {1:N2}% ({2} wrong of {3} characters, {4}/{5} bubbles exact)' -f $Label, (100 * [double]$R.cer), $R.errors, $R.characters, $R.exact, $R.blocks)
}

function Invoke-MilestoneM06 {
    param($Ctx, $Manifest, [bool]$DeviceReady)

    # --- claims proven by CI on every push (JVM incl. the real models, Robolectric, screenshots; emulators API 31 + 36) ---
    $ciProven = [ordered]@{
        'M06.model.pinned'      = 'ModelManifestTest#ocrEntryIsPinnedAndMatchesTheTestModelScript (pinned Hugging Face revision, Apache-2.0, SHA-256)'
        'M06.recognizer'        = 'RecognizerTest (dictionary size, CTC decoding, model input, error-rate metric)'
        'M06.lines'             = 'LineFinderTest (vertical/horizontal lines, furigana left out, outlines and screentone ignored, light on dark)'
        'M06.page-reader'       = 'PageReaderTest (blocks in order, override, unreadable regions dropped, memory refusal, cancellation)'
        'M06.reading-order'     = 'ReadingOrderTest (panels from gutters and bubble order on every fixture layout)'
        'M06.reading.rules'     = 'ReadingRulesTest (automatic direction; the series override always wins)'
        'M06.language'          = 'LanguageDetectorTest (Japanese, simplified, traditional, shared characters)'
        'M06.fixtures'          = 'OcrAccuracyTest reads the OCR fixture set (10 pages, true text, line boxes, panels, order)'
        'M06.cer.ci'            = 'OcrAccuracyTest (real models on the CI JVM: error rate per language, reading order; artifact ocr-metrics)'
        'M06.db.series-setting' = 'DatabaseMigrationTest (schema 1 to 2) + LibraryRepositoryTest#readingOrderIsKeptPerSeriesAcrossRescans'
        'M06.ui.reading-order'  = 'LibraryScreenTest#readingOrderCanBeOverridden'
        'M06.ui.overlay-read'   = 'OverlayTest#readTextIsNumberedInReadingOrder'
        'M06.screens.matrix'    = 'ScreenshotMatrixTest (3 new M06 screens x 18 = 54 renders, no clipped text)'
        'M06.ci.emulator'       = 'Emulator tests API 31 + 36 (OcrDeviceTest with both models from the test APK, ReadingOrderDeviceTest)'
        'M06.checker.m06'       = 'FakeDevice.Tests.ps1 runs 1 + 2 (M06 numbers, error-rate and order failures)'
    }
    foreach ($id in $ciProven.Keys) {
        if ($Ctx.DryRun) { Add-Result $Ctx $id 'SKIP' 'dry run' }
        elseif ($null -eq $Ctx.CiRun) { Add-Result $Ctx $id 'SKIP' 'CI status not available' }
        elseif ($Ctx.CiRun.conclusion -eq 'success') { Add-Result $Ctx $id 'PASS' ('{0}: passed in CI run {1}' -f $ciProven[$id], $Ctx.CiRun.databaseId) }
        else { Add-Result $Ctx $id 'FAIL' ('{0}: CI run not green (see CI section)' -f $ciProven[$id]) }
    }

    $deviceClaims = @('M06.device.model', 'M06.device.cer', 'M06.device.order', 'M06.device.override', 'M06.device.overlay', 'M06.device.reading-choice', 'M06.app.screens')
    if ($Ctx.DryRun) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'dry run' }; return }
    if (-not $DeviceReady) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'phone not ready (see environment problems)' }; return }

    $shotDir = "/sdcard/Android/data/$($Ctx.Package)/files/checker"
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")

    # One run for the class: it gets (or downloads) the two models once; M07 removes the ones the tests installed.
    $cls = 'dev.rrachitp.mtl.OcrDeviceTest'
    $res = Invoke-InstrumentedClass $Ctx $cls @{ mtlNetwork = 'true'; mtlKeepModels = 'true' }
    $main = 'fixturePagesAreReadInOrder'

    # --- where the OCR model came from ---
    $model = Get-M06Json $Ctx 'M06-model.json'
    if ($null -eq $model) {
        Add-InstrumentedResult $Ctx 'M06.device.model' $cls $main 'text recognition model available on the phone'
    } elseif ($model.source -eq 'download') {
        Add-Number $Ctx 'ocrDownloadMs' ([double]$model.downloadMs) 'ms'
        Add-Result $Ctx 'M06.device.model' 'PASS' ('downloaded the text recognition model from {0} in {1} ms ({2} bytes), SHA-256 checked' -f $model.host, $model.downloadMs, $model.bytes)
    } else {
        Add-Result $Ctx 'M06.device.model' 'PASS' ('text recognition model already on the phone ({0}, {1} bytes, SHA-256 current)' -f $model.source, $model.bytes)
    }

    # --- AC: character error rate per language; AC: reading order ---
    $ocr = Get-M06Json $Ctx 'M06-ocr.json'
    if ($ocr) {
        $rates = $ocr.rates
        $langs = [ordered]@{ 'ja' = 'Japanese'; 'zh-Hans' = 'simplified Chinese'; 'zh-Hant' = 'traditional Chinese'; 'all' = 'all' }
        $short = @{ 'ja' = 'ocrCerJaPct'; 'zh-Hans' = 'ocrCerHansPct'; 'zh-Hant' = 'ocrCerHantPct'; 'all' = 'ocrCerAllPct' }
        $parts = @(); $cerOk = $true
        foreach ($k in $langs.Keys) {
            $r = $rates.$k
            $parts += Format-M06Rate $langs[$k] $r
            Add-Number $Ctx $short[$k] (100 * [double]$r.cer) '%'
            if ([double]$r.cer -gt 0.05) { $cerOk = $false }
        }
        $growth = [double]$ocr.peakPssMb - [double]$ocr.pssBeforeMb
        Add-Number $Ctx 'ocrMsPerPage' ([double]$ocr.medianMsPerPage) 'ms'
        Add-Number $Ctx 'ocrPssGrowthMb' $growth 'MB'
        $detail = ('{0} fixture pages on {1}: {2}; median {3} ms/page (max {4}), load {5} ms, PSS {6} -> peak {7} MB' -f
            $ocr.pages, $ocr.accelerator, ($parts -join '; '), $ocr.medianMsPerPage, $ocr.maxMsPerPage, $ocr.loadMs, $ocr.pssBeforeMb, $ocr.peakPssMb)
        if ($cerOk) { Add-Result $Ctx 'M06.device.cer' 'PASS' $detail }
        else { Add-Result $Ctx 'M06.device.cer' 'FAIL' ($detail + ' (limit: 5% per language)') }

        $share = 100 * [double]$ocr.pairsInOrder / [Math]::Max(1, [int]$ocr.pairs)
        Add-Number $Ctx 'ocrOrderPct' $share '%'
        $orderDetail = ('{0} of {1} bubble pairs in the right order ({2:N1}%), language or direction wrong on {3} page(s)' -f $ocr.pairsInOrder, $ocr.pairs, $share, $ocr.wrongPages)
        $testOk = $res.ContainsKey($main) -and $res[$main].Status -eq 'PASS'
        if ($share -ge 98 -and [int]$ocr.wrongPages -eq 0 -and ($testOk -or -not $cerOk)) { Add-Result $Ctx 'M06.device.order' 'PASS' $orderDetail }
        else {
            $lines = @()
            if ($res.ContainsKey($main) -and $res[$main].Stack) { $lines = @(($res[$main].Stack -split "`n") | Select-Object -First 8) }
            Add-Result $Ctx 'M06.device.order' 'FAIL' ($orderDetail + ' (limits: 98% of pairs, every page''s language and direction, the test passes)') $lines
        }
    } else {
        Add-InstrumentedResult $Ctx 'M06.device.cer' $cls $main 'error rate per language'
        Add-InstrumentedResult $Ctx 'M06.device.order' $cls $main 'reading order'
    }

    Add-InstrumentedResult $Ctx 'M06.device.override' $cls 'theSeriesOverrideReversesTheOrder' 'the same page read left to right starts at the other side'
    Add-InstrumentedResult $Ctx 'M06.device.overlay' $cls 'overlayReadsTheSamplePage' 'Detection overlay > Read the text: Japanese, right to left'
    Add-InstrumentedResult $Ctx 'M06.device.reading-choice' 'dev.rrachitp.mtl.ReadingOrderDeviceTest' 'readingOrderIsChosenPerSeries' 'reading order changed on the Series screen and saved'

    # --- screenshots + JSON -> evidence zip ---
    $listing = Invoke-AdbShell $Ctx "ls $shotDir"
    $names = @($listing.Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match '^M06-[A-Za-z0-9._-]+\.(png|json)$' })
    $pulled = 0
    foreach ($n in $names) {
        $local = Join-Path $Ctx.EvidenceDir $n
        [void](Invoke-Adb $Ctx 'pull' "$shotDir/$n" $local)
        if ((Test-Path $local) -and $n.EndsWith('.png')) { $pulled++ }
    }
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")
    if ($pulled -ge 2) { Add-Result $Ctx 'M06.app.screens' 'PASS' ("{0} screenshots in evidence zip (text read on the overlay, reading order of a series)" -f $pulled) }
    else { Add-Result $Ctx 'M06.app.screens' 'FAIL' ("{0} of 2 M06 screenshots saved by the device tests" -f $pulled) }
}
