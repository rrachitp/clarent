plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.mtl.hilt)
}

android {
    namespace = "dev.rrachitp.mtl.ml.ocr"
}

// Text recognition (ROADMAP M06, DESIGN.md §4.8, ADR 0010): finds the lines inside each detected text region, reads
// them with PP-OCR (CTC), puts the page's texts in reading order and tells Japanese from simplified/traditional
// Chinese. Never depends on features or Compose. Everything except the Hilt service is plain Kotlin.
dependencies {
    api(project(":ml:detect"))
    api(project(":ml:runtime"))
    api(project(":core:model"))
    implementation(project(":core:logging"))
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(project(":core:fixtures"))
    testImplementation(libs.kotlinx.coroutines.test)
    // The accuracy test runs the real models on the JVM (see :ml:detect).
    testImplementation(libs.onnxruntime.jvm)
}

configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}

// OcrAccuracyTest: -Pmtl.ocrModel / MTL_OCR_MODEL and the detector's -Pmtl.detectorModel / MTL_DETECTOR_MODEL.
// CI sets MTL_REQUIRE_OCR=1, so missing models fail there instead of skipping.
tasks.withType<Test>().configureEach {
    for ((name, env) in listOf("mtl.ocrModel" to "MTL_OCR_MODEL", "mtl.detectorModel" to "MTL_DETECTOR_MODEL")) {
        val model = (findProperty(name) as String?) ?: System.getenv(env)
        if (model != null) systemProperty(name, rootProject.file(model).absolutePath)
    }
    System.getenv("MTL_REQUIRE_OCR")?.let { systemProperty("mtl.requireOcr", it) }
    systemProperty(
        "mtl.reportDir",
        layout.buildDirectory
            .dir("reports/ocr")
            .get()
            .asFile.absolutePath,
    )
    maxHeapSize = "2g"
}
