plugins {
    `kotlin-dsl`
}

group = "dev.rrachitp.mtl.buildlogic"

kotlin {
    jvmToolchain(21)
}

dependencies {
    compileOnly(libs.android.gradle.plugin)
    compileOnly(libs.kotlin.gradle.plugin)
    compileOnly(libs.compose.compiler.gradle.plugin)
    compileOnly(libs.ksp.gradle.plugin)
    compileOnly(libs.hilt.gradle.plugin)
}

gradlePlugin {
    plugins {
        register("androidApplication") {
            id = "mtl.android.application"
            implementationClass = "AndroidApplicationConventionPlugin"
        }
        register("androidLibrary") {
            id = "mtl.android.library"
            implementationClass = "AndroidLibraryConventionPlugin"
        }
        register("jvmLibrary") {
            id = "mtl.jvm.library"
            implementationClass = "JvmLibraryConventionPlugin"
        }
        register("compose") {
            id = "mtl.compose"
            implementationClass = "ComposeConventionPlugin"
        }
        register("root") {
            id = "mtl.root"
            implementationClass = "RootConventionPlugin"
        }
        register("androidFeature") {
            id = "mtl.android.feature"
            implementationClass = "AndroidFeatureConventionPlugin"
        }
        register("screenshot") {
            id = "mtl.screenshot"
            implementationClass = "ScreenshotTestConventionPlugin"
        }
        register("hilt") {
            id = "mtl.hilt"
            implementationClass = "HiltConventionPlugin"
        }
    }
}
