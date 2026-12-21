plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.mtl.hilt)
}

android {
    namespace = "dev.rrachitp.mtl.ml.detect"
}

// Text and bubble detection (ROADMAP M05, DESIGN.md §4.7, ADR 0009): tiling for tall strips, the RT-DETR detector
// adapter, post-processing (cut-box merging, NMS, text-to-bubble grouping) and the precision/recall metric. Never
// depends on features or Compose. Everything except the Android page decoder and the Hilt service is plain Kotlin.
dependencies {
    api(project(":ml:runtime"))
    implementation(project(":core:logging"))
    implementation(project(":core:storage"))
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(project(":core:fixtures"))
    testImplementation(libs.kotlinx.coroutines.test)
    // The accuracy test runs the real detector on the JVM: ONNX Runtime's desktop build (same Java API, natives for
    // Linux/Windows/macOS x64) replaces the Android AAR on the unit-test classpath only.
    testImplementation(libs.onnxruntime.jvm)
}

configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}

// The detector file for DetectorAccuracyTest: -Pmtl.detectorModel=<file> or MTL_DETECTOR_MODEL. CI downloads it
// (SHA-256 checked, cached) and sets MTL_REQUIRE_DETECTOR=1, so a missing model fails there instead of skipping.
tasks.withType<Test>().configureEach {
    val model = (findProperty("mtl.detectorModel") as String?) ?: System.getenv("MTL_DETECTOR_MODEL")
    if (model != null) systemProperty("mtl.detectorModel", rootProject.file(model).absolutePath)
    System.getenv("MTL_REQUIRE_DETECTOR")?.let { systemProperty("mtl.requireDetector", it) }
    systemProperty(
        "mtl.reportDir",
        layout.buildDirectory
            .dir("reports/detection")
            .get()
            .asFile.absolutePath,
    )
    maxHeapSize = "2g"
}
