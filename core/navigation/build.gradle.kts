plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.rrachitp.mtl.core.navigation"
}

dependencies {
    api(libs.navigation3.runtime)
    implementation(libs.kotlinx.serialization.json)
}
