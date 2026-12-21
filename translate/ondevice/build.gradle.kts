plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.mtl.hilt)
}

android {
    namespace = "dev.rrachitp.mtl.translate.ondevice"
}

// The on-device language model (ROADMAP M08, DESIGN.md §4.5, ADR 0012): LiteRT-LM behind a small interface, the choice of
// model and backend, the memory check, and unloading after a job. Everything but LiteRtLmEngine and Hilt is plain Kotlin.
dependencies {
    api(project(":translate:api"))
    api(project(":ml:runtime"))
    implementation(project(":core:data"))
    implementation(project(":core:logging"))
    implementation(libs.litertlm.android)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(project(":core:fixtures"))
    // LiteRT-LM's desktop build, unit tests only (RealModelTest runs a real model on the JVM).
    testImplementation(libs.litertlm.jvm)
}

configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.google.ai.edge.litertlm", module = "litertlm-android")
}

// RealModelTest: -Pmtl.llmModel / MTL_LLM_MODEL = a .litertlm file. Skipped without one; CI sets MTL_REQUIRE_LLM=1.
val llmModel = (findProperty("mtl.llmModel") as String?) ?: System.getenv("MTL_LLM_MODEL")

tasks.withType<Test>().configureEach {
    if (llmModel != null) {
        systemProperty("mtl.llmModel", rootProject.file(llmModel).absolutePath)
        // LiteRT-LM's classes are Java 25 bytecode. The Android build converts them; a JVM has to be that new.
        javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(25)) })
    }
    System.getenv("MTL_REQUIRE_LLM")?.let { systemProperty("mtl.requireLlm", it) }
    systemProperty(
        "mtl.reportDir",
        layout.buildDirectory
            .dir("reports/llm")
            .get()
            .asFile.absolutePath,
    )
}
