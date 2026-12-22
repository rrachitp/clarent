package dev.rrachitp.mtl.feature.devtools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.rrachitp.mtl.core.data.PipelineSettingsRepository
import dev.rrachitp.mtl.core.data.TranslationSettingsRepository
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.core.storage.export.PageSink
import dev.rrachitp.mtl.core.storage.image.ImageRejectedException
import dev.rrachitp.mtl.ml.detect.BitmapPageSource
import dev.rrachitp.mtl.ml.detect.DetectOutcome
import dev.rrachitp.mtl.ml.detect.DetectionService
import dev.rrachitp.mtl.ml.detect.PageDetection
import dev.rrachitp.mtl.ml.inpaint.CleanPage
import dev.rrachitp.mtl.ml.inpaint.InpaintOutcome
import dev.rrachitp.mtl.ml.inpaint.InpaintService
import dev.rrachitp.mtl.ml.ocr.OcrOutcome
import dev.rrachitp.mtl.ml.ocr.OcrService
import dev.rrachitp.mtl.ml.ocr.PageText
import dev.rrachitp.mtl.ml.typeset.LetteringStatus
import dev.rrachitp.mtl.pipeline.FinishOutcome
import dev.rrachitp.mtl.pipeline.PageFinisher
import dev.rrachitp.mtl.pipeline.PageScript
import dev.rrachitp.mtl.translate.ChainResult
import dev.rrachitp.mtl.translate.ChapterTranslator
import dev.rrachitp.mtl.translate.ProviderChain
import dev.rrachitp.mtl.translate.TranslationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject

/**
 * The detection overlay (ROADMAP M05 "debug overlay viewer"): copies the chosen page into the app's cache (never
 * touching the original), shows a display-sized copy, and runs [DetectionService] on the full-size file.
 */
@HiltViewModel
class DetectionOverlayViewModel
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val detection: DetectionService,
    private val ocr: OcrService,
    private val inpaint: InpaintService,
    private val pipeline: PipelineSettingsRepository,
    private val translation: TranslationSettingsRepository,
    private val chain: ProviderChain,
    private val finisher: PageFinisher,
) : ViewModel() {
    private val _state = MutableStateFlow(OverlayUiState())
    val state: StateFlow<OverlayUiState> = _state.asStateFlow()
    private var job: Job? = null

    /** The last detection, which "Read text" works on. */
    private var detected: PageDetection? = null

    /** The last text read, which "Remove the text" works on. */
    private var read: PageText? = null

    fun onEvent(event: OverlayEvent) {
        when (event) {
            is OverlayEvent.OpenSample -> load(sample = event.sample, picked = null) { context.assets.open(event.sample.asset) }

            is OverlayEvent.OpenPicked -> {
                val uri = Uri.parse(event.uri)
                load(sample = null, picked = uri.lastPathSegment ?: "image") {
                    context.contentResolver.openInputStream(uri) ?: throw IOException("cannot open $uri")
                }
            }

            OverlayEvent.RunAgain -> if (_state.value.hasPage) startDetection()

            OverlayEvent.ReadText -> {
                val d = detected
                if (d != null && _state.value.reading !is OverlayReading.Running) {
                    job?.cancel()
                    job = viewModelScope.launch { readText(d) }
                }
            }

            OverlayEvent.RemoveText -> {
                val text = read
                val image = _state.value.image
                if (text != null && image != null && _state.value.cleaning !is OverlayCleaning.Running) {
                    job?.cancel()
                    job = viewModelScope.launch { removeText(text, image) }
                }
            }

            is OverlayEvent.ShowCleaned -> _state.update { it.copy(showCleaned = event.cleaned, showLettered = false) }

            OverlayEvent.SetEnglish -> {
                val text = read
                val d = detected
                val image = _state.value.image
                if (text != null && d != null && image != null && _state.value.lettering !is OverlayLettering.Running) {
                    job?.cancel()
                    job = viewModelScope.launch { setEnglish(text, d, image) }
                }
            }

            is OverlayEvent.ShowLettered -> _state.update { it.copy(showLettered = event.lettered) }

            is OverlayEvent.Toggle -> _state.update { s -> s.copy(shown = if (event.kind in s.shown) s.shown - event.kind else s.shown + event.kind) }
        }
    }

    private fun pageFile() = File(context.cacheDir, "devtools/overlay-page")

    private fun load(
        sample: SamplePage?,
        picked: String?,
        open: () -> InputStream,
    ) {
        job?.cancel()
        detected = null
        read = null
        _state.update { it.copy(sample = sample, pickedName = picked, image = null, status = OverlayStatus.Loading, reading = OverlayReading.Idle, cleaning = OverlayCleaning.Idle, showCleaned = false, lettering = OverlayLettering.Idle, showLettered = false) }
        job =
            viewModelScope.launch {
                val image =
                    try {
                        withContext(Dispatchers.IO) {
                            copyCapped(open, pageFile())
                            displayCopy(pageFile())
                        }
                    } catch (e: IOException) {
                        Log.w(TAG, "overlay page unreadable", e)
                        _state.update { it.copy(status = OverlayStatus.Failed(context.getString(R.string.overlay_error_read))) }
                        return@launch
                    }
                if (image == null) {
                    _state.update { it.copy(status = OverlayStatus.Failed(context.getString(R.string.overlay_error_image))) }
                    return@launch
                }
                _state.update { it.copy(image = image) }
                detect()
            }
    }

    private fun startDetection() {
        job?.cancel()
        job = viewModelScope.launch { detect() }
    }

    private suspend fun detect() {
        detected = null
        read = null
        _state.update { it.copy(status = OverlayStatus.Running(0, 1), reading = OverlayReading.Idle, cleaning = OverlayCleaning.Idle, showCleaned = false, lettering = OverlayLettering.Idle, showLettered = false) }
        val status =
            try {
                withContext(Dispatchers.IO) { BitmapPageSource.open(pageFile()) }.use { page ->
                    when (val r = detection.detect(page) { p -> _state.update { it.copy(status = OverlayStatus.Running(p.done, p.total)) } }) {
                        is DetectOutcome.Done -> {
                            detected = r.detection
                            OverlayStatus.Done(OverlayResult.from(r))
                        }

                        DetectOutcome.ModelMissing -> OverlayStatus.NoModel(detection.model()?.name)

                        is DetectOutcome.Refused -> OverlayStatus.Failed(context.getString(R.string.overlay_error_memory, r.reason))

                        is DetectOutcome.Failed -> OverlayStatus.Failed(r.errors.joinToString("\n"))
                    }
                }
            } catch (e: ImageRejectedException) {
                Log.w(TAG, "overlay page rejected: ${e.message}")
                OverlayStatus.Failed(context.getString(R.string.overlay_error_image))
            } catch (e: IOException) {
                Log.w(TAG, "overlay page unreadable", e)
                OverlayStatus.Failed(context.getString(R.string.overlay_error_read))
            }
        _state.update { it.copy(status = status) }
    }

    /** M06: reads the detected text (its own model, loaded only for this) and puts it in reading order. */
    private suspend fun readText(d: PageDetection) {
        _state.update { it.copy(reading = OverlayReading.Running(0, d.texts.size)) }
        val reading =
            try {
                withContext(Dispatchers.IO) { BitmapPageSource.open(pageFile()) }.use { page ->
                    when (val r = ocr.read(page, d) { done, total -> _state.update { it.copy(reading = OverlayReading.Running(done, total)) } }) {
                        is OcrOutcome.Done -> {
                            read = r.page
                            OverlayReading.Done.from(r)
                        }

                        OcrOutcome.ModelMissing -> OverlayReading.NoModel(ocr.model()?.name)

                        is OcrOutcome.Refused -> OverlayReading.Failed(context.getString(R.string.overlay_error_memory, r.reason))

                        is OcrOutcome.Failed -> OverlayReading.Failed(r.errors.joinToString("\n"))
                    }
                }
            } catch (e: IOException) {
                Log.w(TAG, "overlay page unreadable", e)
                OverlayReading.Failed(context.getString(R.string.overlay_error_read))
            }
        _state.update { it.copy(reading = reading) }
    }

    /** M09: removes the text that was read, with the quality from Settings > Pipeline. */
    private suspend fun removeText(
        text: PageText,
        image: ImageBitmap,
    ) {
        _state.update { it.copy(cleaning = OverlayCleaning.Running(0, text.blocks.size), showCleaned = false) }
        val result =
            try {
                withContext(Dispatchers.IO) { BitmapPageSource.open(pageFile()) }.use { page ->
                    when (val r = inpaint.clean(page, text.blocks, pipeline.textRemoval.first()) { done, total -> _state.update { it.copy(cleaning = OverlayCleaning.Running(done, total)) } }) {
                        is InpaintOutcome.Done -> OverlayCleaning.Done.from(r, withContext(Dispatchers.Default) { withoutText(image, r.page) })
                        is InpaintOutcome.Refused -> OverlayCleaning.Failed(context.getString(R.string.overlay_error_memory, r.reason))
                    }
                }
            } catch (e: IOException) {
                Log.w(TAG, "overlay page unreadable", e)
                OverlayCleaning.Failed(context.getString(R.string.overlay_error_read))
            }
        _state.update { it.copy(cleaning = result, showCleaned = result is OverlayCleaning.Done, showLettered = false) }
    }

    /** M10: the rest of the way, exactly as a chapter's page will go: translate, remove, set, write, and read the picture back. */
    private suspend fun setEnglish(
        text: PageText,
        d: PageDetection,
        image: ImageBitmap,
    ) {
        _state.update { it.copy(lettering = OverlayLettering.Running(translated = false), showLettered = false) }
        val parts = File(context.cacheDir, "devtools/finished")
        val result =
            try {
                val style = pipeline.lettering.first()
                val script = PageScript.of("page", text, d.bubbles, style.soundEffects)
                val t0 = System.nanoTime()
                var answer: ChainResult? = null
                if (script.bubbles.isNotEmpty()) {
                    val texts = HashMap<Int, String>()
                    ChapterTranslator(chain).translate(listOf(script), TranslationContext(language = text.language, honorifics = translation.honorifics.first())) { batch ->
                        // A long strip takes several requests; one that fails leaves its texts in the original.
                        if (answer?.success == null) answer = batch.result
                        batch.result.success?.translation?.texts?.forEach { (ref, english) -> texts[ref.bubbleId] = english }
                    }
                    val translateMs = (System.nanoTime() - t0) / 1_000_000
                    if (texts.isEmpty()) {
                        OverlayLettering.Failed(context.getString(R.string.overlay_lettering_no_translation, answer?.attempts?.lastOrNull()?.failure?.reason?.name ?: "-"))
                    } else {
                        _state.update { it.copy(lettering = OverlayLettering.Running(translated = true)) }
                        finish(text, d, texts, image, parts, answer?.providerId ?: "-", translateMs)
                    }
                } else {
                    OverlayLettering.Failed(context.getString(R.string.overlay_lettering_nothing))
                }
            } catch (e: IOException) {
                Log.w(TAG, "overlay page unreadable", e)
                OverlayLettering.Failed(context.getString(R.string.overlay_error_read))
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { parts.deleteRecursively() }
            }
        _state.update { it.copy(lettering = result, showLettered = result is OverlayLettering.Done) }
    }

    private suspend fun finish(
        text: PageText,
        d: PageDetection,
        texts: Map<Int, String>,
        image: ImageBitmap,
        parts: File,
        translator: String,
        translateMs: Long,
    ): OverlayLettering {
        val files = ArrayList<File>()
        val sink =
            PageSink { extension, write ->
                withContext(Dispatchers.IO) {
                    parts.mkdirs()
                    File(parts, "${files.size}.$extension").also { f -> f.outputStream().buffered().use(write) }.also { files += it }
                }
            }
        val t0 = System.nanoTime()
        return when (val r = finisher.finish(pageFile(), d.bubbles, text, texts, sink)) {
            is FinishOutcome.Refused -> OverlayLettering.Failed(context.getString(R.string.overlay_error_memory, r.reason))

            is FinishOutcome.Done -> {
                val ms = (System.nanoTime() - t0) / 1_000_000
                val items = r.page.lettering
                val shown = withContext(Dispatchers.IO) { joined(files, image.width, image.height) }
                OverlayLettering.Done(shown, items.items.size, items.count(LetteringStatus.SMALL), items.count(LetteringStatus.OVERFLOWS), translator, translateMs, ms)
            }
        }
    }

    companion object {
        /** The written parts of a page below each other, at the size of the display copy. */
        internal fun joined(
            files: List<File>,
            width: Int,
            height: Int,
        ): ImageBitmap {
            val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            var top = 0f
            for (f in files) {
                val part = displayCopy(f)?.asAndroidBitmap() ?: throw IOException("the finished page can't be read back")
                val h = part.height * width / part.width.toFloat()
                canvas.drawBitmap(part, null, RectF(0f, top, width.toFloat(), top + h), paint)
                part.recycle()
                top += h
            }
            return out.asImageBitmap()
        }

        /** The display copy with the repainted parts laid over it, scaled as it is. */
        fun withoutText(
            image: ImageBitmap,
            page: CleanPage,
        ): ImageBitmap {
            val out = image.asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
            val canvas = Canvas(out)
            val sx = out.width.toFloat() / page.width
            val sy = out.height.toFloat() / page.height
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            for (p in page.patches) {
                val r = p.rect
                val part = Bitmap.createBitmap(p.argb, r.width, r.height, Bitmap.Config.ARGB_8888)
                canvas.drawBitmap(part, null, RectF(r.x * sx, r.y * sy, r.right * sx, r.bottom * sy), paint)
                part.recycle()
            }
            return out.asImageBitmap()
        }

        private const val TAG = "Overlay"
        private const val MAX_FILE_BYTES = 64L * 1024 * 1024
        private const val MAX_DISPLAY_WIDTH = 1440
        private const val MAX_DISPLAY_BYTES = 32L * 1024 * 1024

        /** Copies at most 64 MB (a page larger than that is refused, not truncated). */
        internal fun copyCapped(
            open: () -> InputStream,
            to: File,
        ) {
            to.parentFile?.mkdirs()
            val tmp = File(to.parentFile, to.name + ".tmp")
            open().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_FILE_BYTES) throw IOException("page larger than ${MAX_FILE_BYTES / (1024 * 1024)} MB")
                        out.write(buf, 0, n)
                    }
                }
            }
            if (!tmp.renameTo(to)) {
                to.delete()
                if (!tmp.renameTo(to)) throw IOException("could not move the page into the cache")
            }
        }

        /** A subsampled copy for the screen (at most 1440 px wide and 32 MB), or null if it is not an image. */
        internal fun displayCopy(file: File): ImageBitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var s = 1
            while (bounds.outWidth / s > MAX_DISPLAY_WIDTH || 4L * (bounds.outWidth / s) * (bounds.outHeight / s) > MAX_DISPLAY_BYTES) s *= 2
            val bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
            return bitmap.asImageBitmap()
        }
    }
}
