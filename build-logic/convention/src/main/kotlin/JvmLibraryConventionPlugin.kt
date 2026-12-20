import dev.rrachitp.mtl.buildlogic.libs
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

class JvmLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("org.jetbrains.kotlin.jvm")
            extensions.configure<KotlinJvmProjectExtension> { jvmToolchain(21) }
            dependencies.add("testImplementation", libs.findLibrary("junit4").get())
            dependencies.add("testImplementation", libs.findLibrary("truth").get())
            dependencies.add("testImplementation", libs.findLibrary("kotlinx-coroutines-test").get())
        }
    }
}
