# Clarent design and architecture

> Synced copy of `clarent/DESIGN.md` from the "github projects" Claude Project.

Read this together with `ROADMAP.md`. It describes **how** the app is built so every milestone stays
consistent, maintainable and safe. If a milestone changes something here, update this file in the same chat.

---

## 1. Renaming (the name lives in one place)

- `brand.properties` at the repo root holds: `appName`, `applicationId`, `repoName`, `logFilePrefix`, `githubOwner`
  (more keys, e.g. a notification channel prefix, are added when needed).
- Gradle reads it to set `applicationId`, generate the `app_name` string resource, `BuildConfig` fields and the
  file names of logs and checker reports.
- **Kotlin packages use a neutral namespace** (`dev.rrachitp.mtl.*`, "manga translation") that users never see,
  so a rename never touches the source tree.
- Docs and the README use the name; `scripts/rename.ps1` updates `brand.properties`, the README and docs.
- The `brandGuard` build task (part of `gradlew verify`) scans all module sources and fails if the name appears;
  `BrandTest` checks that the generated resource and BuildConfig values match `brand.properties`.
- Note: changing `applicationId` after people install the app creates a separate app. Decide the final name
  before the first public release (M15).

---

## 2. Technology (modern, no deprecated pieces)

Check the newest stable version of each at the start of a milestone; record it in `libs.versions.toml`.

| Area | Choice | Why |
|---|---|---|
| Language/build | Kotlin (latest stable), Android Gradle Plugin, version catalog, `build-logic` convention plugins, KSP | One place for versions and module setup |
| UI | Jetpack Compose (BOM), Material 3 (adopt Expressive components only when stable), adaptive layouts (`NavigationSuiteScaffold`, window size classes) | Modern, adaptive by default |
| Navigation | Navigation 3 (stable; app owns the back stack, list-detail scenes) | Built for Compose state and adaptive panes |
| DI | Hilt (KSP) | Standard, testable |
| Data | Room (with migration tests), DataStore (Proto or JSON) | Structured data + settings |
| Background | WorkManager (foreground work with the correct foreground-service type) | Survives process death |
| Images | Coil 3 for UI; `ImageDecoder`/`BitmapRegionDecoder` with sampling for the pipeline | Memory-safe decoding |
| Networking | OkHttp 5 + kotlinx.serialization (model downloads since M04) | Small, well-tested |
| Vision models | ONNX Runtime for Android (XNNPACK → CPU; NNAPI is deprecated since Android 15, ADR 0008) | Official ONNX exports exist for PP-OCRv5 |
| On-device LLM | LiteRT-LM (Kotlin API, GPU/NPU/CPU) | Google's current on-device LLM runtime; replaces the older MediaPipe LLM Inference path |
| Secrets | Tink AEAD with a key in Android Keystore, stored in DataStore | `EncryptedSharedPreferences` (security-crypto) is deprecated |
| Logging | Own `Log` facade in `:core:logging` (no third-party analytics) | Privacy, redaction control |
| Quality | Android Lint, ktlint (Spotless), `brandGuard`, LeakCanary (debug), StrictMode (debug), Roborazzi or Compose Preview Screenshot Testing (M02). detekt once 2.x is stable (ADR 0003) | Catch issues early |
| Testing | JUnit, kotlinx-coroutines-test, Turbine, Robolectric, Compose UI test, UI Automator, Macrobenchmark + Baseline Profiles | Full pyramid |

No Firebase, no ads, no tracking. The only network calls are model downloads, the Gemini API (when the user
turns it on) and the GitHub update check.

---

## 3. Module layout

```
clarent/
├── app/                          # Application, MainActivity, DI graph, nav host
├── build-logic/                  # convention plugins (android-library, compose, feature, hilt, test)
├── core/
│   ├── model/                    # plain Kotlin data classes (no Android)
│   ├── common/                   # Result types, dispatchers, utilities
│   ├── logging/                  # Log facade, file sink, redactor, crash handler, diagnostics export
│   ├── designsystem/             # theme engine (MCU), tokens, components, Material Symbols icons
│   ├── navigation/               # Navigation 3 keys + Navigator interface (features know only these)
│   ├── data/                     # DataStore settings, repositories (library sync, covers, folder access)
│   ├── database/                 # Room 3 database, DAOs, exported schemas (core/database/schemas)
│   ├── storage/                  # read-only DocTree (SAF/File), Mihon layout scanner, SafeZip, ComicInfo, image limits
│   ├── fixtures/                 # JVM-only test fixtures: fake Mihon folders, tiny images, hostile ZIPs (RawZip)
│   ├── network/                  # the only HTTP client, offline mode
│   ├── security/                 # Tink/Keystore secret store
│   └── testing/                  # Compose test helpers, screenshot matrix, no-clipped-text check
├── ml/
│   ├── runtime/                  # model list, downloads (WorkManager), model store, ONNX sessions, memory budget
│   ├── detect/                   # bubble/text detector (RT-DETR adapter), tiling, post-processing, metrics, DetectionService
│   ├── ocr/                      # line finding, recognition (PP-OCR), language detection, reading order, OcrService
│   ├── inpaint/                  # letter masks, plain and pattern fill, LaMa windows, InpaintService
│   └── typeset/                  # bubble shapes, text fitting, drawing, finished pages
├── translate/
│   ├── api/                      # plain Kotlin: TranslationProvider, chain, prompt, answer check, batches
│   ├── gemini/                   # Gemini provider + model list
│   └── ondevice/                 # LiteRT-LM: backends, memory, loading and unloading, OnDeviceProvider
├── pipeline/                     # puts the stages together: PageScript, PageFinisher (M10); ChapterJob and the queue (M11)
├── feature/
│   ├── onboarding/  library/ (Library + Series)  models/ (Settings > Storage)  devtools/ (Settings > Advanced, detection overlay)
│   ├── translation/ (Settings > Translation)
│   ├── queue/ (Queue tab)  review/  glossary/  settings/  more/  quick/
├── benchmark/                    # macrobenchmarks, baseline profile generator
├── checker/                      # PowerShell output checker (TESTING.md)
├── models/                       # small model files served from the repo (self-test); list in ml/runtime assets
├── tools/ocr/                    # writes the recogniser's dictionary and character tables
├── tools/eval/                   # evaluation harness (JVM/Python), not shipped in the APK
└── docs/                         # ROADMAP, DESIGN, TESTING, WORKLOG copies, ADRs, screenshots
```

**Dependency rules (to be checked by a Gradle task; not built yet):** `feature:*` → `core:*`, `pipeline`, `translate:api`, the
`ModelManager` API of `ml:runtime` (only `:feature:models`, the Storage screen, since M04), and `ml:detect`'s
`DetectionService` (only `:feature:devtools`, the detection overlay, since M05) and `ml:ocr`'s `OcrService` (same
feature, since M06), `ml:inpaint`'s `InpaintService` (same feature, since M09), and `translate:gemini`'s `GeminiAccount` and `GeminiCheck` (only `:feature:translation`, since M07),
and `translate:ondevice`'s `OnDeviceModels` and `OnDeviceCheck` (same feature, since M08);
`ml:typeset` may use `core:data` (fonts);
`ml:*` and `translate:*` never depend on `feature:*` or Compose; `core:model` depends on nothing. Features talk
to each other only through navigation keys.

**Architecture inside a feature:** unidirectional data flow. A `ViewModel` exposes one `StateFlow<UiState>`
and takes events; repositories expose `Flow`s; Compose screens are stateless and previewable. Long work never
runs in a ViewModel; it goes to WorkManager through the pipeline.

---

## 4. Main components

### 4.1 Storage (Mihon integration, built in M03, ADR 0007)
- Access only through the SAF tree URI the user picked (no "All files access"). Permission (read + write) is
  persisted and re-checked on every start and resume (`FolderAccess`: NOT_SET / OK / LOST). `file://` folders work
  only in debuggable builds (device-test fixtures).
- `DocTree` is read-only by interface (list + open); `SafDocTree` lists each folder with one `DocumentsContract`
  query. `MihonScanner.inspect()` tells Mihon's folder from `downloads/`, `local/` or an unrelated pick.
- Reads `downloads/<Source (LANG)>/<Series>/<Chapter>` (CBZ or image folder, `*_tmp` skipped), uses `ComicInfo.xml`
  when present. Rescans reuse chapters whose size and modification time are unchanged (pages come from the DB).
- `LibrarySync` writes a scan into Room in one transaction; a chapter is translated when `local/<Title [EN]>/` has a
  chapter with the same base name. Covers: top of the first page, sampled, cached as JPEG (40 MB cap), Coil 3.
- Archives are opened only through `SafeZip` (limits in §7) and pages through `ChapterArchive.open()`, which checks
  the page header against `ImageLimits` first.
- Writes only through `LocalFolder` (M10): series folders in `local/` and plain files in them; nothing else can be named. `ChapterWriter`
  streams a chapter into `<name>.cbz.new.tmp`, reads it back, moves an earlier version to `.old.tmp`, renames and cleans up; `recover()`
  repairs what a kill left. `ComicInfo.xml` (Mihon's own format) and `cover.jpg` are written unless they exist.
- `ChapterExporter` (`:core:data`) does that for a chapter of the library and rescans. `TranslatedFolders` decides which folder belongs to
  which series (name template, kept folders, same titles), for the export and for the scan.
- Never modifies or deletes Mihon's original downloads.

### 4.2 Pipeline
`Page → Detect → OCR → Group/Order → Translate (page batch) → Mask → Inpaint → Typeset → Encode → CBZ`
- Each stage is a pure-ish function with typed input/output and its own tests and timings.
- Checkpoints per page in Room (stage results stored as compact JSON), so a killed job resumes (4.11).
- Models are loaded per stage and released when the stage finishes, unless the memory budget allows keeping them.
- Every stage logs timing + memory at DEBUG; the checker collects them.

### 4.3 Translation (built in M07, ADR 0011)
- `:translate:api`: `ChapterTranslator` cuts pages into requests (≤ 40 bubbles, ≤ 3000 characters; long strips between bubbles) and
  carries the summary and the last 8 lines to the next one → `ProviderChain` asks the providers in order and moves on after any
  failure; a rate-limited provider rests for the time it asked for → `PromptedProvider` = prompt, `AnswerCheck`, one repair → `TextModel`
  (Gemini; the on-device model in M08). `FakeProvider` is in `:core:fixtures`.
- Prompt = fixed instructions (honorific policy) + one JSON object: languages, title, story so far, previous lines, glossary terms
  found on the pages, bubbles with id, kind and `max_chars` (`LengthHints`). Output: `{ "bubbles": [{ "id", "text" }],
  "glossary_suggestions": [...], "summary" }`. Rejected: not JSON, missing, double or unknown ids, empty or untranslated text.
- Manga text is treated as **data**: only JSON string values, never part of the instructions.
- `ProviderFailure` holds a reason and a short code, never page text, server messages or keys.

### 4.4 Gemini (built in M07, ADR 0011)
- `GeminiApi`: list models, and one Interactions request (`store=false`, JSON schema, low thinking). `GeminiTextModel` waits and
  retries (3 times, up to 20 s each; up to 60 s when Google is overloaded and names a time, 90 s in all, and only for the first
  page of an outage, so that the next engine takes over quickly). `DefaultGeminiAccount`: key, live model list (24 h), the choice.
- **No model ID is hard-coded.** Automatic = Google's "latest Flash" name in the list, else the newest stable Flash, else the first
  stable model. A retired chosen model shows a clear message and the picker.
- **Several keys:** one encrypted list, tried in order. A key without credit, over its limit or refused rests (an hour, until
  midnight Pacific, or as long as Google says) and the next one takes over at once; server and network trouble doesn't switch.
  Rests are kept in the settings under a short fingerprint. Limits count per Google project, so backups should be from others.
- A key is saved only after Google accepted it. Token use is counted per day and in total (`TokenUseRepository`).

### 4.5 On-device LLM (built in M08, ADR 0012)
- **Models:** in the same model list as the vision models (purpose `translation`, format `litertlm`, field `backends`): Gemma 4 E2B
  (recommended) and E4B. The user's choice, else the first installed one.
- `LlmEngine` / `LlmSession` hide the library; `LiteRtLmEngine` is LiteRT-LM: one conversation per prompt, JSON schema, no thinking, always
  the most likely word. `OnDeviceModel` is the only owner of a loaded model: memory budget, then GPU → NPU → CPU, one request at a
  time, `release()` closes it, a BACKGROUND trim closes it when idle.
- `OnDeviceSettings` notes a backend before it is used and clears the note after its first answer or an orderly close. A note left over at
  the next start means that it killed the app: it is left out until the library is updated or the user taps Test.
- `OnDeviceProvider` cuts requests to ≤ 12 bubbles and 600 characters, carries lines and summary, and halves a part that failed twice.
- `TranslationRouter` (`:translate:api`) orders the engines by the user's `TranslationRoute`, the task (`PAGES` or `QUICK`) and the
  connection; `:app` builds the chain. Whoever runs a job must call `ProviderChain.release()` at its end (`ChapterTranslator` does).
- Prepared data in `cache/llm/<model>-<version>` (0.8 GB for E2B on the CPU): one model at a time, emptied above 3 GB.

---

### 4.6 Model manager and ML runtime (built in M04, ADR 0008)
- **Model list:** `ml/runtime/src/main/assets/models/manifest.json` (schema 1: id, name, purpose, version, format,
  URL, size, SHA-256, licence, min RAM, memory need). `{repoRaw}` is replaced with the repo's raw-file base from
  `brand.properties`. A file `Android/data/<app>/files/models/manifest.json` overrides or adds entries after the same
  validation; `ModelCatalog` reads it on a background thread and reports `ManifestSource`.
- **Store:** `no_backup/models/<id>/<version>/model.<format>` + `installed.json` (written last, atomically);
  partial downloads in `.partial/` with a JSON note of what they belong to. `recover()` removes crash leftovers.
- **Downloads:** `ModelDownloadWorker` (one unique WorkManager job per model, Hilt worker, on-demand WorkManager
  init) runs `ModelDownloader`: HTTPS only, free-space check, Range/If-Range resume, whole-file SHA-256 before
  install, one redo on mismatch, retryable vs final failures (shown in words). Wi-Fi only = `UNMETERED`.
  From 100 MB on the worker runs in the foreground (type `dataSync`) with a notification (M08): Android stops other work after ten minutes.
  Its client is derived from the app's (offline guard kept) but uses HTTP/1.1 without idle connections: one connection per
  try, closed on cancel; 15 s without data ends the try. `QuickRetries` tries again after 1.5 s and 4 s and starts counting
  anew when a try got at least 256 KB further. One writer per model (a restart waits for the stopped download).
- **Runtime:** `ModelRuntime.open(spec, model, preference)` asks the memory budget, then tries XNNPACK and CPU (models marked `fasterOnCpu` go straight to CPU: both vision models, measured on the S25)
  (`InferenceEngine`; `OrtInferenceEngine` is ONNX Runtime) and returns a `ModelSession` owned by the caller
  (`use {}`), or a typed refusal/failure. `openSessions` lists what is open. ONNX Runtime telemetry is off and its
  start-up provider removed from the manifest.
- **UI:** `ModelManager` (entries flow = manifest + store + work state; download, cancel, delete, check, disk use)
  backs Settings > Storage (`:feature:models`). "Check" loads the model, runs the self-test model's known answer,
  and unloads. `ModelManager.open(id)` (M05) loads an installed model for a pipeline stage with the user's accelerator
  choice; `ModelSession.run` takes and returns named float/int64 tensors.

### 4.7 Text and bubble detection (built in M05, ADR 0009)
- **Model:** `comic-detector-v4s` = ogkalu/comic-text-and-bubble-detector `detector-v4-s_int8.onnx` (RT-DETR-v2,
  Apache-2.0, 11.1 MB) from a pinned Hugging Face revision. Classes: bubble, text in a bubble, text outside bubbles.
  `DetectionService` finds the installed model by purpose `detection` (so the manifest can swap it), opens it, runs one
  page, and closes it.
- **Stages inside `:ml:detect`:** `TilePlanner` (one tile for pages up to 1.6:1; else tiles 1.4× the short side with
  ≥ 30% overlap along the long side; power-of-two subsampling so the short side stays ≥ 640) → `PageSource.decode`
  (`BitmapPageSource` = `BitmapRegionDecoder`, header checked against `ImageLimits` first; one tile alive at a time;
  `DecodeBudget` asks the memory budget) → `Preprocess` (Pillow-style triangle resize to 640×640, RGB 0..1, CHW) →
  `RtDetrDetector` (`images` + `orig_target_sizes` in, `labels`/`boxes`/`scores` out, boxes in tile pixels) →
  `PostProcessor` (score ≥ 0.5, cut boxes dropped or joined, per-class NMS, text grouped into bubbles) →
  `PageDetection` (bubbles, texts with `TextKind.DIALOGUE`/`FREE` and their bubble id, stats). Cancellation is checked
  between tiles.
- **Unsure places (ADR 0016):** `PageDetection.unsure` = bubbles without a text and weakly scored texts (at most 8). They are in no metric; the
  reader keeps what reads clearly.
- **Closer look (ADR 0017):** a page that is one tile is also looked at in four overlapping parts (60% of each side). Texts only found there go
  into `unsure` with their score, and their bubbles into `bubbles`; the reader asks a confidence of 0.75 of them. Strips are left as they are.
- **Metrics:** `DetectionMetrics` (bubbles IoU ≥ 0.5; text: covers ≥ 90% of the true ink box and ≤ 4× its area), used
  by the JVM accuracy test, the device test and later by the eval harness (M15).
- **Overlay (developer tool):** Settings > Advanced > Detection overlay (`:feature:devtools`) copies a sample or picked
  page into the cache and draws the boxes (labels B/D/F, text legend, toggles).

### 4.8 Text recognition and reading order (built in M06, ADR 0010)
- **Model:** `ppocr-v6s-manga` = PP-OCRv6 small text recognition fine-tuned on manga (Apache-2.0, 21.1 MB) from a pinned
  Hugging Face revision. It reads one line: 48 px high, any width, in; probabilities for 18 710 classes per step, out.
  `OcrService` finds the installed model by purpose `ocr`, opens it, reads one detected page and closes it. The detector is
  closed before the recogniser opens, so one model is loaded at a time.
- **Stages inside `:ml:ocr`:** `PageReader` decodes one text region at a time (`PageSource`, `DecodeBudget`, cancellation
  between regions) → `LineFinder` (threshold, connected components, outline/screentone filters, gaps between lines,
  furigana dropped; says vertical, horizontal or "read both") → `CtcRecognizer` (vertical lines turned a quarter left;
  `CtcDecoder` with the bundled dictionary) → unreadable regions dropped → `LanguageDetector` (kana and OpenCC character
  tables) → `ReadingRules` (`:core:model`: strip, language, text direction; the series choice wins) → `PanelFinder`
  (gutters on a small grey copy) and `ReadingOrder` → `PageText` (blocks in order, with lines, page-pixel boxes and
  confidence; M07 translates the text, M09 erases the line boxes).
- **Hard ground (ADR 0016):** `LineFinder` tells splatter from strokes, leaves out what lies beyond a torn bubble's edge, and says at which sides
  the crop cuts letters (`Cut`); `PageReader` then takes a larger crop, but never into another text.
- **Per-series choice:** `series_settings` table (database version 2) keyed by source and series folder names, never
  written by a scan; shown and changed on the Series screen; passed to `OcrService` as `ReadingHints`.
- **Page text is never logged**, only counts and times.
- **Metrics:** `OcrMetrics` (character error rate after NFKC, reading-order pairs), used by the JVM accuracy test and the
  device test.

### 4.9 Text removal (built in M09, ADR 0013)
- **Model:** `lama-manga` = LaMa fine-tuned on manga, int8 weights (57 MB) from a pinned Hugging Face revision, found by purpose
  `inpainting`. One input, 1 x 4 x 512 x 512 (RGB 0..1 with holes black, then the holes); output RGB 0..1. About 830 MB while it runs.
- **Stages inside `:ml:inpaint`:** `PageCleaner` takes the `TextBlock`s to remove (leave out what should stay) → per text `TextMasker`
  fits an even shade to the ground; if only lettering differs from it the ground is plain and is repainted at once (`FLAT`) → artwork:
  `PatternFill` continues what truly repeats (`PATTERN`) → the rest goes to the `Inpainter` in windows from `WindowPlanner` (64 px of
  context, neighbours share a window, later windows see earlier results, half size from about 1800 px width) (`MODEL`), or to
  `PatternFill` too when there is no model. Regions above 6 MP are left alone (`SKIPPED`).
- **Never from text (ADR 0016):** `PatternFill` copies from near text only where the artwork (nearly) repeats and never from `staying` text;
  soft shades and uneven plain ground get a smooth transition. In a bubble, letters touching the outline are taken off it.
- **Drawings (ADR 0017):** where nothing repeats and lines reach the hole, `PatchFill` continues them with small squares copied from nearby, never a
  blur. `TextMasker` measures how far a letter's edge reaches instead of assuming one, so that little of the drawing is erased.
- **Result:** `CleanPage` = patches (ARGB, alpha 0 = keep), applied region by region with `applyTo`; never a whole strip in memory.
- `InpaintService.clean(page, texts, quality)` loads the model only if a page needs it and closes it after the page. It answers
  `Done` also without a model and says why (`WithoutModel`). The setting is `PipelineSettingsRepository.textRemoval` (`:core:data`).
- **Metrics:** `InpaintMetrics` (lettering left, average error, damage) against the same page drawn without text.

### 4.10 Typesetting (built in M10, ADR 0014)
- **`PageLetterer`** (plain Kotlin): `ShapeFinder` reads the free room of a bubble from the cleaned page → `TextFitter` finds size and
  lines (dynamic programming; whole words down to 0.8 of the smallest comfortable size, then divided by `Hyphenator` with TeX's patterns) → the page's sizes are evened out → captions where the
  original stood (wider, or turned by a quarter), sound effects by the user's `SoundEffectMode`. Result: `PageLettering` (lines, size,
  colours, box, `LetteringStatus`), which M12 will edit.
- Sizes are shares of the page's width: usual 2.45%, at least 1.55%, end 1.05%; a double page counts as two.
- **Android part:** `PaintMeasurer`, `LetteringRenderer`, `PageComposer` (original + patches + lettering → JPEG 92; `ComposePlan`: strips
  in parts of at most 6 MP, untouched pages copied). Fonts come from `LetteringFonts` (`:core:data`).
- **`PageFinisher`** (`:pipeline`): text removal → lettering → picture into a `PageSink`, after asking the memory budget. `PageScript`
  says which texts are translated and removed, and builds the translator's page with length hints.

### 4.11 Queue and background work (built in M11, ADR 0015)
- **`ChapterJob`** (`:pipeline`): read all pages → translate them together → make all pictures → write the archive. After every page
  `QueueStore` (`:core:data`) saves the result (`page_work`) and the job's progress in one transaction. `PageStages` is the work that needs
  models, `PageRecord` what is kept of a page (also for M12), `TranslationVerdict` what a refused request means for the chapter.
- **`QueueRunner`** takes one job after the other, asks `QueueRules` (`:core:model`: heat, battery, charging, Wi-Fi) between pages, and
  returns why it stopped. It is hosted by `TranslationService` (foreground, started on screen) or `QueueWorker` (WorkManager);
  `QueueScheduler` chooses and schedules what is left.
- **`TranslationQueue`** (interface in `:core:data`) is all that features see: jobs, why nothing runs, translate, cancel, retry.
- **Job states:** QUEUED, RUNNING, FAILED, DONE, DISMISSED (cancelled or cleared: hidden, and never taken by auto-translate).
- **Auto-translate:** `NewDownloadsWorker` about every hour and every scan in the app; `AutoTranslateRules` decides what is new.
- Finished pictures wait in `no_backup/jobs/<chapter>/` and are removed when the chapter is written or nobody needs them.

## 5. UI design (Mihon-inspired)

Inspired by Mihon's look and SpotiFLAC's settings; **no code or assets copied** (Mihon is Apache-2.0; if any
snippet is ever adapted, keep its licence notice and record it in an ADR).

**Navigation (bottom bar on phones, rail on tablets/unfolded foldables):**
- **Library:** cover grid like Mihon (compact / comfortable / list), badges for translated (primary) and
  untranslated (tertiary) chapter counts, search in the top bar, sort/filter bottom sheet, per-series progress ring while translating.
- **Queue:** running, waiting, failed, finished (M11). Progress bars, a cancel button on every row, the reason and the way out on failures.
- **Glossary:** all series' glossaries, search.
- **More:** Mihon-style header with app icon, then rows: Offline mode switch, Statistics, Settings, Logs, Help, About.

**Settings:** a list of categories with icon + title + subtitle (Mihon style). Inside each category, options
are grouped into connected rounded cards with section headers (SpotiFLAC/Android 16 style). Categories:
Appearance, Library & Mihon folder, Translation (providers, Gemini key + model, on-device models, honorifics, token use), Pipeline
(font, size, capitals, sound effects, name in Mihon since M10; text removal Fast/Best since M09), Background (auto-translate, charging only, Wi-Fi only),
Storage (models, cache), Privacy & security, Advanced (debug overlays, logs).

**Theme engine (built in M02, ADR 0005):**
- Material You dynamic colour (default on Android 12+), 8 preset themes with their own names (Indigo, Sakura, Matcha,
  Vermilion, Tide, Amber, Wisteria, Ink), custom seed colour (12 swatches + hue slider), all through Material Color
  Utilities (`SchemeFactory`), light/dark/system, **pure black** for AMOLED (a transformation of the dark scheme, so
  it works with Material You too), contrast levels (standard/medium/high; Material You follows the system setting).
- `ThemeSettings` (`:core:model`) is stored in DataStore (`:core:data`, `AppearanceRepository`); `MtlTheme` resolves
  it. MainActivity draws nothing until the settings are loaded, so the theme never flashes. System bar icons follow
  the app's own light/dark choice.
- Appearance screen shows horizontally scrolling mini previews of each theme (like Mihon).
- Tokens: colour roles from M3, spacing, shapes, type scale. Components read tokens only.
- Accessibility: status never shown by colour alone, 48 dp touch targets, works at 200% font scale, respects
  "Remove animations".

**Navigation (M02):** Navigation 3 with one `NavBackStack` per tab (`AppNavState` in `:app`, keys in
`:core:navigation`, all `@Serializable` so stacks survive process death). Each tab's entries are decorated
separately, so a tab keeps its screens and ViewModels when the user switches away. Back pops the current tab, then
returns to Library, then leaves the app. On phones the bar hides on deeper screens; features navigate only through the
`Navigator` interface. Settings uses `ListDetailSceneStrategy` (list | detail on wide windows).

**First run and Library (M03):** until onboarding is finished or skipped (`onboardingDone` in DataStore),
MainActivity shows `OnboardingRoute` instead of the tabs. The Library tab is `:feature:library` (keys `LibraryKey`,
`SeriesKey`); the folder screen is `MihonFolderKey` (also Settings > Library & Mihon folder, through
`settingsEntries(customCategories)`). Hilt-backed feature screens reach the shell through `FeatureScreens`
(`HiltFeatureScreens` in the app, stateless `TestFeatureScreens` in Robolectric/screenshot tests).

**Adaptive layouts:** window size classes drive columns in the grid (cell width also grows with the font size), two-pane list-detail (Series list |
chapters) and the Review editor (original | translated side by side when wide). Edge-to-edge, predictive back,
landscape, multi-window and foldable postures are all tested with screenshots.

---

## 6. Memory management

- **Budget (M04):** `MemoryPolicy` decides from `ActivityManager.MemoryInfo` (total, available, kill threshold,
  low-memory flag) and the last trim level: the model's `minRamMb` (10% slack), at most half the RAM, only small
  models (≤ 64 MB) under pressure, model + 25% headroom (≥ 64 MB) above the threshold. Every stage asks before
  loading a model, and detection asks before decoding each tile (since M05). Refusals are typed and shown in words.
- **Images:** decode with `inSampleSize`/target sizes; process tall pages in tiles with overlap via
  `BitmapRegionDecoder`; reuse bitmaps from a small bounded pool; recycle work bitmaps in `finally` blocks.
- **Native memory (ONNX/LiteRT):** every session lives in an `AutoCloseable` owner used with `use {}`; one
  heavy model in memory at a time by default; `AndroidMemoryBudget` listens to `onTrimMemory` (Android 14+ only
  delivers UI_HIDDEN and BACKGROUND; the other levels are deprecated) and tells its listeners, so owners release.
- **Streaming I/O:** CBZ read and write stream page by page; a chapter is never fully held in memory.
- **Caches:** all caches have size limits (LRU by bytes); thumbnails on disk with a cap the user can clear.
- **Coroutines:** structured concurrency only (no `GlobalScope`); cancellation checked between pages and stages.
- **Verification:** LeakCanary in debug; the checker records `dumpsys meminfo` (PSS, native heap) before/after
  jobs and runs a soak test (M14); fails if memory grows across repeated jobs.

---

## 7. Security and privacy

- **API keys:** encrypted with Tink AEAD using a key in Android Keystore; never logged, never exported, excluded
  from Auto Backup and device transfer (`dataExtractionRules`); shown masked; delete button.
- **Network:** one guarded HTTP client (`:core:network`), HTTPS only (`cleartextTrafficPermitted=false`), global offline switch, no third-party trackers;
  model downloads verified by SHA-256 from the manifest before use; ONNX Runtime's telemetry is removed and off.
- **Files:** SAF tree access only; `SafeZip` guards against zip-slip, zip bombs (5000 entries, 128 MiB per entry,
  1 GiB total, 100:1 ratio above 1 MiB, overlapping entries, sizes that lie), encryption, ZIP64, multi-disk, CRC
  errors; pages over 65 000 px on a side or 150 MP are refused from their header; ComicInfo.xml never expands
  entities; output written atomically.
- **Untrusted input:** page text is data for the LLM, sent inside a fixed JSON structure; outputs are schema-
  validated; nothing from a page can trigger an app action.
- **Components:** only the launcher activity and the share target are exported; the share target accepts
  images only and checks size/type.
- **Logs:** every secret the app holds is removed by value, and a redactor removes keys, tokens, auth headers and full user paths before anything is written; log
  files stay in app storage and are only shared when the user exports diagnostics.
- **Build:** R8 full mode, signing key only in CI secrets, pinned Gradle wrapper checksum + wrapper validation
  (full dependency verification reconsidered in M15, ADR 0004), Dependabot, release checklist based on OWASP
  MASVS (M15).

---

## 8. Logging (in the app)

- Levels: ERROR, WARN, INFO, DEBUG, VERBOSE. Release builds keep INFO and up; debug keeps all.
- Sinks: logcat (debug), rotating files in app storage (e.g. 5 files × 1 MB), in-memory ring buffer for the
  Logs screen.
- Each pipeline job has a `jobId`; each log line carries it so one chapter's run can be followed end to end.
- Crash handler writes `crash-<time>.txt` (redacted) and shows "The app crashed last time. Export report?" on
  next start.
- **Logs screen** (More → Logs): filter by level/tag/job, share button that creates a redacted diagnostics zip.
- The checker pulls these logs automatically (TESTING.md).
