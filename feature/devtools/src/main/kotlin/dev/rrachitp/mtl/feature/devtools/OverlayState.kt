package dev.rrachitp.mtl.feature.devtools

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.detect.DetectOutcome
import dev.rrachitp.mtl.ml.detect.PageDetection
import dev.rrachitp.mtl.ml.detect.TextKind
import dev.rrachitp.mtl.ml.inpaint.FillMethod
import dev.rrachitp.mtl.ml.inpaint.InpaintOutcome
import dev.rrachitp.mtl.ml.inpaint.WithoutModel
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

/** Text removal on the overlay (M09); starts when the user asks for it, after the text was read. */
sealed interface OverlayCleaning {
    data object Idle : OverlayCleaning

    data class Running(
        val done: Int,
        val total: Int,
    ) : OverlayCleaning

    data class Failed(
        val message: String,
    ) : OverlayCleaning

    data class Done(
        /** The page without its text, as large as [OverlayUiState.image]. */
        val image: ImageBitmap,
        val plain: Int,
        val pattern: Int,
        val model: Int,
        /** Texts too large to work on. */
        val skipped: Int,
        val totalMs: Long,
        /** "lama-manga on CPU", or null if no model was needed. */
        val ranOn: String?,
        /** Why the model could not help although the setting asks for it. */
        val withoutModel: WithoutModel? = null,
    ) : OverlayCleaning {
        companion object {
            fun from(
                done: InpaintOutcome.Done,
                image: ImageBitmap,
            ) = Done(
                image,
                done.page.stats.count(FillMethod.FLAT),
                done.page.stats.count(FillMethod.PATTERN),
                done.page.stats.count(FillMethod.MODEL),
                done.page.stats.count(FillMethod.SKIPPED),
                done.page.stats.totalMs,
                done.modelId?.let { "$it on ${done.accelerator?.name}" },
                done.withoutModel,
            )
        }
    }
}

/** Translating and setting the English on the overlay (M10); starts when the user asks for it, after the text was read. */
sealed interface OverlayLettering {
    data object Idle : OverlayLettering

    data class Running(
        /** The translation is there; the page is being made. */
        val translated: Boolean,
    ) : OverlayLettering

    data class Failed(
        val message: String,
    ) : OverlayLettering

    data class Done(
        /** The finished page, as large as [OverlayUiState.image]. */
        val image: ImageBitmap,
        val texts: Int,
        val small: Int,
        val overflowing: Int,
        /** Which engine translated. */
        val translator: String,
        val translateMs: Long,
        val finishMs: Long,
    ) : OverlayLettering
}

@Immutable
data class OverlayUiState(
    val sample: SamplePage? = null,
    val pickedName: String? = null,
    val image: ImageBitmap? = null,
    val status: OverlayStatus = OverlayStatus.Idle,
    val shown: Set<OverlayKind> = OverlayKind.entries.toSet(),
    val reading: OverlayReading = OverlayReading.Idle,
    val cleaning: OverlayCleaning = OverlayCleaning.Idle,
    /** Show the page without its text (once [cleaning] is done). */
    val showCleaned: Boolean = false,
    val lettering: OverlayLettering = OverlayLettering.Idle,
    /** Show the finished page (once [lettering] is done). It goes before [showCleaned]. */
    val showLettered: Boolean = false,
) {
    val letteredImage: ImageBitmap? get() = (lettering as? OverlayLettering.Done)?.image?.takeIf { showLettered }

    val cleanedImage: ImageBitmap? get() = (cleaning as? OverlayCleaning.Done)?.image?.takeIf { showCleaned }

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

    data object RemoveText : OverlayEvent

    data class ShowCleaned(
        val cleaned: Boolean,
    ) : OverlayEvent

    data object SetEnglish : OverlayEvent

    data class ShowLettered(
        val lettered: Boolean,
    ) : OverlayEvent

    data class Toggle(
        val kind: OverlayKind,
    ) : OverlayEvent
}
