# Changelog

All notable changes are listed here. Format: [Keep a Changelog](https://keepachangelog.com), versions:
[Semantic Versioning](https://semver.org).

## [Unreleased]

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
