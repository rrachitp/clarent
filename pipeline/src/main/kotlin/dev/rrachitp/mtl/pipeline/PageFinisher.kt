package dev.rrachitp.mtl.pipeline

import dev.rrachitp.mtl.core.data.LetteringFonts
import dev.rrachitp.mtl.core.data.PipelineSettingsRepository
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.model.LetteringSettings
import dev.rrachitp.mtl.core.model.SoundEffectMode
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.ml.detect.BitmapPageSource
import dev.rrachitp.mtl.ml.detect.Bubble
import dev.rrachitp.mtl.ml.inpaint.InpaintOutcome
import dev.rrachitp.mtl.ml.inpaint.InpaintService
import dev.rrachitp.mtl.ml.ocr.PageText
import dev.rrachitp.mtl.ml.ocr.TextBlock
import dev.rrachitp.mtl.ml.runtime.memory.MemoryBudget
import dev.rrachitp.mtl.ml.typeset.ComposePlan
import dev.rrachitp.mtl.ml.typeset.ComposeResult
import dev.rrachitp.mtl.ml.typeset.LetteringRenderer
import dev.rrachitp.mtl.ml.typeset.PageComposer
import dev.rrachitp.mtl.ml.typeset.PageLetterer
import dev.rrachitp.mtl.ml.typeset.PageLettering
import dev.rrachitp.mtl.ml.typeset.PaintMeasurer
import dev.rrachitp.mtl.ml.typeset.SoundEffects
import dev.rrachitp.mtl.ml.typeset.TextRole
import dev.rrachitp.mtl.translate.BubbleKind
import dev.rrachitp.mtl.translate.LengthHints
import dev.rrachitp.mtl.translate.SourceBubble
import dev.rrachitp.mtl.translate.SourcePage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** What goes to the translator, and what stays on the page. */
object PageScript {
    /** False for sound effects the user wants to keep as they are. */
    fun isTranslated(
        block: TextBlock,
        mode: SoundEffectMode,
    ): Boolean = mode != SoundEffectMode.KEEP || SoundEffects.roleOf(block) != TextRole.SOUND_EFFECT

    /** False for sound effects that stay in the artwork, with or without a note beside them. */
    fun isRemoved(
        block: TextBlock,
        mode: SoundEffectMode,
    ): Boolean = mode == SoundEffectMode.TRANSLATE || SoundEffects.roleOf(block) != TextRole.SOUND_EFFECT

    /** The texts of a page for the translator, each with the length its place allows. Bubble ids are [TextBlock.order]. */
    fun of(
        id: String,
        page: PageText,
        bubbles: List<Bubble>,
        mode: SoundEffectMode,
    ): SourcePage {
        val boxes = bubbles.associateBy { it.id }
        return SourcePage(
            id,
            page.blocks.filter { isTranslated(it, mode) }.map { b ->
                val room = b.bubbleId?.let { boxes[it]?.box } ?: b.box
                SourceBubble(b.order, b.text, if (SoundEffects.roleOf(b) == TextRole.DIALOGUE) BubbleKind.SPEECH else BubbleKind.FREE, LengthHints.maxChars(room.width, room.height, page.width))
            },
        )
    }
}

data class FinishedPage(
    val lettering: PageLettering,
    val composed: ComposeResult,
    val removal: InpaintOutcome.Done?,
    /** Text removal, setting the text, drawing and encoding. */
    val removeMs: Long,
    val letterMs: Long,
    val composeMs: Long,
)

sealed interface FinishOutcome {
    data class Done(
        val page: FinishedPage,
    ) : FinishOutcome

    /** Not enough memory for this page now. Nothing was written. */
    data class Refused(
        val reason: String,
    ) : FinishOutcome
}

/**
 * From a page and its translation to the finished picture (ROADMAP M10): remove the original text, set the English, write the
 * result. A text without a translation keeps its original.
 */
@Singleton
class PageFinisher
@Inject
constructor(
    private val inpaint: InpaintService,
    private val settings: PipelineSettingsRepository,
    private val fonts: LetteringFonts,
    private val budget: MemoryBudget,
) {
    /** [translations] by [TextBlock.order]. */
    suspend fun finish(
        file: File,
        bubbles: List<Bubble>,
        page: PageText,
        translations: Map<Int, String>,
        sink: PageSink,
        lettering: LetteringSettings? = null,
        removal: TextRemovalQuality? = null,
    ): FinishOutcome = withContext(Dispatchers.Default) {
        val style = lettering ?: settings.lettering.first()
        val texts = translations.filterValues { it.isNotBlank() }
        val need = pictureBytes(page.width, page.height) + RESERVE
        val free = budget.snapshot().usableBytes
        if (texts.isNotEmpty() && free < need) return@withContext FinishOutcome.Refused("the finished page needs ${need / MB} MB free, ${free / MB} MB is")

        val dialogue = fonts.typeface(style.font)
        val effects = fonts.soundEffects()
        var removed: InpaintOutcome.Done? = null
        val t0 = System.nanoTime()
        var t1 = t0
        val placed =
            if (texts.isEmpty()) {
                PageLettering(emptyList())
            } else {
                BitmapPageSource.open(file).use { source ->
                    val gone = page.blocks.filter { it.order in texts && PageScript.isRemoved(it, style.soundEffects) }
                    when (val r = inpaint.clean(source, gone, removal ?: settings.textRemoval.first(), staying = page.blocks - gone.toSet())) {
                        is InpaintOutcome.Refused -> return@withContext FinishOutcome.Refused(r.reason)
                        is InpaintOutcome.Done -> removed = r
                    }
                    t1 = System.nanoTime()
                    PageLetterer(PaintMeasurer(dialogue, style.capitals), PaintMeasurer(effects, style.capitals), style).letter(source, bubbles, page.blocks, texts, removed?.page)
                }
            }
        val t2 = System.nanoTime()
        val composed = PageComposer(LetteringRenderer(dialogue, effects)).compose(file, removed?.page, placed, sink)
        val t3 = System.nanoTime()
        val done = FinishedPage(placed, composed, removed, (t1 - t0) / NS, (t2 - t1) / NS, (t3 - t2) / NS)
        // Never the text itself.
        Log.d(TAG) { "page ${page.width}x${page.height}: ${placed.items.size} texts, remove ${done.removeMs} ms, letter ${done.letterMs} ms, write ${done.composeMs} ms, ${composed.parts} part(s)" }
        FinishOutcome.Done(done)
    }

    private fun pictureBytes(
        width: Int,
        height: Int,
    ): Long {
        val plan = ComposePlan.of(width, height, PageLettering(emptyList()))
        val copies = if (plan.parts.size > 1) 2 else 1
        return width.toLong() / plan.sampleSize * (plan.parts.maxOf { it.last - it.first + 1 } / plan.sampleSize) * 4 * copies
    }

    private companion object {
        const val TAG = "Finish"
        const val NS = 1_000_000L
        const val MB = 1024L * 1024
        const val RESERVE = 32 * MB
    }
}
