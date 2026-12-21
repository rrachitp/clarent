# ADR 0009: Text and bubble detector (comic-text-and-bubble-detector v4-s int8, tiling, metrics)

Date: 2026-12-21 · Status: accepted · Milestone: M05

## Context
M05 needs a model that finds speech bubbles and text on manga (Japanese, vertical text) and manhua/webtoon pages
(Chinese, often horizontal, very tall strips). It must run on the phone through ONNX Runtime (ADR 0008), fit the
memory budget, and have a licence that lets an MIT app download and run it. The roadmap asked for a comparison of
current options before choosing.

## Options compared (checked 2026-12-21)
| Model | What it finds | Format / size | Licence | Verdict |
|---|---|---|---|---|
| **ogkalu/comic-text-and-bubble-detector, `detector-v4-s_int8.onnx`** (RT-DETR-v2, fine-tuned on ~11k manga, webtoon, manhua and western pages) | bubble, text in bubble, text outside bubbles | ONNX, int8, 11.1 MB, opset 18, NMS-free (top 300 queries) | Apache-2.0 | **Chosen** |
| same repo, `detector_int8.onnx` (r50vd backbone) | same 3 classes | ONNX int8, 43.8 MB | Apache-2.0 | Same accuracy on our fixtures, ~4x slower (below) |
| same repo, `detector.onnx` | same | ONNX fp32, 168 MB | Apache-2.0 | Too big for the gain |
| dmMaze comic-text-detector (manga-image-translator) | text lines + mask | ONNX ~40-90 MB | GPL-3.0 | Licence incompatible with shipping in an MIT app |
| YOLOv8/YOLO11 bubble models (Ultralytics) | bubbles (some segment) | ONNX | AGPL-3.0 / GPL-3.0 (Ultralytics) | Licence incompatible |
| Magi v1/v2/v3 | panels, text, characters (+ OCR) | PyTorch (community ONNX exports), hundreds of MB | not checked further | Too big for a phone; built for transcripts |
| PP-OCRv5 mobile det (PaddleOCR) | text lines only, no bubbles | ONNX ~5 MB | Apache-2.0 | Line detector; used by OCR in M06, not for bubbles |

Measured in the sandbox (ONNX Runtime 1.29 Python, CPU, 2 threads) on the fixture set below, 8 single pages:
| Model | Bubble P / R | Text-in-bubble P / R | Free text P / R | Median ms/page |
|---|---|---|---|---|
| v4-s int8 (11 MB) | 1.000 / 0.983 | 1.000 / 0.983 | 0.571 / 0.444 | 219 |
| r50vd int8 (44 MB) | 1.000 / 0.983 | 1.000 / 0.983 | 0.375 / 0.333 | 891 |

## Decisions
1. **Model: `detector-v4-s_int8.onnx`** from `ogkalu/comic-text-and-bubble-detector`, pinned to Hugging Face revision
   `16e8a622f91fabc6b5b65c96d32d1183f8843546`, SHA-256 `5fe9e4f5…31ea79`, 11 120 765 bytes, Apache-2.0. It is listed
   in the model manifest as `comic-detector-v4s` (purpose `detection`, memory need 256 MB: ~210 MB peak measured on
   desktop, min RAM 2 GB) and downloaded from Hugging Face, never bundled in the APK or the repo (no redistribution;
   the manifest links the model card). `ModelManifestTest` checks that the URL is a pinned revision, not `main`.
2. **Interface.** Inputs `images` (1×3×640×640, RGB 0..1, no mean/std, as the model's preprocessor config says; we
   also measured mean/std normalisation: no gain) and `orig_target_sizes` (int64 width, height); outputs `labels`,
   `boxes` (x0, y0, x1, y1 already in the given size) and `scores`. The page (or tile) is resized, not cropped, like
   the training data. The resize is a Pillow-style triangle filter so thin lettering is averaged, not skipped.
   `RtDetrDetector` checks the input names and refuses other models in words. The runtime gained `ModelSession.run`
   with named float/int64 tensors for this.
3. **Tiling.** Pages up to 1.6× as long as wide run as one tile. Longer strips (and wide spreads, sideways) are cut
   into tiles 1.4× the short side long, spread evenly with at least 30% overlap: a 1080 × 20000 strip is 19 tiles of
   1080 × 1512 (6.2 MB of pixels each), decoded one at a time with `BitmapRegionDecoder`; large scans are subsampled
   (power of two, short side ≥ 640). Measured on the 800 × 6000 strip and the 1080 × 20000 strip, tile length 1.0×,
   1.4× and 2.0× of the width all gave recall ≈ 0.98; 1.4× matches a manga page and keeps tiles small.
4. **Post-processing** (`PostProcessor`): score ≥ 0.5; a box touching a tile's inner edge is dropped when a neighbour
   saw the same object whole, and joined with its other pieces when the object is taller than the overlap; per-class
   NMS (IoU 0.5) plus nested text boxes; text is grouped into its bubble (dialogue), free text lying ≥ 70% inside a
   bubble becomes dialogue, and all text of one bubble becomes one region.
5. **Sound effects vs dialogue.** The model's classes give dialogue (text in bubbles) vs free text (outside bubbles).
   Free text covers both sound effects and captions; the model cannot tell them apart, so `TextKind.FREE` stays one
   kind until OCR and translation (M06/M07) see the words. On our fixtures free-text recall is low (≈ 0.45): rotated
   heavy sound effects are often missed. This is the main known weakness; M09/M10 treat missed sound effects as
   "keep original".
6. **Metrics.** Bubbles match at IoU ≥ 0.5. Text matches when the detection covers ≥ 90% of the true ink box and is at
   most 4× its area: the model draws padded text areas while fixture boxes are tight to the ink, and OCR needs
   coverage, not a tight fit. Each truth matches at most one detection.
7. **Fixtures are our own.** `tools/fixtures/detect_pages.py` draws 8 manga/manhua pages (Japanese vertical,
   simplified and traditional Chinese), an 800 × 6000 strip and the 1080 × 20000 acceptance strip, with line art,
   screentone, bubbles of 3 shapes, sound effects and captions, and writes the exact boxes. Text is set in Noto CJK
   (OFL; the licence covers the fonts, not pictures made with them). Synthetic pages are easier than real scans, so
   these numbers are a regression guard, not a quality claim; real-page evaluation comes with the eval harness (M15).
8. **Where it is tested.** CI JVM: `DetectorAccuracyTest` runs the real model with ONNX Runtime's desktop build
   (unit-test classpath only; the model is fetched by `scripts/fetch-test-models.sh`, SHA-256 checked and cached;
   `MTL_REQUIRE_DETECTOR=1` makes a missing model fail). CI emulators: the test APK carries the model
   (`-Pmtl.testModelDir`). Phone: the checker passes `mtlNetwork=true`, so the device test downloads it through the
   app from Hugging Face and removes it again if it was not installed before.
9. **NPU (Qualcomm QNN) not used.** QNN needs ONNX Runtime's separate QNN package and a statically quantised (QDQ)
   model; this model uses dynamic int8 (ConvInteger/MatMulInteger), which QNN's HTP backend does not run. XNNPACK/CPU
   is fast enough for one page at a time (sandbox CPU ≈ 0.2-0.4 s per page); revisit if the phone numbers say
   otherwise.

## Consequences
- The app depends on Hugging Face hosting for the first download; the manifest override file can point elsewhere
  (same SHA-256). If the revision disappears, the Storage screen shows the download error and a new ADR picks a host.
- Free text (sound effects) is the weakest class; the review editor (M12) lets users fix misses.
- The checker records `detectPrecision`, `detectRecall`, `detectMsPerPage`, `tallStripMs` and `tallStripPssGrowthMb`
  from the phone, so later milestones show regressions.
