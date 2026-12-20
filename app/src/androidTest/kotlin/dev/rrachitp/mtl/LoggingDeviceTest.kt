package dev.rrachitp.mtl

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.rrachitp.mtl.core.logging.Log
import dev.rrachitp.mtl.logging.AppLogging
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@EntryPoint
@InstallIn(SingletonComponent::class)
interface TestEntryPoint {
    fun appLogging(): AppLogging
}

/** M01.logging.*: logs reach disk on the device, secrets never do, crash files are written redacted. */
@RunWith(AndroidJUnit4::class)
class LoggingDeviceTest {
    private val logging: AppLogging =
        EntryPointAccessors
            .fromApplication(ApplicationProvider.getApplicationContext(), TestEntryPoint::class.java)
            .appLogging()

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
