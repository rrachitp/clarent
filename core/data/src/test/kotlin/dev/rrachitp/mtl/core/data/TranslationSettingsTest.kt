package dev.rrachitp.mtl.core.data

import com.google.common.truth.Truth.assertThat
import dev.rrachitp.mtl.core.fixtures.MemoryPreferences
import dev.rrachitp.mtl.core.model.HonorificPolicy
import dev.rrachitp.mtl.core.model.TranslationRoute
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.LocalDate

/** M07.usage: token counts per day and in total; the honorifics choice. */
class TranslationSettingsTest {
    private var day = LocalDate.of(2026, 12, 21)
    private val repo = DataStoreTranslationSettings(MemoryPreferences()) { day }

    @Test
    fun countsAddUpAndTodayStartsAgainTheNextDay() = runTest {
        repo.record(TokenCount(1, 900, 200))
        repo.record(TokenCount(2, 100, 50))
        assertThat(repo.use.first()).isEqualTo(TokenUse(TokenCount(3, 1000, 250), TokenCount(3, 1000, 250)))
        day = day.plusDays(1)
        assertThat(repo.use.first().today).isEqualTo(TokenCount())
        repo.record(TokenCount(1, 10, 5))
        assertThat(repo.use.first()).isEqualTo(TokenUse(TokenCount(1, 10, 5), TokenCount(4, 1010, 255)))
        repo.reset()
        assertThat(repo.use.first()).isEqualTo(TokenUse())
    }

    @Test
    fun honorificsAreKeptByDefaultAndRemembered() = runTest {
        assertThat(repo.honorifics.first()).isEqualTo(HonorificPolicy.KEEP)
        repo.setHonorifics(HonorificPolicy.ADAPT)
        assertThat(repo.honorifics.first()).isEqualTo(HonorificPolicy.ADAPT)
    }

    /** M08.route. */
    @Test
    fun theRouteIsAutomaticByDefaultAndRemembered() = runTest {
        assertThat(repo.route.first()).isEqualTo(TranslationRoute.AUTOMATIC)
        repo.setRoute(TranslationRoute.DEVICE_ONLY)
        assertThat(repo.route.first()).isEqualTo(TranslationRoute.DEVICE_ONLY)
    }
}
