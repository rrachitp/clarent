plugins {
    alias(libs.plugins.mtl.android.feature)
}

android {
    namespace = "dev.rrachitp.mtl.feature.devtools"
}

// Settings > Advanced: developer tools. M05 adds the detection overlay (boxes the text detector finds on a page).
// Uses :ml:detect's DetectionService and, since M06, :ml:ocr's OcrService and, since M09, :ml:inpaint's
// InpaintService (DESIGN.md §3 allows this feature to). The last step uses :pipeline (M10).
dependencies {
    implementation(project(":ml:detect"))
    implementation(project(":ml:ocr"))
    implementation(project(":ml:inpaint"))
    implementation(project(":pipeline"))
    implementation(project(":core:data"))
    implementation(project(":core:storage"))
    implementation(project(":core:logging"))
    implementation(libs.androidx.activity.compose)
}
