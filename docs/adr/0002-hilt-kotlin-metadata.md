# ADR 0002: Supply kotlin-metadata-jvm for Hilt

Date: 2026-12-20 · Status: accepted (revisit when Hilt updates)

**Problem.** Hilt 2.61's processor reads Kotlin metadata with a library that supports metadata up to 2.4; Kotlin
2.5 writes 2.5 metadata, so `hiltJavaCompileDebug` failed ("maximum supported version is 2.4.0").

**Decision.** The Hilt convention plugin adds `org.jetbrains.kotlin:kotlin-metadata-jvm` at the Kotlin version to
the `ksp` and `annotationProcessor` classpaths. Remove this once a Hilt release supports Kotlin 2.5 metadata
(test by deleting the two lines in `HiltConventionPlugin.kt`).
