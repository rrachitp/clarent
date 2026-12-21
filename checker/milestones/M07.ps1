# M07 Translation core and Gemini provider checks. Dot-sourced by check.ps1; adds one result per claim in manifests/M07.json.

function Get-M07Json {
    param($Ctx, [string]$Name)
    $r = Invoke-AdbShell $Ctx ("cat /sdcard/Android/data/{0}/files/checker/{1}" -f $Ctx.Package, $Name)
    if ($r.ExitCode -ne 0 -or $r.Output -notmatch '^\s*\{') { return $null }
    try { return ($r.Output | ConvertFrom-Json) } catch { return $null }
}

function Invoke-MilestoneM07 {
    param($Ctx, $Manifest, [bool]$DeviceReady)

    # --- claims proven by CI on every push (JVM, Robolectric, screenshots; emulators API 31 + 36) ---
    $ciProven = [ordered]@{
        'M07.api.provider'         = 'ProviderChainTest: fallback on every failure, pauses, cancellation, context across pages'
        'M07.api.prompt'           = 'PromptBuilderTest: pages as JSON data, context, glossary, honorifics, length hints, hostile text'
        'M07.api.answer-check'     = 'AnswerCheckTest: every kind of bad answer named, one repair request'
        'M07.gemini.requests'      = 'GeminiProviderTest: documented request, key only in the header, no redirects, cancellation'
        'M07.gemini.errors'        = 'GeminiProviderTest: backoff, Retry-After, every documented error code'
        'M07.gemini.models'        = 'GeminiModelsTest + GeminiProviderTest: text models only, groups, default, 24 h reuse, paging'
        'M07.gemini.retired-model' = 'GeminiProviderTest#aRetiredChosenModelAsksForAnother + TranslationScreenTest#aRetiredModelIsNamedAndOffersThePicker: clear message and picker prompt'
        'M07.key.logs'             = 'GeminiProviderTest#neitherTheKeyNorPageTextReachesLogsOrCrashFiles + RedactorTest + SecretStoreTest: key and page text in no log or crash file'
        'M07.key.backup'           = 'BackupRulesTest: cloud backup and device transfer leave everything out'
        'M07.key.store'            = 'SecretStoreTest: ciphertext only, lost Keystore key, refused write'
        'M07.offline.gate'         = 'OfflineModeTest + ModelDownloaderTest#offlineModeIsNamedAsTheReason: new and running calls, redirects, no way around it'
        'M07.usage'                = 'TranslationSettingsTest: per day and in total'
        'M07.ui.translation'       = 'TranslationScreenTest: key field, picker, test, failures in words'
        'M07.ui.offline'           = 'MoreScreenTest: switch and its text'
        'M07.screens.matrix'       = 'ScreenshotMatrixTest (144 renders): 8 new M07 screens x 18, no clipped text'
        'M07.ci.emulator'          = 'TranslationDeviceTest, OcrPerformanceDeviceTest: API 31 + 36'
        'M07.fix.keys'             = 'GeminiProviderTest + TranslationScreenTest: several keys, automatic switching, order, resting, first M07 key kept'
        'M07.fix.download-stall'   = 'QuickRetriesTest + emulator tests: quick retries, models kept between test classes'
        'M07.fix.cpu-models'       = 'ModelManifestTest + ModelRuntimeTest: both vision models open on CPU'
        'M07.fix.checker-progress' = 'FakeDevice.Tests.ps1 runs 1 and 1j: running tests and progress shown live, account problems are not app failures'
        'M07.fix.dead-connection'  = 'DeadConnectionTest + QuickRetriesTest: a silently dead connection is dropped after 15 s, never used again, and the download continues'
        'M07.fix.tall-strip-peak'  = 'FakeDevice.Tests.ps1 runs 1 and 1k: the tall strip is compared by its memory peak, not by the growth from a varying start'
        'M07.fix.string-names'     = 'StringNamesTest: every string name belongs to one module'
        'M07.checker.m07'          = 'FakeDevice.Tests.ps1 runs 1, 1h and 2: M07 numbers, growth failure, cloud test on request'
    }
    foreach ($id in $ciProven.Keys) {
        if ($Ctx.DryRun) { Add-Result $Ctx $id 'SKIP' 'dry run' }
        elseif ($null -eq $Ctx.CiRun) { Add-Result $Ctx $id 'SKIP' 'CI status not available' }
        elseif ($Ctx.CiRun.conclusion -eq 'success') { Add-Result $Ctx $id 'PASS' ('{0}: passed in CI run {1}' -f $ciProven[$id], $Ctx.CiRun.databaseId) }
        else { Add-Result $Ctx $id 'FAIL' ('{0}: CI run not green (see CI section)' -f $ciProven[$id]) }
    }

    $deviceClaims = @('M07.device.key', 'M07.device.offline', 'M07.device.screen', 'M07.device.ocr-accelerator', 'M07.device.ocr-memory', 'M07.app.screens', 'M07.cloud.gemini', 'M07.fix.failed-download-cleared')
    if ($Ctx.DryRun) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'dry run' }; return }
    if (-not $DeviceReady) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'phone not ready (see environment problems)' }; return }

    $shotDir = "/sdcard/Android/data/$($Ctx.Package)/files/checker"
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")

    # --- key, offline mode, screen; one real translation only with -WithCloud ---
    $cls = 'dev.rrachitp.mtl.TranslationDeviceTest'
    $testArgs = @{}
    if ($Ctx.WithCloud) { $testArgs['mtlCloud'] = 'true' }
    $res = Invoke-InstrumentedClass $Ctx $cls $testArgs
    $key = Get-M07Json $Ctx 'M07-key.json'
    $keyDetail = 'encrypted by Android Keystore; not found in the clear in any app file, log or crash file'
    if ($key) { $keyDetail += (' ({0} files searched, stored and read back in {1} ms)' -f $key.filesSearched, $key.roundTripMs) }
    Add-InstrumentedResult $Ctx 'M07.device.key' $cls 'aKeyIsStoredEncryptedAndAppearsInNoFile' $keyDetail
    Add-InstrumentedResult $Ctx 'M07.device.offline' $cls 'offlineModeBlocksEverything' 'More > Offline mode: Gemini and model downloads refused, Translation screen says so'
    Add-InstrumentedResult $Ctx 'M07.device.screen' $cls 'translationScreenOpens' 'Settings > Translation: key, honorifics and token use shown'

    $cloudTest = 'geminiTranslatesWithTheSavedKey'
    $cloud = Get-M07Json $Ctx 'M07-gemini.json'
    if (-not $Ctx.WithCloud) {
        Add-Result $Ctx 'M07.cloud.gemini' 'SKIP' 'optional: save a Gemini key in the app, then run check.ps1 -WithCloud'
    } elseif ($res.ContainsKey($cloudTest) -and $res[$cloudTest].Status -eq 'SKIP') {
        $why = 'no Gemini key saved in the app (Settings > Translation)'
        if ($res[$cloudTest].Stack -match 'no key can translate right now: ([^\r\n]+)') {
            $why = ('Google refused every saved key, the app itself works: {0}. PAYMENT_NEEDED = no credit left, QUOTA_USED_UP = daily limit' -f $Matches[1])
        } elseif ($res[$cloudTest].Stack -match 'Google: (\w+)') { $why = ('Google refused the key: {0}' -f $Matches[1]) }
        Add-Result $Ctx 'M07.cloud.gemini' 'SKIP' $why
    } else {
        $cloudDetail = 'one line translated'
        if ($cloud) {
            Add-Number $Ctx 'geminiMs' ([double]$cloud.ms) 'ms'
            $cloudDetail = ('"{0}" from {1} in {2} ms ({3} tokens in, {4} out, {5} request(s)); {6} text models listed' -f $cloud.english, $cloud.model, $cloud.ms, $cloud.input, $cloud.output, $cloud.requests, $cloud.models)
        }
        Add-InstrumentedResult $Ctx 'M07.cloud.gemini' $cls $cloudTest $cloudDetail
    }

    # --- same run as the M04 claim (cached when M04 ran before): a leftover failed download must not break it ---
    [void](Invoke-InstrumentedClass $Ctx 'dev.rrachitp.mtl.StorageScreenDeviceTest' @{ mtlNetwork = 'true' })
    Add-InstrumentedResult $Ctx 'M07.fix.failed-download-cleared' 'dev.rrachitp.mtl.StorageScreenDeviceTest' 'downloadCheckAndDeleteTheSelftestModel' 'a failed download is gone after a delete; the next download works'

    # --- reading speed and memory; this class also removes the models the tests installed ---
    $perfCls = 'dev.rrachitp.mtl.OcrPerformanceDeviceTest'
    $perfTest = 'readingUsesTheFasterCpuAndMemoryComesBack'
    $perfRes = Invoke-InstrumentedClass $Ctx $perfCls @{ mtlNetwork = 'true' }
    $perf = Get-M07Json $Ctx 'M07-ocr-perf.json'
    if ($perf) {
        Add-Number $Ctx 'ocrReadCpuMs' ([double]$perf.readMs) 'ms'
        Add-Number $Ctx 'detectCpuMs' ([double]$perf.detectMs) 'ms'
        Add-Number $Ctx 'ocrTruePeakMb' ([double]$perf.peakMb) 'MB'
        Add-Number $Ctx 'ocrKeptGrowthMb' ([double]$perf.growthMb) 'MB'
        $speed = ('median per page over {0} pages x {1} rounds on {2}: reading {3} ms, detection {4} ms (first run with XNNPACK: 2008 and 420 ms)' -f $perf.pages, $perf.rounds, $perf.accelerator, $perf.readMs, $perf.detectMs)
        if ($perf.accelerator -eq 'CPU') { Add-Result $Ctx 'M07.device.ocr-accelerator' 'PASS' $speed }
        else { Add-Result $Ctx 'M07.device.ocr-accelerator' 'FAIL' ($speed + '; expected CPU, the faster one') }
        $after = (@($perf.afterMb) | ForEach-Object { '{0}' -f $_ }) -join ', '
        $memDetail = ('PSS {0} MB at the start, {1} MB true peak while working; after a collection, per round: {2} MB (growth {3} MB)' -f $perf.startMb, $perf.peakMb, $after, $perf.growthMb)
        $perfOk = $perfRes.ContainsKey($perfTest) -and $perfRes[$perfTest].Status -eq 'PASS'
        if ($perfOk) { Add-Result $Ctx 'M07.device.ocr-memory' 'PASS' $memDetail }
        else {
            $lines = @()
            if ($perfRes.ContainsKey($perfTest) -and $perfRes[$perfTest].Stack) { $lines = @(($perfRes[$perfTest].Stack -split "`n") | Select-Object -First 8) }
            Add-Result $Ctx 'M07.device.ocr-memory' 'FAIL' ($memDetail + ' (limits: growth < 48 MB, every model closed, the test passes)') $lines
        }
    } else {
        Add-InstrumentedResult $Ctx 'M07.device.ocr-accelerator' $perfCls $perfTest 'reading speed compared'
        Add-InstrumentedResult $Ctx 'M07.device.ocr-memory' $perfCls $perfTest 'memory comes back'
    }

    # --- screenshots + JSON -> evidence zip ---
    $listing = Invoke-AdbShell $Ctx "ls $shotDir"
    $names = @($listing.Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match '^M07-[A-Za-z0-9._-]+\.(png|json)$' })
    $pulled = 0
    foreach ($n in $names) {
        $local = Join-Path $Ctx.EvidenceDir $n
        [void](Invoke-Adb $Ctx 'pull' "$shotDir/$n" $local)
        if ((Test-Path $local) -and $n.EndsWith('.png')) { $pulled++ }
    }
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")
    if ($pulled -ge 2) { Add-Result $Ctx 'M07.app.screens' 'PASS' ("{0} screenshots in evidence zip (offline mode, Translation settings)" -f $pulled) }
    else { Add-Result $Ctx 'M07.app.screens' 'FAIL' ("{0} of 2 M07 screenshots saved by the device tests" -f $pulled) }
}
