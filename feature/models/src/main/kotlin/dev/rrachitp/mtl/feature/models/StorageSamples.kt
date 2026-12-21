package dev.rrachitp.mtl.feature.models

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import dev.rrachitp.mtl.core.designsystem.theme.MtlTheme
import dev.rrachitp.mtl.ml.runtime.CheckResult
import dev.rrachitp.mtl.ml.runtime.ModelEntry
import dev.rrachitp.mtl.ml.runtime.download.DownloadFailure
import dev.rrachitp.mtl.ml.runtime.download.DownloadState
import dev.rrachitp.mtl.ml.runtime.manifest.ModelPurpose
import dev.rrachitp.mtl.ml.runtime.manifest.ModelSpec
import dev.rrachitp.mtl.ml.runtime.memory.LoadRefusal
import dev.rrachitp.mtl.ml.runtime.session.Accelerator
import dev.rrachitp.mtl.ml.runtime.store.InstalledModel
import java.io.File

/** Sample Storage states for previews, Robolectric and screenshot tests (one model in every state). */
object StorageSamples {
    private fun spec(
        id: String,
        name: String,
        purpose: ModelPurpose,
        size: Long,
        licence: String = "Apache-2.0",
    ) = ModelSpec(id, name, purpose, "1", "onnx", "https://example.org/$id.onnx", size, "0".repeat(64), licence, null, 3000, (size shr 20).toInt() + 8, null)

    val selftest = spec("selftest-matmul", "Runtime self-test", ModelPurpose.SELFTEST, 262_275, "MIT")
    val detector = spec("sample-detector", "Speech bubble and text detector", ModelPurpose.DETECTION, 42_000_000)
    val ocr = spec("sample-ocr", "Text recognition for Japanese and Chinese", ModelPurpose.OCR, 16_500_000)
    val inpaint = spec("sample-inpaint", "Text removal", ModelPurpose.INPAINTING, 210_000_000)
    val llm = spec("sample-llm", "On-device translation model", ModelPurpose.TRANSLATION, 1_400_000_000)

    private fun installed(s: ModelSpec) = InstalledModel(s.id, s.version, s.sha256, s.sizeBytes, File("/x"), 0)

    val usage = StorageUsage(modelsBytes = 262_275, partialBytes = 18_874_368, coverCacheBytes = 3_145_728, logBytes = 524_288, freeBytes = 98_765_432_100, llmCacheBytes = 788_412_736)

    /** Every state at once: installed + checked, downloading, waiting for Wi-Fi, failed, not downloaded. */
    fun all(): StorageUiState = StorageUiState(
        loading = false,
        models =
        listOf(
            ModelEntry(selftest, installed(selftest), DownloadState.None),
            ModelEntry(detector, null, DownloadState.Running(18_874_368, detector.sizeBytes)),
            ModelEntry(ocr, null, DownloadState.Queued(wifiOnly = true, retry = 0)),
            ModelEntry(inpaint, null, DownloadState.Failed(DownloadFailure.Checksum(2))),
            ModelEntry(llm, null, DownloadState.None),
        ),
        usage = usage,
        checks = mapOf(selftest.id to CheckResult.Loaded(Accelerator.XNNPACK, 34, emptyList(), selftestOk = true)),
    )

    /** The check was refused by the memory budget, and the delete confirmation is open. */
    fun refusedAndDeleting(): StorageUiState = StorageUiState(
        loading = false,
        models = listOf(ModelEntry(selftest, installed(selftest), DownloadState.None), ModelEntry(llm, installed(llm), DownloadState.None)),
        usage = usage.copy(modelsBytes = llm.sizeBytes + selftest.sizeBytes, partialBytes = 0),
        checks = mapOf(llm.id to CheckResult.Refused(LoadRefusal.NotEnoughFree(neededMb = 1750, freeMb = 900))),
        confirmDelete = selftest.id,
    )
}

@Preview
@Composable
private fun StoragePreview() = MtlTheme { StorageScreen(StorageSamples.all(), onEvent = {}, onBack = {}) }
