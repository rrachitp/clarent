import dev.rrachitp.mtl.buildlogic.libs
import org.gradle.api.Plugin
import org.gradle.api.Project

class HiltConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.google.devtools.ksp")
            pluginManager.apply("com.google.dagger.hilt.android")
            dependencies.add("implementation", libs.findLibrary("hilt-android").get())
            dependencies.add("ksp", libs.findLibrary("hilt-compiler").get())
            dependencies.add("ksp", libs.findLibrary("kotlin-metadata-jvm").get())
            dependencies.add("annotationProcessor", libs.findLibrary("kotlin-metadata-jvm").get())
        }
    }
}
