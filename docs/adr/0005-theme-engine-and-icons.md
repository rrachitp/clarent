# ADR 0005: Theme colours from Material Color Utilities (MaterialKolor build); Material Symbols icons

Date: 2026-12-20 · Status: accepted

**Context.** M02 needs schemes for 8 presets and any custom colour, at three contrast levels, plus a pure black
variant. Google's Material Color Utilities (MCU) is the Material You algorithm and guarantees contrast through its
tone system, but Google publishes no Maven artifact for its Kotlin/Java source. Material Components for Android
bundles a copy only as a restricted (`@RestrictTo`) internal API.

**Decision.** Use `com.materialkolor:material-color-utilities` 6.1.0: Google's upstream MCU Kotlin source,
generated into a library by the MaterialKolor project and tested against upstream (MIT for the build, Apache-2.0 for
the MCU code). Only the engine artifact is used, not MaterialKolor's Compose theming; `SchemeFactory` maps MCU roles
to the Compose `ColorScheme` itself. Material You (wallpaper colours) still comes from the platform
(`dynamicLight/DarkColorScheme`), and for it the contrast setting is left to Android.

Pure black is a transformation of the dark scheme (backgrounds #000000, container surfaces darkened in steps), so
it works for every source including Material You.

`ThemeContrastTest` checks every text pair (>= 4.5:1) and outlines (>= 3:1) with its own WCAG maths for 8 presets
and 19 custom seeds (pure primaries, near-grey, white, all swatches) x light/dark/pure black x 3 contrast levels.

**Icons.** Settings and More rows use Material Symbols (outlined, weight 400) converted to vector drawables
(`core/designsystem/res/drawable/ic_ms_*.xml`, from the npm package `@material-symbols/svg-400` 0.51.0,
Apache-2.0). This avoids `material-icons-extended` (large, no longer updated).

**Consequences.** One small third-party dependency in the colour path; if it stops being maintained, the MCU Kotlin
source can be vendored with its licence notice.
