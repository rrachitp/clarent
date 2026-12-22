plugins {
    alias(libs.plugins.mtl.android.feature)
}

android {
    namespace = "dev.rrachitp.mtl.feature.queue"
}

// The Queue tab (M11): what is being translated, what waits and why, what failed and why, what is finished.
dependencies {
    implementation(project(":core:data"))
}
