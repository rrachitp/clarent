plugins {
    alias(libs.plugins.mtl.android.application)
    alias(libs.plugins.mtl.compose)
    alias(libs.plugins.mtl.hilt)
    alias(libs.plugins.mtl.screenshot)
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

// M05: CI emulator jobs pass -Pmtl.testModelDir=.models (the detector, the OCR model and, since M09, the
// inpainting model, downloaded and SHA-checked by CI), so the detection and OCR device tests can install the models without the network. Normal builds and the phone's test APK never
// contain it; on the phone the tests download it through the app (checker: -e mtlNetwork true).
(findProperty("mtl.testModelDir") as String?)?.let { dir ->
    val models = rootProject.file(dir).absolutePath
    androidComponents.onVariants { variant ->
        variant.androidTest
            ?.sources
            ?.assets
            ?.addStaticSourceDirectory(models)
    }
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:logging"))
    implementation(project(":core:model"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:data"))
    implementation(project(":core:database"))
    implementation(project(":core:navigation"))
    implementation(project(":feature:more"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:onboarding"))
    implementation(project(":feature:library"))
    implementation(project(":feature:models"))
    implementation(project(":feature:devtools"))
    implementation(project(":feature:translation"))
    implementation(project(":feature:queue"))
    implementation(project(":core:network"))
    implementation(project(":core:security"))
    implementation(project(":translate:gemini"))
    implementation(project(":translate:ondevice"))
    implementation(project(":ml:runtime"))
    implementation(project(":ml:detect"))
    implementation(project(":ml:ocr"))
    implementation(project(":ml:inpaint"))
    implementation(project(":ml:typeset"))
    implementation(project(":pipeline"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.adaptive.navigation.suite)
    implementation(libs.compose.material3.adaptive.navigation3)
    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)

    debugImplementation(libs.leakcanary)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(project(":core:fixtures"))
    testImplementation(project(":core:storage"))
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.truth)
    androidTestImplementation(project(":core:testing"))
    androidTestImplementation(project(":core:data"))
    androidTestImplementation(project(":core:storage"))
    androidTestImplementation(project(":core:fixtures"))
    androidTestImplementation(project(":core:database"))
    androidTestImplementation(libs.kotlinx.coroutines.android)
    androidTestImplementation(project(":ml:runtime"))
    androidTestImplementation(project(":ml:detect"))
    androidTestImplementation(project(":ml:ocr"))
    androidTestImplementation(project(":ml:inpaint"))
    androidTestImplementation(project(":ml:typeset"))
    androidTestImplementation(project(":pipeline"))
    androidTestImplementation(project(":core:network"))
    androidTestImplementation(project(":core:security"))
    androidTestImplementation(project(":translate:gemini"))
    androidTestImplementation(project(":translate:ondevice"))
    androidTestImplementation(libs.mockwebserver3)
    androidTestImplementation(libs.okhttp.tls)
}
