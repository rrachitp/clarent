plugins {
    alias(libs.plugins.mtl.android.feature)
}

android {
    namespace = "dev.rrachitp.mtl.feature.onboarding"
}

dependencies {
    implementation(project(":core:data"))
    implementation(libs.androidx.activity.compose)
}
