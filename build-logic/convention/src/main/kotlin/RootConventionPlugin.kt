import dev.rrachitp.mtl.buildlogic.BrandGuardTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.register

/** Root-project checks: brand-name guard. */
class RootConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            tasks.register<BrandGuardTask>("brandGuard") {
                group = "verification"
                description = "Fails if the public app name is hard-coded outside brand.properties."
                brandFile.set(layout.projectDirectory.file("brand.properties"))
                sources.from(
                    fileTree(layout.projectDirectory) {
                        include("app/src/**", "core/**/src/**", "feature/**/src/**", "ml/**/src/**")
                        include("translate/**/src/**", "pipeline/src/**", "build-logic/**/src/**")
                        exclude("**/build/**")
                    },
                )
                reportFile.set(layout.buildDirectory.file("reports/brandGuard.txt"))
            }
        }
    }
}
