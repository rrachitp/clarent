import com.android.build.api.dsl.CommonExtension
import dev.rrachitp.mtl.buildlogic.libs
import org.gradle.api.Plugin
import org.gradle.api.Project

class ComposeConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
            extensions.getByType(CommonExtension::class.java).buildFeatures.compose = true
            val bom = libs.findLibrary("compose-bom").get()
            dependencies.add("implementation", dependencies.platform(bom))
            dependencies.add("androidTestImplementation", dependencies.platform(bom))
            dependencies.add("testImplementation", dependencies.platform(bom))
            dependencies.add("implementation", libs.findLibrary("compose-ui-tooling-preview").get())
            dependencies.add("debugImplementation", libs.findLibrary("compose-ui-tooling").get())
        }
    }
}
