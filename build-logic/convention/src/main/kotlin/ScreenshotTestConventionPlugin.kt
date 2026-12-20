import com.android.build.api.dsl.CommonExtension
import dev.rrachitp.mtl.buildlogic.libs
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.withType

/**
 * Robolectric + Roborazzi screenshot tests (ADR 0006). Every unit-test run renders the screens and writes PNGs to
 * `build/outputs/roborazzi/` (CI uploads them as the `screenshots` artifact). The tests also fail on clipped text,
 * so they guard layouts even though images are not yet compared against committed references.
 */
class ScreenshotTestConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            extensions.getByType(CommonExtension::class.java).testOptions.unitTests.isIncludeAndroidResources = true
            fun test(alias: String) = dependencies.add("testImplementation", libs.findLibrary(alias).get())
            test("robolectric")
            test("roborazzi")
            test("roborazzi-compose")
            test("compose-ui-test-junit4")
            test("androidx-test-ext-junit")
            dependencies.add("testImplementation", dependencies.project(mapOf("path" to ":core:testing")))
            dependencies.add("debugImplementation", libs.findLibrary("compose-ui-test-manifest").get())
            tasks.withType<Test>().configureEach {
                // Record (write) images on every run; no comparison against references yet (ADR 0006).
                systemProperty("roborazzi.test.record", "true")
                systemProperty("robolectric.graphicsMode", "NATIVE")
                maxHeapSize = "2g"
            }
        }
    }
}
