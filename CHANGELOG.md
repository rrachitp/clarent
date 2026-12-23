# Changelog

All notable changes are listed here. Format: [Keep a Changelog](https://keepachangelog.com), versions:
[Semantic Versioning](https://semver.org).

## [Unreleased]

### Added (M11 Background jobs, queue and auto-translate)
- Whole chapters: long-press chapters in a series and choose Translate. The finished chapter appears in Mihon's Local source.
- Queue tab: what is being translated, what waits and why, what failed (with the reason, a way to put it right, and Try again), what is
  finished.
- Translating goes on in the background with a notification (ADR 0015). Every page is saved as it is done: after a kill, a reboot or a
  cancel, the chapter goes on with the next page.
- It pauses by itself when the phone is hot or the battery is at 15% or less. Settings > Background: only while charging, only on Wi-Fi.
- Auto-translate for new downloads, for all series or single ones. Only chapters downloaded after you switched it on.
- A page that nobody can translate keeps its original text instead of stopping the chapter.
- A message before anything starts if the app may not write to the Mihon folder or the models are missing.
- Checker 1.11.7: `milestones/M11.ps1`, `manifests/M11.json` (39 claims). It translates a 20-page chapter on the phone, kills the app in the
  middle of another one, and puts your own library and queue back afterwards.

### Fixed (M11, after a real chapter with the quality pass)
- No more blur where text stood on a drawing (Text removal: Fast). The drawing is continued with small copies of the strokes around it, and only
  the letters are erased, not the whole column. On busy drawings Best (Settings > Pipeline) still looks clearly better.
- More text is found: the app also looks at four enlarged parts of every page. This helps burst-shaped black bubbles and text on drawings.
- Text on a drawing is no longer found and then dropped because its lines could not be told apart.

### Fixed (M11, quality pass)
- Text in black bubbles with a ragged or hazy edge, light text on dark artwork, and text on speckled ground is no longer skipped or half read.
- Text without a bubble is fully removed, without repeated patches around it. Nothing is copied from other text.
- Translating a chapter again reads its pages anew if an earlier version of the app had read them.
- Thin bubbles: words stay whole and get a little smaller. Only when that is not enough is a word divided, where a dictionary would ("be-sides").

### Fixed (M11)
- Chapters with WebP pages no longer stop with "Something went wrong in the app".
- One page that the app can't cope with keeps its original; the rest of the chapter is translated.
- Opening the app no longer prepares the network client on the main thread; it is made with the first request.
- The archive writer gives its memory back after every chapter instead of leaving it to Android.
- CI reads the emulator logs and fails on slow main-thread calls and unclosed resources from app code.
- The translation service starts in the foreground on Android 15 and later. Its type was lost on the way, so chapters were only translated
  in the short pieces of time that Android gives to background work.
- A page file is closed as soon as its picture is made, so the chapter's temporary files can be removed (the Windows build failed on it).

### Changed (M11)
- The text removal model uses six processor threads (4.2 s instead of 5.3 s for each piece of artwork on the S25).
- Library database version 3 (queue, saved pages); existing libraries are kept.

### Added (M10 Typesetting and CBZ export)
- English lettering (`:ml:typeset`, ADR 0014): fits the real form of each bubble, even lines, one size per page, white on black bubbles,
  an outline on artwork, narrow captions turned. A text that is too long gets smaller and never loses a word.
- Four comic fonts and one for sound effects (SIL OFL), or your own TTF or OTF file.
- Sound effects: a small note beside the original (default), replaced, or left alone. Captions are always translated.
- Export into Mihon's Local source: streaming CBZ writer with details and cover. Mihon never sees half a chapter, and an earlier version
  survives a failure, a stop or a kill.
- Settings > Pipeline: font, size, capitals, sound effects, and the name of translated series (default "Title [EN]").
- Detection overlay: "Translate and set the English" shows the finished page.
- CI artifact `lettering-pages`: every fixture page before and after.
- Checker 1.10.0: `milestones/M10.ps1`, `manifests/M10.json` (31 claims). It writes a small test series into `local/`, looks for it in
  Mihon, and removes it.

### Fixed (M10)
- The phone test for the text removal setting scrolls to it (M10 had moved it down the Pipeline screen), so the emulator jobs pass again.
- CI: the build and emulator jobs have time limits, and a build that hangs prints what every process was doing.

### Changed (M10)
- Text removal: Fast is the default, and the model runs on the CPU provider (5.8 s instead of 9.5 s for each piece of artwork on the S25).
  A choice you made before stays.
- Text removal no longer takes small pieces out of the outline of round bubbles.
- Two series with the same title no longer count each other's translations.

### Added (M09 Text removal)
- Text removal (`:ml:inpaint`, ADR 0013). Plain and shaded bubbles are repainted in their own colour; bubble outlines stay, furigana goes.
- Text on artwork: LaMa fine-tuned on manga (57 MB, downloaded in Settings > Storage), or a fill that continues screentone and hatching
  without a model.
- Settings > Pipeline: Best or Fast. Without a usable model the app falls back to Fast and says why.
- Detection overlay: "Remove the text" with a before/after switch.
- Fixture pages drawn with and without text; CI scores both settings on every push (`inpaint-metrics` artifact).
- Checker 1.9.0: `milestones/M09.ps1`, `manifests/M09.json` (23 claims).

### Added (M08 On-device LLM provider)
- Translation on the phone (`:translate:ondevice`, ADR 0012) with LiteRT-LM: Gemma 4 E2B (2.5 GB, recommended) or Gemma 4 E4B (3.5 GB,
  better and slower), both Apache-2.0, downloaded in Settings > Storage.
- Graphics processor first, processor as fallback. A backend that fails, or that crashed the app, is left out from then on.
- The model is loaded for a job after a memory check and closed when the job ends, fails or is cancelled.
- Settings > Translation: who translates (Automatic, Gemini first, This phone first, Only this phone), on-device model, GPU switch, test.
- Downloads of several gigabytes run with a notification (progress, cancel) instead of being stopped by Android after ten minutes.
- Settings > Storage shows and clears the data prepared for faster loading.
- Evaluation set (own text, 8 pages, 41 lines) with two scores; CI translates it with the real model on every push (`llm-evaluation` artifact).
- Checker 1.8.0: `milestones/M08.ps1`, `manifests/M08.json` (25 claims); asks once before downloading the model; `-WithCloud` also
  compares Gemini on the same lines.

### Fixed (M08)
- The checker's reason for a refused Gemini key was blanked by its own redaction.
- When Gemini is overloaded and names a time to come back (30 seconds was seen), the app waits for it instead of giving the page up.
  During a longer outage only the first page waits; the next engine takes over quickly.
- Checker 1.8.1: the M08 device tests keep the screen on, a failed test's whole message is in the response file, and a comparison
  Google did not answer completely is skipped with the reason instead of scored.

### Added (M07 Translation core and Gemini provider)
- Translation core (`:translate:api`): whole pages with context, checked answers with one repair request, and a chain of engines
  that falls back when one fails.
- Gemini (`:translate:gemini`, ADR 0011) with your own API key: live model picker, automatic model choice, test button, waiting and
  retrying when the service is busy, token use.
- Settings > Translation: key (encrypted with Android Keystore), model, honorifics, token use.
- More > Offline mode blocks all network use, including downloads that are already running.
- Checker 1.7.0: `milestones/M07.ps1`, `manifests/M07.json` (25 claims), `-WithCloud`; reading speed on XNNPACK against CPU only and
  the true memory peak while reading.

### Fixed (M07, after the first phone run)
- Several Gemini keys: when one is out of credit, over its limit or refused, the next takes over.
- Model downloads retry short hiccups within seconds and say why they are waiting; deleting a model clears a failed download.
- Text detection and reading use the CPU provider, about 2.5 times faster for reading on the Galaxy S25 than XNNPACK.
- Checker 1.7.1 shows running tests and downloads live and downloads each model once.
- A model download whose connection silently died never recovered, not even when started again. It now gives up on such a
  connection after 15 seconds and continues on a new one; stopping a download takes effect at once.
- Checker 1.7.2 compares the tall strip's memory by its peak instead of its growth from a varying start.

### Changed (M07)
- Secrets the app holds are removed from logs and crash files by value; Google's new key format is recognised too.
- A model download stopped by offline mode says so.

### Added (M06 OCR and reading order)
- Text recognition (`:ml:ocr`, ADR 0010) with PP-OCRv6 small, fine-tuned on manga (Apache-2.0, 21 MB, downloaded from a
  pinned Hugging Face revision in Settings > Storage): Japanese, simplified and traditional Chinese, vertical and
  horizontal, furigana left out.
- Lines are grouped into bubbles and put in reading order: panels are found from the page's gutters, then the bubbles
  inside them, right to left, left to right or downwards.
- Language detection (Japanese / simplified / traditional Chinese) per page.
- Series screen: reading order, automatic or chosen per series; the choice survives rescans (library database version 2,
  migrated automatically).
- Detection overlay: "Read the text" shows the page's text in reading order, numbered as on the page.
- OCR fixture set drawn by `tools/fixtures/ocr_pages.py` (10 pages, 8 typefaces, furigana, irregular panels, degraded
  scans) and an accuracy test that runs both real models in CI (`ocr-metrics` artifact).
- Checker 1.6.0: `milestones/M06.ps1`, `manifests/M06.json` (22 claims), numbers `ocrCerJaPct`, `ocrCerHansPct`,
  `ocrCerHantPct`, `ocrCerAllPct`, `ocrOrderPct`, `ocrMsPerPage`, `ocrPssGrowthMb`, `ocrDownloadMs`.
- `docs/THIRD_PARTY.md`: licences of bundled data and downloaded models.

### Added (M05 Text and bubble detection)
- Text and bubble detection (`:ml:detect`, ADR 0009) with the comic-text-and-bubble-detector v4-s int8 model
  (Apache-2.0, 11 MB, downloaded from a pinned Hugging Face revision in Settings > Storage): finds speech bubbles, text
  in bubbles (dialogue) and text outside bubbles (sound effects, captions).
- Tall manhua/webtoon strips are detected in overlapping tiles, decoded one at a time (a 1080 × 20000 strip holds
  one 6 MB tile in memory); boxes cut by a tile edge are merged; text is grouped into its bubble.
- Settings > Advanced > Detection overlay: run the detector on a sample page or an image from the phone and see the
  boxes (labelled B/D/F, with toggles and timing).
- Fixture set drawn by `tools/fixtures/detect_pages.py` (8 pages in Japanese and Chinese, two strips, true boxes),
  a precision/recall metric, and an accuracy test that runs the real model in CI; `scripts/fetch-test-models.sh`.
- Runtime: `ModelSession.run` with named float/int64 inputs and outputs; `ModelManager.open` for pipeline stages.
- Checker 1.5.0: `milestones/M05.ps1`, `manifests/M05.json` (16 claims), numbers `detectPrecision`, `detectRecall`,
  `detectMsPerPage`, `tallStripMs`, `tallStripPssGrowthMb`, `detectorDownloadMs`.

### Changed (M05)
- CI emulators get 4 GB of RAM and the detector in the test APK; CI caches the test models.

### Added (M04 Model manager and ML runtime)
- Settings > Storage: on-device models with download, cancel, check and delete (delete asks first); every state in
  words (installed, downloading with progress, waiting for Wi-Fi, retrying, failed with the reason, update
  available); "Download on Wi-Fi only" (default on) and "Faster model runtime (XNNPACK)" switches; storage used
  (models, unfinished downloads, cover cache with Clear, logs, free space).
- `:ml:runtime` (ADR 0008): model list (`assets/models/manifest.json`: id, purpose, version, URL, size, SHA-256,
  licence, min RAM, memory need) with an override file; resumable, SHA-256-verified, atomic downloads through
  WorkManager (a corrupted download is detected and downloaded again); ONNX Runtime 1.32 sessions with XNNPACK → CPU
  fallback and one owner per session; a memory budget (device RAM + onTrimMemory) that refuses models that won't fit
  and says why.
- A 256 KB self-test model in `models/selftest/` (generated byte by byte, MIT), downloaded from the repo and checked
  against its known answer.
- Tests: manifest, store, downloader over local HTTPS (corruption, resume, cancel, errors, free space), memory policy,
  runtime fallback/ownership, work states, storage use, Storage screen; 36 new screenshot renders; device tests with
  the real ONNX Runtime (both accelerators, broken model, 20 load/unload rounds of a 16 MB model with native-memory
  measurement), on-device corrupted and interrupted downloads, and the Storage screen including a real download.
- Checker 1.4.0: `milestones/M04.ps1`, `manifests/M04.json` (22 claims), instrumentation arguments, numbers
  `ortLoadUnloadNativeGrowthMb`, `ortLoadUnloadNativePssGrowthMb`, `ortLoadMs`, `selftestDownloadMs`.

### Changed (M04)
- ONNX Runtime's start-up telemetry provider is removed from the app and telemetry is switched off (no tracking).
- WorkManager starts on demand with Hilt workers instead of at app start.
- Only `arm64-v8a` and `x86_64` native code is packaged.
- Checker: a skipped phone check of an earlier milestone (not only the newest) now makes the run NOT VERIFIED.

### Fixed (M04)
- `ModelStoreTest` compared a file path with `/` separators and failed on the Windows CI runner (test only).

### Added (M03 Mihon storage integration and library)
- Onboarding on first run: what the app does, then the system folder picker for Mihon's storage folder (persisted
  permission). Picking `downloads/` or `local/` itself, or an unrelated folder, gets its own explanation; "Later"
  skips. Lost access (permission removed, folder moved) shows a clear re-ask in the Library.
- `:core:storage`: read-only scanner for Mihon's layout (`downloads/<Source (LANG)>/<Series>/<Chapter>.cbz` and image
  folders, `*_tmp` downloads skipped, `local/<Title [EN]>/` for translated chapters), ComicInfo.xml, chapter numbers
  (Latin and CJK), incremental rescans (unchanged chapters are not opened again).
- Safe CBZ/ZIP reader (ADR 0007): zip-slip, zip bombs (ratio, lying sizes, overlapping entries), entry count, size,
  encryption, ZIP64 and multi-disk guards; streaming with size and CRC checks; page header size limits.
- `:core:database` (Room 3): series, chapters, pages and jobs tables with exported schema, migration tests and a
  schema guard.
- Library tab: cover grid (compact, comfortable, list) with translated / not translated / can't-read badges, search,
  filter (translation status, language), sort (title, latest download, chapters, not translated), pull to rescan.
  Series screen: chapter list with long-press multi-select (Translate is wired up in M11).
- Settings > Library & Mihon folder shows the folder and lets you change it.
- Tests: 22 hostile archives (JVM + phone), streaming memory test, 500-chapter scan budget (JVM + phone), scanner,
  database, repository, screen and onboarding tests, 180 new screenshot renders, device tests for onboarding, the
  system picker, lost access, the Library with a fixture folder, and a read-only scan of your real Mihon folder.
- Checker 1.3.0: `milestones/M03.ps1`, `manifests/M03.json` (24 claims); compares the app's chapter count with its own
  adb listing of your Mihon folder and checks the folder is unchanged; asks once to pick the folder (`-NoPrompt`
  turns that off); new numbers `scan500Ms`, `rescan500Ms`, `mihonScanMs`, `mihonRescanMs`.
- New modules `:core:storage`, `:core:database`, `:core:fixtures`, `:feature:onboarding`, `:feature:library`.

### Added (M02 Design system and adaptive shell)
- `:core:designsystem`: theme engine on Material Color Utilities (ADR 0005): Material You, 8 presets (Indigo,
  Sakura, Matcha, Vermilion, Tide, Amber, Wisteria, Ink), custom colour (12 swatches + hue slider),
  light/dark/system, pure black (AMOLED), standard/medium/high contrast. Spacing, shape and type tokens.
- Components: cover cards (compact grid, comfortable grid, list) with badges and progress ring, adaptive library
  grid, Mihon-style More header, settings rows and switch rows, grouped settings cards, choice chips, empty and
  error states, progress items, snackbar host, theme preview cards. Material Symbols icons.
- Navigation 3 shell: one back stack per tab (kept when switching tabs), bottom bar on phones (hidden on deeper
  screens), rail on tablets and unfolded foldables, Settings as a list-detail scene on wide screens, back returns to
  Library before leaving, edge-to-edge with system bar icons that follow the app's own theme.
- More tab, Settings (8 categories; Appearance works, the others say when they arrive) and Appearance screen with
  live theme previews. Settings stored with DataStore (`:core:data`); the app waits for them before the first frame,
  so there is no colour flash.
- New modules `:core:model`, `:core:navigation`, `:core:testing`, `:feature:more`, `:feature:settings`;
  `mtl.android.feature` and `mtl.screenshot` convention plugins.
- Tests: contrast for every preset and 19 custom seeds; 216-render screenshot matrix with a no-clipped-text check
  (ADR 0006); shell, adaptive and DataStore tests; device tests for themes, pure black, persistence, back
  navigation and 200% font size. CI uploads the `screenshots` artifact.
- Checker: `milestones/M02.ps1` and `manifests/M02.json` (14 claims); pulls the device tests' screenshots into the
  evidence zip.

### Fixed
- Checker 1.3.1 (run 2026-12-20 22:51): idle memory 108 -> 139 MB was flagged, but the rise was the window's frame
  buffers (EGL mtrack 20 -> 41 MB, kept after the startup scan animation), not app memory. The response file now shows
  the memory breakdown, and the regression check follows the app's own memory (total minus frame buffers).
- Checker run 2026-12-20 21:26 (S25): the folder-picker device test pressed Back once, but on a real phone the picker
  opens inside Mihon's folder, where Back goes up a folder; it now presses Back until the app is in front.
- Tapping a chapter in the Series screen now explains that opening and translating come later and that long-press
  selects (it did nothing).
- CI run 50630932194 (M03, both emulators): `NavigationDeviceTest` opened Settings > Library, which M03 turned into
  the Mihon folder screen, and timed out waiting for the old placeholder. It now opens Appearance.
- Checker 1.2.0 (run 2026-12-20 16:11): disk reads inside Android's own `Application.onCreate` (reached through
  Hilt's generated `super.onCreate()`) were counted as app StrictMode violations. They are now listed under WARNINGS
  as Android's; each violation names the frame that read the disk, a real app violation shows its stack in the
  response file, and all StrictMode stacks are saved as `strictmode.txt` in the evidence zip.
- Checker 1.1.0 (run 2026-12-20 15:54): an old-signed test package blocked the install because `-CleanInstall`
  removed only the app. The checker now reinstalls the test package by itself (it holds no data), `-CleanInstall`
  removes both packages, and user folder names with spaces are fully redacted in the response file.
- Checker run 2026-12-20 15:25: every CI run signed the debug APK with a new random key, so the checker could not
  install a new build over the previous one (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). Debug builds now use a fixed key
  in `config/debug.keystore` (public debug password), and CI checks the APK's certificate.
- CI run 50606717128 (M02, API 36 emulator): `FontScaleDeviceTest` could not tap the Settings row at 200% font
  because it was scrolled out of view (lazy lists only create visible rows). Device tests now scroll the More and
  Settings lists to a row before tapping it.
- CI run 50605672238 (M02): `AppearanceRepositoryTest` failed on the Windows runner (DataStore's rename over an
  existing file fails on Windows host JVMs). That one test now skips on Windows; Android is unaffected. CI's build
  step runs with `--continue` so every failing task shows in one run.
- StrictMode (from the M01 phone run): the log and crash directories were resolved (`Context.filesDir`, a disk
  access) on the main thread while Hilt built `AppLogging`. They are now resolved on first use, off the main thread.
- Checker: the WARNINGS section now names each StrictMode violation type and the app frame (or first library frame)
  that caused it, and `M02.fix.strictmode` fails on any violation caused by app code.

### Fixed
- Checker: a run where nothing could be tested (no phone, CI not found, app not installed) now says
  `RESULT: NOT VERIFIED` with the reasons and exits 2, instead of `ALL GOOD`. Such runs no longer replace the
  saved baseline. Covered by new fake-phone tests (fake `gh` 404, no device).
- CI #1: `LoggingDeviceTest` failed on both emulators with `ClassCastException` because it asked Hilt for a
  test-only `@EntryPoint` that is not part of the app's component. It now reads `AppLogging` from `MtlApplication`.
- CI #1: the Linux checker job failed after all assertions passed, because `FakeDevice.Tests.ps1` leaked the exit
  code of a deliberately failing run. The script now ends with `exit 0`.
- Checker: the CI section showed the tail of one Gradle stack trace. It now lists the real error lines
  (`What went wrong`, `Caused by`, `TEST FAILED`, `##[error]`) of every failed job; the full log goes in the
  evidence zip. When no green CI run exists it says so instead of "using the last successful build".
- CI: the emulator jobs print `TEST FAILED: Class#method: message` for each failed test and upload the XML results.

### Added (M01 Foundation)
- Multi-module Gradle build (AGP 9.5, Kotlin 2.5, Gradle 9.9) with convention plugins and a version catalog.
- `brand.properties` as the single source of the app name; `brandGuard` build check.
- App shell with adaptive navigation (Library, Queue, Glossary, More) and Material You colour.
- Logging: redactor, rotating file sink, async writer, ring buffer, crash reporter, diagnostics exporter.
- Output checker (`checker/`): setup, check, M01 checks, claims manifest, response file, baselines, fake-adb tests.
- CI: wrapper validation, build + unit tests on Ubuntu and Windows, emulator tests (API 31, 36), checker tests.
