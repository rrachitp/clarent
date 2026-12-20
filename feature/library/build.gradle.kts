plugins {
    alias(libs.plugins.mtl.android.feature)
}

android {
    namespace = "dev.rrachitp.mtl.feature.library"
}

// Library tab (cover grid, search, sort, filter) and the Series screen (chapter list, multi-select).
dependencies {
    implementation(project(":core:data"))
    implementation(libs.coil.compose)
    implementation(libs.androidx.activity.compose)
}
