import dev.rrachitp.mtl.buildlogic.libs
import org.gradle.api.Plugin
import org.gradle.api.Project

/**
 * A feature module: Android library + Compose + Hilt, wired to the design system and navigation keys.
 * Features never depend on each other (DESIGN.md §3); they talk through navigation keys.
 */
class AndroidFeatureConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("mtl.android.library")
            pluginManager.apply("mtl.compose")
            pluginManager.apply("mtl.hilt")
            pluginManager.apply("mtl.screenshot")
            fun impl(alias: String) = dependencies.add("implementation", libs.findLibrary(alias).get())
            dependencies.add("implementation", dependencies.project(mapOf("path" to ":core:designsystem")))
            dependencies.add("implementation", dependencies.project(mapOf("path" to ":core:model")))
            dependencies.add("implementation", dependencies.project(mapOf("path" to ":core:navigation")))
            impl("compose-material3")
            impl("androidx-lifecycle-runtime-compose")
            impl("androidx-lifecycle-viewmodel-compose")
            impl("androidx-hilt-lifecycle-viewmodel-compose")
            impl("navigation3-runtime")
            impl("kotlinx-coroutines-android")
        }
    }
}
