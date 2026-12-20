plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.mtl.compose)
}

android {
    namespace = "dev.rrachitp.mtl.core.testing"
}

// Shared test helpers for JVM (Robolectric) and device tests. No Robolectric here, so device tests can use it.
dependencies {
    api(project(":core:designsystem"))
    api(libs.compose.ui.test.junit4)
    api(libs.junit4)
    implementation(libs.compose.ui)
}
