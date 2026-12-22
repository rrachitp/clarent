package dev.rrachitp.mtl.feature.devtools

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import dev.rrachitp.mtl.core.model.ReadingDirection
import dev.rrachitp.mtl.core.model.TextLanguage
import dev.rrachitp.mtl.ml.detect.Box
import dev.rrachitp.mtl.ml.inpaint.WithoutModel

/** Fixed overlay states for screenshot and Robolectric tests (no model, no files). */
object OverlaySamples {
    /** A plain drawn "page" (white, panel lines, two ellipse bubbles), 540 x 764. */
    fun page(): ImageBitmap {
        val img = ImageBitmap(540, 764)
        val canvas = Canvas(img)
        canvas.drawRect(Rect(0f, 0f, 540f, 764f), Paint().apply { color = Color.White })
        val ink = Paint().apply {
            color = Color.Black
            style = PaintingStyle.Stroke
            strokeWidth = 3f
        }
        canvas.drawRect(Rect(20f, 20f, 520f, 370f), ink)
        canvas.drawRect(Rect(20f, 390f, 520f, 744f), ink)
        canvas.drawOval(Rect(60f, 60f, 230f, 300f), ink)
        canvas.drawOval(Rect(300f, 440f, 480f, 680f), ink)
        canvas.drawLine(Offset(250f, 200f), Offset(480f, 330f), ink)
        return img
    }

    val result =
        OverlayResult(
            width = 540,
            height = 764,
            boxes =
            listOf(
                OverlayBox(Box(55f, 55f, 235f, 305f), OverlayKind.BUBBLE, "B1"),
                OverlayBox(Box(295f, 435f, 485f, 685f), OverlayKind.BUBBLE, "B2"),
                OverlayBox(Box(100f, 100f, 190f, 260f), OverlayKind.DIALOGUE, "D1"),
                OverlayBox(Box(345f, 480f, 435f, 640f), OverlayKind.DIALOGUE, "D2"),
                OverlayBox(Box(320f, 60f, 470f, 140f), OverlayKind.FREE, "F1"),
            ),
            tiles = 1,
            totalMs = 312,
            ranOn = "comic-detector-v4s on XNNPACK",
        )

    fun done() = OverlayUiState(sample = SamplePage.MANGA, image = page(), status = OverlayStatus.Done(result))

    /** M06: the same page with its text read. */
    fun read() = done().copy(
        reading =
        OverlayReading.Done(
            listOf(
                OverlayText(1, Box(320f, 60f, 470f, 140f), "ドドド", 91),
                OverlayText(2, Box(100f, 100f, 190f, 260f), "昨日の約束、忘れてないよね？", 99),
                OverlayText(3, Box(345f, 480f, 435f, 640f), "まさか君が来るとは思わなかった", 97),
            ),
            TextLanguage.JAPANESE,
            ReadingDirection.RIGHT_TO_LEFT,
            totalMs = 180,
            ranOn = "ppocr-v6s-manga on XNNPACK",
        ),
    )

    fun readingNoModel() = done().copy(reading = OverlayReading.NoModel("Text recognition (Japanese and Chinese)"))

    fun readingRunning() = done().copy(reading = OverlayReading.Running(2, 3))

    /** M09: the same page with its text removed. */
    fun cleaned() = read().copy(cleaning = OverlayCleaning.Done(page(), plain = 2, pattern = 0, model = 1, skipped = 0, totalMs = 2140, ranOn = "lama-manga on CPU"), showCleaned = true)

    fun cleaningStates() = listOf(
        OverlayCleaning.Idle,
        OverlayCleaning.Running(3, 9),
        OverlayCleaning.Done(page(), plain = 7, pattern = 2, model = 0, skipped = 1, totalMs = 160, ranOn = null, withoutModel = WithoutModel.NotInstalled),
        OverlayCleaning.Done(page(), plain = 7, pattern = 2, model = 0, skipped = 0, totalMs = 150, ranOn = null, withoutModel = WithoutModel.NoMemory("1062 MB needed")),
        OverlayCleaning.Failed("Not enough free memory right now: this page needs 180 MB free, 90 MB is"),
    )

    /** M10: the page with English in its bubbles. */
    fun lettered() = cleaned().copy(lettering = OverlayLettering.Done(page(), texts = 3, small = 0, overflowing = 0, translator = "gemini", translateMs = 2310, finishMs = 640), showLettered = true)

    fun letteringStates() = listOf(
        OverlayLettering.Idle,
        OverlayLettering.Running(translated = false),
        OverlayLettering.Running(translated = true),
        OverlayLettering.Done(page(), texts = 9, small = 2, overflowing = 1, translator = "on-device", translateMs = 8450, finishMs = 710),
        OverlayLettering.Failed("No engine could translate this page (NO_KEY). Check Settings > Translation."),
    )

    fun noModel() = OverlayUiState(sample = SamplePage.MANGA, image = page(), status = OverlayStatus.NoModel("Text and bubble detector"))

    fun running() = OverlayUiState(sample = SamplePage.STRIP, image = page(), status = OverlayStatus.Running(3, 8))

    fun failed() = OverlayUiState(pickedName = "page_0001.webp", status = OverlayStatus.Failed("This file is not an image the app can open, or it is too large."))
}
