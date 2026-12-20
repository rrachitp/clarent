package dev.rrachitp.mtl.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.util.Properties

/**
 * Fails if the public app name (brand.properties `appName`) is written anywhere in source code.
 * The name must only come from brand.properties so the app can be renamed in one place.
 */
@CacheableTask
abstract class BrandGuardTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val brandFile: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun run() {
        val props = Properties().apply { brandFile.get().asFile.inputStream().use { load(it) } }
        val name = props.getProperty("appName")?.trim().orEmpty()
        if (name.length < 3) throw GradleException("brand.properties: appName is missing or too short")
        val pattern = Regex("\\b" + Regex.escape(name) + "\\b", RegexOption.IGNORE_CASE)
        val hits = mutableListOf<String>()
        sources.files.filter { it.isFile }.sortedBy { it.path }.forEach { file ->
            file.useLines { lines ->
                lines.forEachIndexed { index, line ->
                    if (pattern.containsMatchIn(line)) hits += "${file.path}:${index + 1}: ${line.trim()}"
                }
            }
        }
        val report = reportFile.get().asFile
        report.parentFile.mkdirs()
        report.writeText(if (hits.isEmpty()) "OK: no hard-coded app name\n" else hits.joinToString("\n", postfix = "\n"))
        if (hits.isNotEmpty()) {
            throw GradleException(
                "The app name '$name' is hard-coded in ${hits.size} place(s). Use the brand values " +
                    "(R.string.app_name / BuildConfig.APP_NAME) instead:\n" + hits.joinToString("\n"),
            )
        }
    }
}
