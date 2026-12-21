plugins {
    alias(libs.plugins.mtl.jvm.library)
    alias(libs.plugins.kotlin.serialization)
}

// Test fixtures in plain Kotlin (no Android): fake Mihon folders, tiny images, hand-built hostile ZIP files, and the
// M05 detection pages with their true boxes (resources/detect, drawn by tools/fixtures/detect_pages.py).
// Used by JVM unit tests and by device tests; never by app code.
dependencies {
    implementation(libs.kotlinx.serialization.json)
    api(libs.androidx.datastore.preferences.core)
    api(project(":translate:api"))
}
