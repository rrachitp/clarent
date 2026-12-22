package dev.rrachitp.mtl.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** M11.rules: when the queue works, and what auto-translate takes. */
class QueueRulesTest {
    private val route = TranslationRoute.AUTOMATIC

    private fun block(
        device: DeviceState,
        settings: BackgroundSettings = BackgroundSettings(),
        route: TranslationRoute = this.route,
        wasHot: Boolean = false,
    ) = QueueRules.block(device, settings, route, wasHot)

    @Test
    fun aHotPhoneStopsAndCoolsDownBeforeItGoesOn() {
        assertThat(block(DeviceState(thermal = 2))).isNull()
        assertThat(block(DeviceState(thermal = 3))).isEqualTo(QueueBlock.HOT)
        assertThat(block(DeviceState(thermal = 2), wasHot = true)).isEqualTo(QueueBlock.HOT)
        assertThat(block(DeviceState(thermal = 1), wasHot = true)).isNull()
        // Also on the charger.
        assertThat(block(DeviceState(thermal = 4, charging = true))).isEqualTo(QueueBlock.HOT)
    }

    @Test
    fun aLowBatteryStopsUnlessItCharges() {
        assertThat(block(DeviceState(batteryPercent = 15))).isEqualTo(QueueBlock.BATTERY_LOW)
        assertThat(block(DeviceState(batteryPercent = 16))).isNull()
        assertThat(block(DeviceState(batteryPercent = 3, charging = true))).isNull()
    }

    @Test
    fun chargingOnlyAndWifiOnly() {
        assertThat(block(DeviceState(), BackgroundSettings(chargingOnly = true))).isEqualTo(QueueBlock.NOT_CHARGING)
        assertThat(block(DeviceState(charging = true), BackgroundSettings(chargingOnly = true))).isNull()
        val wifi = BackgroundSettings(wifiOnly = true)
        assertThat(block(DeviceState(unmetered = false), wifi)).isEqualTo(QueueBlock.NOT_ON_WIFI)
        assertThat(block(DeviceState(unmetered = false), wifi, TranslationRoute.DEVICE_ONLY)).isNull()
        assertThat(block(DeviceState(unmetered = false))).isNull()
    }

    @Test
    fun autoTranslateTakesOnlyWhatIsNew() {
        val global = BackgroundSettings(autoTranslate = true, autoSince = 100)
        assertThat(AutoTranslateRules.since(global, AutoTranslateChoice.DEFAULT, 0)).isEqualTo(100)
        assertThat(AutoTranslateRules.since(global, AutoTranslateChoice.OFF, 0)).isNull()
        assertThat(AutoTranslateRules.since(BackgroundSettings(), AutoTranslateChoice.ON, 50)).isEqualTo(50)
        assertThat(AutoTranslateRules.since(BackgroundSettings(autoSince = 100), AutoTranslateChoice.DEFAULT, 0)).isNull()
        assertThat(AutoTranslateRules.isNew(100, lastModified = 150, firstSeen = 160)).isTrue()
        // The folder was picked again, or the library copied: old chapters stay as they are.
        assertThat(AutoTranslateRules.isNew(100, lastModified = 20, firstSeen = 160)).isFalse()
        assertThat(AutoTranslateRules.isNew(100, lastModified = 150, firstSeen = 0)).isFalse()
    }

    @Test
    fun progressCountsAllThreePasses() {
        val job = QueueJob(1, 1, 1, "S", "C", JobState.RUNNING, pagesTotal = 10)
        assertThat(job.progress).isNull()
        assertThat(job.copy(stage = JobStage.READ, pagesDone = 3).progress).isWithin(1e-4f).of(0.1f)
        assertThat(job.copy(stage = JobStage.FINISH, pagesDone = 5).progress).isWithin(1e-4f).of(25 / 30f)
        assertThat(job.copy(stage = JobStage.SAVE).progress).isEqualTo(1f)
    }
}
