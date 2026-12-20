plugins {
    alias(libs.plugins.mtl.jvm.library)
}

dependencies {
    api(project(":core:common"))
    implementation(libs.kotlinx.coroutines.core)
}
