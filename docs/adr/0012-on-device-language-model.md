# ADR 0012: On-device translation with LiteRT-LM and Gemma 4

Date: 2026-12-21 · Status: accepted · Milestone: M08

## Context
M08 adds translation without a connection. Checked on 2026-12-21: LiteRT-LM 0.21.0 is the newest release on Google Maven, and
`litert-community` on Hugging Face has the converted models. The candidates were run through the app's own prompt, answer checks
and scores on an evaluation set of our own (`core/fixtures/.../translate/eval.json`: 8 pages, 41 lines, Japanese, simplified and
traditional Chinese, two references each).

Measured on the development machine, **not on the phone** (2 x86 cores, CPU backend, LiteRT-LM 0.21.0, thinking off, answers bound
to the JSON schema, always the most likely word). "Meaning" is the share of lines whose key words arrived.

| Model | File | chrF | Meaning | Failed pages | Peak memory | Tokens/s |
|---|---|---|---|---|---|---|
| Qwen3.5 0.8B (mixed 4/8 bit) | 0.49 GB | 22.8 | 30% | 4 of 8 | 2.0 GB | 25 |
| Qwen3.5 2B (int8) | 2.1 GB | 60.4 | 86% | 0 | 3.8 GB | 8.6 |
| **Gemma 4 E2B** | 2.5 GB | **67.9** | 97%, 100% after the correction below | 0 | 1.9 GB | 16 |
| Qwen3.5 4B (mixed 4 bit) | 2.7 GB | 70.5 | 100% | 0 | 4.6 GB | 6.8 |
| **Gemma 4 E4B** | 3.5 GB | **73.5** | 100% | 0 | 3.5 GB | 7.4 |

One word list was corrected after the first runs ("my place" is a right translation of 我家), which moved E2B from 97% to 100%.
The set is small and written by us: it tells these models apart, it does not say how good they are on real manga (M15).

## Decisions
1. **Gemma 4 E2B is the recommended model, E4B the better and slower choice.** E2B needs the least memory of all usable
   candidates. Both are Apache-2.0, not gated, and pinned to a revision with SHA-256.
2. **Not offered:** Qwen3.5 0.8B (gets stuck repeating itself), 2B (worse and heavier than E2B), 4B (heavier than E4B and worse; the
   converter also warns that a second conversation on one engine continues from the first). A `RealModelTest` proves that Gemma's
   answers do not depend on earlier pages.
3. **GPU, then NPU, then CPU.** The model list says which backends a file supports. Both files list GPU and CPU. **No NPU file is
   offered:** they are compiled for one chip each, there is none of Gemma 4 for the Galaxy S25's chip in the repository, and
   they need the chip vendor's own libraries. The code path is there and tested with a fake.
4. **A backend is only trusted after its first answer.** Some drivers load a model and fail at the first word, and some crash the
   whole app, which no code can catch. A note is written before a backend is used and removed after its first answer or an orderly
   close; if it is still there at the next start, that backend is left out until LiteRT-LM is updated or the user taps Test.
5. **Loaded for a job, closed after it** (`ProviderChain.release`, called by `ChapterTranslator` also after a cancellation). The
   memory budget is asked before every load.
6. **Smaller requests than for Gemini:** at most 12 bubbles, with the lines before them; a part that fails twice is halved. 8192
   tokens of context, which cost about 100 MB more than 4096 on the PC.
7. **Prepared data is cached** (0.8 GB for E2B, 2.1 GB for E4B on the CPU). Without the cache the same data would sit in the app's own memory.
   One model's folder at a time, emptied above 3 GB because some models grow it at every load (LiteRT-LM #4178), shown and cleared in
   Settings > Storage.
8. **Big downloads run as a foreground service** (`dataSync`) with a notification: Android stops ordinary work after ten minutes.
9. **Routing** is one setting with four choices; the default sends pages to Gemini while online and short tasks to the phone.

## Consequences
- LiteRT-LM's classes are Java 25 bytecode. The Android build converts them; the JVM test with the real model needs Java 25, so it
  runs in a CI job of its own (2.5 GB model, cached).
- The library adds about 23 MB of native code for arm64.
- Speed, memory and quality on the phone's GPU are measured by the checker (`M08.device.*`), not claimed here.
- LiteRT-LM is before 1.0 and changes quickly; it is behind the small `LlmEngine` interface, and updates are planned as stories.
