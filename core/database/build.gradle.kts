plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.mtl.hilt)
    alias(libs.plugins.room3)
}

android {
    namespace = "dev.rrachitp.mtl.core.database"
    // The exported schemas are test assets, so MigrationTestHelper can rebuild every old version (ADR 0007).
    sourceSets
        .getByName("test")
        .assets.directories
        .add("$projectDir/schemas")
}

// Exported schema JSON per version, committed to git and checked by SchemaGuardTest.
room3 {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    api(libs.room3.runtime)
    ksp(libs.room3.compiler)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.room3.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.turbine)
}
