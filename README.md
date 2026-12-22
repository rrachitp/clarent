# Clarent

[![CI](https://github.com/rrachitp/clarent/actions/workflows/ci.yml/badge.svg)](https://github.com/rrachitp/clarent/actions/workflows/ci.yml)
![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5-7F52FF)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

**Clarent translates Japanese and Chinese manga/manhua that you downloaded with [Mihon](https://mihon.app) into
English, on your phone.** It reads the chapters in Mihon's download folder, finds the speech bubbles, reads the
text (OCR), translates whole pages with context (Gemini or an on-device model), erases the original text, sets
the English in the bubbles and saves the result as a new CBZ in Mihon's **Local source**, where you read it
like any other series.

> **Status: early development (milestone M10 of 15).** The app reads your Mihon folder and shows its downloads in a
> Library, can download, verify and run on-device models, finds speech bubbles, reads their text in
> reading order, translates it with Gemini or on the phone, and sets the English in the bubbles. For now that works for one page at a
> time (Settings > Advanced > Detection overlay); translating whole chapters arrives with M11. See the [roadmap](docs/ROADMAP.md).

## Screenshots

Every CI run renders all screens on phone, foldable and tablet in light, dark and pure black at 100% and 200% font
size (the `screenshots` artifact of the [CI workflow](https://github.com/rrachitp/clarent/actions/workflows/ci.yml)).
Phone screenshots for this README are added once the M03 checker run has taken them on a real phone.

## Features

| Feature | Status |
|---|---|
| App shell: adaptive navigation (bottom bar on phones, rail on tablets), edge-to-edge, Material You colour | ✅ M01 |
| Logging: rotating log files, secret/path redaction, crash reports, diagnostics export (engine) | ✅ M01 |
| Output checker: one PowerShell command tests the app on your phone and writes a report | ✅ M01 |
| Mihon-style design system: Material You, 8 presets, custom colour, pure black, contrast levels; adaptive shell (Navigation 3, list-detail on tablets) | ✅ M02 |
| Reads Mihon downloads safely (CBZ + image folders, hostile archives refused), Library with search/sort/filter, Series screen | ✅ M03 |
| Model manager: verified, resumable downloads (Wi-Fi only option), storage screen; ONNX Runtime with XNNPACK/CPU fallback and a memory budget | ✅ M04 |
| Bubble and text detection (manga pages and tall manhua/webtoon strips, tiled), detection overlay | ✅ M05 |
| OCR (Japanese, simplified and traditional Chinese; vertical text, furigana), language detection, reading order with a per-series choice | ✅ M06 |
| Translation core with fallback, Gemini (your encrypted key + live model picker), offline mode | ✅ M07 |
| Translation on the phone (LiteRT-LM, Gemma 4), choice of who translates | ✅ M08 |
| Text removal: plain bubbles exactly, artwork with an inpainting model for manga (or a fast fill without one) | ✅ M09 |
| Lettering that fits the bubble, comic fonts or your own, sound effect notes; safe CBZ export to Mihon's Local source | ✅ M10 |
| Background queue, auto-translate, review editor, glossary | ⏳ M11–M13 |

## How it works

```mermaid
flowchart LR
    M[Mihon downloads<br/>CBZ / images] --> S[Storage scanner]
    S --> P[Pipeline]
    subgraph P[Pipeline, per page]
      D[Detect bubbles] --> O[OCR + reading order] --> T[Translate page<br/>with glossary + context] --> I[Erase text] --> Y[Typeset]
    end
    T <--> G[(Gemini API)]
    T <--> L[(On-device LLM<br/>LiteRT-LM)]
    Y --> E[CBZ writer] --> LS[Mihon Local source<br/>Title EN]
```

## Quick start

**Install (when releases start, from M03):** download the APK from Releases (or add the repo to Obtainium).

**Develop / check on your phone (Windows):**

```powershell
cd D:\111111111111111111111\clarent
# once: installs adb (platform-tools) and connects your phone (USB, or add -Wireless)
powershell -ExecutionPolicy Bypass -File .\checker\setup.ps1
# after every change: installs the latest CI build, runs all checks, writes a response .txt to Downloads
powershell -ExecutionPolicy Bypass -File .\checker\check.ps1
```

Build locally (needs JDK 21 and the Android SDK): `gradlew verify assembleDebug`.

## Project structure

```
app/                 Application, MainActivity, app shell, logging wiring
core/common/         Clock, ResourceScope (owner for native resources)
core/logging/        Log facade, redactor, rotating file sink, crash reporter, diagnostics exporter
core/model/          Plain data classes (theme settings)
core/designsystem/   Theme engine (Material Color Utilities), tokens, components, icons
core/data/           DataStore settings repositories
core/navigation/     Navigation 3 keys and the Navigator interface
core/testing/        Test helpers: screenshot matrix, no-clipped-text check
feature/more/        More tab
feature/devtools/    Settings > Advanced: detection overlay (developer tool)
core/network/        The only HTTP client, offline mode
core/security/       API keys, encrypted with Android Keystore
translate/api/       Providers, fallback chain, prompt, answer check (plain Kotlin)
translate/gemini/    Gemini: REST calls, model list, key and model choice
translate/ondevice/  on-device language model (LiteRT-LM): backends, memory, loading and unloading
feature/translation/ Settings > Translation
ml/runtime/          Model list, verified downloads, ONNX Runtime sessions, memory budget
ml/detect/           Bubble/text detector: tiling, post-processing, metrics
ml/ocr/              Line finding, text recognition, language detection, reading order
ml/inpaint/          Text removal: letter masks, plain and pattern fill, inpainting model
ml/typeset/          Lettering: bubble shapes, line breaking, drawing, finished pages
pipeline/            Puts the stages of a page together
tools/fixtures/      Scripts that draw the detection and OCR fixture pages with their true boxes and text
tools/ocr/           Writes the recogniser's dictionary and the character tables
feature/settings/    Settings and Appearance screens
build-logic/         Gradle convention plugins, brand guard
checker/             PowerShell output checker (setup, check, milestone checks, manifests, fake-adb tests)
docs/                Roadmap, design, testing guide, work log, ADRs
brand.properties     The app's public name and ids (rename here)
```

## Design notes

- **Rename in one place.** The name, application id and repo name live in `brand.properties`; code uses the
  neutral package `dev.rrachitp.mtl`. A build check fails if the name is hard-coded anywhere else.
- **Logs never hold secrets.** Every message, stack trace, crash file and export passes through a redactor
  (API keys, tokens, e-mails, user paths). Disk use is bounded (5 × 1 MB) and writes happen off the main thread.
- **Readable in every theme.** Colours come from Material Color Utilities; a test checks every text colour pair
  reaches WCAG AA in all presets, light/dark/pure black and all contrast levels, and every screen is rendered at
  200% font size and fails the build if any text is cut off.
- **Offline means offline.** One module owns the only HTTP client; a test fails if any other code opens a connection.
- **Every claim is checked.** Each milestone ships a claims manifest; the checker verifies them on a real phone
  and re-runs all earlier milestones' checks, so regressions show up immediately.
- **Measured, not guessed.** The detector was picked after comparing seven options on licence, size and measured
  accuracy (ADR 0009); CI runs the real model on a fixture set every push and the checker repeats it on the phone.
  Fixture numbers (synthetic pages, sandbox CPU): bubbles precision 0.971 / recall 0.986, text in bubbles 1.000 /
  0.986, text outside bubbles (sound effects) 1.000 / 0.455.
- **Tuned and held-out numbers are kept apart.** The recogniser won a comparison of six models (ADR 0010). On 30 synthetic
  pages that were not used for tuning, the whole path (detect, find lines, read, order) got 0.72% of the characters
  wrong (Japanese 0.22%, simplified Chinese 0.69%, traditional Chinese 1.63%) and every pair of bubbles in the right order (sandbox CPU).
  Real scans are harder and are measured in M15.
- **Modern stack only.** AGP 9 with built-in Kotlin, Compose BOM 2026.12, Hilt, Material 3 adaptive navigation;
  versions are checked at the start of every milestone. Trade-offs are recorded in [docs/adr](docs/adr).

## Development

- `gradlew verify`: format (ktlint via Spotless), brand guard, Android Lint and all unit/Robolectric tests.
- `gradlew connectedDebugAndroidTest`: instrumented tests on a connected phone or emulator.
- CI runs on Ubuntu and Windows, plus emulator tests on API 31 and 36, plus the checker's own tests.
- Work is planned in [docs/ROADMAP.md](docs/ROADMAP.md) and logged in [docs/WORKLOG.txt](docs/WORKLOG.txt).

## License

MIT © rrachitp
