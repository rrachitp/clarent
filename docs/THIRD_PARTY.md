# Third-party data and models

Libraries are listed in `gradle/libs.versions.toml`. This page covers data and models that are not libraries.

| What | Where it is used | Source | Licence |
|---|---|---|---|
| Recogniser dictionary `ppocrv6_dict.txt` | bundled in the app (`:ml:ocr`) | PaddleOCR, `PaddlePaddle/PP-OCRv6_small_rec_onnx` | Apache-2.0 |
| Simplified/traditional/Japanese character lists `variants.txt` | bundled in the app (`:ml:ocr`), derived | OpenCC dictionaries | Apache-2.0 |
| Hyphenation patterns `hyphenation/en-us.txt` | bundled in the app (`:ml:typeset`), patterns and exceptions only, with the notice | `hyph-en-us.tex` of hyph-utf8, copyright 1990, 2004, 2005 Gerard D.C. Kuiken | "Copying and distribution of this file, with or without modification, are permitted in any medium without royalty provided the copyright notice and this notice are preserved." |
| Fonts Comic Neue, Comic Relief, Balsamiq Sans, Patrick Hand, Bangers | bundled in the app (`core/data/src/main/assets/fonts`), unchanged, each with its licence text | Google Fonts | SIL OFL 1.1 |
| Material Symbols icons | bundled in the app (`:core:designsystem`) | Google | Apache-2.0 |
| Text and bubble detector `comic-detector-v4s` | downloaded by the user | `ogkalu/comic-text-and-bubble-detector` | Apache-2.0 |
| Text recognition `ppocr-v6s-manga` | downloaded by the user | `fumetodev/PP-OCRv6_small_rec_manga_ONNX`, based on PaddleOCR | Apache-2.0 |
| Text removal `lama-manga` | downloaded by the user | `Liiesl/lama-manga-onnx-quant`, from `mayocream/lama-manga-onnx` and `dreMaz/AnimeMangaInpainting` (MIT), based on LaMa | Apache-2.0 |
| On-device translation `gemma-4-e2b`, `gemma-4-e4b` | downloaded by the user | `litert-community/gemma-4-E2B-it-litert-lm` and `gemma-4-E4B-it-litert-lm`, based on Google Gemma 4 | Apache-2.0 |
| LiteRT-LM and LiteRT libraries | bundled in the app (`:translate:ondevice`) | `com.google.ai.edge.litertlm:litertlm-android`, Google | Apache-2.0 |

The fixture pages in `core/fixtures` are our own drawings. The fonts used to draw them (Noto CJK and Google Fonts, SIL OFL
1.1) are not in the repo. Apache-2.0: <https://www.apache.org/licenses/LICENSE-2.0>.
