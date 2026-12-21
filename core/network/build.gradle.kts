plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.mtl.hilt)
}

android {
    namespace = "dev.rrachitp.mtl.core.network"
}

// The app's only way to the network (DESIGN.md §7): one OkHttp client whose calls stop when offline mode is on.
// OfflineModeTest fails if another module makes its own client or connection.
dependencies {
    api(libs.okhttp)
    implementation(project(":core:logging"))
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(project(":core:fixtures"))
    testImplementation(libs.mockwebserver3)
}

tasks.withType<Test>().configureEach {
    systemProperty("mtl.repoRoot", rootProject.projectDir.absolutePath)
}
