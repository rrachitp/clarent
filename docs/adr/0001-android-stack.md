# ADR 0001: Android stack for M01

Date: 2026-12-20 · Status: accepted

**Decision.** Kotlin 2.5.0 with AGP 9.5.3 (built-in Kotlin support, so no separate `kotlin-android` plugin),
Gradle 9.9.4, compileSdk 37.2 / targetSdk 37 / minSdk 31, Compose BOM 2026.12.00, Material 3 adaptive navigation
suite, Hilt 2.61 with KSP 2.3.16, JDK 21. Versions were the latest stable on Google Maven / Maven Central on
2026-12-20.

**Why compileSdk 37.2.** Compose 1.13 (BOM 2026.12.00) requires compiling against API 37.1 or later.

**Navigation.** M01 uses a simple saved tab state; Navigation 3 (stable 1.2.2) is introduced in M02 together with
list-detail scenes, so the back stack is designed once with real screens.
