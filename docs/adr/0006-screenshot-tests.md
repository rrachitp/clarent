# ADR 0006: Screenshot tests record images and check text clipping; no golden comparison yet

Date: 2026-12-20 · Status: accepted

**Context.** M02 asks for screenshot tests on phone/foldable/tablet x light/dark/pure black x font 1.0/2.0 and
"no clipped text at 200% font scale". Golden-image comparison needs reference PNGs committed to the repo and
identical rendering on every CI runner (Ubuntu and Windows), which is fragile and would put ~200 binary files into
every UI change.

**Decision.** Roborazzi 1.82 on Robolectric 4.18 native graphics, in record-only mode (`roborazzi.test.record`):
each run renders every screen in the 18-cell matrix and writes PNGs to `build/outputs/roborazzi/` (CI artifact
`screenshots`, 30 days). Each render also runs `assertNoClippedText()` (`:core:testing`), which fails on text that is
cut after its last line, too tall for its box, too wide, or ended with an ellipsis, unless the text is marked
`Modifier.allowTruncation()` (two-line cover titles, top bar titles). `TextClippingDetectorTest` proves the check
finds each kind of clipping. The same assertion runs on the phone at the real 200% font setting
(`FontScaleDeviceTest`).

Note: `TextLayoutResult.didOverflowWidth` cannot be used for this, because for wrapped text it compares against
the paragraph's constraint width; the check compares each line's width with the text box instead.

**Consequences.** Visual regressions that don't clip text (a wrong colour, overlapping elements) are not caught
automatically; the artifact images and the checker's phone screenshots are reviewed instead. Golden comparison
(`verifyRoborazzi`) can be switched on later, Linux-only, once the UI settles (FUTURE_ADDONS.md).
