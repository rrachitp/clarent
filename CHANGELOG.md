# Changelog

All notable changes are listed here. Format: [Keep a Changelog](https://keepachangelog.com), versions:
[Semantic Versioning](https://semver.org).

## [Unreleased]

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
