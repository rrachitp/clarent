package dev.rrachitp.mtl

import android.os.Process
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dagger.hilt.android.EntryPointAccessors
import dev.rrachitp.mtl.QueueFixture.translateOnScreen
import dev.rrachitp.mtl.core.model.JobStage
import dev.rrachitp.mtl.core.model.JobState
import dev.rrachitp.mtl.ui.AppEntryPoint
import dev.rrachitp.mtl.ui.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * M11.device.kill, the acceptance test: the app is killed in the middle of a chapter and goes on with the next page when it is opened
 * again. Only the phone checker runs this (`-e mtlKill true`), one step at a time: the first step ends its own process, which would
 * end a whole CI run with it. ChapterJobTest does the same at every page on the JVM.
 */
@RunWith(AndroidJUnit4::class)
class QueueKillDeviceTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val entry get() = EntryPointAccessors.fromApplication(inst.targetContext.applicationContext, AppEntryPoint::class.java)
    private val note get() = File(inst.targetContext.filesDir, "checker-kill.txt")

    @get:Rule
    val compose = createEmptyComposeRule()

    private fun onlyInTheChecker() = assumeTrue("only the phone checker kills the app", InstrumentationRegistry.getArguments().getString("mtlKill") == "true")

    @Test
    fun aTheAppIsKilledInTheMiddle() {
        onlyInTheChecker()
        UserState.restore()
        // Kept in files, so the next step can put it back.
        UserState.save()
        QueueFixture.create()
        runBlocking { entry.librarySettings().updateFolder { it.copy(onboardingDone = true, treeUri = QueueFixture.uri) } }
        listOf("comic-detector-v4s", "ppocr-v6s-manga").forEach { ModelProvision.ensure(it) }
        ActivityScenario.launch(MainActivity::class.java)
        val chapter = QueueFixture.chapter()
        QueueFixture.seedTranslation(chapter)
        compose.translateOnScreen(chapter)
        compose.waitUntil(120_000) { QueueFixture.job()?.let { it.stage == JobStage.FINISH && it.pagesDone >= KILL_AFTER } == true }
        note.writeText("${QueueFixture.job()!!.pagesDone}")
        // No clean-up, no last words: as when Android needs the memory.
        Process.killProcess(Process.myPid())
        Thread.sleep(10_000)
    }

    @Test
    fun bItGoesOnWithTheNextPage() {
        onlyInTheChecker()
        try {
            val finished = note.readText().toInt()
            val before = QueueFixture.job()!!
            assertWithMessage("nothing half finished in Mihon's folder").that(QueueFixture.translated.list().orEmpty().filter { it.endsWith(".cbz") }).isEmpty()
            val reason = entry.exitReasons().last()
            val t0 = System.nanoTime()
            ActivityScenario.launch(MainActivity::class.java)
            compose.waitUntil(180_000) {
                Thread.sleep(50)
                QueueFixture.job()?.state.let { it == JobState.DONE || it == JobState.FAILED }
            }
            val ms = (System.nanoTime() - t0) / 1_000_000
            val after = QueueFixture.job()!!
            assertWithMessage("${after.problem} ${after.detail}").that(after.state).isEqualTo(JobState.DONE)
            val (pages, read, translated, ready) = QueueFixture.logLine(QueueFixture.STARTED)!!.destructured
            DeviceTestSupport.saveCheckerJson("M11-kill.json", """{"pages":$pages,"finishedBefore":$finished,"stateBefore":"${before.state}","readAgain":${pages.toInt() - read.toInt()},"finishedKept":$ready,"ms":$ms,"reason":"${reason.replace('"', '\'')}"}""")
            assertThat(translated).isEqualTo(pages)
            assertWithMessage("pages that did not have to be made again").that(ready.toInt()).isAtLeast(finished)
            assertThat(QueueFixture.translated.list()!!.toList()).contains("Chapter 1.cbz")
        } finally {
            putBack()
        }
    }

    /** The checker always runs this, whatever became of the other steps. */
    @Test
    fun cTheUsersLibraryIsBack() {
        onlyInTheChecker()
        putBack()
        assertThat(File(inst.targetContext.filesDir, "checker-user").exists()).isFalse()
        ModelProvision.removeInstalledByTest()
    }

    private fun putBack() {
        runBlocking { if (QueueFixture.job() != null) entry.queue().cancelAll() }
        UserState.restore()
        QueueFixture.root.deleteRecursively()
        note.delete()
    }

    private companion object {
        const val KILL_AFTER = 5
    }
}
