plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.mtl.compose)
    alias(libs.plugins.mtl.screenshot)
}

android {
    namespace = "dev.rrachitp.mtl.core.designsystem"
}

dependencies {
    api(project(":core:model"))
    api(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.material.color.utilities)
}
