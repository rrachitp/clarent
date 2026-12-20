# M02 Design system and adaptive shell checks. Dot-sourced by check.ps1; adds one result per claim in manifests/M02.json.

function Invoke-MilestoneM02 {
    param($Ctx, $Manifest, [bool]$DeviceReady)

    # --- claims proven by CI on every push (unit, Robolectric and screenshot tests in the build job; the checker
    #     job runs FakeDevice.Tests.ps1), so they pass exactly when the CI run is green ---
    $ciProven = [ordered]@{
        'M02.theme.contrast'               = 'ThemeContrastTest'
        'M02.screens.matrix'               = 'ScreenshotMatrixTest + ComponentGalleryScreenshotTest (216 renders, screenshots artifact)'
        'M02.screens.clip-detector'        = 'TextClippingDetectorTest'
        'M02.nav.list-detail'              = 'AdaptiveShellTest + AppShellTest'
        'M02.settings.datastore'           = 'AppearanceRepositoryTest + AppearanceReducerTest'
        'M02.fix.strictmode-lazy-dirs'     = 'RotatingFileSinkTest lazy-directory tests'
        'M02.fix.checker-strictmode-detail' = 'FakeDevice.Tests.ps1 runs 1 + 2'
        'M02.fix.datastore-windows'        = 'Build + unit tests (windows-latest)'
        'M02.fix.font-test-scroll'         = 'Emulator tests API 31 + 36'
        'M02.fix.stable-debug-key'         = 'CI step that checks the APK certificate'
        'M02.fix.test-apk-signature'       = 'FakeDevice.Tests.ps1 run 1d'
        'M02.fix.strictmode-attribution'   = 'FakeDevice.Tests.ps1 runs 1 + 2'
    }
    foreach ($id in $ciProven.Keys) {
        if ($Ctx.DryRun) { Add-Result $Ctx $id 'SKIP' 'dry run' }
        elseif ($null -eq $Ctx.CiRun) { Add-Result $Ctx $id 'SKIP' 'CI status not available' }
        elseif ($Ctx.CiRun.conclusion -eq 'success') { Add-Result $Ctx $id 'PASS' ('{0}: passed in CI run {1}' -f $ciProven[$id], $Ctx.CiRun.databaseId) }
        else { Add-Result $Ctx $id 'FAIL' ('{0}: CI run not green (see CI section)' -f $ciProven[$id]) }
    }

    $deviceClaims = @('M02.app.tabs-themes', 'M02.theme.pure-black', 'M02.theme.persisted', 'M02.nav.back', 'M02.a11y.font-200',
        'M02.app.theme-screens', 'M02.fix.strictmode')
    if ($Ctx.DryRun) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'dry run' }; return }
    if (-not $DeviceReady) { foreach ($id in $deviceClaims) { Add-Result $Ctx $id 'SKIP' 'phone not ready (see environment problems)' }; return }

    $pkg = $Ctx.Package
    # The device tests save PNGs here (app-specific external storage, readable by adb without root).
    $shotDir = "/sdcard/Android/data/$pkg/files/checker"
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")

    # --- instrumented tests on the phone (they change the theme through the Appearance screen and restore the
    #     user's own settings and font size afterwards) ---
    Add-InstrumentedResult $Ctx 'M02.app.tabs-themes' 'dev.rrachitp.mtl.ThemeDeviceTest' 'everyTabOpensInLightAndDark' 'all 4 tabs in light + dark, backgrounds measured'
    Add-InstrumentedResult $Ctx 'M02.theme.pure-black' 'dev.rrachitp.mtl.ThemeDeviceTest' 'pureBlackMakesEveryTabBlack' 'every tab background #000000'
    Add-InstrumentedResult $Ctx 'M02.theme.persisted' 'dev.rrachitp.mtl.ThemeDeviceTest' 'themeChoiceSurvivesRecreate' 'dark + Vermilion kept after recreate'
    Add-InstrumentedResult $Ctx 'M02.nav.back' 'dev.rrachitp.mtl.NavigationDeviceTest' 'backWalksUpThenToLibrary' 'category > settings > more > library'
    Add-InstrumentedResult $Ctx 'M02.a11y.font-200' 'dev.rrachitp.mtl.FontScaleDeviceTest' 'noClippedTextAt200Percent' 'no clipped text at 200% font'

    # --- screenshots the tests saved -> evidence zip ---
    $listing = Invoke-AdbShell $Ctx "ls $shotDir"
    $names = @($listing.Output -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ -match '^M02-[A-Za-z0-9._-]+\.png$' })
    $pulled = 0
    foreach ($n in $names) {
        $local = Join-Path $Ctx.EvidenceDir $n
        [void](Invoke-Adb $Ctx 'pull' "$shotDir/$n" $local)
        if (Test-Path $local) { $pulled++ }
    }
    [void](Invoke-AdbShell $Ctx "rm -rf $shotDir")
    if ($pulled -ge 12) { Add-Result $Ctx 'M02.app.theme-screens' 'PASS' ("{0} screenshots in evidence zip (light, dark, pure black, 200% font)" -f $pulled) }
    else { Add-Result $Ctx 'M02.app.theme-screens' 'FAIL' ("only {0} screenshot(s) saved by the device tests (expected >= 12)" -f $pulled) }

    # --- StrictMode: violations caused by app code fail; full stacks go to the evidence zip (strictmode.txt) ---
    $log = Invoke-Adb $Ctx 'logcat' '-d' '-s' 'StrictMode:*'
    Write-Utf8File (Join-Path $Ctx.EvidenceDir 'strictmode.txt') (Protect-Text $log.Output)
    $violations = @(Get-StrictModeViolations -Lines @($log.Output -split "`n"))
    $ours = @($violations | Where-Object { $_.FromApp })
    if ($ours.Count -eq 0) {
        Add-Result $Ctx 'M02.fix.strictmode' 'PASS' ("no violation from app code ({0} from Android or libraries, listed under WARNINGS)" -f $violations.Count)
    } else {
        $kinds = @($ours | Group-Object Summary | ForEach-Object { "{0}x {1}" -f $_.Count, $_.Name })
        $stack = @('first one, innermost frames first:') + @($ours[0].Frames | Select-Object -First 12 | ForEach-Object { "  at $_" })
        Add-Result $Ctx 'M02.fix.strictmode' 'FAIL' ("{0} StrictMode violation(s) from app code" -f $ours.Count) ($kinds + $stack)
    }
}
