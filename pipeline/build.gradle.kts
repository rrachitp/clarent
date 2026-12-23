plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.mtl.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "dev.rrachitp.mtl.pipeline"
}

// Puts the stages of a page together (DESIGN.md §4.2). M10: what to translate, and from the translation to the finished
// picture. M11: a chapter as a job that survives the app (ChapterJob), and the queue in the background (ADR 0015).
dependencies {
    api(project(":ml:typeset"))
    api(project(":translate:api"))
    api(project(":core:storage"))
    implementation(project(":core:data"))
    implementation(project(":core:logging"))
    implementation(project(":ml:runtime"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    testImplementation(project(":core:fixtures"))
    testImplementation(project(":core:database"))
    testImplementation(libs.androidx.work.testing)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.onnxruntime.jvm)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
}

// WholePageTest runs the real detector and recogniser on the JVM, as the accuracy tests of :ml:detect and :ml:ocr do.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}

tasks.withType<Test>().configureEach {
    for ((name, env) in listOf(
        "mtl.ocrModel" to "MTL_OCR_MODEL",
        "mtl.inpaintModel" to "MTL_INPAINT_MODEL",
        "mtl.detectorModel" to "MTL_DETECTOR_MODEL",
    )) {
        val model = (findProperty(name) as String?) ?: System.getenv(env)
        if (model != null) systemProperty(name, rootProject.file(model).absolutePath)
    }
    // QualityPagesTest on pages it was not tuned on: -Pmtl.qualityDir=<folder made by tools/fixtures/quality_pages.py>.
    (findProperty("mtl.qualityDir") as String?)?.let { systemProperty("mtl.qualityDir", it) }
    (findProperty("mtl.best") as String?)?.let { systemProperty("mtl.best", it) }
    System.getenv("MTL_REQUIRE_OCR")?.let { systemProperty("mtl.requireOcr", it) }
    maxHeapSize = "2g"
}
