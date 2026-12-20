# M03 Mihon storage integration and library checks. Dot-sourced by check.ps1; adds one result per claim in manifests/M03.json.

# Maps a SAF tree document id ("primary:Mihon", "1A2B-3C4D:Books/Mihon") to the path adb's shell sees.
function ConvertTo-StoragePath {
    param([string]$TreeDocId)
    $volume, $rel = $TreeDocId -split ':', 2
    if ($volume -eq 'primary') { $base = '/sdcard' } else { $base = "/storage/$volume" }
    if ($rel) { return "$base/$rel" }
    return $base
}

function ConvertTo-ShellQuoted { param([string]$s) return "'" + ($s -replace "'", "'\''") + "'" }

# Counts chapter entries the way the app does: <downloads>/<source>/<series>/<entry> that is a folder or a .cbz/.zip,
# skipping hidden names and Mihon's in-progress downloads (*_tmp, *.tmp).
function Get-MihonInventory {
    param($Ctx, [string]$Root)
    $dl = ConvertTo-ShellQuoted "$Root/downloads"
    $dirs = @((Invoke-AdbShell $Ctx "find $dl -mindepth 3 -maxdepth 3 -type d").Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ })
    $files = @((Invoke-AdbShell $Ctx "find $dl -mindepth 3 -maxdepth 3 -type f").Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ })
    $ok = { param($p) $n = ($p -split '/')[-1]; -not ($n.StartsWith('.') -or $n.EndsWith('_tmp') -or $n.EndsWith('.tmp')) -and $p -notmatch '/\.[^/]*/' }
    $folders = @($dirs | Where-Object { & $ok $_ })
    $cbz = @($files | Where-Object { (& $ok $_) -and $_ -match '\.(cbz|zip)$' })
    return [pscustomobject]@{ Folders = $folders.Count; Cbz = $cbz.Count; Chapters = $folders.Count + $cbz.Count }
}

function Get-FolderFingerprint {
    param($Ctx, [string]$Root)
    $q = (ConvertTo-ShellQuoted "$Root/downloads") + ' ' + (ConvertTo-ShellQuoted "$Root/local")
    return (Invoke-AdbShell $Ctx "ls -lRa $q 2>/dev/null | md5sum").Output.Trim()
}

function Get-CheckerJson {
    param($Ctx, [string]$Name)
    $r = Invoke-AdbShell $Ctx ("cat /sdcard/Android/data/{0}/files/checker/{1}" -f $Ctx.Package, $Name)
    if ($r.ExitCode -ne 0 -or $r.Output -notmatch '^\s*\{') { return $null }
    try { return ($r.Output | ConvertFrom-Json) } catch { return $null }
}

function Invoke-MilestoneM03 {
    param($Ctx, $Manifest, [bool]$DeviceReady)

    # --- claims proven by CI on every push (JVM, Robolectric and screenshot tests in the build job) ---
    $ciProven = [ordered]@{
        'M03.zip.malicious'      = 'SafeZipTest (22 hostile archives: zip-slip, bombs, lying sizes, overlap, encryption, ZIP64, ...)'
        'M03.zip.streaming'      = 'SafeZipTest#readingAWholeChapterStreamsInsteadOfLoadingIt'
        'M03.image.limits'       = 'ImageHeaderTest'
        'M03.comicinfo'          = 'ComicInfoParserTest (incl. XXE / entity expansion)'
        'M03.scan.layout'        = 'MihonScannerTest'
        'M03.scan.incremental'   = 'MihonScannerTest#rescanReusesUnchangedChaptersAndRereadsChangedOnes'
        'M03.scan.500-ci'        = 'LibraryScanBudgetTest (500 chapters)'
        'M03.db.migrations'      = 'DatabaseMigrationTest + SchemaGuardTest'
        'M03.db.dao'             = 'LibraryDaoTest'
        'M03.data.library-sync'  = 'LibraryRepositoryTest'
        'M03.settings.library'   = 'LibrarySettingsRepositoryTest + LibraryQueryTest'
        'M03.ui.library'         = 'LibraryScreenTest + AppShellTest'
        'M03.ui.onboarding'      = 'FolderScreensTest'
        'M03.screens.matrix'     = 'ScreenshotMatrixTest (10 new M03 screens x 18 = 180 renders, no clipped text)'
        'M03.fix.checker-m02-shots' = 'FakeDevice.Tests.ps1 run 1 (M02 counts only its own screenshots)'
        'M03.fix.nav-test-category' = 'Emulator tests API 31 + 36 (NavigationDeviceTest)'
        'M03.ui.chapter-tap'        = 'LibraryScreenTest#seriesScreenSelectionBar (tap message)'
        'M03.fix.memory-breakdown'  = 'FakeDevice.Tests.ps1 runs 1 + 1g + 2 (app memory vs window buffers)'
    }
    foreach ($id in $ciProven.Keys) {
        if ($Ctx.DryRun) { Add-Result $Ctx $id 'SKIP' 'dry run' }
        elseif ($null -eq $Ctx.CiRun) { Add-Result $Ctx $id 'SKIP' 'CI status not available' }
        elseif ($Ctx.CiRun.conclusion -eq 'success') { Add-Result $Ctx $id 'PASS' ('{0}: passed in CI run {1}' -f $ciProven[$id], $Ctx.CiRun.databaseId) }
        else { Add-Result $Ctx $id 'FAIL' ('{0}: CI run not green (see CI section)' -f $ciProven[$id]) }
    }

    $deviceClaims = @('M03.device.onboarding', 'M03.device.picker', 'M03.fix.picker-back', 'M03.device.access-lost', 'M03.device.library-fixture',
        'M03.device.malicious', 'M03.device.scan-500', 'M03.device.mihon-real', 'M03.device.mihon-read-only', 'M03.app.screens')
    if ($Ctx.DryRun) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'dry run' }; return }
    if (-not $DeviceReady) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'phone not ready (see environment problems)' }; return }

    $pkg = $Ctx.Package
    $shotDir = "/sdcard/Android/data/$pkg/files/checker"
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")

    # --- the user's real Mihon folder (read-only). Needs the folder picked in the app once. ---
    $class = 'dev.rrachitp.mtl.MihonFolderDeviceTest'
    $method = 'scanRealMihonFolderReadOnly'
    $res = Invoke-InstrumentedClass $Ctx $class
    $needsPick = $res.ContainsKey($method) -and $res[$method].Status -eq 'SKIP'
    if ($needsPick -and $Ctx.Interactive) {
        [void](Invoke-AdbShell $Ctx "am start -n $pkg/dev.rrachitp.mtl.ui.MainActivity")
        Write-Host ''
        Write-Host 'ONE-TIME STEP on the phone: the app needs your Mihon folder (read-only for this check).' -ForegroundColor Yellow
        Write-Host '  Tap "Choose Mihon folder" (or Library > Choose folder, or More > Settings > Library & Mihon folder),' -ForegroundColor Yellow
        Write-Host '  open Mihon''s storage folder (the one with "downloads" and "local"), tap "Use this folder" and Allow.' -ForegroundColor Yellow
        $answer = Read-Host 'Press Enter when done (or type s to skip this check)'
        if ($answer -ne 's') {
            $Ctx.InstrumentCache.Remove($class)
            $res = Invoke-InstrumentedClass $Ctx $class
        }
    }
    $folderJson = Get-CheckerJson $Ctx 'M03-mihon.json'
    $root = $null
    if ($folderJson) { $root = ConvertTo-StoragePath $folderJson.treeDocId }
    $before = $null
    if ($root) { $before = Get-FolderFingerprint $Ctx $root }
    if ($res.ContainsKey($method) -and $res[$method].Status -eq 'PASS' -and $folderJson) {
        $inv = Get-MihonInventory $Ctx $root
        Add-Number $Ctx 'mihonScanMs' ([double]$folderJson.fullMs) 'ms'
        Add-Number $Ctx 'mihonRescanMs' ([double]$folderJson.rescanMs) 'ms'
        $detail = ('{0} sources, {1} series, {2} chapters ({3} CBZ, {4} folders), {5} pages, {6} refused; scan {7} ms, rescan {8} ms' -f
            $folderJson.sources, $folderJson.series, $folderJson.chapters, $folderJson.cbz, $folderJson.folders, $folderJson.pages,
            $folderJson.rejected, $folderJson.fullMs, $folderJson.rescanMs)
        $reasons = @()
        if ($folderJson.rejected -gt 0) {
            $reasons = @($folderJson.rejectedReasons.PSObject.Properties | ForEach-Object { "refused: {0}x {1}" -f $_.Value, $_.Name })
            $detail += ' (' + ($reasons -join '; ') + ')'
        }
        if ([int]$folderJson.chapters -eq $inv.Chapters) {
            Add-Result $Ctx 'M03.device.mihon-real' 'PASS' ($detail + ('; adb listing agrees ({0} chapters)' -f $inv.Chapters)) $reasons
        } else {
            Add-Result $Ctx 'M03.device.mihon-real' 'FAIL' ($detail + ('; adb listing has {0} chapters ({1} CBZ, {2} folders)' -f $inv.Chapters, $inv.Cbz, $inv.Folders)) $reasons
        }
    } elseif ($res.ContainsKey($method) -and $res[$method].Status -eq 'SKIP') {
        Add-Result $Ctx 'M03.device.mihon-real' 'SKIP' 'no Mihon folder picked in the app yet (run again and do the one-time step, or pick it in the app first)'
    } else {
        Add-InstrumentedResult $Ctx 'M03.device.mihon-real' $class $method 'real Mihon folder scanned'
    }

    # --- the rest of the device tests (they set their own folder settings and restore the user's afterwards) ---
    Add-InstrumentedResult $Ctx 'M03.device.onboarding' 'dev.rrachitp.mtl.OnboardingDeviceTest' 'firstRunShowsOnboardingAndLaterOpensTheLibrary' 'first run shows onboarding; Later opens the Library'
    Add-InstrumentedResult $Ctx 'M03.device.picker' 'dev.rrachitp.mtl.OnboardingDeviceTest' 'chooseOpensTheSystemFolderPicker' 'system folder picker (DocumentsUI) opened'
    Add-InstrumentedResult $Ctx 'M03.fix.picker-back' 'dev.rrachitp.mtl.OnboardingDeviceTest' 'chooseOpensTheSystemFolderPicker' 'back out of the picker from inside the Mihon folder'
    Add-InstrumentedResult $Ctx 'M03.device.access-lost' 'dev.rrachitp.mtl.AccessLostDeviceTest' 'lostAccessAsksForTheFolderAgain' 'lost access shows the re-ask screen'
    $lib = Invoke-InstrumentedClass $Ctx 'dev.rrachitp.mtl.LibraryDeviceTest'
    $libFailed = @('fixtureLibraryShowsSearchesOpensAndSelects', 'translatedChapterIsMarked' | Where-Object { -not $lib.ContainsKey($_) -or $lib[$_].Status -ne 'PASS' })
    if ($libFailed.Count -eq 0) { Add-Result $Ctx 'M03.device.library-fixture' 'PASS' 'grid, search, series, multi-select and translated badge on the phone' }
    else { Add-InstrumentedResult $Ctx 'M03.device.library-fixture' 'dev.rrachitp.mtl.LibraryDeviceTest' $libFailed[0] 'library fixture' }
    Add-InstrumentedResult $Ctx 'M03.device.malicious' 'dev.rrachitp.mtl.StorageDeviceTest' 'maliciousArchivesAreRefusedOnTheDevice' '22 hostile archives refused through a file descriptor'

    $st = Invoke-InstrumentedClass $Ctx 'dev.rrachitp.mtl.StorageDeviceTest'
    $scan = Get-CheckerJson $Ctx 'M03-scan500.json'
    if ($scan) {
        Add-Number $Ctx 'scan500Ms' ([double]$scan.scanMs + [double]$scan.syncMs) 'ms'
        Add-Number $Ctx 'rescan500Ms' ([double]$scan.rescanMs) 'ms'
    }
    if ($st.ContainsKey('fiveHundredChaptersScanWithinBudget') -and $st['fiveHundredChaptersScanWithinBudget'].Status -eq 'PASS' -and $scan) {
        Add-Result $Ctx 'M03.device.scan-500' 'PASS' ('{0} chapters / {1} pages: scan {2} ms + save {3} ms (budget 6000), rescan {4} ms (budget 1500)' -f $scan.chapters, $scan.pages, $scan.scanMs, $scan.syncMs, $scan.rescanMs)
    } else {
        Add-InstrumentedResult $Ctx 'M03.device.scan-500' 'dev.rrachitp.mtl.StorageDeviceTest' 'fiveHundredChaptersScanWithinBudget' '500 chapters within budget'
    }

    # --- read-only: the Mihon folder listing (names, sizes, times) is identical after all the tests, including one
    #     more full scan of the real folder after the fingerprint was taken ---
    if ($root -and $before) {
        $Ctx.InstrumentCache.Remove($class)
        [void](Invoke-InstrumentedClass $Ctx $class)
        $after = Get-FolderFingerprint $Ctx $root
        if ($after -eq $before) { Add-Result $Ctx 'M03.device.mihon-read-only' 'PASS' 'downloads/ and local/ unchanged after every test (ls -lRa fingerprint)' }
        else { Add-Result $Ctx 'M03.device.mihon-read-only' 'FAIL' 'the Mihon folder listing changed during the run (was Mihon downloading at the same time?)' }
    } else {
        Add-Result $Ctx 'M03.device.mihon-read-only' 'SKIP' 'needs the real Mihon folder (see M03.device.mihon-real)'
    }

    # --- screenshots the tests saved -> evidence zip ---
    $listing = Invoke-AdbShell $Ctx "ls $shotDir"
    $names = @($listing.Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match '^M03-[A-Za-z0-9._-]+\.(png|json)$' })
    $pulled = 0
    foreach ($n in $names) {
        $local = Join-Path $Ctx.EvidenceDir $n
        [void](Invoke-Adb $Ctx 'pull' "$shotDir/$n" $local)
        if ((Test-Path $local) -and $n.EndsWith('.png')) { $pulled++ }
    }
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")
    if ($pulled -ge 4) { Add-Result $Ctx 'M03.app.screens' 'PASS' ("{0} screenshots in evidence zip (onboarding, library, series, access lost)" -f $pulled) }
    else { Add-Result $Ctx 'M03.app.screens' 'FAIL' ("only {0} M03 screenshot(s) saved by the device tests (expected >= 4)" -f $pulled) }
}
