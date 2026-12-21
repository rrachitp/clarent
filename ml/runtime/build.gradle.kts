plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.mtl.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.rrachitp.mtl.ml.runtime"
}

// Model manager (manifest, downloads, atomic install, storage use) and the ML runtime (ONNX Runtime sessions with
// accelerator fallback, memory budget). DESIGN.md §4.6, ADR 0008. Never depends on features or Compose.
// Everything but the ONNX Runtime, WorkManager and Android memory adapters is plain Kotlin, so the unit tests run on
// the JVM; the real ONNX Runtime is exercised by the device tests (CI emulators + the phone checker).
dependencies {
    implementation(project(":core:logging"))
    implementation(project(":core:network"))
    api(libs.onnxruntime.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.datastore.preferences)
    api(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    testImplementation(project(":core:fixtures"))
    testImplementation(libs.mockwebserver3)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.turbine)
}

// The committed self-test model (repo models/) is compared with the bundled manifest in ModelManifestFileTest.
tasks.withType<Test>().configureEach {
    systemProperty("mtl.repoRoot", rootProject.projectDir.absolutePath)
}
