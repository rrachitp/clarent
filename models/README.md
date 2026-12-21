# Model files

Files here are downloaded by the app's model manager from GitHub (`raw.githubusercontent.com`), never bundled in the
APK. The list the app reads is `ml/runtime/src/main/assets/models/manifest.json` (id, purpose, version, URL, size,
SHA-256, licence, minimum RAM, memory need). Every download is checked against its SHA-256 before it is installed.

| File | What | Licence |
|---|---|---|
| `selftest/selftest-matmul-v1.onnx` | Runtime self-test: one 256 × 256 MatMul written by `core/fixtures` `OnnxModels.matMul(256)`. For input all ones the output is the weight matrix's column sums, which the app checks after loading it. | MIT (this repo) |

Real models are hosted on their publisher's own servers (Hugging Face, GitHub Releases), not in this folder, each
pinned to a fixed revision with its SHA-256 and covered by an ADR:

| Manifest id | What | Where | Licence |
|---|---|---|---|
| `comic-detector-v4s` | Speech bubble and text detector (RT-DETR-v2 int8, 11.1 MB), M05 | Hugging Face `ogkalu/comic-text-and-bubble-detector`, revision `16e8a62`, `detector-v4-s_int8.onnx` | Apache-2.0 (ADR 0009) |
| `ppocr-v6s-manga` | Text line recognition for Japanese and Chinese (PP-OCRv6 small, 21.1 MB), M06 | Hugging Face `fumetodev/PP-OCRv6_small_rec_manga_ONNX`, revision `1ef01f7`, `ppocr-rec-v6-small-manga.onnx` | Apache-2.0 (ADR 0010) |
| `gemma-4-e2b` | On-device translation, recommended (Gemma 4 E2B, 2.5 GB), M08 | Hugging Face `litert-community/gemma-4-E2B-it-litert-lm`, revision `c6a1202`, `gemma-4-E2B-it.litertlm` | Apache-2.0 (ADR 0012) |
| `gemma-4-e4b` | On-device translation, better and slower (Gemma 4 E4B, 3.5 GB), M08 | Hugging Face `litert-community/gemma-4-E4B-it-litert-lm`, revision `b36a480`, `gemma-4-E4B-it.litertlm` | Apache-2.0 (ADR 0012) |

`scripts/fetch-test-models.sh` downloads the same files for tests (CI caches them in `.models/`, git-ignored).

`ModelManifestFileTest` fails if this file, the generator and the manifest's size/SHA-256 ever disagree. To change
the self-test model, bump its version, regenerate it with the generator, and update the manifest.

**Custom model list (testing):** a file `Android/data/<app id>/files/models/manifest.json` on the phone, in the same
format, replaces entries with the same id and adds new ones. It is checked the same way (HTTPS only, real SHA-256);
if it is invalid the app ignores it and says so on the Storage screen.
