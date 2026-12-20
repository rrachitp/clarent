package dev.rrachitp.mtl

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.Properties

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = android.app.Application::class)
class BrandTest {
    private fun brand(): Properties {
        // Unit tests run with the module directory as working directory.
        val file = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "brand.properties") }.first { it.exists() }
        return Properties().apply { file.inputStream().use { load(it) } }
    }

    @Test
    fun appNameResourceAndBuildConfigComeFromBrandFile() {
        val brand = brand()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertThat(context.getString(R.string.app_name)).isEqualTo(brand.getProperty("appName"))
        assertThat(BuildConfig.APP_NAME).isEqualTo(brand.getProperty("appName"))
        assertThat(BuildConfig.APPLICATION_ID).isEqualTo(brand.getProperty("applicationId"))
        assertThat(BuildConfig.LOG_FILE_PREFIX).isEqualTo(brand.getProperty("logFilePrefix"))
    }
}
