# M11 Background jobs, queue and auto-translate checks. Dot-sourced by check.ps1; adds one result per claim in manifests/M11.json.

function Get-M11Json {
    param($Ctx, [string]$Name)
    $r = Invoke-AdbShell $Ctx ("cat /sdcard/Android/data/{0}/files/checker/{1}" -f $Ctx.Package, $Name)
    if ($r.ExitCode -ne 0 -or $r.Output -notmatch '^\s*\{') { return $null }
    try { return ($r.Output | ConvertFrom-Json) } catch { return $null }
}

function Invoke-MilestoneM11 {
    param($Ctx, $Manifest, [bool]$DeviceReady)

    # --- claims proven by CI on every push (JVM, Robolectric, screenshots; emulators API 31 + 36) ---
    $ciProven = [ordered]@{
        'M11.fix.inpaint-order'       = 'InpaintDeviceTest runs in a fixed order, the memory test first'
        'M11.fix.inpaint-threads'     = 'ModelRuntimeTest + ModelManifestTest: six threads for lama-manga only, two processors always stay free'
        'M11.fix.page-closed'         = 'PageFinisherTest#thePageFileIsClosedAfterwards + RealChapterTest on Windows: no page file stays open or behind'
        'M11.fix.service-type'        = 'QueueWorkTest#theServiceTypeReachesAndroid + QueueDeviceTest on API 36: the foreground service starts with the type mediaProcessing'
        'M11.fix.queue-test-back'     = 'QueueDeviceTest on API 31 + 36: from the series to the queue, with and without the permission for notifications'
        'M11.fix.http-off-main'       = 'GeminiProviderTest + ModelDownloaderTest: the network client is built with the first request, not when the app opens'
        'M11.fix.compressor-released' = 'check-logcats.ps1 on the emulator logs: the archive writer leaves nothing open'
        'M11.fix.ci-strictmode'       = 'FakeDevice.Tests.ps1 + emulator jobs: StrictMode violations from app code fail CI'
        'M11.fix.webp-region'         = 'WebpPageTest + QueueDeviceTest with WebP pages: every part of a page has exactly the size asked for'
        'M11.fix.bad-page'            = 'ChapterJobTest + PageLettererTest: a page the app cannot cope with keeps its original, the chapter goes on'
        'M11.fix.skipped-text'        = 'QualityPagesTest + LineFinderTest + PageReaderTest + PostProcessorTest: text in ragged black bubbles, on dark, speckled and shaded ground is found and read'
        'M11.fix.smears'              = 'QualityPagesTest + TextMaskerTest + PageCleanerTest: Japanese fully removed, nothing copied from text, smooth fill where nothing repeats'
        'M11.fix.whole-words'         = 'TextFitterTest + QualityPagesTest: whole words get smaller before one is divided, and then where a dictionary divides it'
        'M11.fix.typeset-phone-test'  = 'TypesetDeviceTest#fixturePagesAreFinished on API 31 + 36: whole words a little below the comfortable size are accepted, as in the JVM tests'
        'M11.fix.blur'                = 'QualityPagesTest#textStraightOnDrawings + PatchFillTest + TextMaskerTest: a drawing under removed text is continued, not blurred (Fast)'
        'M11.fix.closer-look'         = 'TextDetectorTest + QualityPagesTest: texts only seen in an enlarged part of the page are found and read'
        'M11.fix.text-on-drawings'    = 'PageReaderTest + QualityPagesTest#textStraightOnDrawings: text on a drawing is read although its lines cannot be told apart'
        'M11.db'                      = 'DatabaseMigrationTest + LibraryDaoTest + SchemaGuardTest: version 1 and 2 databases keep their rows; order of the queue'
        'M11.store'                   = 'QueueStoreTest: order, waiting jobs, saved pages, cancelled stays cancelled, a job that kills the app three times is given up'
        'M11.job.kill-anywhere'       = 'ChapterJobTest#killedAnywhereItGoesOnWithTheNextPage: killed at each of 13 points of a chapter, every page read, translated and finished exactly once'
        'M11.job'                     = 'ChapterJobTest: three passes, settings and file changes, pages nobody can translate, every problem named'
        'M11.record'                  = 'PageRecordTest: pages come back as they were, damaged records are read again; every translation failure has a meaning'
        'M11.real-chapter'            = 'RealChapterTest: 14 pages from downloads/ to local/ with the real detector and recogniser, no model left open'
        'M11.runner'                  = 'QueueRunnerTest: cancel one job, stop from outside, the service takes over from the worker, a job whose app died goes on'
        'M11.rules'                   = 'QueueRulesTest + QueueRunnerTest: stops at severe heat, goes on when cooled down, 15% battery, charging only, Wi-Fi only'
        'M11.auto'                    = 'QueueStoreTest: only chapters downloaded after it was switched on, once each, never one the user cancelled; per series on and off'
        'M11.background'              = 'QueueWorkTest: service types, nothing exported, constraints, notification with progress and cancel'
        'M11.ui.queue'                = 'QueueScreenTest: every state in words, retry, cancel, clear, the way to the remedy'
        'M11.ui.translate'            = 'LibraryScreenTest#translateAnswers + autoTranslateIsChosenPerSeries'
        'M11.ui.background'           = 'BackgroundScreenTest: auto-translate, charging, Wi-Fi'
        'M11.screens.matrix'          = 'ScreenshotMatrixTest (90 renders): 5 new M11 screens x 18, no clipped text'
        'M11.ci.emulator'             = 'QueueDeviceTest: API 31 (type dataSync) + 36 (type mediaProcessing)'
        'M11.checker.m11'             = 'FakeDevice.Tests.ps1 runs 1, 1l, 1p and 2: M11 numbers, no language model, pages made twice after a kill, a failed chapter'
    }
    foreach ($id in $ciProven.Keys) {
        if ($Ctx.DryRun) { Add-Result $Ctx $id 'SKIP' 'dry run' }
        elseif ($null -eq $Ctx.CiRun) { Add-Result $Ctx $id 'SKIP' 'CI status not available' }
        elseif ($Ctx.CiRun.conclusion -eq 'success') { Add-Result $Ctx $id 'PASS' ('{0}: passed in CI run {1}' -f $ciProven[$id], $Ctx.CiRun.databaseId) }
        else { Add-Result $Ctx $id 'FAIL' ('{0}: CI run not green (see CI section)' -f $ciProven[$id]) }
    }

    $deviceClaims = @('M11.device.service', 'M11.device.auto', 'M11.device.chapter-20', 'M11.device.kill', 'M11.device.user-library', 'M11.app.screens')
    if ($Ctx.DryRun) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'dry run' }; return }
    if (-not $DeviceReady) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'phone not ready (see environment problems)' }; return }

    $shotDir = "/sdcard/Android/data/$($Ctx.Package)/files/checker"
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")

    # --- the service, new downloads, and the 20-page chapter with the on-device model ---
    $cls = 'dev.rrachitp.mtl.QueueDeviceTest'
    $res = Invoke-InstrumentedClass $Ctx $cls @{ mtlNetwork = 'true' }
    $s = Get-M11Json $Ctx 'M11-service.json'
    $detail = 'a chapter finished by the foreground service'
    if ($s) {
        Add-Number $Ctx 'queueFinishMsPerPage' ([math]::Round([double]$s.finishMs / [double]$s.pages)) 'ms'
        $detail = ('long press, Translate: {0} prepared pages finished and saved by the foreground service, which then went away' -f $s.pages)
    }
    Add-InstrumentedResult $Ctx 'M11.device.service' $cls 'aTheServiceFinishesAChapter' $detail
    Add-InstrumentedResult $Ctx 'M11.device.auto' $cls 'bNewDownloadsGoIntoTheQueue' 'WorkManager started the worker, it scanned the folder and queued only the new chapter'

    $method = 'cTwentyPagesFromStartToEnd'
    $c = Get-M11Json $Ctx 'M11-chapter.json'
    if ($c) {
        Add-Number $Ctx 'chapterMs' ([double]$c.ms) 'ms'
        Add-Number $Ctx 'chapterReadMs' ([double]$c.readMs) 'ms'
        Add-Number $Ctx 'chapterTranslateMs' ([double]$c.translateMs) 'ms'
        Add-Number $Ctx 'chapterFinishMs' ([double]$c.finishMs) 'ms'
        Add-Number $Ctx 'chapterPeakMb' ([double]$c.peakMb) 'MB'
        $detail = ('{0} pages, {1} texts, from Translate to Mihon''s folder in {2:n0} s (reading {3:n0} s, translating on the phone {4:n0} s, finishing {5:n0} s, saving {6} ms); {7} page(s) with original text left; PSS {8} MB at the start, {9} MB peak; thermal status {10} at the end' -f `
                $c.pages, $c.texts, ($c.ms / 1000), ($c.readMs / 1000), ($c.translateMs / 1000), ($c.finishMs / 1000), $c.saveMs, $c.kept, $c.startMb, $c.peakMb, $c.thermal)
        $lines = @()
        if ($res.ContainsKey($method) -and $res[$method].Stack) { $lines = @(($res[$method].Stack -split "`n") | Select-Object -First 8) }
        if ($res.ContainsKey($method) -and $res[$method].Status -eq 'PASS' -and [double]$c.peakMb -lt 5000) { Add-Result $Ctx 'M11.device.chapter-20' 'PASS' $detail }
        else { Add-Result $Ctx 'M11.device.chapter-20' 'FAIL' ($detail + ' (limits: the test passes, peak < 5000 MB)') $lines }
    } elseif ($res.ContainsKey($method) -and $res[$method].Status -eq 'SKIP') {
        Add-Result $Ctx 'M11.device.chapter-20' 'SKIP' 'no on-device model: run the checker again and answer y when it asks for the download'
    } else { Add-InstrumentedResult $Ctx 'M11.device.chapter-20' $cls $method 'a 20-page chapter' }

    # --- the app is killed in the middle of a chapter; its instrumentation run ends with it, which is what should happen ---
    $kill = 'dev.rrachitp.mtl.QueueKillDeviceTest'
    $arguments = @{ mtlKill = 'true'; mtlNetwork = 'true' }
    $a = Invoke-InstrumentedClass $Ctx "$kill#aTheAppIsKilledInTheMiddle" $arguments
    if (-not ($a.ContainsKey('__run__') -and $a['__run__'].Stack -match 'crashed')) {
        # The test ended by itself: it failed before it could kill the app.
        $lines = @()
        foreach ($k in $a.Keys) { $lines += @(($a[$k].Stack -split "`n") | Select-Object -First 8) }
        Add-Result $Ctx 'M11.device.kill' 'FAIL' 'the app was not killed in the middle of the chapter' $lines
    } else {
        $step = "$kill#bItGoesOnWithTheNextPage"
        [void](Invoke-InstrumentedClass $Ctx $step $arguments)
        $k = Get-M11Json $Ctx 'M11-kill.json'
        $detail = 'killed and gone on'
        if ($k) { $detail = ('app killed after {0} of {1} pages were finished; opened again, it kept {2} finished pages, read {3} again, and completed the chapter in {4} ms (Android says: {5})' -f $k.finishedBefore, $k.pages, $k.finishedKept, $k.readAgain, $k.ms, $k.reason) }
        if ($k -and ([int]$k.finishedKept -lt [int]$k.finishedBefore -or [int]$k.readAgain -gt 0)) { Add-Result $Ctx 'M11.device.kill' 'FAIL' ($detail + ' (limit: no page is made twice)') }
        else { Add-InstrumentedResult $Ctx 'M11.device.kill' $step 'bItGoesOnWithTheNextPage' $detail }
    }
    # Always, whatever became of the steps before.
    $step = "$kill#cTheUsersLibraryIsBack"
    [void](Invoke-InstrumentedClass $Ctx $step $arguments)
    Add-InstrumentedResult $Ctx 'M11.device.user-library' $step 'cTheUsersLibraryIsBack' 'your folder, library, queue and saved pages are back in the app'

    # --- pictures + JSON -> evidence zip ---
    $listing = Invoke-AdbShell $Ctx "ls $shotDir"
    $names = @($listing.Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match '^M11-[A-Za-z0-9._-]+\.(png|jpg|json)$' })
    $screens = 0
    $pages = 0
    foreach ($n in $names) {
        $local = Join-Path $Ctx.EvidenceDir $n
        [void](Invoke-Adb $Ctx 'pull' "$shotDir/$n" $local)
        if (-not (Test-Path $local)) { continue }
        if ($n.EndsWith('.png')) { $screens++ } elseif ($n.EndsWith('.jpg')) { $pages++ }
    }
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")
    if ($screens -ge 2 -and $pages -ge 4) { Add-Result $Ctx 'M11.app.screens' 'PASS' ("{0} pages of the finished chapter and {1} screenshots in evidence zip" -f $pages, $screens) }
    elseif (-not $c) { Add-Result $Ctx 'M11.app.screens' 'SKIP' 'made by the 20-page chapter, which did not run (see M11.device.chapter-20)' }
    else { Add-Result $Ctx 'M11.app.screens' 'FAIL' ("{0} pages (4 expected) and {1} screenshots (2 expected) saved by the device tests" -f $pages, $screens) }
}
