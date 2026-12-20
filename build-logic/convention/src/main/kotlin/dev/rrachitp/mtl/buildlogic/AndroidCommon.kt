package dev.rrachitp.mtl.buildlogic

import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

/** Settings shared by every Android module (app and libraries). */
fun Project.configureAndroidCommon(extension: CommonExtension) {
    extension.apply {
        compileSdk {
            version = release(BuildConfigValues.COMPILE_SDK) { minorApiLevel = BuildConfigValues.COMPILE_SDK_MINOR }
        }
        defaultConfig.minSdk = BuildConfigValues.MIN_SDK
        defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        compileOptions.sourceCompatibility = JavaVersion.VERSION_21
        compileOptions.targetCompatibility = JavaVersion.VERSION_21
        testOptions.unitTests.isIncludeAndroidResources = true
        testOptions.unitTests.isReturnDefaultValues = true
        lint.warningsAsErrors = false
        lint.abortOnError = true
        lint.checkDependencies = true
    }
    extensions.configure<KotlinAndroidProjectExtension> {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
            allWarningsAsErrors.set(false)
            freeCompilerArgs.add("-Xjsr305=strict")
        }
    }
    dependencies.add("testImplementation", libs.findLibrary("junit4").get())
    dependencies.add("testImplementation", libs.findLibrary("truth").get())
    dependencies.add("testImplementation", libs.findLibrary("kotlinx-coroutines-test").get())
}
