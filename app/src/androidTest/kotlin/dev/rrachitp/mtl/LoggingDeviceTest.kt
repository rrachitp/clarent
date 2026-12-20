package dev.rrachitp.mtl

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.logging.AppLogging
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** M01.logging.*: logs reach disk on the device, secrets never do, crash files are written redacted. */
@RunWith(AndroidJUnit4::class)
class LoggingDeviceTest {
    // The real MtlApplication already holds the injected AppLogging. A test-only Hilt @EntryPoint is not part of
    // the app's component (no HiltTestApplication here), so EntryPoints.get() threw ClassCastException in CI #1.
    private val logging: AppLogging =
        ApplicationProvider.getApplicationContext<MtlApplication>().appLogging

    private val fakeKey = "AIza" + "SyCHECKERfakekey0000000000000000000"

    @Test
    fun logFileIsWrittenAndRedacted() {
        assertThat(logging.installed).isTrue()
        val marker = "checker-marker-" + UUID.randomUUID()
        Log.i("Checker", "$marker key=$fakeKey $fakeKey")
        assertThat(logging.flush(5_000)).isTrue()
        val text = logging.fileSink.files().joinToString("\n") { it.readText() }
        assertThat(text).contains(marker)
        assertThat(text).contains("app started")
        assertThat(text).doesNotContain(fakeKey)
    }

    @Test
    fun crashReporterWritesRedactedFile() {
        val before = logging.crashReporter.pendingCrashes().toSet()
        val file = logging.crashReporter.record(Thread.currentThread(), IllegalStateException("checker crash $fakeKey"))
        try {
            assertThat(file.exists()).isTrue()
            val text = file.readText()
            assertThat(text).contains("IllegalStateException")
            assertThat(text).contains("version: ")
            assertThat(text).doesNotContain(fakeKey)
        } finally {
            // Remove only the file this test made, so real crash files stay for the checker.
            if (file !in before) file.delete()
        }
    }
}
