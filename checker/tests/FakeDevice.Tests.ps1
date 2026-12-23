# Tests the checker end to end against a fake adb (Linux/macOS only; used by CI).
# Run: pwsh -File checker/tests/FakeDevice.Tests.ps1
$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$check = Join-Path $here '..\check.ps1'
$out = Join-Path ([IO.Path]::GetTempPath()) ("checker-test-" + [guid]::NewGuid())
New-Item -ItemType Directory -Path $out | Out-Null
$fakeAdb = Join-Path $here 'fake-adb'
# Files uploaded from Windows lose the executable bit, so set it here (Linux/macOS only).
if ($IsLinux -or $IsMacOS) { & chmod +x (Join-Path $fakeAdb 'adb') (Join-Path $fakeAdb 'gh') }
$env:PATH = $fakeAdb + [IO.Path]::PathSeparator + $env:PATH
$baselines = Join-Path $here '..\baselines'
$backup = $null
if (Test-Path $baselines) { $backup = "$baselines.bak-test"; Move-Item $baselines $backup }
$failures = @()
. (Join-Path $here '..\lib\Common.ps1')
function Protect-TextForTest([string]$t) { return Protect-Text $t }
function Assert([bool]$cond, [string]$msg) { if (-not $cond) { $script:failures += $msg; Write-Host "ASSERT FAILED: $msg" -ForegroundColor Red } else { Write-Host "ok: $msg" -ForegroundColor Green } }
function Run-Check([string]$sub, [switch]$Install) {
    $dir = Join-Path $out $sub; New-Item -ItemType Directory -Path $dir | Out-Null
    if ($Install) { & pwsh -NoProfile -File $check -NoOpen -NoPrompt -OutDir $dir | Out-Host }
    else { & pwsh -NoProfile -File $check -SkipInstall -NoOpen -NoPrompt -OutDir $dir | Out-Host }
    $code = $LASTEXITCODE
    $file = Get-ChildItem $dir -Filter '*-response-*.txt' | Select-Object -First 1
    return [pscustomobject]@{ Code = $code; Text = (Get-Content -Raw -Encoding UTF8 $file.FullName); Dir = $dir }
}
try {
    # 1) healthy phone
    $env:FAKE_FAIL = ''; $env:FAKE_PSS_KB = '102400'; $env:FAKE_CRASH = ''; $env:FAKE_KEY_IN_LOG = ''
    $r1 = Run-Check 'run1'
    Assert ($r1.Code -eq 0) 'healthy run exits 0'
    Assert ($r1.Text -match 'RESULT: ALL GOOD') 'healthy run says ALL GOOD'
    Assert ($r1.Text -match '\[PASS\] M01\.app\.tabs') 'tabs claim passes'
    Assert ($r1.Text -match 'coldStartMs = 612') 'cold start parsed'
    Assert ($r1.Text -match 'pssIdleMb = 100') 'PSS parsed'
    Assert ($r1.Text -match 'pssAppIdleMb = 80') 'app memory = total minus window buffers (EGL mtrack)'
    Assert ($r1.Text -match 'windowBuffersIdleMb = 20' -and $r1.Text -match 'javaHeapIdleMb = 16' -and $r1.Text -match 'codeIdleMb = 43') 'meminfo breakdown recorded'
    Assert ($r1.Text -match 'StrictMode violation') 'StrictMode warning reported'
    Assert ($r1.Text -match 'DiskReadViolation \(no app frame; first frame androidx\.profileinstaller') 'StrictMode warning names the violation and its first non-platform frame'
    Assert ($r1.Text -match '\[PASS\] M02\.app\.tabs-themes') 'M02 tabs in light + dark pass'
    Assert ($r1.Text -match '\[PASS\] M02\.app\.theme-screens\s+14 screenshots') 'M02 screenshots pulled'
    Assert ($r1.Text -match '\[PASS\] M02\.fix\.strictmode\s+no violation from app code \(2 from') 'system StrictMode violations do not fail M02'
    Assert ($r1.Text -match "DiskReadViolation inside Android's Application\.onCreate, reached from dev\.rrachitp\.mtl\.Hilt_MtlApplication\.onCreate\(Hilt_MtlApplication\.java:43\) via android\.app\.Application\.onCreate") 'Hilt super.onCreate hand-off is attributed to Android (M02.fix.strictmode-attribution)'
    Assert ($r1.Text -match '\(read: java\.io\.File\.exists') 'the frame that read the disk is named'
    Assert (Test-Path (Join-Path $r1.Dir '*evidence*.zip')) 'evidence zip written (holds strictmode.txt)'
    Assert ($r1.Text -match '\[PASS\] M03\.device\.mihon-real\s+2 sources, 2 series, 5 chapters .*adb listing agrees \(5 chapters\)') 'M03 real-folder count matches the adb listing (_tmp and non-archives skipped)'
    Assert ($r1.Text -match 'refused: 1x unsafe or broken archive: UNSAFE_PATH') 'M03 lists refused archives by reason'
    Assert ($r1.Text -match '\[PASS\] M03\.device\.mihon-read-only') 'M03 Mihon folder unchanged'
    Assert ($r1.Text -match '\[PASS\] M03\.device\.scan-500\s+500 chapters / 4000 pages: scan 1840 ms \+ save 610 ms') 'M03 500-chapter timings reported'
    Assert ($r1.Text -match 'scan500Ms = 2[,.]?450') 'scan500Ms number recorded'
    Assert ($r1.Text -match 'mihonScanMs = 2[,.]?350') 'mihonScanMs number recorded'
    Assert ($r1.Text -match '\[PASS\] M03\.app\.screens\s+5 screenshots') 'M03 screenshots pulled'
    Assert ($r1.Text -match 'device: SM-S931B, Android 16 \(API 36\)') 'device info'
    Assert ($r1.Text -match 'mode: verify M11 \+ regression M01, M02, M03, M04, M05, M06, M07, M08, M09, M10') 'M11 verified, M01-M10 regression-tested'
    Assert ($r1.Text -match '\[PASS\] M04\.device\.no-ort-telemetry') 'M04 no ONNX Runtime telemetry provider'
    Assert ($r1.Text -match '\[PASS\] M04\.device\.load-unload-20\s+20 rounds of a 16 MB model on XNNPACK: native heap 24(\.0)? -> 24\.6 MB \(growth 0\.6 MB') 'M04 leak check reported with its numbers'
    Assert ($r1.Text -match 'ortLoadUnloadNativePssGrowthMb = 0[,.]8') 'dumpsys Native Heap growth recorded'
    Assert ($r1.Text -match '\[PASS\] M04\.device\.e2e-download\s+downloaded the self-test model from GitHub in 2140 ms') 'network test ran because the checker passed -e mtlNetwork true (M04.checker.args)'
    Assert ($r1.Text -match '\[PASS\] M04\.device\.download-corrupt\s+corrupted file detected, downloaded again \(2 attempts') 'M04 corrupted download redone on the phone'
    Assert ($r1.Text -match '\[PASS\] M04\.app\.screens\s+2 screenshots') 'M04 screenshots pulled'
    Assert ($r1.Text -match '\[PASS\] M05\.device\.model\s+downloaded the detector from huggingface\.co in 3870 ms') 'M05 model download reported (checker passed -e mtlNetwork true)'
    Assert ($r1.Text -match '\[PASS\] M05\.device\.metrics\s+9 fixture pages on XNNPACK: bubbles P=0[.,]971 R=0[.,]986.*all P=0[.,]986 R=0[.,]946; median 180 ms/page') 'M05 phone metrics reported with every class'
    Assert ($r1.Text -match '\[PASS\] M05\.device\.tall-strip\s+1080 x 20000 strip in 19 tiles, 3420 ms on XNNPACK: peak tile 6[.,]2 MB, PSS 160[.,]4 -> peak 412[.,]6 MB') 'M05 tall strip AC reported with its memory numbers'
    Assert ($r1.Text -match 'detectRecall = 0[.,]9' -and $r1.Text -match 'tallStripPssGrowthMb = 252[.,]2' -and $r1.Text -match 'detectFiveLooksMsPerPage = 180') 'M05 numbers recorded'
    Assert ($r1.Text -match '\[PASS\] M05\.device\.overlay') 'M05 overlay on the phone'
    Assert ($r1.Text -match '\[PASS\] M05\.app\.screens\s+1 screenshot') 'M05 overlay screenshot pulled'
    Assert ($r1.Text -match '\[SKIP\] M05\.metrics\.ci\s+CI status not available') 'M05 CI-proven claims follow the CI status (none in the fake run)'
    Assert ($r1.Text -match '\[PASS\] M06\.device\.model\s+downloaded the text recognition model from huggingface\.co in 5210 ms') 'M06 model download reported'
    Assert ($r1.Text -match '\[PASS\] M06\.device\.cer\s+10 fixture pages on XNNPACK: Japanese 0[.,]21% \(1 wrong of 487 characters, 38/39 bubbles exact\); simplified Chinese 0[.,]00%.*traditional Chinese 1[.,]11%.*median 640 ms/page') 'M06 error rate per language reported'
    Assert ($r1.Text -match '\[PASS\] M06\.device\.order\s+410 of 410 bubble pairs in the right order') 'M06 reading order reported'
    Assert ($r1.Text -match 'ocrCerHantPct = 1[.,]1' -and $r1.Text -match 'ocrOrderPct = 100' -and $r1.Text -match 'ocrPssGrowthMb = 90[.,]5') 'M06 numbers recorded'
    Assert ($r1.Text -match '\[PASS\] M06\.device\.override' -and $r1.Text -match '\[PASS\] M06\.device\.overlay' -and $r1.Text -match '\[PASS\] M06\.device\.reading-choice') 'M06 override, overlay and series choice on the phone'
    Assert ($r1.Text -match '\[PASS\] M06\.app\.screens\s+2 screenshots') 'M06 screenshots pulled'
    Assert ($r1.Text -match '\[PASS\] M07\.device\.key\s+encrypted by Android Keystore.*41 files searched') 'M07 key storage reported'
    Assert ($r1.Text -match '\[PASS\] M07\.device\.offline' -and $r1.Text -match '\[PASS\] M07\.device\.screen') 'M07 offline mode and Translation screen on the phone'
    Assert ($r1.Text -match '\[PASS\] M07\.device\.ocr-accelerator\s+median per page over 4 pages x 4 rounds on CPU: reading 560 ms, detection 310 ms') 'M07 reading speed compared'
    Assert ($r1.Text -match 'ocrReadCpuMs = 560' -and $r1.Text -match 'ocrTruePeakMb = 452[.,]3') 'M07 numbers recorded'
    Assert ($r1.Text -match '\[PASS\] M07\.device\.ocr-memory\s+PSS 185[.,]2 MB at the start.*growth 1[.,]2 MB') 'M07 memory over rounds reported'
    Assert ($r1.Text -match '\[SKIP\] M07\.cloud\.gemini\s+optional') 'the Gemini call is optional: skipped without -WithCloud, and the run is still ALL GOOD'
    Assert ($r1.Text -match '\[PASS\] M07\.app\.screens\s+2 screenshots') 'M07 screenshots pulled'
    Assert ($r1.Text -match '\[PASS\] M08\.device\.speed\s+Gemma 4 E2B on GPU: 48[.,]2 tokens/s written.*CPU alone: 19[.,]5') 'M08 speed reported with its backend'
    Assert ($r1.Text -match '\[PASS\] M08\.device\.memory\s+PSS 150[.,]2 MB at the start, 1720[.,]4 MB peak') 'M08 peak memory reported'
    Assert ($r1.Text -match '\[PASS\] M08\.device\.unload' -and $r1.Text -match '\[PASS\] M08\.device\.quality\s+8 pages: chrF 67[.,]9, meaning kept in 100') 'M08 unload and quality reported'
    Assert ($r1.Text -match 'llmTokensPerSecond = 48[.,]2' -and $r1.Text -match 'llmPeakMb = 1[.,]?720[.,]4') 'M08 numbers recorded'
    Assert ($r1.Text -match '\[SKIP\] M08\.cloud\.compare\s+optional' -and $r1.Text -match '\[PASS\] M08\.app\.screens\s+2 screenshots') 'the comparison with Gemini is optional; M08 screenshots pulled'
    Assert ($r1.Text -match '\[PASS\] M09\.device\.model\s+downloaded the text removal model from huggingface\.co in 7420 ms') 'M09 model download reported'
    Assert ($r1.Text -match '\[PASS\] M09\.device\.fast\s+4 fixture pages without a model: plain bubbles 42 ms a page, artwork 95 ms a page; plain \(24 texts\): 0([.,]0)?% of the lettering left') 'M09 AC: speed without the model reported'
    Assert ($r1.Text -match '\[PASS\] M09\.device\.best\s+4 fixture pages with lama-manga on XNNPACK: 4015 ms a page for artwork \(11 model windows, 1460 ms each\)') 'M09 AC: speed with the model reported'
    Assert ($r1.Text -match '\[PASS\] M09\.device\.memory\s+PSS 150[.,]1 MB at the start, 1010[.,]6 MB peak' -and $r1.Text -match '\[PASS\] M09\.device\.accelerator\s+one window: XNNPACK 1450 ms, CPU 2100 ms') 'M09 memory and accelerators reported'
    Assert ($r1.Text -match 'inpaintModelMsPerPage = 4[.,]?015' -and $r1.Text -match 'inpaintPlainMsPerPage = 42' -and $r1.Text -match 'inpaintBestError = 6[.,]1') 'M09 numbers recorded'
    Assert ($r1.Text -match '\[PASS\] M09\.device\.setting' -and $r1.Text -match '\[PASS\] M09\.device\.overlay' -and $r1.Text -match '\[PASS\] M09\.app\.screens\s+3 screenshots') 'M09 setting, overlay and screenshots'
    Assert ($r1.Text -match '\[PASS\] M10\.device\.inpaint-memory\s+text removal model, 4 rounds in a fresh process: .*growth 1[.,]3 MB' -and $r1.Text -match '\[PASS\] M10\.device\.inpaint-threads\s+one window on the CPU \(8 cores\): 2 threads 9800 ms, 4 threads 5846 ms, 6 threads 4900 ms, 8 threads 5100 ms') 'M09 follow-ups: memory and threads reported'
    Assert ($r1.Text -match '\[PASS\] M10\.device\.pages\s+4 fixture pages with 38 texts' -and $r1.Text -match '\[PASS\] M10\.device\.chapter-60\s+60 pages \(60 pictures, 31[.,]4 MB\).*265[.,]5 MB peak \(\+121[.,]5\)') 'M10 AC: the 60-page chapter with its memory'
    Assert ($r1.Text -match '\[PASS\] M10\.device\.mihon-write\s+"__clarent_test__ \[EN\]" written into local/ \(3 pages.*the adb listing agrees' -and $r1.Text -match '\[PASS\] M10\.device\.mihon-shows\s+Mihon > Browse > Local source shows' -and $r1.Text -match '\[PASS\] M10\.device\.mihon-clean') 'M10 AC: written, seen in Mihon, removed'
    Assert ($r1.Text -match 'inpaintThreads6Ms = 4[.,]?900' -and $r1.Text -match 'exportPeakMb = 265[.,]5' -and $r1.Text -match '\[PASS\] M10\.app\.screens\s+4 finished page pictures and 3 screenshots') 'M10 numbers and pictures'
    Assert ($r1.Text -match '\[PASS\] M11\.device\.service\s+long press, Translate: 20 prepared pages' -and $r1.Text -match '\[PASS\] M11\.device\.chapter-20\s+20 pages, 190 texts, from Translate to Mihon''s folder in 184 s.*3120[.,]5 MB peak') 'M11 AC: the 20-page chapter with its times and memory'
    Assert ($r1.Text -match '\[PASS\] M11\.device\.kill\s+app killed after 6 of 20 pages were finished; opened again, it kept 6 finished pages, read 0 again.*signal 9' -and $r1.Text -match '\[PASS\] M11\.device\.user-library' -and $r1.Text -match '\[PASS\] M11\.app\.screens\s+4 pages of the finished chapter and 2 screenshots') 'M11 AC: killed in the middle and gone on; user library back'
    Assert ($r1.Text -match 'queueFinishMsPerPage = 460' -and $r1.Text -match 'chapterMs = 184[.,]?000') 'M11 numbers recorded'
    Assert ((Protect-TextForTest ('sent AQ.' + ('x' * 40) + ' ok')) -eq 'sent [REDACTED] ok') 'Google authorization keys are redacted'

    # 1b) M01.fix.all-skip-not-good: the first real run (2026-12-20 12:54). Phone fine, but gh fails because
    #     ci.yml is not on main yet, so nothing is installed and every claim is SKIP. Must not say ALL GOOD.
    $env:FAKE_GH = '404'
    $r1b = Run-Check 'run1b' -Install
    $env:FAKE_GH = ''
    $allCount = 0
    foreach ($mf in (Get-ChildItem (Join-Path $here '..\manifests') -Filter 'M*.json')) { $allCount += @((Get-Content -Raw -Encoding UTF8 $mf.FullName | ConvertFrom-Json).claims).Count }
    Assert ($r1b.Text -match "PASS 0 \| FAIL 0 \| SKIP $allCount ") "gh 404 run skips all $allCount claims"
    Assert ($r1b.Text -notmatch 'ALL GOOD') 'all-SKIP run never says ALL GOOD'
    Assert ($r1b.Text -match 'RESULT: NOT VERIFIED') 'all-SKIP run says NOT VERIFIED'
    Assert ($r1b.Text -match 'app was not installed') 'NOT VERIFIED gives the reason'
    Assert ($r1b.Code -eq 2) 'NOT VERIFIED run exits 2'
    Assert ($r1b.Text -match 'workflow ci.yml not found') 'gh error shown under environment problems'

    # 1c) no phone connected at all
    $env:FAKE_NO_DEVICE = '1'
    $r1c = Run-Check 'run1c'
    $env:FAKE_NO_DEVICE = ''
    Assert ($r1c.Text -match 'RESULT: NOT VERIFIED') 'no phone says NOT VERIFIED'
    Assert ($r1c.Code -eq 2) 'no phone exits 2'

    # 1d) M02.fix.test-apk-signature (checker run 2026-12-20 15:54): the test package on the phone has an old
    #     signature. The checker must reinstall it by itself and still verify everything.
    $apks = Join-Path $out 'apks'; New-Item -ItemType Directory -Path $apks | Out-Null
    Set-Content (Join-Path $apks 'app-debug.apk') 'APK'; Set-Content (Join-Path $apks 'app-debug-androidTest.apk') 'APK'
    $state = Join-Path $out 'sig'; New-Item -ItemType Directory -Path $state | Out-Null
    $env:FAKE_TEST_SIG = $state
    $d1d = Join-Path $out 'run1d'; New-Item -ItemType Directory -Path $d1d | Out-Null
    & pwsh -NoProfile -File $check -ApkDir $apks -NoOpen -NoPrompt -OutDir $d1d | Out-Host
    $env:FAKE_TEST_SIG = ''
    $t1d = Get-Content -Raw -Encoding UTF8 (Get-ChildItem $d1d -Filter '*-response-*.txt' | Select-Object -First 1).FullName
    Assert ($t1d -match '\[PASS\] CORE\.install') 'old test-package signature is fixed by reinstalling it'
    Assert ($t1d -match 'had an old signature; it was uninstalled and installed again') 'the reinstall is reported under WARNINGS'
    Assert ($t1d -match 'RESULT: ALL GOOD') 'run with a reinstalled test package is ALL GOOD'
    Assert ((Protect-TextForTest 'C:\Users\Jane Doe\AppData\x.apk') -eq 'C:\Users\<you>\AppData\x.apk') 'user folder names with spaces are fully redacted'

    # 1e) M03: no Mihon folder picked in the app yet. The real-folder test is skipped by its assumption and, with
    #     -NoPrompt, nobody is asked: the run must say NOT VERIFIED and name the claim.
    $env:FAKE_NO_MIHON = '1'
    $r1e = Run-Check 'run1e'
    $env:FAKE_NO_MIHON = ''
    Assert ($r1e.Text -match '\[SKIP\] M03\.device\.mihon-real\s+no Mihon folder picked') 'no picked folder skips the real-folder claim with the reason'
    Assert ($r1e.Text -match '\[SKIP\] M03\.device\.mihon-read-only') 'read-only check skipped without the folder'
    Assert ($r1e.Text -match 'RESULT: NOT VERIFIED' -and $r1e.Code -eq 2) 'skipped real-folder claim gives NOT VERIFIED (exit 2)'

    # 1f) M03: the Mihon folder listing changes during the run -> the read-only claim fails.
    $env:FAKE_MIHON_CHANGES = '1'
    $r1f = Run-Check 'run1f'
    $env:FAKE_MIHON_CHANGES = ''
    Assert ($r1f.Text -match '\[(FAIL|REGRESSION)\] M03\.device\.mihon-read-only') 'a changed Mihon folder fails the read-only claim'

    # 1g) S25 2026-12-20 22:51: total PSS +30% only because the window kept 4 frame buffers instead of 2 (EGL mtrack
    #     20 -> 41 MB); the app's own memory was flat. That must not be a regression.
    $env:FAKE_PSS_KB = '133120'; $env:FAKE_EGL_KB = '51200'
    $r1g = Run-Check 'run1g'
    $env:FAKE_PSS_KB = ''; $env:FAKE_EGL_KB = ''
    Assert ($r1g.Text -match 'pssIdleMb = 130' -and $r1g.Text -notmatch 'pssIdleMb = 130[^\r\n]*REGRESSED') 'window buffers alone do not flag a regression'
    Assert ($r1g.Text -match 'pssAppIdleMb = 80[^\r\n]*\(prev 80') 'app memory compared with the previous run'

    # 1h) M07: -WithCloud translates one line with the key saved in the app; without a saved key it is skipped with the reason.
    $env:FAKE_CLOUD = '1'
    $d1h = Join-Path $out 'run1h'; New-Item -ItemType Directory -Path $d1h | Out-Null
    & pwsh -NoProfile -File $check -SkipInstall -WithCloud -NoOpen -NoPrompt -OutDir $d1h | Out-Host
    $env:FAKE_CLOUD = ''
    $t1h = Get-Content -Raw -Encoding UTF8 (Get-ChildItem $d1h -Filter '*-response-*.txt' | Select-Object -First 1).FullName
    Assert ($t1h -match '\[PASS\] M07\.cloud\.gemini\s+"Good morning, Senpai!" from gemini-9-flash in 1840 ms') '-WithCloud reports the real translation'
    Assert ($t1h -match 'geminiMs = 1[.,]?840') 'geminiMs recorded'
    Assert ($t1h -match '\[PASS\] M08\.cloud\.compare\s+gemini-9-flash: chrF 76[.,]3.*Gemma 4 E2B on the phone: chrF 67[.,]9') '-WithCloud compares both engines on the same lines'
    $d1i = Join-Path $out 'run1i'; New-Item -ItemType Directory -Path $d1i | Out-Null
    & pwsh -NoProfile -File $check -SkipInstall -WithCloud -NoOpen -NoPrompt -OutDir $d1i | Out-Host
    $t1i = Get-Content -Raw -Encoding UTF8 (Get-ChildItem $d1i -Filter '*-response-*.txt' | Select-Object -First 1).FullName
    Assert ($t1i -match '\[SKIP\] M07\.cloud\.gemini\s+no Gemini key saved' -and $t1i -match 'RESULT: ALL GOOD') '-WithCloud without a saved key says so'

    # 1j) M07.fix.checker-progress: tests and downloads are shown while they run; keys without credit are not an app failure.
    $env:FAKE_CLOUD = 'broke'
    $d1j = Join-Path $out 'run1j'; New-Item -ItemType Directory -Path $d1j | Out-Null
    $console = (& pwsh -NoProfile -File $check -SkipInstall -WithCloud -NoOpen -NoPrompt -OutDir $d1j | Out-String)
    $env:FAKE_CLOUD = ''
    $t1j = Get-Content -Raw -Encoding UTF8 (Get-ChildItem $d1j -Filter '*-response-*.txt' | Select-Object -First 1).FullName
    Assert ($t1j -match '\[SKIP\] M07\.cloud\.gemini\s+Google refused every saved key, the app itself works: key 1 PAYMENT_NEEDED, key 2 QUOTA_USED_UP' -and $t1j -match 'RESULT: ALL GOOD') 'keys without credit are reported as an account problem'
    Assert ($console -match 'running OcrDeviceTest on the phone' -and $console -match 'fixturePagesAreReadInOrder' -and $console -match 'OcrDeviceTest took') 'running tests are shown live'
    Assert ($console -match 'ppocr-v6s-manga: 5120 of 20648 KB') 'download progress is shown live'
    Assert ($t1j -match '\[SKIP\] M08\.cloud\.compare\s+Google did not translate every page, the app itself works: ja-glossary SERVER HTTP 503') 'an overloaded Google skips the comparison with the reason'
    Assert ($t1j -match '\[PASS\] M06\.device\.cer') 'progress lines are not mistaken for a result'

    # 1k) M07.fix.tall-strip-peak: the same peak from a lower start is not a regression.
    $env:FAKE_STRIP_START = '10.0'
    $r1k = Run-Check 'run1k'
    $env:FAKE_STRIP_START = ''
    Assert ($r1k.Text -match 'tallStripPssGrowthMb = 402[.,]6 MB \(prev 252[.,]2\)' -and $r1k.Text -match 'tallStripPeakMb = 412[.,]6 MB \(prev 412[.,]6\)') 'tall strip growth and peak are both recorded'
    Assert ($r1k.Text -notmatch 'REGRESSED' -and $r1k.Text -match 'RESULT: ALL GOOD') 'the same peak from a lower start is not a regression'

    # 1l) M08: no on-device model on the phone, and nobody to ask: not tested is not good.
    $env:FAKE_NO_LLM = '1'
    $r1l = Run-Check 'run1l'
    $env:FAKE_NO_LLM = ''
    Assert ($r1l.Code -eq 2 -and $r1l.Text -match 'RESULT: NOT VERIFIED') 'without an on-device model the run is NOT VERIFIED'
    Assert ($r1l.Text -match '\[SKIP\] M08\.device\.speed\s+no on-device model: run the checker again and answer y' -and $r1l.Text -match '\[PASS\] M08\.device\.library') 'it says how to get one; the checks without a model still run'

    # 1m) M08: the graphics driver takes the app down once; the second run shows that the app left the GPU out.
    $env:FAKE_LLM_DIES = Join-Path $out 'dies'; New-Item -ItemType Directory -Path $env:FAKE_LLM_DIES | Out-Null
    $r1m = Run-Check 'run1m'
    $env:FAKE_LLM_DIES = ''
    Assert ($r1m.Text -match 'M08: the app died while the on-device model ran' -and $r1m.Text -match 'does not run on every part of this phone: GPU: did not work on this phone before') 'a death and the backend left out are warnings'
    Assert ($r1m.Text -match '\[PASS\] M08\.device\.speed\s+Gemma 4 E2B on CPU') 'the second run passes on the CPU'

    # 1n) M08.fix.failure-reason: an assertion's later lines say what went wrong.
    $env:FAKE_FAIL = 'theRouteIsChosenAndSaved'
    $r1n = Run-Check 'run1n'
    $env:FAKE_FAIL = ''
    Assert ($r1n.Text -match '\| expected to be empty' -and $r1n.Text -match '\| but was: \{ja-glossary=SERVER\}' -and $r1n.Text -notmatch '\| Error in y') 'the whole message of a failed test is in the response file'

    # 1o) M10: Mihon's screens can't be followed and nobody can be asked: skipped with the reason, and the series is still removed.
    $env:FAKE_MIHON_UI = '1'
    $r1o = Run-Check 'run1o'
    $env:FAKE_MIHON_UI = ''
    Assert ($r1o.Code -eq 2 -and $r1o.Text -match '\[SKIP\] M10\.device\.mihon-shows\s+no Browse tab found in Mihon' -and $r1o.Text -match '\[PASS\] M10\.device\.mihon-clean') 'Mihon could not be looked into: NOT VERIFIED with the reason, test series removed'

    Assert ($r1l.Text -match '\[SKIP\] M11\.device\.chapter-20\s+no on-device model' -and $r1l.Text -match '\[PASS\] M11\.device\.kill') 'M11 without a language model: the chapter is skipped with the reason, the rest still runs'

    # 1p) M11: after the kill the chapter was completed, but every page was made again. The test may pass; the claim must not.
    $env:FAKE_KILL_REDO = '1'
    $r1p = Run-Check 'run1p'
    $env:FAKE_KILL_REDO = ''
    Assert ($r1p.Code -eq 1 -and $r1p.Text -match '\[REGRESSION\] M11\.device\.kill .*kept 0 finished pages, read 20 again.*no page is made twice') 'pages made twice after a kill fail the M11 AC'

    # 2) a test that used to pass now fails, memory grows 60%, a crash file and a leaked key
    $env:FAKE_FAIL = 'survivesRotationAndKeepsTab'; $env:FAKE_PSS_KB = '163840'; $env:FAKE_CRASH = '1'; $env:FAKE_KEY_IN_LOG = '1'
    $env:FAKE_STRICT_APP = '1'; $env:FAKE_LEAK = '1'; $env:FAKE_ORT_TELEMETRY = '1'; $env:FAKE_DETECT_LOW = '1'; $env:FAKE_STRIP_PSS = '780.0'; $env:FAKE_OCR_BAD = '1'; $env:FAKE_OCR_KEEPS = '1'; $env:FAKE_LLM_BAD = '1'; $env:FAKE_INPAINT_BAD = '1'; $env:FAKE_EXPORT_BAD = '1'; $env:FAKE_QUEUE_BAD = '1'
    $r2 = Run-Check 'run2'
    $env:FAKE_STRICT_APP = ''; $env:FAKE_LEAK = ''; $env:FAKE_ORT_TELEMETRY = ''; $env:FAKE_DETECT_LOW = ''; $env:FAKE_STRIP_PSS = ''; $env:FAKE_OCR_BAD = ''; $env:FAKE_OCR_KEEPS = ''; $env:FAKE_LLM_BAD = ''; $env:FAKE_INPAINT_BAD = ''; $env:FAKE_EXPORT_BAD = ''; $env:FAKE_QUEUE_BAD = ''
    Assert ($r2.Text -match '\[REGRESSION\] M02\.fix\.strictmode') 'StrictMode violation from app code fails M02.fix.strictmode (REGRESSION)'
    Assert ($r2.Text -match 'DiskWriteViolation at dev\.rrachitp\.mtl\.logging\.AppLogging') 'the app frame of the violation is named'
    Assert ($r2.Text -match 'innermost frames first:') 'the failing violation''s stack is in the response file'
    Assert ($r2.Code -eq 1) 'failing run exits 1'
    Assert ($r2.Text -match '\[REGRESSION\] M01\.app\.rotation') 'rotation marked as REGRESSION (baseline kept through NOT VERIFIED runs)'
    Assert ($r2.Text -match 'AssertionError: node screen_queue not displayed') 'failure stack included'
    Assert ($r2.Text -match 'pssAppIdleMb = 140.*REGRESSED') 'app memory regression flagged'
    Assert ($r2.Text -match '\[REGRESSION\] M01\.logging\.pulled') 'API key in logs is a failure'
    Assert ($r2.Text -match '\[REGRESSION\] M01\.app\.no-crashes') 'crash file is a failure (was PASS, so REGRESSION)'
    Assert ($r2.Text -match 'crash-20261220') 'crash contents included'
    Assert ($r2.Text -match 'tallStripPeakMb = 780.*REGRESSED') 'a higher tall strip peak is a regression'
    Assert ($r2.Text -notmatch 'supersecret') 'secrets redacted in response'
    Assert ($r2.Text -notmatch 'AIzaSyLEAKED') 'API key never copied into response'
    Assert ($r2.Text -match 'RESULT: NEEDS FIXES') 'says NEEDS FIXES'
    Assert ($r2.Text -match '\[REGRESSION\] M04\.device\.load-unload-20 .*growth 40(\.0)? MB.*limits: growth < 8 MB') 'a native-memory leak fails the M04 AC with its numbers'
    Assert ($r2.Text -match '\[REGRESSION\] M04\.device\.no-ort-telemetry') 'a leftover ONNX Runtime telemetry provider fails'
    Assert ($r2.Text -match '\[REGRESSION\] M05\.device\.metrics .*all P=0[.,]986 R=0[.,]710.*limits: all P and R >= 0[.,]9') 'low detection recall fails the M05 AC with its numbers'
    Assert ($r2.Text -match 'detectRecall = 0[.,]7[^\r\n]*REGRESSED') 'a recall drop is flagged as a number regression (higher is better)'
    Assert ($r2.Text -match '\[REGRESSION\] M05\.device\.tall-strip .*\(\+619[.,]6\).*limits: test passes, PSS growth < 500 MB') 'too much memory on the tall strip fails the M05 AC'
    Assert ($r2.Text -match '\[REGRESSION\] M06\.device\.cer .*Japanese 12[.,]00%.*limit: 5% per language') 'a high error rate fails the M06 AC with its numbers'
    Assert ($r2.Text -match '\[REGRESSION\] M06\.device\.order\s+350 of 410 bubble pairs') 'bubbles out of order fail the M06 AC'
    Assert ($r2.Text -match '\[REGRESSION\] M07\.device\.ocr-memory .*growth 211(\.0)? MB.*limits: growth < 48 MB') 'memory that grows every round fails with its numbers'

    Assert ($r2.Text -match '\[REGRESSION\] M08\.device\.speed .*limit: 5 tokens/s' -and $r2.Text -match '\[REGRESSION\] M08\.device\.quality .*chrF 21[.,]4.*limits: chrF 60') 'a slow or garbled model fails with its numbers'
    Assert ($r2.Text -match '\[REGRESSION\] M08\.device\.unload .*limits: model closed') 'a model that stays in memory fails'
    Assert ($r2.Text -match 'llmTokensPerSecond = 3[.,]1[^\r\n]*REGRESSED') 'a speed drop is flagged as a number regression'

    Assert ($r2.Text -match '\[REGRESSION\] M09\.device\.best .*artwork \(14 texts\): 22[.,]5% of the lettering left.*limits: plain 0\.5% left') 'lettering left on artwork fails the M09 AC with its numbers'
    Assert ($r2.Text -match '\[REGRESSION\] M09\.device\.memory .*limits: 1800 MB peak, 150 MB kept') 'memory the text removal model keeps is a failure'
    Assert ($r2.Text -match '\[REGRESSION\] M10\.device\.chapter-60 .*799[.,]5 MB peak.*growth < 350 MB' -and $r2.Text -match '\[REGRESSION\] M10\.device\.inpaint-memory') 'a chapter that needs too much memory fails the M10 AC with its numbers'
    Assert ($r2.Text -match '\[REGRESSION\] M11\.device\.chapter-20 .*11 page\(s\) with original text left.*limits: the test passes') 'a chapter that is not translated completely fails the M11 AC with its numbers'
    Assert ($r2.Text -match '\[REGRESSION\] M10\.device\.mihon-write .*old\.tmp') 'a leftover file in Mihon''s folder fails'

    # 3) CI #1 (2026-12-20 13:14): latest CI run failed and no green run exists. The response file must show the
    #    real error of EVERY failed job, not the tail of a Gradle stack trace. Runs last because a NEEDS FIXES
    #    run saves a baseline.
    $env:FAKE_GH = 'failed'; $env:FAKE_FAIL = ''; $env:FAKE_PSS_KB = '102400'; $env:FAKE_CRASH = ''; $env:FAKE_KEY_IN_LOG = ''
    $r3 = Run-Check 'run3' -Install
    $env:FAKE_GH = ''
    Assert ($r3.Code -eq 1) 'failed CI run exits 1'
    Assert ($r3.Text -match '\[FAIL\] M01\.ci\.green') 'failed CI marks M01.ci.green FAIL'
    Assert ($r3.Text -match "Execution failed for task ':app:connectedDebugAndroidTest'") 'Gradle "What went wrong" reason included'
    Assert ($r3.Text -match 'TEST FAILED: dev\.rrachitp\.mtl\.LoggingDeviceTest#logFileIsWrittenAndRedacted') 'failed test names included'
    Assert ($r3.Text -match '\[Checker scripts \(ubuntu-latest\)\]') 'second failed job included'
    Assert ($r3.Text -match 'All checker tests passed') 'checker job shows its last useful line'
    Assert ($r3.Text -notmatch 'ResolveMutableCachingStateStep') 'stack frames left out'
    Assert ($r3.Text -match 'no green CI run exists yet') 'says why nothing was installed'
    Assert (Test-Path (Join-Path $r3.Dir '*evidence*.zip')) 'evidence zip written'

    # 4) The emulator logs of a CI run (M11.fix.ci-strictmode): a violation from app code fails, one of a library does not.
    $ps = (Get-Process -Id $PID).Path
    $script = Join-Path (Split-Path -Parent $here) 'check-logcats.ps1'
    $logs = Join-Path $out 'logcats'
    [void](New-Item -ItemType Directory -Force -Path $logs)
    $none = (& $ps -NoProfile -File $script -Folder $logs 2>&1 | Out-String)
    Assert ($LASTEXITCODE -eq 1 -and $none -match 'no logcat files') 'missing emulator logs are not taken for good ones'
    $head = '12-20 10:00:01.000  1  1 D StrictMode: StrictMode policy violation; ~duration=5 ms: android.os.strictmode.DiskReadViolation'
    $at = '12-20 10:00:01.000  1  1 D StrictMode: ' + "`tat "
    Set-Content -LiteralPath (Join-Path $logs 'logcat-A-one.txt') -Value @($head, ($at + 'java.io.File.exists(File.java:829)'), ($at + 'androidx.lib.Thing.run(Thing.java:5)'))
    $good = (& $ps -NoProfile -File $script -Folder $logs 2>&1 | Out-String)
    Assert ($LASTEXITCODE -eq 0 -and $good -match '0 violation') 'a library''s violation does not fail the emulator job'
    Set-Content -LiteralPath (Join-Path $logs 'logcat-B-two.txt') -Value @($head, ($at + 'java.io.File.exists(File.java:829)'), ($at + 'dev.rrachitp.mtl.core.Thing.run(Thing.kt:7)'))
    $bad = (& $ps -NoProfile -File $script -Folder $logs 2>&1 | Out-String)
    Assert ($LASTEXITCODE -eq 1 -and $bad -match 'TEST FAILED: StrictMode in B-two') 'a violation from app code fails the emulator job and names the test'
} finally {
    $gen = Join-Path $here '..\baselines'
    if (Test-Path $gen) { Remove-Item -Recurse -Force $gen }
    if ($backup) { Move-Item $backup $baselines }
    Remove-Item -Recurse -Force $out
}
if ($failures.Count -gt 0) { Write-Host "$($failures.Count) assertion(s) failed" -ForegroundColor Red; exit 1 }
Write-Host 'All checker tests passed' -ForegroundColor Green
# Set the exit code on purpose: otherwise the last native command's exit code (run 2 exits 1 by design) leaks out
# and fails the CI step even though every assertion passed (CI #1, Checker scripts (ubuntu-latest)).
exit 0
