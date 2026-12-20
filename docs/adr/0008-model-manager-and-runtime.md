# ADR 0008: Model manager and ML runtime (ONNX Runtime 1.32, XNNPACK → CPU, WorkManager downloads)

Date: 2026-12-21 · Status: accepted · Milestone: M04

## Context
From M05 on, every pipeline stage loads a model (detection, OCR, inpainting, later an LLM). The models are too big
for the APK, come from different publishers, and run in native memory that the JVM garbage collector never sees.
M04 builds the shared pieces: a model list, safe downloads, a runtime that loads and unloads sessions, and a memory
budget. No real vision model is chosen yet (M05/M06 ADRs); a self-test model stands in.

## Decisions
1. **ONNX Runtime for Android 1.32.0** (`com.microsoft.onnxruntime:onnxruntime-android`, MIT), as planned in ADR 0001.
   Only `arm64-v8a` (phones) and `x86_64` (CI emulators) are packaged (`abiFilters`); the AAR's 4 ABIs are ~145 MB.
2. **Execution providers: XNNPACK, then CPU. NNAPI is not used.** Android deprecated NNAPI in Android 15 (the S25
   runs Android 17), and the working agreement forbids deprecated APIs. XNNPACK ships in the standard package and
   falls back to CPU per operator; if creating an XNNPACK session fails at all, the runtime tries the CPU provider
   and records why. Settings > Storage has a switch for "CPU only". Qualcomm's QNN provider (NPU) needs a separate,
   larger AAR and is evaluated in M05 with a real model.
3. **ONNX Runtime telemetry is removed.** The 1.32 AAR declares a `TelemetryInitializer` content provider that runs
   at every app start: it loads the 35 MB native library and creates an HTTP telemetry client. That breaks "no
   tracking" (DESIGN.md §2) and costs start-up time and memory. The app manifest removes the provider
   (`tools:node="remove"`) and `OrtInferenceEngine` also calls `setTelemetry(false)` when the environment starts.
   The checker verifies the provider is absent on the phone (`M04.device.no-ort-telemetry`). Re-check this whenever
   ONNX Runtime is updated.
4. **One owner per session.** `ModelRuntime.open()` returns a `ModelSession` (AutoCloseable) to exactly one caller;
   `close()` is idempotent and waits for a running inference; a registry (`openSessions`) lists what is open, so tests
   and the checker can prove that 20 loads were matched by 20 unloads. The engine sits behind `InferenceEngine`, so
   ownership and fallback logic are unit-tested on the JVM; the real engine is tested on emulators and the phone.
5. **Memory budget** (`MemoryPolicy`, pure): total RAM must reach the model's `minRamMb` (10% slack), no model may need
   more than half the RAM, under pressure (low-memory flag or a recent `TRIM_MEMORY_BACKGROUND`) only models up to
   64 MB load, and the model plus 25% headroom (≥ 64 MB) must fit above Android's kill threshold. Refusals are typed
   and shown in words. Only the trim levels Android 14+ still delivers (UI_HIDDEN, BACKGROUND) are used.
6. **Model list** (`ml/runtime/src/main/assets/models/manifest.json`, schema 1): id, purpose, version, format, URL,
   size, SHA-256, licence, min RAM, memory need. `{repoRaw}` keeps the repo name out of source (brand guard). An
   override file in the app's external files folder (`models/manifest.json`) replaces or adds entries after the same
   validation (HTTPS only, real SHA-256, unique ids); an invalid override is ignored and the Storage screen says why.
7. **Downloads: WorkManager 2.12 + OkHttp 5.5.1.** One unique work per model; Wi-Fi only = `UNMETERED` constraint
   (default on); exponential backoff for network/5xx/429 up to 6 runs. Resume with `Range` + `If-Range` (ETag) into
   `no_backup/models/.partial/`; partial bytes are only reused when URL, size and SHA-256 still match. After the
   last byte the whole file is hashed; a mismatch deletes it and downloads once more from scratch, then fails
   (ROADMAP AC). Install = one atomic rename of the verified file, then one atomic rename of `installed.json`;
   leftovers of a crash are removed by `ModelStore.recover()`. Free space (+64 MB) is checked first.
   No foreground service yet: the self-test model is 256 KB and WorkManager's 10-minute window plus resume covers
   large files; a foreground download notification comes with the multi-GB LLMs (M08/M11).
8. **WorkManager starts on demand** with `HiltWorkerFactory` (`androidx.hilt:hilt-work` 1.4.0); its start-up
   initializer is removed so nothing opens its database at app start (StrictMode, cold start).
9. **Self-test model** (`models/selftest/selftest-matmul-v1.onnx`, 256 KB, MIT): one 256×256 MatMul written byte by
   byte by `core/fixtures` `OnnxModels` (no Python or onnx library in the build). Checked with the official onnx
   checker (`full_check`) and onnxruntime when it was written; `ModelManifestTest` keeps file, generator and manifest
   in step. "Check" on the Storage screen loads it and compares the output with the known answer.

## Consequences
- The APK grows by ~35 MB (arm64 ONNX Runtime). Acceptable for an app that downloads hundreds of MB of models.
- Real models (M05+) only need a manifest entry plus an ADR for their licence; download, verification, storage,
  loading and memory checks are done.
- If XNNPACK misbehaves on a phone, users can switch to CPU only without an update.
