# ADR 0017: Text on drawings: no blur, a closer look, and lines without gaps

Date: 2026-12-23 · Status: accepted · Milestone: M11 (before M12) · Changes ADR 0016, decision 5

## Context
The user translated the same chapter again with the quality pass (ADR 0016) and found it worse than before: a blur over the drawing where text
without a bubble had been, and still some black bubbles untranslated. The pages of that chapter were not looked at.

The blur was ours. ADR 0016 replaced copying by a smooth transition wherever the artwork does not repeat. Its test pages had clouds and specks
behind the text, where that looks right, and its measure (average error) even prefers a blur to a sharp but wrong line.

## How it was measured
`tools/fixtures/drawing_pages.py` draws text straight on leaves, hair, folds, bricks and rain, and black bubbles on them. New measure `drawnPct`:
the steps between neighbouring pixels where the letters were, compared with the page without text. A blur has few of them.

| Pages | Version | Texts read | Read correctly | Drawing left (Fast) |
|---|---|---|---|---|
| Repo pages (12 texts, tuned on) | before ADR 0016 | 3 | 0 | 57% |
| | ADR 0016 | 3 | 0 | 45% |
| | now | 8 | 5 | 96% |
| **Held-out, seed 6000 (24 texts)** | before ADR 0016 | 6 | 6 | 48% |
| | ADR 0016 | 7 | 7 | 41% |
| | now | 14 | 13 | 98% |

"Correctly" means at least 80% of the characters in the right order. 100% drawing left does not mean the right drawing: Fast invents strokes. Best is
at 77% on seed 6000, with a lower error (25 against 35 of 255), and looks clearly better. Seed 5000 was meant to be held out too, but it showed
that patches are worse than one piece on screentone (decision 1), so it does not count.

The pages of ADR 0016 read as well as before (42 of 42; held-out seed 5000: 41 -> 42, seed 6000: 41 -> 41). Their average error rose from 2.6 to 2.9.
The drawn pages of ADR 0013 got a little worse in average error (Fast 6.3 -> 7.0, Best 6.1 -> 7.1); lettering left is 0.9% in both (before 0.7% and 0.6%).

## Decisions
1. **`PatchFill`** (exemplar-based filling after Criminisi et al., 2004): squares of 11 pixels from nearby, cut-off lines first. Used where lines reach
   the hole. Screentone that nearly repeats is still copied in one piece; plain ground that nothing reaches stays plain; soft shades stay smooth.
2. **Only what belongs to the letters is erased.** Up to now an edge was assumed around every letter, so whole columns went. Now its width is
   measured. On soft ground the full width stays, because a rest of an edge would smudge. This helps Best as well.
3. **A closer look:** the detector sees every ordinary page a second time in four enlarged parts. What only they show goes to the reader as "unsure",
   so the detection metrics stay. Cost: four more runs, about 1.1 s a page on the S25 (calculated from 270 ms a run, not measured).
4. **Lines without gaps:** if text without a bubble does not read surely, its box is divided evenly into one to six lines, both ways, and the
   recogniser decides.
5. **Fast stays the default.** Best takes about 11 s a page; the user can choose it under Settings > Pipeline.
6. `PageRecord.READER` is 2: a chapter translated again is read anew.

## Consequences
- On busy drawings Fast leaves rough, broken strokes. They are partly covered by the English.
- Text without a white edge on dense leaves or bricks is still not seen by the detector (10 of 24 held-out texts were not read).
- Some text on drawings is read with mistakes or in part, and is then translated as read.
- Drawn by us, so this shows that the described faults are gone, not how good real pages look (M15).
