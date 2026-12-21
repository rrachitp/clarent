plugins {
    alias(libs.plugins.mtl.android.feature)
}

android {
    namespace = "dev.rrachitp.mtl.feature.translation"
}

// Settings > Translation: route, Gemini key, model picker, on-device model, tests, style and token use. Uses :translate:gemini's
// GeminiAccount and GeminiCheck and :translate:ondevice's OnDeviceModels and OnDeviceCheck (DESIGN.md §3, this feature only).
dependencies {
    implementation(project(":translate:gemini"))
    implementation(project(":translate:ondevice"))
    implementation(project(":core:data"))
    implementation(project(":core:network"))
}
