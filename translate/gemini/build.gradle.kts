plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.mtl.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.rrachitp.mtl.translate.gemini"
}

// The Gemini provider: REST calls, the live model list, the user's key and model choice (DESIGN.md §4.4, ADR 0011).
// Google's own SDK is not used: three small JSON calls don't need it, and every request has to go through the offline gate.
dependencies {
    api(project(":translate:api"))
    api(project(":core:security"))
    implementation(project(":core:network"))
    implementation(project(":core:data"))
    implementation(project(":core:logging"))
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(project(":core:fixtures"))
    testImplementation(libs.mockwebserver3)
}
