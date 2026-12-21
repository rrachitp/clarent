plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.mtl.hilt)
}

android {
    namespace = "dev.rrachitp.mtl.core.security"
}

// API keys, encrypted with a key that never leaves Android Keystore (DESIGN.md §7, ADR 0011).
dependencies {
    implementation(project(":core:logging"))
    implementation(libs.tink.android)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(project(":core:fixtures"))
}
