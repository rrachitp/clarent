# Clarent testing and the output checker

> Synced copy of `clarent/TESTING.md` from the "github projects" Claude Project.

Goal: **you never test by hand step by step, and you never copy-paste output into the chat.** CI tests
everything it can on emulators. For the rest, you run one PowerShell command on your Windows PC with the phone
connected. It installs the app, drives it and measures it. It checks **every claim the last chat made** plus
**everything earlier milestones built** (regression), and writes one plain-text response file that you attach
in the next chat.

---

## 0. The chat loop (how verification carries between chats)

```
Chat N builds Mxx ──► delivers code + checker/manifests/Mxx.json (one check per claim)
        │
        ▼
You run ONE command:  .\checker\check.ps1      (no switches needed)
        │
        ▼
clarent-response-Mxx-<date>.txt  (+ optional evidence zip)  ──► attach in Chat N+1
        │
        ▼
Chat N+1 first: verifies Chat N's claims, confirms no regressions, fixes failures,
then builds the next milestone and delivers its own manifest. Repeat.
```

- **Claims manifest:** every chat writes `checker/manifests/Mxx.json`. It lists each thing the chat says it did
  (each roadmap story or AC, each bug fix) and the check ID that proves it. A claim with no automated check must
  say why and give a `[device-manual]` step. Those should be rare.
- **Default run = verify + regress:** with no switches, `check.ps1` runs the newest milestone's manifest
  **and every earlier milestone's checks**. A change that breaks M03 shows up while you are on M07.
- **Device tests that change phone settings** (theme inside the app, font size 200% in `FontScaleDeviceTest`) save
  the user's values first and always restore them. Tests that need screenshots save PNGs to the app's external files
  folder (`Android/data/<app>/files/checker/`); the checker pulls them into the evidence zip and deletes them.
- **StrictMode:** the WARNINGS section lists each StrictMode violation as `<type> at <app frame>` or
  `<type> (no app frame; first frame <library frame>)`, so a chat never needs the evidence zip for them. From M02 a
  violation caused by app code fails `M02.fix.strictmode` (with its stack in the response file). A read inside
  Android's own `Application.onCreate`, reached through Hilt's generated `super.onCreate()` hand-off, is listed
  under WARNINGS but is not the app's (checker 1.2.0). All StrictMode stacks are saved as `strictmode.txt`.
  Since checker 1.11.3 CI applies the same rule to the emulator logs (`checker/check-logcats.ps1`).
- **Your real Mihon folder (M03):** `MihonFolderDeviceTest` scans it through SAF only after you picked it in the
  app. If you haven't, the checker opens the app and asks once in the console ("pick the folder, then press Enter";
  type `s` to skip). `-NoPrompt` (used by CI and the fake-phone tests) never asks; the claim is then SKIP and the
  run says NOT VERIFIED. The checker counts chapters itself with `adb shell find` and compares; it fingerprints
  `downloads/` and `local/` with `ls -lRa | md5sum` before and after (including one more real scan) to prove
  nothing was changed. Device tests that need a library use a fixture folder in the app's own storage
  (`file://`, debug builds only) and restore your folder settings afterwards.
- **Memory (checker 1.3.1):** idle memory is read 5 s after a cold start. The response file lists the total PSS (limit
  350 MB) and its breakdown: `pssAppIdleMb` (total minus EGL mtrack), `windowBuffersIdleMb` (EGL mtrack: the window's
  frame buffers, 2 on a still screen and up to 4 after animation), `javaHeapIdleMb`, `codeIdleMb`, `graphicsIdleMb`.
  The regression check follows `pssAppIdleMb`, so extra frame buffers alone are not reported as a regression.
- **Models and the network (checker 1.4.0, M04):** device tests can get instrumentation arguments
  (`Invoke-InstrumentedClass ... @{ mtlNetwork = 'true' }`). Only the phone checker passes `mtlNetwork=true`, so the
  real download of the self-test model from GitHub (`StorageScreenDeviceTest#downloadCheckAndDeleteTheSelftestModel`)
  runs on the phone and is skipped on CI emulators. Downloads with corrupted or interrupted data run against a local
  HTTPS MockWebServer inside the test (no internet needed). The 20x load/unload leak check records allocated native
  heap and the process's own `dumpsys meminfo` Native Heap before and after (`M04-loadunload.json`); the checker fails
  the claim at 8 MB / 16 MB growth or any session left open. The test leaves your own models alone (it restores the
  self-test model if you had it, and your Wi-Fi-only choice).
- **Detection (checker 1.5.0, M05):** `DetectionDeviceTest` needs the detector (11 MB). It uses an installed copy if
  there is one; on CI emulators the test APK carries it (`-Pmtl.testModelDir=.models`, fetched by
  `scripts/fetch-test-models.sh`); on the phone the checker passes `mtlNetwork=true`, so the test downloads it from
  Hugging Face through the app (SHA-256 checked) and removes it again afterwards if you had not installed it. It records
  precision/recall on the fixture set (`M05-detect.json`), the 1080 × 20000 strip run with PSS sampled after every tile
  (`M05-tallstrip.json`), where the model came from (`M05-model.json`) and a screenshot of the detection overlay.
  Numbers: `detectPrecision`, `detectRecall` (higher is better), `detectMsPerPage`, `tallStripMs`,
  `tallStripPeakMb` (compared with the last run since 1.7.2), `tallStripPssGrowthMb` (limit only: it depends on what the
  process already held), `detectorDownloadMs`. The claim fails below P/R 0.9 (bubble recall 0.95) or at 500 MB PSS growth.
- **Text recognition (checker 1.6.0, M06):** `OcrDeviceTest` needs the detector and the OCR model (21 MB); `ModelProvision`
  gets them the same way as in M05 (installed copy, test APK on emulators, or a real download on the phone) and removes
  what it installed. It records the character error rate per language, reading order, time and memory on the OCR fixture
  set (`M06-ocr.json`), checks the left-to-right override and reads the sample page on the overlay.
  `ReadingOrderDeviceTest` changes a fixture series' reading order. Numbers: `ocrCerJaPct`, `ocrCerHansPct`,
  `ocrCerHantPct`, `ocrCerAllPct` (percent, lower is better), `ocrOrderPct`, `ocrMsPerPage`, `ocrPssGrowthMb`,
  `ocrDownloadMs`. The claims fail above 5% errors in any language or below 98% of bubble pairs in order. In CI,
  `OcrAccuracyTest` does the same on the JVM (`ocr-metrics` artifact; `errors.txt` lists every misread bubble).
- **Translation (checker 1.7.0, M07):** `TranslationDeviceTest` stores a made-up key in the real Android Keystore and searches the
  app's files, logs and a crash file for it, and tries offline mode against Gemini and a model download. Your own key is never read
  out, changed or copied. `check.ps1 -WithCloud` also translates one line with the key saved in the app (about a thousand
  tokens); without it `M07.cloud.gemini` is SKIP, which does not affect the verdict. If Google refuses every
  saved key (no credit, limit), the claim is SKIP with that reason. `OcrPerformanceDeviceTest` reads 4 pages in 4 rounds and checks
  that the faster CPU provider is used: `ocrReadCpuMs`, `detectCpuMs`, `ocrTruePeakMb`, `ocrKeptGrowthMb` (fails at 48 MB kept).
- **On-device translation (checker 1.8.0, M08):** `OnDeviceLlmDeviceTest` needs Gemma 4 E2B (2.5 GB). If the phone has no translation model, the
  checker asks once at the start whether to download it through the app (Wi-Fi only, stays installed); without it the four model claims
  are SKIP and the run is NOT VERIFIED. It translates the evaluation set (8 pages, 41 lines): `llmTokensPerSecond`,
  `llmPromptTokensPerSecond`, `llmCpuTokensPerSecond`, `llmLoadMs`, `llmMsPerPage`, `llmPeakMb` (PSS), `llmFreeDropMb` (how far the
  phone's free memory fell, which also shows graphics memory), `llmChrf`, `llmMeaningPct`. Limits: 5 tokens/s, 5000 MB, chrF 60, meaning 85%, less than
  300 MB kept after the job. If the app dies (graphics driver), the class runs once more, which shows whether the app then leaves the
  GPU out. `-WithCloud` also sends the set to Gemini (about 12 000 tokens): `geminiChrf`, `geminiMeaningPct`. If Google does not translate every
  page (account, or HTTP 5xx after the app waited), the claim is SKIP with the pages and the reason, and no scores are recorded; an
  answer the app cannot read stays a FAIL. The class keeps the screen on and fails with "screen is off/locked" if it is not usable. In CI, the job "On-device
  model (real)" does the same on the CPU with `RealModelTest` (artifact `llm-evaluation`).
- **Text removal (checker 1.9.0, M09):** `InpaintDeviceTest` needs the text removal model (57 MB), and for the overlay the detector and OCR
  model; `ModelProvision` gets them as in M05 and removes what it installed. It cleans the 4 fixture pages with both settings and compares
  them with the same pages drawn without text: `inpaintPlainMsPerPage`, `inpaintPatternMsPerPage` (Fast), `inpaintModelMsPerPage`,
  `inpaintMsPerWindow` (Best), `inpaintPlainError`, `inpaintFastError`, `inpaintBestError` (0..255, lower is better), `inpaintPeakMb`. One
  window is timed on XNNPACK and on the CPU (`inpaintXnnpackMs`, `inpaintCpuMs`). Limits: plain 0.5% of the lettering left; artwork 6% left
  and error 18; 1800 MB peak, 150 MB kept. Your own setting is restored. Emulators clean one page. In CI, `InpaintAccuracyTest` does the same
  on the JVM (artifact `inpaint-metrics`: scores, and every page before and after).
- **Typesetting and export (checker 1.10.0, M10):** three classes, each in its own process. `InpaintMemoryDeviceTest` settles M09's open
  questions: the text removal model's memory over 4 rounds in a process that loaded nothing else (`inpaintFreshPeakMb`, `inpaintGrowthMb`, limit
  60 MB, `inpaintKeptMb`) and its speed with 2, 4, 6 and 8 threads (`inpaintThreads2Ms` and so on). `TypesetDeviceTest` finishes the 4 text
  removal fixture pages (`typesetRemoveMs`, `typesetLetterMs`, `typesetWriteMs`; the pages are in the evidence zip as `M10-page-*.jpg`),
  exports a 60-page chapter from a fixture library (`exportChapterMs`, `exportPeakMb`, `exportGrowthMb`, limit 350 MB), and runs the
  overlay to the finished page with the on-device model (never with your Gemini key).
- **A look into Mihon (M10):** `MihonExportDeviceTest` writes a series named `__clarent_test__ [EN]` (3 drawn pages) into your real `local/`
  folder, the checker lists it over adb, the test opens Mihon > Browse > Local source and looks for it, and the series is removed. If
  Mihon's screens can't be followed (another language, an app lock), the checker asks you to look and type y or n. Your own
  series are not touched. The screenshot of that screen (`M10-mihon-local.png`) stays in the evidence zip on your PC.
- **Queue (checker 1.11.0, M11):** `QueueDeviceTest` starts a chapter as you would (long press, Translate) and lets the real foreground service
  finish it, lets WorkManager find a new download, and translates a 20-page chapter from start to end with the on-device model, never with
  your Gemini key (`chapterMs`, `chapterReadMs`, `chapterTranslateMs`, `chapterFinishMs`, `chapterPeakMb`; its first pages are in the evidence
  zip as `M11-page-*.jpg`). `QueueKillDeviceTest` ends the app's process in the middle of a chapter, opens the app again and checks that no
  finished page is made twice. It runs only with `mtlKill=true`, which the phone checker passes: in CI it would end the whole run.
- **Your library during the tests (M11):** tests with a folder of their own copy your library, queue and saved pages into a file first and put
  them back afterwards (`UserState`), also after a kill or a run that was stopped: then the next test does it.
- **Quality pages (checker 1.11.5, ADR 0016):** CI sends 7 hard pages (42 texts: ragged black bubbles, light text on dark, speckled and shaded ground,
  thin bubbles) through the whole path with the real models: `QualityPagesTest`, artifact `quality-pages` (every page before and after,
  `quality.txt` with a line per text). Other pages of the same kind: `python3 tools/fixtures/quality_pages.py <folder> <seed>`, then
  `./gradlew :pipeline:testDebugUnitTest --tests '*QualityPagesTest*' -Pmtl.qualityDir=<folder>`.
  Since checker 1.11.7 (ADR 0017) also 2 pages with text straight on dense drawings (`tools/fixtures/drawing_pages.py`, `drawing.txt`), with a measure for
  blur: `drawn` = how much line work is left under the texts, 100 = as in the clean page. `-Pmtl.best=1` measures the Best setting.
  Detection time is now `detectFiveLooksMsPerPage` (before: `detectMsPerPage`, one look).
- **Whole failure message (checker 1.8.1):** every line of a failed test's message and stack is in the response file.
- **Questions first (checker 1.8.0):** a milestone script may define `Invoke-PrepareMxx`; it runs before the first test.
- **Live progress and downloads (checker 1.7.1):** the console shows each running test with its time and download progress, so a
  quiet minute is visible as what it is. Models a test needs are downloaded once per run, kept for the next classes and
  removed at the end (also after a run that was stopped). A download without progress for 40 s is started again (the app
  itself reconnects after 15 s), up to 3 starts and 5 minutes; a failed one reports its state changes, KB every 15 s, reasons
  and the phone's network.
- **Verdict (checker 1.4.0):** a skipped phone check of *any* milestone in the run (not only the newest) gives
  NOT VERIFIED, because an untested earlier claim is not a pass either.
- **Baselines:** each run saves its numbers to `checker/baselines/` on your PC. The next run compares memory,
  speed and accuracy, and flags regressions beyond the tolerance in `expectations.json`.

---

## 1. Test layers

| Layer | Runs where | What it covers |
|---|---|---|
| Unit tests (JVM) | CI + local | Detection: tiling, post-processing, metrics, and the **real detector** on the fixture set (`DetectorAccuracyTest`, ONNX Runtime desktop build; needs `MTL_DETECTOR_MODEL`, CI sets `MTL_REQUIRE_DETECTOR=1`, results in the `detection-metrics` artifact); OCR: line finding, decoding, language, reading order, and the **real recogniser** on the OCR fixture set (`OcrAccuracyTest`, needs `MTL_OCR_MODEL`, CI sets `MTL_REQUIRE_OCR=1`); the **real language model** on the translation set (`RealModelTest`, needs `MTL_LLM_MODEL` and Java 25, own CI job); **text removal** against clean pages (`InpaintAccuracyTest`, needs `MTL_INPAINT_MODEL`, CI sets `MTL_REQUIRE_INPAINT=1`); **lettering** on every fixture page (`FixtureLetteringTest`, artifact `lettering-pages`); chapter writer with failures and kills; model manifest/store/downloader (local HTTPS server), memory policy, runtime fallback, pipeline logic, prompt builder, JSON validation, glossary, ZIP guards (22 hostile fixtures from `:core:fixtures`), scanner, 500-chapter budget, redactor, theme maths |
| Robolectric | CI | ViewModels, Room (DAO + MigrationTestHelper + schema guard), DataStore, repositories, WorkManager logic |
| Screenshot tests | CI | Every screen on phone / foldable / tablet × light / dark / AMOLED × font 1.0 / 2.0 (Roborazzi on Robolectric native graphics, record-only; every render must have no clipped text; images in the `screenshots` CI artifact; ADR 0006) |
| Emulator tests | CI (API 31 + newest) | UI flows (Compose UI test + UI Automator), fake translation provider, fixture chapters |
| Eval harness | CI (small) + on demand | OCR error rate, translation scores, ablations |
| **Output checker** | **Your phone via adb** | Real hardware: GPU/NPU models, memory, speed, Mihon folder, real Gemini key (optional), claims + regression |

---

## 2. One-time setup on your PC (done in M01)

1. Install Android platform tools: `winget install Google.PlatformTools`. The checker's `setup.ps1` does this
   and checks `adb version`.
2. On the S25: Settings → About phone → Software information → tap **Build number** 7 times → Developer options →
   turn on **USB debugging** (and **Wireless debugging** if you want no cable).
3. Connect by USB and accept the "Allow USB debugging" prompt. For wireless, run
   `powershell -ExecutionPolicy Bypass -File .\checker\setup.ps1 -Wireless` and type the pairing code shown on the phone.
4. GitHub CLI is already signed in (`gh auth status`), so the checker can download the APK that CI built.

---

## 3. Running the checker

From the repo folder (`D:\111111111111111111111\clarent`):

```powershell
# Normal use after every chat: verify the newest milestone's claims + regression-test all earlier ones
powershell -ExecutionPolicy Bypass -File .\checker\check.ps1

# Only one milestone (faster, e.g. while a fix is being iterated)
powershell -ExecutionPolicy Bypass -File .\checker\check.ps1 -Milestone M05 -NoRegression

# Useful switches
#   -SkipInstall        use the app already on the phone
#   -ApkDir <folder>    install app-debug.apk + app-debug-androidTest.apk from a folder instead of CI
#   -WithCloud          also run Gemini tests (uses the key saved inside the app; never typed in PowerShell)
#   -Quick              skip long tests (soak, big chapters)
#   -Serial <id>        pick a device if several are connected
#   -CleanInstall       uninstall first (wipes app data)
#   -NoPrompt           never wait for input (one-time phone steps, e.g. picking the Mihon folder, are skipped)
```

The checker prints a coloured line per check (`PASS` green, `FAIL` red, `SKIP` yellow) and finishes with:

```
Response file: C:\Users\<you>\Downloads\clarent-response-M05-2026-12-28_1432.txt   <- attach this
Evidence zip:  C:\Users\<you>\Downloads\clarent-evidence-2026-12-28_1432.zip   (only if asked)
```

Then it opens the Downloads folder.

The `RESULT:` line has three values (and the exit code matches):

| Result | Exit | Meaning |
|---|---|---|
| `ALL GOOD` | 0 | Every claim that needs the phone ran and passed; no FAIL, REGRESSION or crash. |
| `NEEDS FIXES` | 1 | At least one FAIL, REGRESSION or crash. The next chat fixes these first. |
| `NOT VERIFIED` | 2 | Nothing real was tested (no phone, CI build not found, app not installed, or a phone claim was skipped). The reasons are listed under the line. Fix the environment problem and run again; such a run never replaces the saved baseline. |

### The response file (`clarent-response-*.txt`)
One plain UTF-8 text file, written **for the next chat to read**, so you never paste anything by hand. It is
kept under about 150 KB; full logs and screenshots go in the evidence zip.

```
CLARENT CHECKER RESPONSE
Checker version, date, PC, phone model, Android version, app version + git commit, CI run id
Mode: verify M05 + regression M01–M04

== SUMMARY ==            PASS 61 · FAIL 2 · SKIP 3 · REGRESSIONS 1

== CLAIMS FROM LAST CHAT (M05 manifest) ==
[PASS] M05.detect.tall-strip-no-oom      1080x20000 strip, peak PSS 812 MB
[FAIL] M05.detect.recall-fixtures        recall 0.81 < expected 0.85
       └ relevant log lines (redacted), assertion message, top of stack trace
[SKIP] M05.detect.npu-backend            device has no NNAPI driver for this op (reason)

== REGRESSION (earlier milestones) ==
[PASS] M01.* (8)   [PASS] M02.* (14)   [FAIL] M03.scan.500-chapters  9.4 s > 6.0 s (was 4.1 s)

== NUMBERS vs BASELINE ==
cold start 412 ms (prev 398) · library scan 9.4 s (prev 4.1 s, REGRESSED) · PSS idle 180 MB …

== CRASHES / ANR ==       none | crash file contents (redacted)
== WARNINGS ==            StrictMode violations, LeakCanary leaks, slow frames
== ENVIRONMENT PROBLEMS == e.g. phone locked, battery low, adb unauthorised (not app bugs)
```

(The numbers above are only an example of the format.)

---

## 4. What the checker does

`checker/check.ps1` runs the shared steps, then each `checker/milestones/Mxx.ps1`:

1. **Preflight:** adb found, exactly one device (or `-Serial`), Android ≥ 12, battery ≥ 30%, free storage,
   screen unlocked.
2. **Install:** downloads the `debug-apks` artifact (debug + androidTest APKs) from the latest green CI run on
   `main` (`gh run download`), or uses `-ApkDir`; installs with `adb install -r -t`. If the latest CI run failed,
   the response file's CI section lists the real error lines of **every** failed job (`What went wrong`,
   `Caused by`, `TEST FAILED: Class#method`, `##[error]`, without stack frames) and the full log goes into the
   evidence zip, so CI logs never need copying by hand. The emulator jobs print one `TEST FAILED:` line per
   failed instrumented test for this.
3. **Run tests on the phone:** `adb shell am instrument -w -e class <suite>` for each milestone's instrumented
   suite (UI Automator + Compose tests that tap through screens, run fixture chapters with the fake or real
   provider, and check the results).
4. **Self-test mode:** for pipeline milestones, a debug-only entry point runs the bundled fixture chapter
   through the pipeline and writes `selftest.json` (per-stage timings, detected boxes, OCR text, translations,
   memory peaks, model backends used).
5. **Measure:** `dumpsys meminfo` (PSS, native heap) before and after, `dumpsys gfxinfo` (jank), battery
   temperature, cold start time.
6. **Collect:** screenshots of key screens (`screencap` on the phone, then `adb pull`, because PowerShell 5.1
   corrupts binary pipes), app log files and crash files via `run-as` (debug build; redacted), filtered logcat,
   raw instrumentation output, `selftest.json` (later milestones).
7. **Compare:** checks results against `checker/expectations.json` (limits such as a maximum PSS, OCR error
   rate once measured, "no crash files") and against the last baseline.
8. **Claims + regression:** reads every `checker/manifests/*.json`, maps each claim to its result, and marks
   anything that used to pass and now fails as a **REGRESSION**.
9. **Report:** writes the response `.txt` (section 3) with everything the next chat needs and the evidence zip
   (screenshots, logs, raw test output, meminfo). Saves the new baseline (`checker/baselines/latest.json`, on
   your PC only, git-ignored).

Safety rules for the checker:
- Read-only on your Mihon folder, except writing into `local/` under a test series named `__clarent_test__`,
  which it deletes at the end.
- Never prints or stores API keys; the redactor runs on every collected log and on the response file.
- Uninstalls nothing and clears nothing unless a switch asks for it (`-CleanInstall`).

---

## 5. What Claude does with a response file (mandatory at the start of every chat)

1. The user attaches the latest `clarent-response-*.txt`. If it's missing, Claude asks for it before building
   anything new. The only exception is M01, before any checker exists.
2. Claude checks that the file's git commit matches the last delivered commit in WORKLOG.txt, so it was run on
   the right build.
3. **Verify the last chat:** every claim in the previous manifest must be PASS (or an agreed SKIP). Claude
   records "Verified previous chat: yes/no" in WORKLOG.
4. **Regressions first:** any FAIL or REGRESSION is fixed before new milestone work, with a test that
   reproduces it.
5. Claude copies the key numbers into WORKLOG (and into the README when they are final).
6. At the end of the chat, Claude delivers the new `checker/manifests/Mxx.json` covering every claim made in
   that chat, and tells the user to run `.\checker\check.ps1` and attach the response file next time.
7. A quick fix gets its own manifest entry (e.g. `M05.fix.<id>`), so the next run proves it too.

---

## 6. Adding checks (each milestone)

- Add `checker/milestones/Mxx.ps1` with the milestone's checks and expectations, and
  `checker/manifests/Mxx.json`:
  ```json
  { "milestone": "M05", "chatDate": "2026-12-28", "commit": "<sha>",
    "claims": [
      { "id": "M05.detect.tall-strip-no-oom", "story": "Tiling for tall strips",
        "check": "instrumented:DetectTallStripTest", "expect": { "maxPssMb": 1200 } } ] }
  ```
- Keep each check independent and named (`M05.detect.tall-strip-no-oom`).
- Checks that need real hardware are tagged `[device]`; CI runs the rest against an emulator with the same
  scripts through `pwsh` on Linux where possible.
- Earlier milestones' checks are never deleted. If a feature changes on purpose, the check is updated in the
  same chat and the change is noted in WORKLOG ("M03.scan expectation changed because …").
- PowerShell rules: works on Windows PowerShell 5.1 and PowerShell 7; write `${var}` before `:` or `?`; keep
  scripts pure ASCII (5.1 reads BOM-less files as ANSI); set `$ErrorActionPreference = 'Continue'` inside any
  function that redirects a native command's stderr (5.1 turns it into errors under `Stop`); wrap list-returning
  calls in `@(...)` (a one-item list is unwrapped); never rely on the Unix executable bit.
- The checker has its own tests: `checker/tests/FakeDevice.Tests.ps1` runs it against a fake `adb`
  (`checker/tests/fake-adb/adb`) with a healthy run and then a run with a failing test, memory growth, a crash
  file and a leaked key, and asserts the response file reports each correctly (REGRESSION, redaction, exit code).
  A fake `gh` (`checker/tests/fake-adb/gh`) replays real CI situations: `FAKE_GH=404` (no workflow yet) and
  `FAKE_GH=failed` (CI #1's failed log, `checker/tests/fixtures/ci-failed-log.txt`). The test script ends with
  `exit 0` so a deliberately failing inner run can't fail the CI job.
  CI runs it on Linux, runs PSScriptAnalyzer, and does a `-DryRun` under Windows PowerShell 5.1. When a
  milestone adds checks, extend the fake `adb` so its new parsing is tested too.
