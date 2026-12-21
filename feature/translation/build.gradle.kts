plugins {
    alias(libs.plugins.mtl.android.feature)
}

android {
    namespace = "dev.rrachitp.mtl.feature.translation"
}

// Settings > Translation: Gemini key, model picker, test, style and token use. Uses :translate:gemini's GeminiAccount and
// GeminiCheck (DESIGN.md §3 allows it for this feature only).
dependencies {
    implementation(project(":translate:gemini"))
    implementation(project(":core:data"))
    implementation(project(":core:network"))
}
