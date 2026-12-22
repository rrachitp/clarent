plugins {
    alias(libs.plugins.mtl.android.library)
    alias(libs.plugins.mtl.hilt)
}

android {
    namespace = "dev.rrachitp.mtl.ml.typeset"
}

// Typesetting (ROADMAP M10, DESIGN.md §4.10, ADR 0014): finds the free room in a bubble, breaks and sizes the English to fit
// it, draws it and writes the finished page. Fitting is plain Kotlin behind TextMeasurer; only drawing needs Android.
dependencies {
    api(project(":ml:inpaint"))
    api(project(":core:model"))
    implementation(project(":core:data"))
    implementation(project(":core:storage"))
    implementation(project(":core:logging"))
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(project(":core:fixtures"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
}
