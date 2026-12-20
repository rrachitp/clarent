plugins {
    alias(libs.plugins.mtl.android.application)
    alias(libs.plugins.mtl.compose)
    alias(libs.plugins.mtl.hilt)
}

android {
    namespace = "dev.rrachitp.mtl"
    defaultConfig {
        testInstrumentationRunnerArguments["clearPackageData"] = "false"
    }
    testOptions {
        animationsDisabled = true
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:logging"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.adaptive.navigation.suite)

    debugImplementation(libs.leakcanary)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.robolectric)
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.androidx.test.ext.junit)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.truth)
}
