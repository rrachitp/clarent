# M10 Typesetting and CBZ export checks. Dot-sourced by check.ps1; adds one result per claim in manifests/M10.json.

function Get-M10Json {
    param($Ctx, [string]$Name)
    $r = Invoke-AdbShell $Ctx ("cat /sdcard/Android/data/{0}/files/checker/{1}" -f $Ctx.Package, $Name)
    if ($r.ExitCode -ne 0 -or $r.Output -notmatch '^\s*\{') { return $null }
    try { return ($r.Output | ConvertFrom-Json) } catch { return $null }
}

# "primary:Mihon" -> "/sdcard/Mihon"; empty for folders adb can't name (another storage provider).
function Get-M10LocalPath {
    param([string]$TreeDocId, [string]$Series)
    if ($TreeDocId -notmatch '^([^:]+):(.*)$') { return '' }
    $volume = $Matches[1]; $path = $Matches[2]
    $base = '/sdcard'
    if ($volume -ne 'primary') { $base = "/storage/$volume" }
    return ("$base/$path/local/$Series" -replace '/+', '/')
}

function Invoke-MilestoneM10 {
    param($Ctx, $Manifest, [bool]$DeviceReady)

    # --- claims proven by CI on every push (JVM, Robolectric with Android's own text engine, screenshots; emulators API 31 + 36) ---
    $ciProven = [ordered]@{
        'M10.fix.cpu-model'      = 'ModelManifestTest: the text removal model runs on the CPU provider'
        'M10.fix.fast-default'   = 'PipelineSettingsTest: Fast by default, a choice made before stays'
        'M10.shape'              = 'ShapeFinderTest: outline, tail, drawings in the bubble, shared bubbles, open bubbles, black bubbles'
        'M10.fit'                = 'TextFitterTest: even lines, size search, minimum size, divided words only when needed'
        'M10.page'               = 'PageLettererTest: colours, double pages, narrow captions turned, texts that are far too long lose no word'
        'M10.whole-page'         = 'WholePageTest: 132 texts found and read by the real models, cleaned and lettered; no bubble outline damaged (artifact lettering-pages, path-*.jpg)'
        'M10.fix.outline'        = 'TextMaskerTest#anOutlineInTheEmptyEndOfALineBoxStays + WholePageTest: text removal no longer takes pieces out of round bubbles'
        'M10.fix.setting-scroll' = 'InpaintDeviceTest#theQualityIsChosenAndSaved on API 31 + 36: scrolls to the text removal setting, which M10 moved down'
        'M10.fix.ci-freeze'      = 'ci.yml: time limits for the build and emulator jobs; run-with-watchdog.sh prints thread dumps when Verify hangs'
        'M10.fixtures'           = 'FixtureLetteringTest: 143 texts on 14 pages, no word lost, nothing outside its bubble (artifact lettering-pages)'
        'M10.effects'            = 'PageLettererTest + PageFinisherTest: note, replace, keep; captions are always translated'
        'M10.fonts'              = 'LetteringFontsTest: bundled fonts with their licences; own font checked before it is kept'
        'M10.export'             = 'ChapterWriterTest: nothing visible while writing, old version kept after a failure, a stop or a kill, damaged archive refused, names stay inside local/'
        'M10.export.stream'      = 'ChapterWriterTest#pagesStreamThroughWithoutBeingKept: 480 MB through less than 24 MB of memory'
        'M10.export.library'     = 'ChapterExporterTest: folder, details, cover; the library shows the chapter as translated; downloads/ untouched'
        'M10.folders'            = 'TranslatedFoldersTest + NameTemplateTest: name template, same titles, long titles, series keep their folder'
        'M10.finish'             = 'PageFinisherTest: page to archive, strip in parts, untouched pages copied bit for bit, memory refusal'
        'M10.setting'            = 'PipelineSettingsTest: lettering, sound effects and name remembered'
        'M10.ui.pipeline'        = 'PipelineScreenTest: fonts, size, capitals, sound effects, name with preview'
        'M10.ui.overlay'         = 'CleaningTest: translate and set the English, compare with the original'
        'M10.screens.matrix'     = 'ScreenshotMatrixTest (90 renders): 5 new M10 screens x 18, no clipped text'
        'M10.ci.emulator'        = 'TypesetDeviceTest: API 31 + 36'
        'M10.checker.m10'        = 'FakeDevice.Tests.ps1 runs 1, 1o and 2: M10 numbers, Mihon not found, memory and export failures'
    }
    foreach ($id in $ciProven.Keys) {
        if ($Ctx.DryRun) { Add-Result $Ctx $id 'SKIP' 'dry run' }
        elseif ($null -eq $Ctx.CiRun) { Add-Result $Ctx $id 'SKIP' 'CI status not available' }
        elseif ($Ctx.CiRun.conclusion -eq 'success') { Add-Result $Ctx $id 'PASS' ('{0}: passed in CI run {1}' -f $ciProven[$id], $Ctx.CiRun.databaseId) }
        else { Add-Result $Ctx $id 'FAIL' ('{0}: CI run not green (see CI section)' -f $ciProven[$id]) }
    }

    $deviceClaims = @('M10.device.inpaint-memory', 'M10.device.inpaint-threads', 'M10.device.pages', 'M10.device.chapter-60', 'M10.device.settings',
        'M10.device.overlay', 'M10.device.mihon-write', 'M10.device.mihon-shows', 'M10.device.mihon-clean', 'M10.app.screens')
    if ($Ctx.DryRun) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'dry run' }; return }
    if (-not $DeviceReady) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'phone not ready (see environment problems)' }; return }

    $shotDir = "/sdcard/Android/data/$($Ctx.Package)/files/checker"
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")

    # --- the two questions left open by M09, in a process that has not loaded anything else ---
    $mem = 'dev.rrachitp.mtl.InpaintMemoryDeviceTest'
    [void](Invoke-InstrumentedClass $Ctx $mem @{ mtlNetwork = 'true' })
    $m = Get-M10Json $Ctx 'M10-inpaint-memory.json'
    $detail = 'text removal model: memory over several rounds'
    if ($m) {
        Add-Number $Ctx 'inpaintFreshPeakMb' ([double]$m.peakMb) 'MB'
        Add-Number $Ctx 'inpaintGrowthMb' ([double]$m.growthMb) 'MB'
        Add-Number $Ctx 'inpaintKeptMb' ([double]$m.keptMb) 'MB'
        $detail = ('text removal model, {0} rounds in a fresh process: PSS {1} MB at the start, {2} MB peak, after each round {3} MB (growth {4} MB, {5} MB more than at the start)' -f $m.rounds, $m.startMb, $m.peakMb, (@($m.afterMb) -join ', '), $m.growthMb, $m.keptMb)
    }
    Add-InstrumentedResult $Ctx 'M10.device.inpaint-memory' $mem 'aMemoryComesBackAndDoesNotGrow' $detail
    $t = Get-M10Json $Ctx 'M10-inpaint-threads.json'
    $detail = 'text removal model with several numbers of threads'
    if ($t) {
        $parts = @()
        foreach ($n in 2, 4, 6, 8) {
            $prop = $t.ms.PSObject.Properties["t$n"]
            if ($prop) { Add-Number $Ctx "inpaintThreads${n}Ms" ([double]$prop.Value) 'ms'; $parts += ('{0} threads {1} ms' -f $n, $prop.Value) }
        }
        $detail = ('one window on the CPU ({0} cores): {1}' -f $t.cores, ($parts -join ', '))
    }
    Add-InstrumentedResult $Ctx 'M10.device.inpaint-threads' $mem 'bThreadsCompared' $detail

    # --- finished pages, the 60-page chapter, settings, and the whole path with the on-device model ---
    $cls = 'dev.rrachitp.mtl.TypesetDeviceTest'
    $res = Invoke-InstrumentedClass $Ctx $cls @{ mtlNetwork = 'true' }
    $p = Get-M10Json $Ctx 'M10-pages.json'
    $detail = 'fixture pages finished'
    if ($p) {
        Add-Number $Ctx 'typesetRemoveMs' ([double]$p.removeMs) 'ms'
        Add-Number $Ctx 'typesetLetterMs' ([double]$p.letterMs) 'ms'
        Add-Number $Ctx 'typesetWriteMs' ([double]$p.writeMs) 'ms'
        $detail = ('{0} fixture pages with {1} texts ({2} with a divided word), per page: text removal {3} ms, setting the English {4} ms, drawing and encoding {5} ms' -f $p.pages, $p.texts, $p.divided, $p.removeMs, $p.letterMs, $p.writeMs)
    }
    Add-InstrumentedResult $Ctx 'M10.device.pages' $cls 'fixturePagesAreFinished' $detail

    $c = Get-M10Json $Ctx 'M10-chapter.json'
    $method = 'aSixtyPageChapterStaysWithinTheMemoryBudget'
    if ($c) {
        Add-Number $Ctx 'exportChapterMs' ([double]$c.ms) 'ms'
        Add-Number $Ctx 'exportPeakMb' ([double]$c.peakMb) 'MB'
        Add-Number $Ctx 'exportGrowthMb' ([double]$c.growthMb) 'MB'
        $detail = ('{0} pages ({1} pictures, {2} MB) cleaned, lettered and written in {3} ms; PSS {4} MB at the start, {5} MB peak (+{6}), {7} MB after' -f $c.pages, $c.pictures, $c.mb, $c.ms, $c.startMb, $c.peakMb, $c.growthMb, $c.afterMb)
        if ($res.ContainsKey($method) -and $res[$method].Status -eq 'PASS') { Add-Result $Ctx 'M10.device.chapter-60' 'PASS' $detail }
        else {
            $lines = @()
            if ($res.ContainsKey($method) -and $res[$method].Stack) { $lines = @(($res[$method].Stack -split "`n") | Select-Object -First 8) }
            Add-Result $Ctx 'M10.device.chapter-60' 'FAIL' ($detail + ' (limits: the test passes, growth < 350 MB)') $lines
        }
    } else { Add-InstrumentedResult $Ctx 'M10.device.chapter-60' $cls $method 'a 60-page chapter' }

    Add-InstrumentedResult $Ctx 'M10.device.settings' $cls 'letteringIsChosenAndSaved' 'Settings > Pipeline: font and sound effects chosen on the screen and saved (then your own choice restored)'
    Add-InstrumentedResult $Ctx 'M10.device.overlay' $cls 'overlaySetsTheEnglishOnTheSamplePage' 'Detection overlay: found, read, translated on the phone, removed and set the English of the sample page'

    # --- the real Mihon folder: write a test series, look at it over adb and in Mihon, remove it ---
    $real = 'dev.rrachitp.mtl.MihonExportDeviceTest'
    $step = "$real#aWritesTheTestSeries"
    $w = Invoke-InstrumentedClass $Ctx $step
    $j = Get-M10Json $Ctx 'M10-mihon.json'
    $written = $w.ContainsKey('aWritesTheTestSeries') -and $w['aWritesTheTestSeries'].Status -eq 'PASS' -and $j
    $path = ''
    if ($written) {
        $path = Get-M10LocalPath $j.treeDocId $j.series
        $note = 'adb can not see this storage'
        $seen = $true
        if ($path) {
            $ls = Invoke-AdbShell $Ctx "ls '$path'"
            $names = @($ls.Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ })
            $seen = ($names -contains $j.file) -and ($names -contains 'ComicInfo.xml') -and ($names -contains 'cover.jpg') -and -not @($names | Where-Object { $_ -like '*.tmp' }).Count
            $note = 'the adb listing agrees'
        }
        $detail = ('"{0}" written into local/ ({1} pages, first version in {2} ms, then replaced), read back; {3}' -f $j.series, $j.pages, $j.ms, $note)
        if ($seen) { Add-Result $Ctx 'M10.device.mihon-write' 'PASS' $detail }
        else { Add-Result $Ctx 'M10.device.mihon-write' 'FAIL' ('the app says the test series is written, but adb lists: ' + ($names -join ', ')) }
    } else { Add-InstrumentedResult $Ctx 'M10.device.mihon-write' $step 'aWritesTheTestSeries' 'test series written into local/' }

    # AC: Mihon shows it. The test opens Mihon by itself; if it can't follow Mihon's screens, a person looks.
    if (-not $written) { Add-Result $Ctx 'M10.device.mihon-shows' 'SKIP' 'no test series in local/ (see M10.device.mihon-write)' }
    else {
        $step = "$real#bMihonShowsTheTestSeries"
        $s = Invoke-InstrumentedClass $Ctx $step
        $r = $null
        if ($s.ContainsKey('bMihonShowsTheTestSeries')) { $r = $s['bMihonShowsTheTestSeries'] }
        if ($r -and $r.Status -eq 'PASS') { Add-Result $Ctx 'M10.device.mihon-shows' 'PASS' ('Mihon > Browse > Local source shows "{0}"' -f $j.series) }
        else {
            $why = 'the test did not run'
            if ($r) { $why = ((("$($r.Stack)" -split "`n") | Select-Object -First 1) -replace '^.*Exception: ', '') }
            if ($Ctx.Interactive) {
                Write-Host ''
                Write-Host ('PLEASE LOOK on the phone: the checker could not look into Mihon by itself ({0}).' -f $why) -ForegroundColor Yellow
                Write-Host ('  Open Mihon > Browse > Local source. A series named "{0}" should be there, with a cover.' -f $j.series) -ForegroundColor Yellow
                $answer = Read-Host 'Is it there? (y = yes, n = no, Enter = skip)'
                if ($answer -match '^\s*[yY]') { Add-Result $Ctx 'M10.device.mihon-shows' 'PASS' ('seen by the user in Mihon > Browse > Local source: "{0}"' -f $j.series) }
                elseif ($answer -match '^\s*[nN]') { Add-Result $Ctx 'M10.device.mihon-shows' 'FAIL' ('the user does not see "{0}" in Mihon > Browse > Local source ({1})' -f $j.series, $why) }
                else { Add-Result $Ctx 'M10.device.mihon-shows' 'SKIP' $why }
            } else { Add-Result $Ctx 'M10.device.mihon-shows' 'SKIP' $why }
        }
    }

    # Always: also after a failed first step, which may have left something.
    $step = "$real#cRemovesTheTestSeries"
    $d = Invoke-InstrumentedClass $Ctx $step
    $gone = $true
    if ($path) { $gone = (Invoke-AdbShell $Ctx "ls -d '$path'").ExitCode -ne 0 }
    if ($d.ContainsKey('cRemovesTheTestSeries') -and $d['cRemovesTheTestSeries'].Status -eq 'PASS' -and -not $gone) { Add-Result $Ctx 'M10.device.mihon-clean' 'FAIL' "the test series is still in $path" }
    else { Add-InstrumentedResult $Ctx 'M10.device.mihon-clean' $step 'cRemovesTheTestSeries' 'the test series is gone from local/' }

    # --- pictures + JSON -> evidence zip ---
    $listing = Invoke-AdbShell $Ctx "ls $shotDir"
    $names = @($listing.Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match '^M10-[A-Za-z0-9._-]+\.(png|jpg|json)$' })
    $screens = 0
    $pages = 0
    foreach ($n in $names) {
        $local = Join-Path $Ctx.EvidenceDir $n
        [void](Invoke-Adb $Ctx 'pull' "$shotDir/$n" $local)
        if (-not (Test-Path $local)) { continue }
        if ($n.EndsWith('.png')) { $screens++ } elseif ($n.EndsWith('.jpg')) { $pages++ }
    }
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")
    if ($screens -ge 2 -and $pages -ge 4) { Add-Result $Ctx 'M10.app.screens' 'PASS' ("{0} finished page pictures and {1} screenshots in evidence zip" -f $pages, $screens) }
    else { Add-Result $Ctx 'M10.app.screens' 'FAIL' ("{0} page pictures (4 expected) and {1} screenshots (2 expected) saved by the device tests" -f $pages, $screens) }
}
