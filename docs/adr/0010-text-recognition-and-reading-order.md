# ADR 0010: Text recognition (PP-OCRv6 small, manga fine-tune), line finding and reading order

Date: 2026-12-21 · Status: accepted · Milestone: M06

## Context
M06 turns the detector's text boxes (ADR 0009) into text: Japanese and Chinese, vertical and horizontal, with furigana,
in reading order, on the phone. The roadmap planned PP-OCRv5 mobile and asked for a comparison with a Japanese manga
specialist. Since planning, PP-OCRv6 and new manga models have appeared, so the comparison covers them too.

## Options compared (checked 2026-12-21)
Measured in the sandbox (ONNX Runtime 1.29 Python, CPU, 2 threads) on the 95 speech bubbles of the OCR fixture set, with
the **true** line or bubble boxes, so only recognition is compared. CER = character error rate (NFKC, spaces ignored,
punctuation counts).

| Model | Reads | Download | Licence | CER ja | CER zh-Hans | CER zh-Hant | ms/bubble |
|---|---|---|---|---|---|---|---|
| PP-OCRv5 mobile rec (the plan) | one line | 16.5 MB | Apache-2.0 | 0.060 | 0.004 | 0.037 | 41 |
| PP-OCRv6 tiny rec | one line | 4.5 MB | Apache-2.0 | 0.776 (no kana) | 0.004 | 0.111 | 7 |
| PP-OCRv6 small rec | one line | 21.2 MB | Apache-2.0 | 0.033 | 0.000 | 0.026 | 26 |
| **PP-OCRv6 small rec, manga fine-tune (fumetodev)** | one line | 21.1 MB | Apache-2.0 | **0.000** | **0.000** | **0.007** | 28 |
| Baberu OCR v1.2, int4/int8 | whole bubble | 122 MB (3 files) | Apache-2.0 | 0.000 | 0.013 | 0.030 | 501 |
| manga-ocr 2025 (l0wgear ONNX export) | whole bubble | 140 MB (2 files) | not stated on the model page | 0.004 | 0.758 | 0.289 | 246 |

PP-OCRv5's Japanese errors are mostly dropped 、 in vertical lines and small っ.

## Decisions
1. **Model: `ppocr-rec-v6-small-manga.onnx`** from `fumetodev/PP-OCRv6_small_rec_manga_ONNX`, pinned to revision
   `1ef01f78c59f6f66389c9722fd2d0ab761680ea9`, SHA-256 `c5cc5038…25ef`, 21 143 614 bytes, manifest id `ppocr-v6s-manga`.
   This replaces the planned PP-OCRv5: fewer errors in all three languages and faster. Its model card promises Japanese
   only; the Chinese numbers are our own measurement. It has the stock model's input, output and dictionary, so if the
   repository disappears, stock PP-OCRv6 small (`PaddlePaddle/PP-OCRv6_small_rec_onnx`) is a manifest change, no code.
   The card says it was trained on "a manga corpus" without naming it; the weights are published as Apache-2.0. The app
   links to them and does not redistribute them.
2. **Specialist rejected.** manga-ocr cannot read Chinese and is 7 times larger; Baberu reads all three languages but is 6
   times larger, about 18 times slower and no more accurate here. Baberu needs no line finding, which would help on
   lettering set over artwork; it is the first candidate if real pages (M15) show line finding to be the weak point.
3. **Lines are found with image processing, not a second detector** (`LineFinder`): Otsu threshold, connected components,
   artwork/outline/screentone filters, then empty gaps between lines. Furigana is dropped as a narrow line right beside a
   wide one. When the gaps do not settle vertical against horizontal, both are read and confidence, gaps and the rest of
   the page decide. Characters read well in either order, so confidence alone chose wrongly on square blocks.
4. **Vertical lines are turned a quarter left**, as PP-OCR was trained. Cutting them into characters laid side by side was
   also measured and is worse (0.094 against 0.000 in Japanese).
5. **False alarms end here.** Blocks below 0.5 confidence (0.6 outside bubbles), without letters outside bubbles, or that
   repeat one or two characters (hatching, screentone) are dropped. This is the filter ADR 0009 was waiting for.
6. **Language** from the characters: kana means Japanese; OpenCC's tables tell simplified from traditional; the source's
   language only helps for short text that all three share.
7. **Reading order**: panels from the page's gutters by repeated cutting (rows, then columns), then the same cutting on the
   bubbles inside each panel. Direction is automatic: strips downwards; Japanese right to left; Chinese by whether its text
   is vertical. A per-series choice overrides it; it is stored by folder name in its own table (database version 2), so
   scans never overwrite it and it survives a series being deleted and downloaded again.
8. **Bundled tables.** The 18 708-character dictionary (PaddleOCR) and the variant lists (OpenCC) are resources of
   `:ml:ocr`, written by `tools/ocr/make_tables.py`; both are Apache-2.0 (docs/THIRD_PARTY.md).

## Results (whole path: real detector, line finding, recognition, order)
ONNX Runtime 1.32 desktop build, CPU, 2 threads:

| Pages | CER ja | CER zh-Hans | CER zh-Hant | CER all | Bubble pairs in order |
|---|---|---|---|---|---|
| Fixture set (10 pages, 95 bubbles, 997 characters) | 0.0000 | 0.0000 | 0.0111 | 0.0030 | 410 / 410 |
| **Held-out (30 pages, 275 bubbles, 2914 characters)** | 0.0022 | 0.0069 | 0.0163 | **0.0072** | 1138 / 1138 |

The line finder was tuned on the fixture set, so the **held-out** row is the honest one: 30 new pages from the same script
(seed shifts 1000, 2000 and 3000). Nothing was tuned on them; they were run again after two bug fixes that unit tests
had asked for, with the same result. They are still synthetic pages with clean
bubbles; real scans will be worse, and are measured in M15.

## Consequences
- Text the detector misses is not read. On the held-out pages 10 of 31 captions and sound effects were missed or misread,
  nearly all large sound effects without a box (ADR 0009's known weakness). Dialogue is unaffected.
- Remaining errors are mostly variant characters in one traditional-Chinese brush face (為/爲, 真/眞, 靜/静), which do not
  change a translation.
- Lettering directly on dark or busy artwork, slanted text and handwriting are not covered by the fixtures.
- Chinese pages with horizontal text but right-to-left panels need the series override.
