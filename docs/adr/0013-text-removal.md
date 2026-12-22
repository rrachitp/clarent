# ADR 0013: Text removal: letter masks, plain fill, pattern fill and LaMa for manga

Date: 2026-12-22 · Status: accepted · Milestone: M09

## Context
The original text must go before the English is set (M10). Most of it stands in plain bubbles; captions and sound effects
stand on artwork. The roadmap asks for a mask from the detection and OCR boxes, a fast path for plain bubbles, a mobile
inpainting model for the rest, tiling, and a quality/speed setting.

## How it was measured
`tools/fixtures/inpaint_pages.py` draws each page twice, with and without lettering, so a result can be compared with what
really was there: 4 pages, 38 texts, white, grey, black, tinted, shaded and screentone bubbles, and text on screentone,
hatching, speed lines, line art, sky and dusk. Scores: **left** = share of the letter pixels that still look like
lettering; **error** = average difference (0..255) from the clean page around the letters.

First comparison (Python, ONNX Runtime 1.29, CPU, 2 threads, the 14 texts on artwork, same masks and 512 px windows):

| Fill for artwork | Download | Licence | Left | Error | ms per window |
|---|---|---|---|---|---|
| OpenCV Telea (classical) | none | - | 7.4% | 29.8 | 29 |
| MI-GAN 512 | 28 MB | MIT | 9.1% | 39.3 | 680 |
| AOT-GAN (manga-image-translator) | 23 MB | GPL-3.0 at the source | 6.0% | 25.0 | 1137 |
| LaMa (OpenCV Zoo, photos) | 93 MB | Apache-2.0 | 4.6% | 14.9 | 3771 |
| LaMa manga, full precision | 207 MB | MIT / Apache-2.0 | 2.9% | 11.2 | 3531 |
| **LaMa manga, int8 weights** | **60 MB** | MIT / Apache-2.0 | 3.0% | 12.2 | 4178 |

MI-GAN is the usual "mobile" answer. It was trained on photos and leaves grey, once orange, patches on screentone.

## Decisions
1. **Letters, not boxes.** `TextMasker` fits an even shade to the ground around a text. If what differs from it is lettering,
   the ground is **plain**: exactly those pixels, grown slightly, are repainted in the fitted shade. The bubble's outline is
   recognised and kept. This is not limited to bubbles and handles gradients. No segmentation network is needed.
2. **On artwork** the mask is the strokes inside the recogniser's line boxes, grown by 14% of the letter size, because such
   lettering usually has an edge in another colour.
3. **Model: `lama-manga_int8.onnx`** from `Liiesl/lama-manga-onnx-quant`, revision
   `51d07e18caf9b1258585d3706fec8986ccbb8cfb`, SHA-256 `502ce98f...5b55f4a`, 59 809 275 bytes, manifest id `lama-manga`. It is
   dreMaz/AnimeMangaInpainting (MIT), converted by mayocream and quantised by Liiesl (both state Apache-2.0). Only the weights
   are int8; it computes in floats. The app links to it and does not redistribute it.
4. **`PatternFill` needs no model:** it looks for the offset at which the page agrees with itself around the hole and copies
   from there; soft shades get a smooth transition. It is the **Fast** setting.
5. **Best = both.** Where the artwork truly repeats (the rim agrees at an offset, not at half of it, and nothing crosses the
   hole) the pattern is continued, which is exact and takes milliseconds. Everything else goes to the model.
6. **A page never fails for lack of a model.** Not installed, no memory, or broken: Fast is used and the reason is reported.
7. **Results are patches**, not a page: a 20 000 px strip never has to be in memory. M10 lays them under the text.
8. AOT-GAN was measured for comparison only. Some copies are labelled MIT, but the model comes from a GPL-3.0 project.

## Results (Kotlin, ONNX Runtime 1.32 desktop build, CPU, 2 threads)

| Pages | Plain: left / error | Best: left / error | Fast: left / error |
|---|---|---|---|
| Fixture set (24 plain, 14 artwork) | 0.0% / 1.0 | 0.6% / 6.1 | 0.7% / 6.3 |
| **Held-out, seed 3000** (24, 14) | 0.0% / 1.0 | 1.4% / 8.1 | 1.6% / 8.9 |
| **Held-out, seed 4000** (24, 14) | 0.0% / 1.0 | 1.5% / 9.7 | 2.3% / 13.6 |

Thresholds were tuned on the fixture set, so the held-out rows are the honest ones. With boxes from the real detector and
recogniser instead of the true ones, 23 of 24 bubbles were found, 0.0% of their lettering was left, error 0.9.

Speed here: about 30 ms a page for plain bubbles, 15 to 70 ms for artwork with Fast, 3 to 4.5 s per model window. The phone
is measured by the checker. The model needs about 830 MB while it runs (measured in Python); the model list reserves 850 MB.

## Consequences
- **The scores flatter Fast.** Drawn screentone repeats perfectly; scanned screentone does not. By eye Best is better on
  everything that does not repeat (speed lines: error 21 against 59). Real pages are measured in M15.
- Only text that was found and read is removed. Large sound effects are often missed by the detector (ADR 0009), and the
  recogniser could not read the one screentone-filled bubble in the set. Both stay on the page as they are.
- Whether XNNPACK or the CPU provider is faster for this model is unknown; the checker measures both, and `fasterOnCpu` is set
  from that. Until then the automatic choice applies.
- Pages wider than about 1800 px are shown to the model at half size, so repainted artwork is slightly softer there.
