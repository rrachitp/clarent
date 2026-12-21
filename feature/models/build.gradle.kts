plugins {
    alias(libs.plugins.mtl.android.feature)
}

android {
    namespace = "dev.rrachitp.mtl.feature.models"
}

// Settings > Storage: on-device models (download, cancel, delete, check), download settings and storage use.
// Uses the model manager API of :ml:runtime (DESIGN.md §3 allows features to use it).
dependencies {
    implementation(project(":ml:runtime"))
    implementation(project(":core:data"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
}
