package dev.rrachitp.mtl.feature.devtools

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.DetectOutcome
import dev.rrachitp.mtl.ml.detect.PageDetection
import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.ocr.OcrOutcome

/** Bundled pages (drawn by tools/fixtures/detect_pages.py, the same as the M05 fixture set). */
enum class SamplePage(
    val asset: String,
) {
    MANGA("devtools/ja-01.png"),
    MANHUA("devtools/zh-hans-01.png"),
    STRIP("devtools/strip-01.png"),
}

enum class OverlayKind { BUBBLE, DIALOGUE, FREE }

@Immutable
data class OverlayBox(
    val box: Box,
    val kind: OverlayKind,
    /** Short label drawn on the page ("B3", "D3", "F1"), so boxes are told apart by text, not colour alone. */
    val label: String,
)

@Immutable
data class OverlayResult(
    val width: Int,
    val height: Int,
    val boxes: List<OverlayBox>,
    val tiles: Int,
    val totalMs: Long,
    /** Model id and where it ran, e.g. "comic-detector-v4s on XNNPACK". */
    val ranOn: String,
) {
    fun count(kind: OverlayKind) = boxes.count { it.kind == kind }

    companion object {
        fun from(done: DetectOutcome.Done): OverlayResult = from(done.detection, "${done.modelId} on ${done.accelerator.name}")

        fun from(
            d: PageDetection,
            ranOn: String,
        ): OverlayResult {
            var free = 0
            val texts =
                d.texts.map { t ->
                    if (t.kind == TextKind.DIALOGUE) {
                        // Dialogue carries its bubble's number (D3 sits in B3); "D?" when no bubble outline was found.
                        OverlayBox(t.box, OverlayKind.DIALOGUE, t.bubbleId?.let { "D${it + 1}" } ?: "D?")
                    } else {
                        OverlayBox(t.box, OverlayKind.FREE, "F${++free}")
                    }
                }
            val bubbles = d.bubbles.map { OverlayBox(it.box, OverlayKind.BUBBLE, "B${it.id + 1}") }
            return OverlayResult(d.width, d.height, bubbles + texts, d.stats.tiles, d.stats.totalMs, ranOn)
        }
    }
}

sealed interface OverlayStatus {
    data object Idle : OverlayStatus

    data object Loading : OverlayStatus

    data class Running(
        val done: Int,
        val total: Int,
    ) : OverlayStatus

    /** [modelName] is the manifest's name for the detector, or null if the manifest has none. */
    data class NoModel(
        val modelName: String?,
    ) : OverlayStatus

    data class Done(
        val result: OverlayResult,
    ) : OverlayStatus

    data class Failed(
        val message: String,
    ) : OverlayStatus
}

/** One block of read text, in reading order (M06). */
@Immutable
data class OverlayText(
    /** 1, 2, 3 … as drawn on the page. */
    val number: Int,
    val box: Box,
    val text: String,
    /** 0..100. */
    val confidence: Int,
)

/** The text recognition part of the overlay (M06); starts when the user asks for it. */
sealed interface OverlayReading {
    data object Idle : OverlayReading

    data class Running(
        val done: Int,
        val total: Int,
    ) : OverlayReading

    data class NoModel(
        val modelName: String?,
    ) : OverlayReading

    data class Failed(
        val message: String,
    ) : OverlayReading

    data class Done(
        val texts: List<OverlayText>,
        val language: TextLanguage,
        val direction: ReadingDirection,
        val totalMs: Long,
        val ranOn: String,
    ) : OverlayReading {
        companion object {
            fun from(done: OcrOutcome.Done) = Done(
                done.page.blocks.map { OverlayText(it.order + 1, it.box, it.text, (it.confidence * 100).toInt()) },
                done.page.language,
                done.page.direction,
                done.page.stats.totalMs,
                "${done.modelId} on ${done.accelerator.name}",
            )
        }
    }
}

@Immutable
data class OverlayUiState(
    val sample: SamplePage? = null,
    val pickedName: String? = null,
    val image: ImageBitmap? = null,
    val status: OverlayStatus = OverlayStatus.Idle,
    val shown: Set<OverlayKind> = OverlayKind.entries.toSet(),
    val reading: OverlayReading = OverlayReading.Idle,
) {
    val hasPage: Boolean get() = sample != null || pickedName != null
}

sealed interface OverlayEvent {
    data class OpenSample(
        val sample: SamplePage,
    ) : OverlayEvent

    data class OpenPicked(
        val uri: String,
    ) : OverlayEvent

    data object RunAgain : OverlayEvent

    data object ReadText : OverlayEvent

    data class Toggle(
        val kind: OverlayKind,
    ) : OverlayEvent
}
