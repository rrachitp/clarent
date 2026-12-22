plugins {
    alias(libs.plugins.mtl.android.library)
}

android {
    namespace = "dev.rrachitp.mtl.core.storage"
}

// Mihon folder access: SAF tree, layout scanner, safe CBZ/ZIP reader, ComicInfo.xml, image header limits.
// Everything except tree/SafDocTree is plain Kotlin, so the unit tests run on the JVM without Robolectric.
dependencies {
    api(project(":core:model"))
    implementation(project(":core:logging"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(project(":core:fixtures"))
    testImplementation(libs.kotlinx.coroutines.test)
}
