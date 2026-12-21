plugins {
    alias(libs.plugins.mtl.android.feature)
}

android {
    namespace = "dev.rrachitp.mtl.feature.more"
}

dependencies {
    implementation(project(":core:network"))
}
