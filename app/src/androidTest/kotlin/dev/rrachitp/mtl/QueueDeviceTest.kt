package dev.rrachitp.mtl

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.DeviceTestSupport.keepScreenOn
import dev.rrachitp.mtl.DeviceTestSupport.saveScreenshot
import dev.rrachitp.mtl.QueueFixture.openQueue
import dev.rrachitp.mtl.QueueFixture.translateOnScreen
import dev.rrachitp.mtl.core.model.JobOrigin
import dev.rrachitp.mtl.core.model.JobStage
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.core.model.TextRemovalQuality
import dev.rrachitp.mtl.core.model.TranslationRoute
import dev.rrachitp.mtl.pipeline.queue.NewDownloadsWorker
import dev.rrachitp.mtl.ui.AppEntryPoint
import dev.rrachitp.mtl.ui.MainActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * M11 on the phone: a chapter from a long press in the Library to the finished archive, worked off by the real foreground service.
 * The library is a fixture folder in the app's own storage; the user's own library is kept aside ([UserState]).
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class QueueDeviceTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val entry get() = EntryPointAccessors.fromApplication(inst.targetContext.applicationContext, AppEntryPoint::class.java)

    @get:Rule(order = 0)
    val folder = DeviceTestSupport.FolderSettingsRule(onboardingDone = true) { QueueFixture.create().toURI().toString() }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Before
    fun setUp() {
        compose.keepScreenOn()
        listOf("comic-detector-v4s", "ppocr-v6s-manga").forEach { ModelProvision.ensure(it) }
    }

    @After
    fun tearDown() {
        runBlocking { entry.queue().cancelAll() }
        compose.waitUntil(30_000) { !entry.queueRunner().isRunning }
        QueueFixture.root.deleteRecursively()
    }

    private fun f(v: Double) = "%.1f".format(Locale.ROOT, v)

    @Suppress("DEPRECATION") // Still answers for the app's own services.
    private fun inForeground() = (inst.targetContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getRunningServices(20).any { it.service.className.endsWith("TranslationService") && it.foreground }

    private fun waitUntilDone(
        timeoutMs: Long,
        each: () -> Unit = {},
    ) {
        var shown = ""
        compose.waitUntil(timeoutMs) {
            each()
            val j = QueueFixture.job()
            val now = "${j?.stage} ${j?.pagesDone} of ${j?.pagesTotal}"
            if (now != shown) ModelProvision.progress(now)
            shown = now
            Thread.sleep(50)
            j?.state == JobState.DONE || j?.state == JobState.FAILED
        }
        val j = QueueFixture.job()!!
        assertWithMessage("${j.problem} ${j.detail}").that(j.state).isEqualTo(JobState.DONE)
    }

    /** M11.device.service: started from the screen, finished by the service in the foreground, and the service goes away. */
    @Test
    fun aTheServiceFinishesAChapter() {
        val chapter = QueueFixture.chapter()
        QueueFixture.seedTranslation(chapter)
        compose.translateOnScreen(chapter)
        var foreground = false
        waitUntilDone(180_000) { if (!foreground) foreground = inForeground() }
        assertWithMessage("the service was in the foreground").that(foreground).isTrue()
        assertWithMessage("pages that kept their original").that(QueueFixture.job()!!.pagesKept).isEqualTo(0)
        assertThat(QueueFixture.translated.list()!!.toList()).containsAtLeast("Chapter 1.cbz", "ComicInfo.xml", "cover.jpg")
        assertThat(entry.jobFolder().of(chapter.id).exists()).isFalse()
        compose.waitUntil(15_000) { !inForeground() && !entry.queueRunner().isRunning }
        assertThat(entry.modelRuntime().openSessions.value).isEmpty()
        DeviceTestSupport.saveCheckerJson("M11-service.json", """{"pages":${QueueFixture.PAGES},"finishMs":${QueueFixture.logLine(QueueFixture.DONE)?.groupValues?.get(3) ?: -1}}""")
    }

    /** M11.device.auto: WorkManager builds the worker, it scans and finds what is new. */
    @Test
    fun bNewDownloadsGoIntoTheQueue() {
        val settings = entry.backgroundSettings()
        val saved = runBlocking { settings.settings.first() }
        val route = runBlocking { entry.translationSettings().route.first() }
        QueueFixture.chapter()
        try {
            runBlocking {
                // The job starts at once; it must not use the user's Gemini key.
                entry.translationSettings().setRoute(TranslationRoute.DEVICE_ONLY)
                settings.setAutoTranslate(false)
                settings.setAutoTranslate(true)
            }
            Thread.sleep(1_100)
            QueueFixture.writeChapter(2, 2)
            val request = OneTimeWorkRequestBuilder<NewDownloadsWorker>().build()
            val work = WorkManager.getInstance(inst.targetContext)
            work.enqueue(request)
            compose.waitUntil(60_000) { work.getWorkInfoById(request.id).get()?.state == WorkInfo.State.SUCCEEDED }
            val jobs = runBlocking { entry.queue().jobs.first() }
            assertThat(jobs.map { it.chapterTitle to it.origin }).containsExactly("Chapter 2" to JobOrigin.AUTO)
        } finally {
            runBlocking {
                entry.queue().cancelAll()
                settings.setAutoTranslate(saved.autoTranslate)
                entry.translationSettings().setRoute(route)
            }
        }
    }

    /** M11.device.chapter-20, the acceptance test: nothing is prepared, everything runs on the phone. */
    @Test
    fun cTwentyPagesFromStartToEnd() {
        assumeTrue("no on-device translation model", runBlocking { entry.onDeviceModel().inUse() } != null)
        val translation = entry.translationSettings()
        val route = runBlocking { translation.route.first() }
        val removal = runBlocking { entry.pipelineSettings().textRemoval.first() }
        val peak = AtomicLong()
        val sampling = AtomicBoolean(true)
        val chapter = QueueFixture.chapter()
        val start = Debug.getPss() / 1024.0
        val sampler =
            thread(name = "pss") {
                while (sampling.get()) {
                    peak.accumulateAndGet(Debug.getPss(), ::maxOf)
                    Thread.sleep(250)
                }
            }
        try {
            // Costs nothing and sends nothing.
            runBlocking {
                translation.setRoute(TranslationRoute.DEVICE_ONLY)
                entry.pipelineSettings().setTextRemoval(TextRemovalQuality.FAST)
            }
            val t0 = System.nanoTime()
            compose.translateOnScreen(chapter)
            compose.openQueue()
            var pictured = false
            waitUntilDone(1_200_000) {
                if (!pictured && QueueFixture.job()?.stage == JobStage.TRANSLATE) {
                    pictured = true
                    compose.saveScreenshot("M11-queue-running")
                }
            }
            val ms = (System.nanoTime() - t0) / 1_000_000
            sampling.set(false)
            sampler.join(2_000)
            compose.saveScreenshot("M11-queue-done")
            val times = QueueFixture.logLine(QueueFixture.DONE)!!.groupValues.drop(1).map { it.toLong() }
            val texts = runBlocking { entry.database().jobs().pageWork(chapter.id).sumOf { Regex("\"\\d+\":").findAll(it.texts.orEmpty()).count() } }
            DeviceTestSupport.saveCheckerJson(
                "M11-chapter.json",
                """{"pages":${QueueFixture.PAGES},"texts":$texts,"kept":${times[4]},"ms":$ms,"readMs":${times[0]},"translateMs":${times[1]},"finishMs":${times[2]},"saveMs":${times[3]},""" +
                    """"startMb":${f(start)},"peakMb":${f(peak.get() / 1024.0)},"thermal":${entry.deviceConditions().now().thermal}}""",
            )
            // The pages for the evidence zip: the first real chapter this app has made by itself.
            val out = File(inst.targetContext.getExternalFilesDir(null), "checker").apply { mkdirs() }
            java.util.zip.ZipFile(File(QueueFixture.translated, "Chapter 1.cbz")).use { z ->
                z.entries().toList().filter { it.name.endsWith(".jpg") }.sortedBy { it.name }.take(4).forEachIndexed { i, e -> z.getInputStream(e).use { input -> File(out, "M11-page-${i + 1}.jpg").outputStream().use { input.copyTo(it) } } }
            }
            assertWithMessage("texts translated").that(texts).isAtLeast(QueueFixture.PAGES * 5)
            assertWithMessage("pages without a complete translation").that(times[4]).isAtMost(QueueFixture.PAGES / 10L)
        } finally {
            sampling.set(false)
            runBlocking {
                translation.setRoute(route)
                entry.pipelineSettings().setTextRemoval(removal)
            }
        }
    }

    /** M11.fix.queue-test-back: the way from the series to the queue that the 20-page chapter takes; the emulators have no model for that one. */
    @Test
    fun dTheQueueOpensAfterTranslateIsPressed() = opensTheQueue(withoutButton = false)

    /** The same on a phone where the app may not show notifications yet. */
    @Test
    fun eTheQueueOpensWithoutThePermissionForNotifications() = opensTheQueue(withoutButton = true)

    private fun opensTheQueue(withoutButton: Boolean) {
        val translation = entry.translationSettings()
        val route = runBlocking { translation.route.first() }
        val chapter = QueueFixture.chapter()
        QueueFixture.seedTranslation(chapter)
        try {
            // It must not use the user's Gemini key.
            runBlocking { translation.setRoute(TranslationRoute.DEVICE_ONLY) }
            compose.translateOnScreen(chapter, withoutButton)
            compose.openQueue()
        } finally {
            runBlocking { translation.setRoute(route) }
        }
    }

    companion object {
        @JvmStatic
        @AfterClass
        fun removeTestModels() = ModelProvision.removeInstalledByTest()
    }
}
