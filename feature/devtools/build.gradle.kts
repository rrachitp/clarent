plugins {
    alias(libs.plugins.mtl.android.feature)
}

android {
    namespace = "dev.rrachitp.mtl.feature.devtools"
}

// Settings > Advanced: developer tools. M05 adds the detection overlay (boxes the text detector finds on a page).
// Uses :ml:detect's DetectionService and, since M06, :ml:ocr's OcrService (DESIGN.md §3 allows this feature to).
dependencies {
    implementation(project(":ml:detect"))
    implementation(project(":ml:ocr"))
    implementation(project(":core:storage"))
    implementation(project(":core:logging"))
    implementation(libs.androidx.activity.compose)
}
