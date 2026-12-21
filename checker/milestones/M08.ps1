# M08 On-device LLM provider checks. Dot-sourced by check.ps1; adds one result per claim in manifests/M08.json.

function Get-M08Json {
    param($Ctx, [string]$Name)
    $r = Invoke-AdbShell $Ctx ("cat /sdcard/Android/data/{0}/files/checker/{1}" -f $Ctx.Package, $Name)
    if ($r.ExitCode -ne 0 -or $r.Output -notmatch '^\s*\{') { return $null }
    try { return ($r.Output | ConvertFrom-Json) } catch { return $null }
}

# Runs before the first milestone, so that nobody has to wait for the question. The answer is used in Invoke-MilestoneM08.
function Invoke-PrepareM08 {
    param($Ctx)
    $Ctx | Add-Member -NotePropertyName LlmDownload -NotePropertyValue $false -Force
    foreach ($id in @('gemma-4-e2b', 'gemma-4-e4b')) {
        if (@(Get-RunAsList $Ctx "no_backup/models/$id") -contains 'installed.json') { return }
    }
    if (-not $Ctx.Interactive) { return }
    Write-Host ''
    Write-Host 'ONE-TIME STEP: the on-device translation model (Gemma 4 E2B, 2.5 GB) is not on the phone yet.' -ForegroundColor Yellow
    Write-Host '  The checker can download it through the app, over Wi-Fi only. It stays on the phone; you can delete it in' -ForegroundColor Yellow
    Write-Host '  Settings > Storage. Without it, speed, memory and quality of M08 can''t be checked.' -ForegroundColor Yellow
    $answer = Read-Host 'Download it now? (y = yes, Enter = skip)'
    $Ctx.LlmDownload = ($answer -match '^\s*y')
}

function Invoke-MilestoneM08 {
    param($Ctx, $Manifest, [bool]$DeviceReady)

    # --- claims proven by CI on every push (JVM, Robolectric, screenshots, the real model; emulators API 31 + 36) ---
    $ciProven = [ordered]@{
        'M08.route'           = 'RoutingTest + TranslationSettingsTest: every route, task and connection state'
        'M08.release'         = 'RoutingTest: the model is given back when a job ends, fails or is cancelled'
        'M08.backend'         = 'OnDeviceModelTest: GPU, NPU, CPU in order; a backend that fails to load or to answer is replaced and remembered'
        'M08.crash-guard'     = 'OnDeviceModelTest: a backend that killed the app is left out at the next start'
        'M08.memory'          = 'OnDeviceModelTest: nothing is loaded without enough memory; never two models at once'
        'M08.cancel'          = 'OnDeviceModelTest + RealModelTest: a running answer stops and the model stays usable'
        'M08.split'           = 'OnDeviceProviderTest: pages cut for a small model, stuck answers halved, answers limited'
        'M08.privacy'         = 'LiteRtLmVersionTest: error texts never quote the page'
        'M08.catalog'         = 'ModelManifestTest: both models pinned, SHA-256, Apache-2.0'
        'M08.download'        = 'DownloadNotificationTest + build: notification and foreground service for big downloads'
        'M08.storage'         = 'StorageScreenTest, AppStorageTest, OnDeviceProviderTest: check, prepared data counted, limited and cleared'
        'M08.quality.ci'      = 'RealModelTest: Gemma 4 E2B translates the evaluation set on the CI machine (artifact llm-evaluation)'
        'M08.eval'            = 'OnDeviceProviderTest: scores tell good from bad, chrF equals sacrebleu'
        'M08.ui.translation'  = 'TranslationScreenTest: route, model, test, CPU fallback, missing model'
        'M08.screens.matrix'  = 'ScreenshotMatrixTest (90 renders): 5 new M08 screens x 18, no clipped text'
        'M08.ci.emulator'     = 'OnDeviceLlmDeviceTest: API 31 + 36'
        'M08.fix.gemini-503'  = 'GeminiProviderTest#anOverloadedServiceIsAskedAgainWhenItSaysSo + aLongOutageDoesNotHoldUpEveryPage: a 503 that names 30 s is waited for'
        'M08.fix.failure-reason' = 'FakeDevice.Tests.ps1 run 1n: the whole message of a failed test is in the response file'
        'M08.checker.m08'     = 'FakeDevice.Tests.ps1 runs 1, 1h, 1l, 1m and 2: M08 numbers, no model, app death, weak translations'
    }
    foreach ($id in $ciProven.Keys) {
        if ($Ctx.DryRun) { Add-Result $Ctx $id 'SKIP' 'dry run' }
        elseif ($null -eq $Ctx.CiRun) { Add-Result $Ctx $id 'SKIP' 'CI status not available' }
        elseif ($Ctx.CiRun.conclusion -eq 'success') { Add-Result $Ctx $id 'PASS' ('{0}: passed in CI run {1}' -f $ciProven[$id], $Ctx.CiRun.databaseId) }
        else { Add-Result $Ctx $id 'FAIL' ('{0}: CI run not green (see CI section)' -f $ciProven[$id]) }
    }

    $modelClaims = @('M08.device.speed', 'M08.device.memory', 'M08.device.quality', 'M08.device.unload')
    $deviceClaims = @('M08.device.library', 'M08.device.route', 'M08.fix.screen-on') + $modelClaims + @('M08.app.screens', 'M08.cloud.compare')
    if ($Ctx.DryRun) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'dry run' }; return }
    if (-not $DeviceReady) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'phone not ready (see environment problems)' }; return }

    $shotDir = "/sdcard/Android/data/$($Ctx.Package)/files/checker"
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")

    $cls = 'dev.rrachitp.mtl.OnDeviceLlmDeviceTest'
    $evalTest = 'theModelTranslatesTheEvaluationSetOnThePhone'
    $testArgs = @{}
    if ($Ctx.WithCloud) { $testArgs['mtlCloud'] = 'true' }
    if ($Ctx.PSObject.Properties.Name -contains 'LlmDownload' -and $Ctx.LlmDownload) { $testArgs['mtlLlm'] = 'true' }
    $res = Invoke-InstrumentedClass $Ctx $cls $testArgs
    $raw = Join-Path $Ctx.EvidenceDir ("instrument-{0}.txt" -f ($cls -replace '[^A-Za-z0-9]', '_'))
    $died = (Test-Path $raw) -and ((Get-Content -Raw -Encoding UTF8 $raw) -match 'Process crashed|shortMsg=')
    if ($died) {
        # A graphics driver can take the whole app down. The app then leaves the GPU out at its next start, so the second
        # run shows whether it recovers.
        Add-Warning $Ctx 'M08: the app died while the on-device model ran (graphics driver?); the test was run once more, see logcat.txt'
        $Ctx.InstrumentCache.Remove($cls)
        $res = Invoke-InstrumentedClass $Ctx $cls $testArgs
    }
    Add-InstrumentedResult $Ctx 'M08.device.library' $cls 'aBrokenModelFailsCleanlyOnEveryBackend' 'LiteRT-LM loads on this phone; a file that is no model is an error on CPU and GPU, not a crash'
    Add-InstrumentedResult $Ctx 'M08.device.route' $cls 'theRouteIsChosenAndSaved' '"Only this phone" chosen on the screen, saved, and Gemini is not asked any more'

    Add-InstrumentedResult $Ctx 'M08.fix.screen-on' $cls 'theRouteIsChosenAndSaved' 'the app window is found right after the long model test'

    # --- speed, memory, quality ---
    $llm = Get-M08Json $Ctx 'M08-llm.json'
    if ($llm) {
        Add-Number $Ctx 'llmTokensPerSecond' ([double]$llm.tokensPerSecond) 'tokens/s'
        Add-Number $Ctx 'llmPromptTokensPerSecond' ([double]$llm.promptTokensPerSecond) 'tokens/s'
        if ($null -ne $llm.cpuTokensPerSecond) { Add-Number $Ctx 'llmCpuTokensPerSecond' ([double]$llm.cpuTokensPerSecond) 'tokens/s' }
        Add-Number $Ctx 'llmLoadMs' ([double]$llm.loadMs) 'ms'
        Add-Number $Ctx 'llmMsPerPage' ([double]$llm.msPerPage) 'ms'
        Add-Number $Ctx 'llmPeakMb' ([double]$llm.peakMb) 'MB'
        Add-Number $Ctx 'llmFreeDropMb' ([double]$llm.freeDropMb) 'MB'
        Add-Number $Ctx 'llmChrf' ([double]$llm.chrf) ''
        Add-Number $Ctx 'llmMeaningPct' ([double]$llm.meaning) '%'
        if ($llm.fallbacks) { Add-Warning $Ctx ('M08: the on-device model does not run on every part of this phone: {0}' -f $llm.fallbacks) }

        $speed = ('{0} on {1}: {2} tokens/s written, {3} tokens/s read, {4} ms a page, loaded in {5} ms' -f $llm.model, $llm.backend, $llm.tokensPerSecond, $llm.promptTokensPerSecond, $llm.msPerPage, $llm.loadMs)
        if ($null -ne $llm.cpuTokensPerSecond) { $speed += (' (CPU alone: {0} tokens/s)' -f $llm.cpuTokensPerSecond) }
        if ([double]$llm.tokensPerSecond -ge 5) { Add-Result $Ctx 'M08.device.speed' 'PASS' $speed }
        else { Add-Result $Ctx 'M08.device.speed' 'FAIL' ($speed + ' (limit: 5 tokens/s)') }

        $mem = ('PSS {0} MB at the start, {1} MB peak; free memory of the phone fell by {2} MB' -f $llm.startMb, $llm.peakMb, $llm.freeDropMb)
        if ([double]$llm.peakMb -lt 5000) { Add-Result $Ctx 'M08.device.memory' 'PASS' $mem }
        else { Add-Result $Ctx 'M08.device.memory' 'FAIL' ($mem + ' (limit: 5000 MB)') }

        $kept = [double]$llm.afterMb - [double]$llm.startMb
        $unload = ('PSS {0} MB after the job, {1:N1} MB more than before it' -f $llm.afterMb, $kept)
        if (-not $llm.stillLoaded -and $kept -lt 300) { Add-Result $Ctx 'M08.device.unload' 'PASS' $unload }
        else { Add-Result $Ctx 'M08.device.unload' 'FAIL' ($unload + ' (limits: model closed, less than 300 MB more)') }

        $quality = ('{0} pages: chrF {1}, meaning kept in {2}% of the lines, {3} page(s) failed, {4} repaired; first line: "{5}"' -f $llm.pages, $llm.chrf, $llm.meaning, $llm.failed, $llm.repaired, $llm.sample)
        if ($llm.missed) { $quality += (' (missed: {0})' -f $llm.missed) }
        if ([double]$llm.chrf -ge 60 -and [double]$llm.meaning -ge 85 -and [int]$llm.failed -eq 0) { Add-Result $Ctx 'M08.device.quality' 'PASS' $quality }
        else { Add-Result $Ctx 'M08.device.quality' 'FAIL' ($quality + ' (limits: chrF 60, meaning 85%, no failed page; on a PC the model gets 67.9 and 100%)') }
    } elseif ($res.ContainsKey($evalTest) -and $res[$evalTest].Status -eq 'SKIP') {
        foreach ($id in $modelClaims) { Add-Result $Ctx $id 'SKIP' 'no on-device model: run the checker again and answer y, or download Gemma 4 E2B in the app (Settings > Storage)' }
    } else {
        foreach ($id in $modelClaims) { Add-InstrumentedResult $Ctx $id $cls $evalTest 'the evaluation set was translated, but its numbers are missing' }
    }

    # --- Gemini on the same lines (optional) ---
    $cloudTest = 'geminiTranslatesTheSameEvaluationSet'
    $gem = Get-M08Json $Ctx 'M08-gemini.json'
    if (-not $Ctx.WithCloud) {
        Add-Result $Ctx 'M08.cloud.compare' 'SKIP' 'optional: save a Gemini key in the app, then run check.ps1 -WithCloud (about 12 000 tokens)'
    } elseif ($res.ContainsKey($cloudTest) -and $res[$cloudTest].Status -eq 'SKIP') {
        $why = 'no Gemini key saved in the app (Settings > Translation)'
        if ($res[$cloudTest].Stack -match 'Google: ([^\r\n]+)') { $why = ('Google did not translate every page, the app itself works: {0}. SERVER = overloaded, try again later' -f $Matches[1].Trim()) }
        Add-Result $Ctx 'M08.cloud.compare' 'SKIP' $why
    } else {
        $detail = 'Gemini translated the evaluation set'
        if ($gem) {
            Add-Number $Ctx 'geminiChrf' ([double]$gem.chrf) ''
            Add-Number $Ctx 'geminiMeaningPct' ([double]$gem.meaning) '%'
            $detail = ('{0}: chrF {1}, meaning {2}%, {3} ms for {4} pages, {5} tokens in, {6} out' -f $gem.model, $gem.chrf, $gem.meaning, $gem.ms, $gem.pages, $gem.input, $gem.output)
            if ($llm) { $detail += ('; {0} on the phone: chrF {1}, meaning {2}%' -f $llm.model, $llm.chrf, $llm.meaning) }
        }
        Add-InstrumentedResult $Ctx 'M08.cloud.compare' $cls $cloudTest $detail
    }

    # --- screenshots + JSON -> evidence zip ---
    $listing = Invoke-AdbShell $Ctx "ls $shotDir"
    $names = @($listing.Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match '^M08-[A-Za-z0-9._-]+\.(png|json)$' })
    $pulled = 0
    foreach ($n in $names) {
        $local = Join-Path $Ctx.EvidenceDir $n
        [void](Invoke-Adb $Ctx 'pull' "$shotDir/$n" $local)
        if ((Test-Path $local) -and $n.EndsWith('.png')) { $pulled++ }
    }
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")
    if ($pulled -ge 2) { Add-Result $Ctx 'M08.app.screens' 'PASS' ("{0} screenshots in evidence zip (route, on-device model)" -f $pulled) }
    else { Add-Result $Ctx 'M08.app.screens' 'FAIL' ("{0} of 2 M08 screenshots saved by the device tests" -f $pulled) }
}
