plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.mtl.hilt)
}

android {
    namespace = "dev.rrachitp.mtl.ml.inpaint"
}

// Text removal (ROADMAP M09, DESIGN.md §4.9, ADR 0013): finds the pixels of the lettering, repaints plain ground directly
// and artwork with the inpainting model or, without it, by continuing the pattern around it. Never depends on features
// or Compose. Everything except the Hilt service is plain Kotlin.
dependencies {
    api(project(":ml:ocr"))
    implementation(project(":core:logging"))
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(project(":core:fixtures"))
    testImplementation(libs.kotlinx.coroutines.test)
    // The accuracy test runs the real model on the JVM (see :ml:detect).
    testImplementation(libs.onnxruntime.jvm)
}

configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}

// InpaintAccuracyTest: -Pmtl.inpaintModel / MTL_INPAINT_MODEL, and the detector and OCR model as in :ml:ocr. CI sets
// MTL_REQUIRE_INPAINT=1, so a missing model fails there.
tasks.withType<Test>().configureEach {
    for ((name, env) in listOf(
        "mtl.inpaintModel" to "MTL_INPAINT_MODEL",
        "mtl.ocrModel" to "MTL_OCR_MODEL",
        "mtl.detectorModel" to "MTL_DETECTOR_MODEL",
    )) {
        val model = (findProperty(name) as String?) ?: System.getenv(env)
        if (model != null) systemProperty(name, rootProject.file(model).absolutePath)
    }
    System.getenv("MTL_REQUIRE_INPAINT")?.let { systemProperty("mtl.requireInpaint", it) }
    systemProperty(
        "mtl.reportDir",
        layout.buildDirectory
            .dir("reports/inpaint")
            .get()
            .asFile.absolutePath,
    )
    maxHeapSize = "2g"
}
