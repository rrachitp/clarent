package dev.rrachitp.mtl.ml.runtime

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.ml.runtime.download.DownloadFailure
import dev.rrachitp.mtl.ml.runtime.download.DownloadResult
import dev.rrachitp.mtl.ml.runtime.download.QuickRetries
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** M07.fix.download-stall: hiccups are retried within seconds; failures that waiting can't fix are not. */
class QuickRetriesTest {
    private val waits = ArrayList<Long>()

    private suspend fun run(vararg results: DownloadFailure): Pair<DownloadResult, Int> {
        var calls = 0
        val r = QuickRetries.run(pause = { waits += it }) { DownloadResult.Failed(results[calls++]) }
        return r to calls
    }

    @Test
    fun aDroppedConnectionIsTriedThreeTimesInSeconds() = runTest {
        val f = DownloadFailure.Network("reset")
        assertThat(run(f, f, DownloadFailure.Offline)).isEqualTo(DownloadResult.Failed(DownloadFailure.Offline) to 3)
        assertThat(waits.sum()).isLessThan(10_000)
    }

    @Test
    fun otherFailuresEndAtOnce() = runTest {
        assertThat(run(DownloadFailure.NoSpace(2, 1)).second).isEqualTo(1)
        assertThat(waits).isEmpty()
    }
}
