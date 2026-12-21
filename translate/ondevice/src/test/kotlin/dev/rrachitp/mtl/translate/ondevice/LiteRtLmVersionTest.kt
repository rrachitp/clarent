package dev.rrachitp.mtl.translate.ondevice

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/** Backends that failed are remembered per library version, so the constant has to follow the version catalog. */
class LiteRtLmVersionTest {
    @Test
    fun theVersionIsTheOneInTheCatalog() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val v = Regex("litertlm = \"([^\"]+)\"").find(File(root, "gradle/libs.versions.toml").readText())!!.groupValues[1]
        assertThat(LiteRtLmEngine.VERSION).isEqualTo(v)
    }

    /** M08.privacy: an error text could quote the request; nothing of it may reach a log or the screen. */
    @Test
    fun errorsNeverQuoteThePage() {
        assertThat(LiteRtLmEngine.reason(RuntimeException("Failed to parse input: {\"text\":\"secret line\"}"))).isEqualTo("Failed to parse input:")
        assertThat(LiteRtLmEngine.reason(RuntimeException("INTERNAL: 遅いよ、ハルト君"))).isEqualTo("INTERNAL:")
        assertThat(LiteRtLmEngine.reason(RuntimeException("NOT_FOUND: /data/user/0/app/no_backup/models/x/model.litertlm missing\nat x"))).isEqualTo("NOT_FOUND: model.litertlm missing")
        assertThat(LiteRtLmEngine.reason(RuntimeException("遅い"))).isEqualTo("RuntimeException")
    }
}
