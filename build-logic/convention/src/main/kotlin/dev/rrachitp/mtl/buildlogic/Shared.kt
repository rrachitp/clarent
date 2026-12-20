package dev.rrachitp.mtl.buildlogic

import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType
import java.util.Properties

/** Shared build numbers. Change them here, not in module build files. */
object BuildConfigValues {
    const val COMPILE_SDK = 37

    /** Compose 1.13 needs compileSdk 37.1+. */
    const val COMPILE_SDK_MINOR = 2
    const val TARGET_SDK = 37
    const val MIN_SDK = 31
    const val JAVA_VERSION = 21
}

val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

/** Reads brand.properties at the repo root (single source of the public app name). */
fun Project.brand(): Properties = Properties().apply {
    rootProject.file("brand.properties").inputStream().use { load(it) }
}
