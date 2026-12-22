plugins {
    alias(libs.plugins.mtl.android.feature)
}

android {
    namespace = "dev.rrachitp.mtl.feature.settings"
}

dependencies {
    implementation(project(":core:data"))
    implementation(libs.compose.material3.adaptive.navigation3)
    implementation(libs.androidx.activity.compose)
}
