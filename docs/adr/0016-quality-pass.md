# ADR 0016: Quality pass: hard text found, removed cleanly, and words kept whole

Date: 2026-12-23 · Status: accepted · Milestone: M11 (before M12)

## Context
The first real chapter showed what the clean fixtures of M05 to M10 did not: skipped black bubbles with a ragged edge, Japanese left on
the page with repeated patches around it, and words cut in odd places ("besi-des").

## How it was measured
`tools/fixtures/quality_pages.py` draws 7 pages with 42 texts, with and without lettering: ragged, splattered and hazy black bubbles, light
text on dark artwork, text without a bubble on speckled and shaded ground, thin bubbles; PNG, JPEG and WebP. `QualityPagesTest` sends them
through the whole path with the real detector and recogniser and the Fast setting. Real pages were not used.

| Pages (42 texts each) | Read | Lettering left | Average error | Texts with a divided word |
|---|---|---|---|---|
| Fixture set, before → after | 38 → 42 | 11.5% → 0.4% | 11.5 → 2.6 | 8 → 5 |
| Second tuning set (seed 1000) | 39 → 42 | 11.7% → 0.6% | 10.7 → 2.3 | 10 → 1 |
| **Held-out, seed 5000** | 36 → 41 | 16.5% → 3.9% | 12.3 → 4.5 | 10 → 3 |
| **Held-out, seed 6000** | 37 → 41 | 14.6% → 1.3% | 11.5 → 2.8 | 9 → 4 |

Seeds 3000 and 4000 were meant to be held out, but 4000 showed a fault (below, decision 6) that was then fixed, so they do not count.
In 5000 and 6000 no text came out worse than before. "Read" means that a text was found and taken for text; the
recogniser can still misread it (one of the 84 held-out texts came out as nonsense). For the two tuning sets the "before" count of
divided words leaves out texts that were also marked as small, so there it is too low.

The older fixtures: detection unchanged; error rate 0.30% and captions unchanged; text removal plain 0.0% / 1.0, Best 0.6% / 6.1, Fast
0.7% / 6.3, all as before. Reading takes about 15% longer (505 against 580 ms a page on a PC).

## Decisions
1. **Where the text got lost:** mostly in the reader, sometimes in the detector, which was 0.88 sure of a bubble and 0.07 of its text.
2. **`PageDetection.unsure`:** bubbles without a text, and texts scored 0.1 (in a bubble) or 0.2 (outside) up to the threshold of 0.5, at
   most 8 a page. The reader takes a quick look and keeps only what reads with 0.9 and has three different letters. The threshold itself
   stays, and so do the detection metrics.
3. **The reader looks beyond the detector's box** where the crop cuts letters, inside the bubble or a little way around free text, never into
   a neighbouring text. If a box is small for its bubble and there is more to read in it, the whole bubble is read.
4. **Splatter** is told from strokes by form, by lying alone, and by being scattered. It no longer closes the gaps between lines. Lines on
   such ground are read with and without it, and the surer reading counts.
5. **Nothing is copied from text.** The pattern fill copies from near text only if the artwork truly or nearly repeats, and never from text
   that stays. A line may be continued into the hole, but if copying leaves loose pieces of line there (a comb), the result is thrown away and
   the plain ground goes on. Everything else gets a smooth transition that small marks do not tint.
6. **In a detected bubble on plain ground, the only thing besides letters is the outline.** Letters that touch it are taken off it. Before,
   such a bubble counted as artwork, and its outline was copied into combs.
7. **Uneven ground** (clouds) gets a smooth transition instead of one fitted shade, which left ghosts of the letters.
8. **Words stay whole** down to 0.8 of the smallest comfortable size (13.4 px on a page 1080 px wide), nearer to the outline than usual. Then
   words are divided with TeX's patterns for American English (Liang's method; 32 KB, docs/THIRD_PARTY.md) instead of rules of thumb.

9. **Saved pages carry the reader's version.** Otherwise a chapter translated again would keep what the earlier reader had missed.

## Consequences
- These are our own drawings. They show that the described faults are gone, not how good real pages look (M15).
- Still seen: burst bubbles the detector does not find at all (2 of 84 held-out texts were lost), and a thin light rim where lettering with a
  white edge stood on specks.
- In bubbles about 45 px wide words are still divided: whole, they would be too small to read.
- An outline may get a small gap where a letter touched it.
