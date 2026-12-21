plugins {
    alias(libs.plugins.mtl.jvm.library)
    alias(libs.plugins.kotlin.serialization)
}

// Translation without a particular engine: requests, prompt, answer checks, provider chain (DESIGN.md §4.3).
// Plain Kotlin, so :translate:gemini and the on-device provider (M08) share it and every rule is tested on the JVM.
dependencies {
    api(project(":core:model"))
    api(project(":core:common"))
    implementation(project(":core:logging"))
    implementation(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    testImplementation(project(":core:fixtures"))
}
