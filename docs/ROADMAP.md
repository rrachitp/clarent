# Clarent roadmap and handoff

This is the main file for where the project stands and what comes next. It is written so that
**any new chat can pick up the work and continue it the same way**.

> **Continuing in a new chat?** In the "github projects" Project, say:
> "Continue Clarent from clarent/ROADMAP.md. Next up: <milestone id>."
> Claude then reads `clarent/ROADMAP.md`, `clarent/DESIGN.md`, `clarent/TESTING.md` and the latest entries in
> `clarent/WORKLOG.txt` before writing any code. The rules in [Working agreement](#2-working-agreement) apply
> to every change.

---

## 1. Snapshot

| | |
|---|---|
| Name | **Clarent** (working name; can be renamed, see DESIGN.md §1) |
| Repo | `https://github.com/rrachitp/clarent` (MIT, owner rrachitp), created in M01 |
| Local copy (PC) | `D:\111111111111111111111\clarent` is the git working copy on the user's Windows PC. Every delivery script and the checker run from there. |
| What | Android app that translates Japanese and Chinese manga/manhua chapters downloaded by **Mihon** into English, on the phone, and saves them as CBZ files in Mihon's **Local source** folder |
| Status | **M11 and the quality pass verified (`ed51fa4`, checker 1.11.6, 23 Dec 2026 16:29: ALL GOOD, 275 PASS), but on a real chapter the user found it worse than before (blur over drawings, some black bubbles still skipped).** **Fixed in M11 fix 7 (checker 1.11.7), waiting for CI, the phone and the user's eye.** M10 verified (`bc9f9a0`), M09 (`059fd28`), M08 (`6b62437`), M07 (`c1bea5c`), M06 (`dff190d`), M05 (`6e94c92`), M04 (`ae38623`), M03 (`3630c2b`), M02 (`5a3b3e3`), M01 (`4ee0680`). Next: read the response file and ask how the chapter looks, then **M12** |
| Version | none yet. `v0.1.0` was planned after M03, but no release workflow exists until M15, so no tag was made; tag `3630c2b` or later by hand if wanted |
| Target device | Galaxy S25 (primary). Supports Android 12+ (minSdk 31) phones, foldables and tablets |
| Source languages | Japanese, Chinese (simplified + traditional). Korean is a possible later add-on |
| Translation | Gemini API (your key + model picker filled from the live model list) and on-device LLM (LiteRT-LM), with a fallback chain |
| Stack | Kotlin, Jetpack Compose + Material 3, Navigation 3, Material Color Utilities (theme engine), Hilt, Room, DataStore, WorkManager + OkHttp (model downloads), ONNX Runtime 1.32 (vision models, XNNPACK → CPU), LiteRT-LM (on-device LLM), Tink + Android Keystore (secrets) |
| Testing | JVM unit tests, Robolectric, screenshot tests (phone/foldable/tablet × light/dark), emulator tests in CI, and the **PowerShell output checker** on your phone over adb (TESTING.md) |
| Playbook | Follows `GITHUB_PLAYBOOK.md` except the Windows desktop rule (approved Android exception, Dec 2026) |

### Planned user workflow (agreed 20 Dec 2026)
1. **One-time setup:** install the APK (GitHub Releases or Obtainium) → pick Mihon's storage folder → choose the translation mode (on-device, Gemini key, or both) → download the on-device models once → make sure Mihon saves downloads as CBZ.
2. **Reading:** download chapters in Mihon → in Clarent's Library, pick chapters or turn on auto-translate → work runs in the background with a notification → in Mihon, Browse → Local source → "Title [EN]".
3. **Fixing:** Review screen (original | translated), tap a bubble to see OCR text and translation, edit or retranslate; per-series **Glossary** keeps names consistent.
4. **Quick pages:** long-press a page in Mihon → Share → Clarent translates that single page.
5. **Settings:** source language, font and size, sound effects on/off, keep honorifics.

---

## 2. Working agreement

**One milestone per chat.** Each milestone is split into stories with acceptance criteria (AC). A chat
may finish early or stop partway; either way it records exactly where it stopped in `WORKLOG.txt`.

**Start of every chat**
1. Read ROADMAP, DESIGN, TESTING and the latest entries in WORKLOG.
2. **Verify before building (from M02 on):** the user attaches the latest `clarent-response-*.txt` from
   `check.ps1`. If it's missing, ask for it first. Confirm that its commit matches the last delivered one, that
   every claim from the previous chat's manifest is PASS, and that there are no regressions in earlier
   milestones. Fix any FAIL/REGRESSION (with a reproducing test) before new work. Details: TESTING.md §0 and §5.
3. Check current stable versions of anything the milestone adds (web search). Don't use deprecated APIs or
   models. Record the exact versions in `gradle/libs.versions.toml` and in the WORKLOG entry.

**Definition of Done (every milestone)**
1. All ACs met and shown with a test, a screenshot test or a checker step.
2. CI green: `./gradlew verify` (ktlint/Spotless, brand guard, Android Lint, unit + Robolectric + screenshot
   tests), the emulator job and the checker job.
3. New logic has unit tests; new screens have screenshot tests on 3 sizes × light/dark; new user flows have an
   instrumented test the checker runs on the phone.
4. The milestone's checker script `checker/milestones/Mxx.ps1` **and claims manifest
   `checker/manifests/Mxx.json` (one check per claim made in the chat)** exist and pass on the emulator in CI as
   far as possible. Anything that needs real hardware is marked `[device]`. Earlier milestones' checks still pass
   (regression).
5. Memory and security rules in DESIGN.md §6–7 are followed (no secrets in logs, every native session and
   bitmap has an owner that closes it, no unbounded caches).
6. Docs updated: this file (tick boxes, status), `DESIGN.md` if the architecture changed, `CHANGELOG.md`, and a
   new **WORKLOG.txt** entry. Updated docs are saved back to the Project **and** copied into the repo `docs/`.
7. Honest numbers only: any number in the README comes from a real run (CI, checker report or eval harness).

**Delivery each chat (from the playbook)**
- First upload (M01): `all-projects.zip` with the `clarent/` folder + `upload_all.ps1`. The user extracts it
  into `D:\111111111111111111111\`, so the repo lives at `D:\111111111111111111111\clarent`.
- Later milestones: a small zip with `apply_Mxx.ps1` + `Mxx.patch`. The script works **in the local copy**
  `D:\111111111111111111111\clarent` (not a temp clone, unlike playbook §1.7): it checks the folder is clean and
  on `main`, pulls, runs `git apply --check` then `git apply`, commits, pushes, and prints green/red results. The
  patch is checked with `git apply --check` in the sandbox before delivery.
- The chat ends with the checker command to run, normally just
  `powershell -ExecutionPolicy Bypass -File .\checker\check.ps1`, and says that the user should attach the
  `clarent-response-*.txt` it creates in the next chat.

**Conventions.** Conventional Commits, Semantic Versioning, `CHANGELOG.md` "Unreleased" section, ADRs in
`docs/adr/` for decisions that would surprise a future reader (new dependency, model choice, format change,
security trade-off).

**Maintenance.** Monthly grouped Dependabot PRs (majors ignored for libraries, planned as stories instead).
Re-check model and API deprecations at the start of each milestone (Gemini models retire on a schedule, so the
app never hard-codes one; see DESIGN.md §4.4).

---

## 3. Milestones

Status: ⏳ not started · 🔨 in progress · ✅ done. Tick stories as they land.

| # | Milestone | Status |
|---|---|---|
| M01 | Foundation: repo, build, CI, logging, checker v0 | ✅ verified 2026-12-20 |
| M02 | Design system and adaptive app shell | ✅ verified 2026-12-20 |
| M03 | Mihon storage integration and library | ✅ verified 2026-12-21 |
| M04 | Model manager and ML runtime | ✅ verified 2026-12-21 |
| M05 | Text and bubble detection | ✅ verified 2026-12-21 |
| M06 | OCR and reading order | ✅ verified 2026-12-21 |
| M07 | Translation core and Gemini provider | ✅ verified 2026-12-21 |
| M08 | On-device LLM provider | ✅ verified 2026-12-22 |
| M09 | Text removal (inpainting) | ✅ verified 2026-12-22 (2 follow-ups in M10) |
| M10 | Typesetting and CBZ export to Mihon | ✅ verified 2026-12-22 |
| M11 | Background jobs, queue and auto-translate | ✅ verified 2026-12-23 (fix 7, the blur, to confirm) |
| M12 | Review editor | ⏳ |
| M13 | Glossary and story context | ⏳ |
| M14 | Quick translate, accessibility and performance | ⏳ |
| M15 | Evaluation, hardening and v1.0 release | ⏳ |

### M01 · Foundation
- [x] Repo `clarent`: MIT licence, README (playbook format, adapted for Android), `.gitignore` (GitHub Android template), `.gitattributes`, `FUTURE_ADDONS.md`, `CHANGELOG.md`, `docs/` with copies of these planning files + ADRs 0001–0004.
- [x] Gradle multi-module layout (`:app`, `:core:common`, `:core:logging`; more modules arrive with their milestones) with `build-logic/` convention plugins and `gradle/libs.versions.toml`. Dependency verification deferred (ADR 0004); pinned wrapper checksum + wrapper validation instead.
- [x] **Brand config** `brand.properties` (app name, applicationId, repo name, log prefix, GitHub owner) feeding the build and resources; `brandGuard` build check fails if the name is hard-coded; `BrandTest` checks the generated values; `scripts/rename.ps1`.
- [x] Logging framework (`:core:logging`): levels, tags, job IDs, redactor, rotating files (5 × 1 MB) behind a bounded async writer, ring buffer, crash reporter, diagnostics exporter.
- [x] App shell launches with empty tabs (adaptive bottom bar/rail), crash notice on next start; StrictMode and LeakCanary in debug builds.
- [x] CI: wrapper validation; build + lint + unit tests on Ubuntu and Windows; emulator tests API 31 and 36; `debug-apks` artifact; checker job (PSScriptAnalyzer, fake-phone tests, Windows PowerShell 5.1 dry run); Dependabot. detekt deferred (ADR 0003).
- [x] **Checker v0:** `setup.ps1`, `check.ps1`, `milestones/M01.ps1`, `manifests/M01.json` (11 claims), `expectations.json`, response file, evidence zip, baselines, REGRESSION detection, CI failed-log capture, fake-adb test suite.
- [x] Fix: a checker run where nothing could be tested says `NOT VERIFIED` (exit 2), never `ALL GOOD`, and keeps the last real baseline (`M01.fix.all-skip-not-good`).
- [x] Fixes from CI #1: `LoggingDeviceTest` Hilt entry point (`M01.fix.logging-entry-point`), checker job exit code (`M01.fix.checker-exit-code`), response file shows the real error lines of every failed CI job and CI names failed emulator tests (`M01.fix.ci-error-lines`). Manifest now has 15 claims.
- [x] Verified on the S25: CI run 50599422695 green; `clarent-response-M01-2026-12-20_1339.txt` says ALL GOOD (PASS 16, 0 FAIL/SKIP). Cold start 327 ms, idle PSS 111 MB.
- AC: CI green on first push; checker v0 PASS on the S25.

### M02 · Design system and adaptive shell
- [x] `:core:designsystem`: Material 3 theme built with Material Color Utilities (`com.materialkolor:material-color-utilities` 6.1.0 = Google's upstream MCU Kotlin source, ADR 0005): Material You dynamic colour, 8 preset themes (Indigo, Sakura, Matcha, Vermilion, Tide, Amber, Wisteria, Ink), custom seed (12 swatches + hue slider), light/dark/system, **pure black (AMOLED)** toggle, standard/medium/high contrast. Tokens for spacing, shape and type (ideas from `adaptive-theming.md`, not copied). Settings in DataStore (`:core:data`); first frame waits for them (no colour flash).
- [x] Mihon-style components: cover cards (compact/comfortable/list) + adaptive grid, badges (text + colour, never colour alone), progress ring, More header, settings rows with icon + title + subtitle, grouped settings cards, choice chips, empty and error states, snackbar host, progress items, theme preview cards. Material Symbols icons (Apache-2.0).
- [x] Adaptive shell: `NavigationSuiteScaffold` (short bar on phones, hidden on deeper screens; wide rail on tablets/unfolded), Navigation 3 with one back stack per tab (`AppNavState`, keys in `:core:navigation`), back returns to Library before leaving, edge-to-edge with system bar icons following the app theme, predictive back, Settings as a list-detail scene on wide screens (open category highlighted).
- [x] Appearance settings with live theme preview cards (like Mihon's); More tab; Settings with 8 categories (only Appearance has options yet).
- [x] Screenshot tests: phone / foldable / tablet × light / dark / pure black × font scale 1.0 and 2.0 (Roborazzi record-only, ADR 0006): 8 app screens + 4 component galleries = 216 renders, each with a no-clipped-text check (`:core:testing`, proven by `TextClippingDetectorTest`); CI artifact `screenshots`.
- [x] Fix (M01 phone run warning): log/crash directories resolved lazily off the main thread (StrictMode); checker names each StrictMode violation and its app frame in WARNINGS.
- [x] Checker: `milestones/M02.ps1`, `manifests/M02.json` (19 claims: 12 CI-proven, 7 on the phone), device tests `ThemeDeviceTest`, `NavigationDeviceTest`, `FontScaleDeviceTest`, screenshots pulled into the evidence zip.
- [x] Verified on the S25: CI run 50615586664 green; `clarent-response-M02-2026-12-20_1628.txt` says ALL GOOD (PASS 35, 0 FAIL/SKIP, checker 1.2.0, commit `5a3b3e3`). Cold start 225 ms, idle PSS 104.6 MB. Took 5 small follow-up fixes (Windows DataStore test, font-test scrolling, fixed debug key, test-package reinstall, StrictMode attribution).
- AC: no clipped text at 200% font scale (ScreenshotMatrixTest in CI, FontScaleDeviceTest on the phone at the real 200% setting); contrast checks pass for every preset (ThemeContrastTest: 8 presets + 19 custom seeds × light/dark/pure black × 3 contrast levels); checker runs through all tabs on the phone in both themes (ThemeDeviceTest, plus pure black). All met.

### M03 · Mihon storage integration and library
- [x] Onboarding (`:feature:onboarding`): explain, pick Mihon's storage folder (SAF tree, persisted read+write permission, picker starts at `primary:Mihon`), detect `downloads/` and `local/` (and explain wrong picks: downloads/local itself, unrelated folder, unreadable), "Later" skips; lost access shows a re-ask in the Library and on the folder screen; permission re-checked on every start and resume. Settings > Library & Mihon folder shows/changes the folder.
- [x] Scanner (`:core:storage`, read-only `DocTree`, SAF via `DocumentsContract`): `downloads/<Source (LANG)>/<Series>/<Chapter>.cbz` and image folders, `*_tmp` skipped, `ComicInfo.xml` (own XXE-proof reader), chapter numbers (Latin + CJK), scanlator prefix, `local/<Title [EN]>/` → translated chapters; incremental rescans (size + mtime).
- [x] Safe CBZ/ZIP reader `SafeZip` (ADR 0007): central-directory limits (entries 5000, entry 128 MiB, total 1 GiB, ratio 100:1 above 1 MiB), zip-slip names, duplicates, encryption, methods, ZIP64/multi-disk refused, overlapping-entry bombs, local/central mismatch, size + CRC verified while streaming (16 KB window); page header limits (65 000 px side, 150 MP). 22 hostile fixtures (`:core:fixtures`).
- [x] Room 3 database (`:core:database`, 3.0.3): series, chapters, pages, jobs; exported schema v1; `DatabaseMigrationTest` (MigrationTestHelper) + `SchemaGuardTest`.
- [x] Library tab (`:feature:library`): cover grid compact/comfortable/list with word badges (EN n / n / ⚠ n), search, filter (status, language), sort (title, latest, chapters, not translated), pull to rescan, every empty/error state; covers from the first page (Coil 3, 40 MB disk cap). Series screen: chapter list, long-press multi-select (select all / invert / clear); Translate shows "arrives later" until M11.
- [x] Checker 1.3.0: `milestones/M03.ps1`, `manifests/M03.json` (28 claims: 18 CI-proven, 10 on the phone; incl. fixes `M03.fix.nav-test-category`, `M03.fix.picker-back`, `M03.fix.memory-breakdown`), one-time prompt to pick the folder (`-NoPrompt` to disable), real-folder count vs adb listing, read-only fingerprint, numbers `scan500Ms`, `rescan500Ms`, `mihonScanMs`, `mihonRescanMs`.
- [x] Verified on the S25: CI run 50661464006 green; `clarent-response-M03-2026-12-20_2358.txt` says ALL GOOD (PASS 63, 0 FAIL/SKIP, checker 1.3.1, commit `3630c2b`). Took 3 follow-up fixes (nav test category, picker Back inside Mihon's folder, memory breakdown in the checker) plus a chapter-tap message. Numbers: 500 chapters scan+save 516 ms, rescan 33 ms; real folder scan 30 ms; cold start 249 ms; idle PSS 139 MB = app 99 MB + window buffers 40 MB.
- AC: 500-chapter fake library: budget 10 s on CI JVM (sandbox: 40 ms full, 4 ms rescan), 6 s scan+save / 1.5 s rescan on the phone (S25: 515 ms / 33 ms, checker run 2026-12-20 21:26); malicious fixtures rejected (JVM + phone); real Mihon folder checked read-only by the checker.

### M04 · Model manager and ML runtime
- [x] Model manifest (`ml/runtime/src/main/assets/models/manifest.json`, schema 1): id, purpose, version, format, URL, size, SHA-256, licence, min RAM, memory need; `{repoRaw}` placeholder (brand guard); overridable by `Android/data/<app>/files/models/manifest.json` (same validation: HTTPS only, real SHA-256, unique ids; an invalid override is ignored and the Storage screen says why). Self-test model `models/selftest/selftest-matmul-v1.onnx` (256 KB, MIT, generated by `OnnxModels`).
- [x] Downloads via WorkManager 2.12 (Hilt workers, on-demand init): resumable (Range + If-Range into `no_backup/models/.partial`), Wi-Fi-only option (default on, `UNMETERED`), backoff retries, free-space check, SHA-256 verification with one redo, atomic install (rename + `installed.json` rename, `recover()` for crash leftovers), delete; **Settings > Storage** screen (`:feature:models`): every model state in words, download/cancel/check/delete, Wi-Fi only + XNNPACK switches, storage used (models, partial, cover cache with Clear, logs, free).
- [x] `:ml:runtime`: ONNX Runtime 1.32 sessions with provider selection **XNNPACK → CPU** and fallback (NNAPI left out: deprecated in Android 15, ADR 0008); `ModelSession` with one owner, idempotent close that waits for a running inference; open-session registry; load/unload API (`ModelRuntime.open` / `close`). ONNX Runtime's start-up telemetry provider removed, telemetry off.
- [x] Memory budget (`MemoryPolicy` + `AndroidMemoryBudget`): device RAM (`ActivityManager.MemoryInfo`) and `onTrimMemory` (UI_HIDDEN, BACKGROUND); refuses a model that won't fit (too little RAM, not enough free now, system pressure) and tells the user why (Check on the Storage screen).
- [x] Checker 1.4.0: `milestones/M04.ps1`, `manifests/M04.json` (23 claims: 14 CI-proven, 9 on the phone; incl. fix `M04.fix.windows-path`), instrumentation arguments (`-e mtlNetwork true` for the real download), numbers `ortLoadUnloadNativeGrowthMb`, `ortLoadUnloadNativePssGrowthMb`, `ortLoadMs`, `selftestDownloadMs`; a skipped phone check of any milestone now gives NOT VERIFIED.
- [x] Verified on the S25: CI run 50673821392 green; `clarent-response-M04-2026-12-21_0156.txt` says ALL GOOD (PASS 86, 0 FAIL/SKIP, checker 1.4.0, commit `ae38623`). Took 1 follow-up fix (Windows path in a test) plus a PowerShell 5.1 fix to the apply script. Numbers: 20 load/unload rounds of a 16 MB model: native heap growth 0.0 MB (dumpsys +0.3 MB), load 39 ms on XNNPACK; corrupted download redone in 219 ms; real self-test download 685 ms; cold start 246 ms; idle PSS 148 MB = app 107.5 MB + window buffers 40 MB.
- AC: a corrupted download is detected and redone (JVM `ModelDownloaderTest` + phone `ModelDownloadDeviceTest`); loading/unloading 20 times leaks no native memory (`ModelRuntimeDeviceTest`: 16 MB model, allocated native heap growth < 8 MB, dumpsys Native Heap growth < 16 MB, 0 sessions open; read by the checker).

### M05 · Text and bubble detection
- [x] Detector (`:ml:detect`, ADR 0009): **ogkalu/comic-text-and-bubble-detector v4-s int8** (RT-DETR-v2, Apache-2.0, 11.1 MB; bubble / text in bubble / text outside bubbles), chosen after comparing 7 options (licence, size, measured accuracy and speed); in the model manifest as `comic-detector-v4s`, pinned Hugging Face revision + SHA-256, downloaded from Settings > Storage. Runtime: `ModelSession.run` with named float/int64 tensors. Tiling: pages up to 1.6:1 are one tile; strips (and wide spreads) are cut into tiles 1.4× the short side with ≥ 30% overlap (1080×20000 = 19 tiles of 1080×1512), decoded one at a time with `BitmapRegionDecoder`, subsampled for big scans; memory budget asked before each tile.
- [x] Post-processing (`PostProcessor`): score threshold, per-class NMS, boxes cut by a tile edge dropped when seen whole elsewhere or joined when taller than the overlap, text grouped into its bubble; dialogue vs free text (sound effects and captions; the model can't separate those two) from the model's classes.
- [x] Debug overlay viewer: Settings > Advanced > **Detection overlay** (`:feature:devtools`): sample manga/manhua/strip pages or an image from the phone (copied into the cache), boxes labelled B/D/F with a text legend and per-kind toggles, tiles/time/model/accelerator, "download the detector" state with a button to Storage.
- [x] Fixture set (own work, `tools/fixtures/detect_pages.py` → `core/fixtures/.../resources/detect`): 8 pages (Japanese vertical, simplified + traditional Chinese), an 800×6000 strip and the 1080×20000 acceptance strip, with true boxes. `DetectorAccuracyTest` runs the real model on the CI JVM (ONNX Runtime desktop build, model fetched + SHA-checked + cached by `scripts/fetch-test-models.sh`); `DetectionDeviceTest` runs it on emulators (model in the test APK) and the phone (downloaded through the app).
- [x] Checker 1.5.0: `milestones/M05.ps1`, `manifests/M05.json` (16 claims: 11 CI-proven, 5 on the phone), numbers `detectPrecision`, `detectRecall`, `detectMsPerPage`, `tallStripMs`, `tallStripPssGrowthMb`, `detectorDownloadMs`.
- [x] Verified on the S25: CI run 50742666806 green; `clarent-response-M05-2026-12-21_1214.txt` says ALL GOOD (PASS 103, 0 FAIL/SKIP, checker 1.5.0, commit `6e94c92`). Took 1 follow-up fix (overlay device test scrolled its result line away on API 36). Phone numbers (XNNPACK): 9 fixture pages all P 0.979 / R 0.946, bubbles 1.000 / 0.986, dialogue 1.000 / 0.986, free text 0.625 / 0.455, median 251 ms/page (max 1889); 1080×20000 strip 19 tiles in 4.6 s, peak tile 6.2 MB, PSS 334.5 → 407.5 MB (+73 MB), recall 0.984; cold start 247 ms; idle PSS 146 MB.
- AC: detection metrics recorded (sandbox JVM, CPU: 9 fixture pages all P 0.986 / R 0.946; S25 numbers above); a 1080×20000 px strip processes without an out-of-memory error (S25: +73 MB PSS, one 6.2 MB tile at a time). Both met.

### M06 · OCR and reading order
- [x] Text recognition (`:ml:ocr`, ADR 0010): **PP-OCRv6 small, manga fine-tune** (Apache-2.0, 21.1 MB, manifest id `ppocr-v6s-manga`, pinned revision) instead of the planned PP-OCRv5 mobile: six models compared, incl. two Japanese/manga specialists (manga-ocr, Baberu); it had the fewest errors in all three languages. Simplified Chinese, traditional Chinese, Japanese, vertical and horizontal; lines found with image processing (furigana, outlines and screentone left out).
- [x] Lines grouped into bubbles; reading order from panels (page gutters) and bubble positions; direction automatic (strip / language / vertical text) with an override per series on the Series screen (`series_settings` table, database version 2 with migration). Detection overlay: "Read the text".
- [x] Language auto-detection (Japanese / simplified / traditional) from the characters, source language as a hint.
- [x] OCR fixture set (`tools/fixtures/ocr_pages.py`, 10 pages) + `OcrAccuracyTest` (real models, CI JVM) + `OcrDeviceTest`, `ReadingOrderDeviceTest`.
- [x] Checker 1.6.0: `milestones/M06.ps1`, `manifests/M06.json` (22 claims: 15 CI-proven, 7 on the phone), numbers `ocrCerJaPct`, `ocrCerHansPct`, `ocrCerHantPct`, `ocrCerAllPct`, `ocrOrderPct`, `ocrMsPerPage`, `ocrPssGrowthMb`, `ocrDownloadMs`.
- [x] Verified on the S25: CI run 50756709287 green; `clarent-response-M06-2026-12-21_1500.txt` says ALL GOOD (PASS 125, 0 FAIL/SKIP, checker 1.6.0, commit `dff190d`). No follow-up fix needed. Phone numbers (XNNPACK): CER ja 0.21%, zh-Hans 0.00%, zh-Hant 1.11%, all 0.40%; 410/410 bubble pairs in order; median 1226 ms/page (max 1943); PSS +265 MB, sampled after each page; cold start 245 ms; idle PSS 150 MB.
- AC: character error rate measured per language on the fixture set (sandbox JVM: ja 0.0%, zh-Hans 0.0%, zh-Hant 1.1%; 30 held-out pages: 0.22%, 0.69%, 1.63%, all 0.72%); reading-order tests pass (fixtures 410/410 bubble pairs, held-out 1138/1138; S25 numbers above). Both met.

### M07 · Translation core and Gemini provider
- [x] `:translate:api` (plain Kotlin): `TranslationProvider`, `FakeProvider` (in `:core:fixtures`), `ProviderChain` (falls back on every failure, rests rate-limited providers, timeouts, cancellation), `ChapterTranslator` (batches of up to 40 bubbles, summary and last lines carried on).
- [x] Prompt builder: whole pages as JSON data, story so far, previous lines, glossary terms on the page, honorific policy, length hints; answers checked (JSON, every id once, English) with one repair request.
- [x] Gemini provider on the Interactions API (`store=false`, ADR 0011): key encrypted with Tink + Android Keystore (`:core:security`), live model picker (newest / stable / preview, 24 h reuse, automatic default), test button, backoff on 429/5xx, token use. Settings > Translation (`:feature:translation`).
- [x] Global offline switch (More > Offline mode, `:core:network`): blocks new, running and redirected calls; a test fails if another module opens a connection.
- [x] M06 follow-ups: `OcrPerformanceDeviceTest` measures XNNPACK against CPU only, the true memory peak and memory after a collection over 4 rounds. Choosing the accelerator per model waits for those numbers.
- [x] Checker 1.7.0: `milestones/M07.ps1`, `manifests/M07.json` (25 claims: 18 CI-proven, 6 on the phone, 1 optional with `-WithCloud`).
- [x] Fixes after the first phone run (PASS 144, FAIL 6): several Gemini keys with automatic switching (user's request), quick download retries with the reason shown, failed downloads cleared by delete, both vision models on CPU (reading 801 against 2008 ms a page on XNNPACK, detection 275 against 420 ms), live progress in the checker (1.7.1), one model download per run. Manifest: 30 claims.
- [x] Fix 2 after the second phone run (PASS 149, FAIL 6, all M07 claims PASS; the reading model's download stalled): downloads leave a dead connection after 15 s and continue on a new one, stop at once, one writer per file; tall strip compared by peak memory (checker 1.7.2). Manifest: 32 claims.
- [x] Verified on the S25: CI run 50816103118 green; `clarent-response-M07-2026-12-21_2136.txt` says ALL GOOD (PASS 156, 0 FAIL, 1 SKIP = the optional Gemini call, checker 1.7.2, commit `c1bea5c`). Took 2 follow-up fixes. Numbers (CPU): reading 899 ms and detection 295 ms a page, true peak 330 MB; CER all 0.40%, 410/410 pairs in order; model downloads 2.1 s and 2.7 s; cold start 257 ms; idle PSS 145 MB.
- [x] One real Gemini translation (21 Dec, `clarent-response-M07-2026-12-21_1853.txt`): gemini-3.5-flash-lite, 1576 ms, 453 tokens in, 56 out, 1 request.
- AC: the key never appears in logs, backups or crash files (tests on the JVM and on the phone); a retired model ID shows a clear message and a picker prompt rather than a crash (tests). Both met.

### M08 · On-device LLM provider
- [x] `:translate:ondevice` on LiteRT-LM 0.21.0 (ADR 0012); five models compared with the app's own prompt. Offered: **Gemma 4 E2B** (2.5 GB, recommended) and **Gemma 4 E4B** (3.5 GB, better and slower), Apache-2.0, pinned. Qwen3.5 0.8B, 2B and 4B were measured and left out.
- [x] Backends GPU → NPU → CPU with fallback, also for a driver that fails at the first word or crashes the app; what failed is remembered. **No NPU file is offered** (none for the S25's chip, and it needs the chip vendor's libraries); the code path exists and is tested with a fake.
- [x] Memory check before every load; loaded once per job, closed when the job ends, fails or is cancelled; at most 12 bubbles per request.
- [x] Routing the user can change: Automatic (short tasks on the phone, pages with Gemini while online), Gemini first, This phone first, Only this phone. `TranslationTask.QUICK` is used by the Test button now, by M12 (one bubble again) and M14 (quick translate) later.
- [x] Downloads of several gigabytes run as a foreground service with a notification; Storage shows and clears the prepared data.
- [x] Evaluation set (`core/fixtures/.../translate/eval.json`, own text, 8 pages, 41 lines) with chrF and a meaning score; CI job "On-device model (real)" translates it on every push.
- [x] Checker 1.8.0: `milestones/M08.ps1`, `manifests/M08.json` (25 claims: 17 CI-proven, 7 on the phone, 1 optional with `-WithCloud`); asks once at the start before downloading the model.
- [x] First phone run (`clarent-response-M08-2026-12-22_0005.txt`, commit `e071845`, CI run 50862252199 green): PASS 179, FAIL 3, no regressions. Gemma 4 E2B on the S25's GPU: 42.1 tokens/s (CPU alone 18.7), 8.6 s to load, 6.3 s a page, peak PSS 3103 MB, +76 MB after the job, chrF 69.8, meaning 100%, no failed page.
- [x] Fixes after that run (checker 1.8.1, manifest 28 claims): a Gemini page lost to "overloaded, come back in 30 s" is waited for (`M08.fix.gemini-503`); the M08 tests keep the screen on (`M08.fix.screen-on`); the response file shows a failed test's whole message (`M08.fix.failure-reason`).
- [ ] Verified on the S25 (ALL GOOD), with a complete comparison with Gemini.
- [x] Verified on the S25: CI run 50878004320 green; `clarent-response-M08-2026-12-22_0102.txt` says ALL GOOD (PASS 185, 0 FAIL/SKIP, checker 1.8.1, commit `6b62437`). Took 1 follow-up fix. Numbers (GPU): 30.2 tokens/s (42.1 in the first run; CPU alone 23.2), 3.6 s to load, 7.4 s a page, peak PSS 3122 MB, +80 MB after the job. All 8 pages by both engines: gemini-3.5-flash-lite chrF 74.7, meaning 100%, 6.9 s a page; Gemma 4 E2B chrF 69.8, meaning 100%.
- AC: tokens/s and peak memory recorded on the S25 by the checker `[device]` (met, numbers above); quality compared with Gemini on the eval set (met, numbers above; on a PC Gemma 4 E2B gets chrF 67.9 and 100% meaning, E4B 73.5 and 100%). Both met.

### M09 · Text removal (inpainting)
- [x] `:ml:inpaint` (ADR 0013). Mask from the detection and OCR boxes: the pixels of the letters, grown over their edge; furigana goes, bubble outlines stay.
- [x] Fast path: plain and evenly shaded ground is repainted in its own colour (0.0% of the lettering left, error 1.0 of 255 on the fixture set).
- [x] Full path: **LaMa fine-tuned on manga, int8** (57 MB, manifest id `lama-manga`, pinned), in overlapping 512 px windows. Six fills compared; the "mobile" MI-GAN fails on screentone. Screentone and hatching that truly repeat are continued without the model.
- [x] Quality vs speed: Settings > Pipeline, **Best** (default) or **Fast** (no model). A missing, refused or failing model falls back to Fast and says why.
- [x] Detection overlay: "Remove the text" with a before/after switch.
- [x] Fixture set drawn with and without text (`tools/fixtures/inpaint_pages.py`, 4 pages, 38 texts); `InpaintAccuracyTest` scores both settings with the real models on every push (artifact `inpaint-metrics`); `BeforeAfterTest` saves before/after pictures (artifact `screenshots`).
- [x] Checker 1.9.0: `milestones/M09.ps1`, `manifests/M09.json` (23 claims: 15 CI-proven, 8 on the phone), numbers `inpaintPlainMsPerPage`, `inpaintPatternMsPerPage`, `inpaintModelMsPerPage`, `inpaintMsPerWindow`, `inpaintXnnpackMs`, `inpaintCpuMs`, `inpaintPlainError`, `inpaintFastError`, `inpaintBestError`, `inpaintPeakMb`, `inpaintDownloadMs`.
- [x] Verified on the S25: CI run 50987357755 green; `clarent-response-M09-2026-12-22_1159.txt` says ALL GOOD (PASS 206, 0 FAIL, 2 SKIP = the optional Gemini calls, checker 1.9.0, commit `059fd28`). No follow-up fix needed to pass. Numbers: plain bubbles 309 ms a page, Fast artwork 181 ms a page, **Best artwork 25.7 s a page** (XNNPACK, 9.3 s per model window, 11 windows on 4 pages); one window XNNPACK 9458 ms, CPU 5846 ms; same quality as in CI (error 6.1 Best, 6.3 Fast, 1.0 plain).
- AC: speed per page recorded for both paths (met, S25 numbers above); visual screenshot tests of before/after on fixtures (met).
- **Follow-ups, first thing in M10:** (1) speed: set `fasterOnCpu` for `lama-manga` (about 16 s instead of 26 s a page by the measured window times, still slow), measure more threads, and decide with the numbers whether Best stays the default; (2) memory: the M09 check ran after three tests that had loaded models in the same process (593.5 MB at its start, normally about 130), so it does not show whether the model's memory comes back. Measure it in a fresh process and fix a leak if there is one.

### M10 · Typesetting and CBZ export to Mihon
- [x] M09 follow-ups: the text removal model runs on the CPU provider (`fasterOnCpu`); **Fast is the default now** (about 16 s against 0.2 s a page for an error of 6.1 against 6.3; even twice the speed would leave 8 s), a choice made before stays. Memory in a fresh process and 2, 4, 6, 8 threads are measured by the checker; on a PC the memory comes back after every round.
- [x] `:ml:typeset` (ADR 0014): text fits the real form of its bubble (read from the cleaned page), even lines, font size search, one size per page, minimum size, narrow bubbles (words divided only when needed, narrow captions turned). A text that is too long gets smaller, at last runs over its bubble, and is never cut.
- [x] Four bundled comic fonts and one for sound effects (SIL OFL 1.1), or the user's own TTF/OTF file; size and capitals.
- [x] Sound effects: small note beside the original (default), replace, or leave. Captions are always translated.
- [x] `ChapterWriter`: streaming CBZ into `local/<Title [EN]>/` with `ComicInfo.xml` and cover; written as `*.new.tmp`, read back, then renamed; an earlier version survives a failure, a stop or a kill. `ChapterExporter` does it for a chapter of the library.
- [x] Naming template (default `{title} [EN]`); a series keeps its folder; two series with the same title never share one.
- [x] `:pipeline` `PageFinisher`: from a translated page to the finished picture; strips in parts; untouched pages copied bit for bit. Detection overlay: "Translate and set the English" (the first real use of the whole path; chapters come with M11).
- [x] Tests on every fixture page with Android's text engine: 143 texts, no word lost, nothing outside a bubble; `WholePageTest` does it with the boxes of the real models (132 texts). It found a flaw of M09, fixed here: text removal took pieces out of round bubbles' outlines (`M10.fix.outline`).
- [x] Checker 1.10.0: `milestones/M10.ps1`, `manifests/M10.json` (31 claims: 21 CI-proven, 10 on the phone). Writes a test series into the real `local/`, looks for it in Mihon (or asks you to look), removes it.
- [x] Fix 1 after the first CI run (checker 1.10.1, manifest 33 claims): the M09 phone test scrolls to the text removal setting, which M10 had moved (`M10.fix.setting-scroll`); time limits and a watchdog for a build that froze once in run 51008775833, cause unknown (`M10.fix.ci-freeze`). If it freezes again, the log now shows thread dumps and memory.
- [x] Verified on the S25: CI run 51037836424 green; `clarent-response-M10-2026-12-22_1634.txt`: PASS 239, 0 FAIL, 2 SKIP (optional Gemini calls), all 33 M10 claims PASS, commit `bc9f9a0`. One number was flagged, `inpaintPeakMb` 735.6 → 1407.5 MB; accepted, it comes from the test's order and not from a leak (WORKLOG). A page takes 300 ms text removal + 85 ms setting + 41 ms writing; 60-page chapter 26.8 s, +50 MB; one model window with 2, 4, 6, 8 threads: 7851, 5329, 4175, 5315 ms.
- AC: Mihon shows the translated series under Local source `[device]` (met, seen by the user); export of a 60-page chapter stays under the memory budget (met: S25 +50 MB). Both met.

### M11 · Background jobs, queue and auto-translate
- [x] **M10 follow-ups:** `InpaintDeviceTest` runs in a fixed order, `bestSettingOnTheFixturePages` first (expect one lower `inpaintPeakMb` against the saved 1407.5); `lama-manga` uses 6 threads (`threads` in the model manifest, two processors always stay free), the other models are unchanged.
- [x] Whole chapters (`ChapterJob`, ADR 0015): read all pages, translate them together, make all pictures, write the archive. Every page is saved after every pass; a job that was stopped or killed goes on with the next page. A page nobody can translate keeps its original text.
- [x] Background work for target SDK 37: a foreground service (`mediaProcessing`, `dataSync` before Android 15) for what is started on screen, WorkManager as safety net and for auto-translate. Not a long-running worker, as planned at first: since Android 16 those have about 20 minutes an hour. Notification with progress and cancel.
- [x] Pauses at severe heat and at 15% battery; charging only and Wi-Fi only (Settings > Background).
- [x] Auto-translate new downloads, for all series or single ones; only what is downloaded after it was switched on.
- [x] Queue tab: running, waiting (and for what), failed (reason, remedy, retry), finished. Series screen: Translate, state of each chapter, a message when the folder can't be written or models are missing. Progress ring in the Library.
- [x] Database version 3: `jobs` (new), `page_work` (found boxes, texts, English; M12 uses them), auto-translate per series.
- [x] Checker 1.11.0: `milestones/M11.ps1`, `manifests/M11.json` (24 claims: 18 CI-proven, 6 on the phone). Translates 20 pages on the phone, kills the app in the middle of a chapter, puts the user's own library back.
- [x] Fix 1 after the first CI run (checker 1.11.1, manifest 25 claims): a page file stayed open after its picture was made, and the Windows build could not delete it (`M11.fix.page-closed`).
- [x] Fix 2 after the second CI run (checker 1.11.2, manifest 26 claims): on Android 15 and later the foreground service was refused, because `ServiceCompat` drops the type `mediaProcessing`; WorkManager had taken over unnoticed (`M11.fix.service-type`).
- [x] Fix 3 after the first phone run (checker 1.11.3, manifest 30 claims): the 20-page test pressed back while the chapter was selected (`M11.fix.queue-test-back`); the network client was built on the main thread at every start (`M11.fix.http-off-main`); the archive writer never released its compressor (`M11.fix.compressor-released`); CI now reads the emulator logs for StrictMode violations (`M11.fix.ci-strictmode`).
- [x] Verified on the S25: CI run 51106418800 green; `clarent-response-M11-2026-12-22_2229.txt` says ALL GOOD (PASS 269, 0 FAIL, checker 1.11.3, commit `2fc0bf0`). 20 pages with 155 texts in 308 s with the on-device model, no page left untranslated, peak PSS 3212 MB.
- [x] Fix 4 after the user's first real chapter (checker 1.11.4, manifest 32 claims): parts of WebP pages came back a pixel larger than asked for and stopped the chapter (`M11.fix.webp-region`); one page the app can't cope with now keeps its original (`M11.fix.bad-page`).
- [x] Fix 4 confirmed on the S25 (`clarent-response-M11-2026-12-23_0042.txt`, commit `b9509e7`: ALL GOOD, PASS 271, 0 FAIL, 2 SKIP), and the user's own chapter finished.
- AC: killing the app mid-chapter resumes from the last finished page (met on the JVM at each of 13 points; **the real kill comes with the first checker run**); checker runs a 20-page job end to end `[device]` (**from the first checker run**).

### Quality pass (before M12)
- [x] Self-drawn test pages (`tools/fixtures/quality_pages.py`, 7 pages, 42 texts): ragged and hazy black bubbles, light text on dark ground, text without a bubble on speckled and shaded ground, thin bubbles.
- [x] Skipped text found and read; Japanese erased, nothing copied from text; smooth fill where nothing repeats; words divided only as the last resort, where a dictionary would (ADR 0016). Claims `M11.fix.skipped-text`, `M11.fix.smears`, `M11.fix.whole-words`.
- [x] Verified on the S25: CI run 51266048409 green; `clarent-response-M11-2026-12-23_1629.txt` says ALL GOOD (PASS 275, 0 FAIL, 2 SKIP = the optional Gemini calls, checker 1.11.6, commit `ed51fa4`). Took 1 follow-up fix. Reading 1191 ms a page (before 877), text removal 421 ms (before 295); no accuracy lost.
- [x] A real chapter looked at by the user (23 Dec, 17:11): worse than before. A blur where text stood on the drawing, and some black bubbles still not translated.
- [x] Fix 7 (checker 1.11.7, manifest 39 claims, ADR 0017): drawings are continued instead of blurred (`M11.fix.blur`), a second look at enlarged parts of the page (`M11.fix.closer-look`), text on drawings is read (`M11.fix.text-on-drawings`). Held-out drawing pages (24 texts), before the quality pass → with it → now: read 6 → 7 → 14, drawing left 48% → 41% → 98%.
- [ ] CI green, checker 1.11.7 ALL GOOD on the S25, and the same chapter looked at again by the user (Fast and Best).
- AC: before and after measured on the new pages and a held-out set (met: 84 held-out texts, read 73 → 82, lettering left about 15.6% → 2.6%, texts with a divided word 19 → 7); no old fixture gets worse (met: detection, reading, text removal and lettering scores as before; three texts in narrow bubbles are now smaller instead of divided, as asked).

### M12 · Review editor
- [ ] Original | translated side by side on wide screens; swipe/toggle compare on phones; zoom and pan.
- [ ] Tap a bubble: OCR text, translation, edit, retranslate bubble or page, move/resize the text box, font size override.
- [ ] Undo/redo; saving re-renders only changed pages and updates the CBZ atomically.
- AC: edits survive app restart; screenshot tests on 3 sizes.

### M13 · Glossary and story context
- [ ] Per-series glossary: names, places, terms, honorifics; suggestions extracted after the first chapter; approve/edit.
- [ ] Rolling story summary per series, used as context for later chapters (bounded size).
- [ ] Import/export glossary JSON.
- AC: name consistency measured on a multi-chapter fixture (glossary vs none).

### M14 · Quick translate, accessibility and performance
- [ ] Share target: translate one page from Mihon's share sheet and show it; save optional.
- [ ] Accessibility pass: TalkBack labels, focus order, 200% font, touch targets.
- [ ] Localisation scaffolding (English UI first).
- [ ] Diagnostics export (logs + device info, redacted), backup/restore of settings and glossaries (never keys).
- [ ] Baseline profiles, startup macrobenchmark, 1-hour memory soak test in the checker.
- AC: cold start time and jank numbers recorded; soak test shows no memory growth trend.

### M15 · Evaluation, hardening and v1.0 release
- [ ] Eval harness (`tools/eval/`): OCR error rate and translation scores (chrF, plus COMET if it runs within limits) on a public Japanese–English manga test set (check the licence; evaluation only, never redistributed).
- [ ] Ablations: page context vs single bubble, glossary vs none, Gemini vs on-device.
- [ ] Security review against the OWASP MASVS checklist; R8 full mode; signing config; release workflow (tag `vX.Y.Z` → signed APK in a draft GitHub Release); Obtainium instructions.
- [ ] Final name decision before the first public release (renaming the applicationId later means a separate install).
- [ ] README with measured numbers only.
- AC: `v1.0.0` released; all checker milestone scripts pass in one full run.

---

## 4. Known limitations / risks (planning stage)
- Mihon has no plugin API for overlays, so translated chapters appear as a separate "Title [EN]" series in Local source.
- On-device LLM quality is below large cloud models on hard dialogue; the fallback chain and review editor cover this.
- Gemini models retire on a schedule; the app reads the live model list instead of hard-coding IDs.
- Some vision models may need conversion (Paddle → ONNX) or may not have a clear licence; every model choice gets an ADR with its licence.
- Long manhua strips are very tall images; everything image-related must work in tiles.

## 5. Decision log
| Date | Decision |
|---|---|
| 2026-12-20 | Android app instead of Windows desktop (approved exception to the playbook). |
| 2026-12-20 | minSdk 31 (Android 12+), Japanese + Chinese first, 15 milestones, one per chat. |
| 2026-12-20 | Mihon-inspired UI with SpotiFLAC-style grouped settings; theming ideas from `adaptive-theming.md`, not a copy. |
| 2026-12-20 | Output checker = PowerShell + adb on the user's Windows PC (TESTING.md). |
| 2026-12-20 | Working name Clarent, isolated in `brand.properties` so it can be renamed. |
| 2026-12-20 | M01 versions: AGP 9.5.3 (built-in Kotlin), Kotlin 2.5.0, Gradle 9.9.4, compileSdk 37.2, Compose BOM 2026.12.00, Hilt 2.61 (+ kotlin-metadata workaround, ADR 0002). |
| 2026-12-20 | detekt deferred until 2.x is stable (ADR 0003); full Gradle dependency verification deferred (ADR 0004). |
| 2026-12-20 | Local working copy on the PC: `D:\111111111111111111111\clarent`; later milestones are delivered as `apply_Mxx.ps1` + patch applied there. |
| 2026-12-20 | Checker verdicts: ALL GOOD (0), NEEDS FIXES (1), NOT VERIFIED (2). Commits made by apply scripts carry a `Co-Authored-By: Claude <noreply@anthropic.com>` trailer (user's choice). |
| 2026-12-20 | M02 versions: Navigation 3 1.2.2, adaptive-navigation3 1.3.0, lifecycle-viewmodel-navigation3 2.11.1, DataStore 1.3.0, material-color-utilities (MaterialKolor build) 6.1.0, Roborazzi 1.82.0. Theme engine on MCU, Material Symbols icons (ADR 0005). |
| 2026-12-20 | Screenshot tests record images and fail on clipped text; golden comparison deferred (ADR 0006). |
| 2026-12-20 | New modules: `:core:model`, `:core:designsystem`, `:core:data`, `:core:navigation`, `:core:testing`, `:feature:more`, `:feature:settings`. Library/Queue/Glossary stay placeholders in `:app` until their milestones. |
| 2026-12-20 | M03: Room 3 (`androidx.room3` 3.0.3, framework SQLite driver) instead of Room 2.8; own `SafeZip` reader; SAF via DocumentsContract; Coil 3.7.0 for covers; Turbine 1.2.1 for flow tests (ADR 0007). New modules `:core:storage`, `:core:database`, `:core:fixtures` (JVM), `:feature:onboarding`, `:feature:library` (Library + Series in one module). Library scan runs in an app-scope coroutine for now; periodic scans move to WorkManager in M11. |
| 2026-12-21 | M04: ONNX Runtime 1.32.0 (XNNPACK → CPU; NNAPI not used, deprecated in Android 15; QNN evaluated in M05), its telemetry provider removed; WorkManager 2.12.0 with androidx.hilt hilt-work 1.4.0 (on-demand init); OkHttp 5.5.1 (+ mockwebserver3/okhttp-tls in tests); only arm64-v8a + x86_64 packaged (ADR 0008). New modules `:ml:runtime`, `:feature:models`. Features may use `:ml:runtime`'s `ModelManager` API (DESIGN.md §3). |
| 2026-12-21 | M05: detector = ogkalu/comic-text-and-bubble-detector v4-s int8 (Apache-2.0) from a pinned Hugging Face revision; tiles 1.4× width with 30% overlap; text metric = coverage ≥ 90% and ≤ 4× area; fixtures drawn by our own script; QNN/NPU not used (dynamic int8 model) (ADR 0009). ONNX Runtime desktop build 1.32.0 on the unit-test classpath only. New modules `:ml:detect`, `:feature:devtools`; `:feature:devtools` may use `:ml:detect`'s `DetectionService` (DESIGN.md §3). |
| 2026-12-21 | M06: text recognition = PP-OCRv6 small manga fine-tune (fumetodev, Apache-2.0) instead of PP-OCRv5; lines found by image processing, no second detector; reading order per series in its own table (database version 2); `ReadingRules` in `:core:model`; bundled dictionary and OpenCC character tables (docs/THIRD_PARTY.md) (ADR 0010). New module `:ml:ocr`; `:feature:devtools` may use its `OcrService`. |
| 2026-12-21 | M07: Gemini through the Interactions API with `store=false` (generateContent is legacy), no Google SDK; Tink 1.24.0 `AndroidKeystore` AEAD; secrets redacted by value; one guarded HTTP client; automatic model = Google's "latest Flash" name from the live list (ADR 0011). Honorifics setting is under Translation, not Pipeline. New modules `:core:network`, `:core:security`, `:translate:api`, `:translate:gemini`, `:feature:translation`. |
| 2026-12-21 | Several Gemini keys, tried in order; a key without credit, over its limit or refused rests and the next takes over. Meant for keys of different projects (Google counts per project). Detector and recogniser run on ONNX Runtime's CPU provider (`fasterOnCpu` in the model manifest), measured on the S25. |
| 2026-12-21 | M08: LiteRT-LM 0.21.0 with Gemma 4 E2B (recommended) and E4B; context 8192; no NPU file; a backend is trusted only after its first answer (ADR 0012). LiteRT-LM is Java 25 bytecode: the Android build converts it, the JVM test with the real model runs on Java 25 in its own CI job. Four routes, default Automatic. New module `:translate:ondevice`; the provider chain is built in `:app`, which alone knows both engines. The checker asks before the 2.5 GB download and leaves the model installed. |
| 2026-12-22 | M09: text removal = letter masks + plain fill; artwork by LaMa manga int8 (instead of the "mobile" MI-GAN, which leaves patches on screentone) or by a pattern fill without a model; results are patches, not whole pages; quality setting under Settings > Pipeline (ADR 0013). New module `:ml:inpaint`; `:feature:devtools` may use its `InpaintService`. |
| 2026-12-22 | M10: own line breaking and size search (no library), fonts Comic Neue, Comic Relief, Balsamiq Sans, Patrick Hand and Bangers (SIL OFL), ComicInfo.xml instead of details.json (what Mihon reads), pages as JPEG 92, sound effects as a small note by default, text removal Fast by default (ADR 0014). New modules `:ml:typeset`, `:pipeline`; `:feature:devtools` uses `:pipeline`. |
| 2026-12-22 | M11: foreground service started directly instead of a long-running WorkManager worker (quota since Android 16); three passes over a chapter with a checkpoint per page; page results kept for M12; auto-translate takes only what is downloaded later (ADR 0015). New module `:feature:queue`; database version 3; no new libraries. |
| 2026-12-23 | Quality pass: the reader looks at places the detector was unsure of; text removal copies nothing from text; whole words before divided ones, TeX hyphenation patterns (ADR 0016). No new models or libraries. |
| 2026-12-23 | After the real chapter: drawings under text are continued with small copies, never blurred; every ordinary page gets a second, enlarged look (about 1.1 s); Fast stays the default, Best is recommended for busy drawings (ADR 0017). |
