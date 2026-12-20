# Changelog

All notable changes are listed here. Format: [Keep a Changelog](https://keepachangelog.com), versions:
[Semantic Versioning](https://semver.org).

## [Unreleased]

### Added (M01 Foundation)
- Multi-module Gradle build (AGP 9.5, Kotlin 2.5, Gradle 9.9) with convention plugins and a version catalog.
- `brand.properties` as the single source of the app name; `brandGuard` build check.
- App shell with adaptive navigation (Library, Queue, Glossary, More) and Material You colour.
- Logging: redactor, rotating file sink, async writer, ring buffer, crash reporter, diagnostics exporter.
- Output checker (`checker/`): setup, check, M01 checks, claims manifest, response file, baselines, fake-adb tests.
- CI: wrapper validation, build + unit tests on Ubuntu and Windows, emulator tests (API 31, 36), checker tests.
