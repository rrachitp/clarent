import com.android.build.api.dsl.ApplicationExtension
import dev.rrachitp.mtl.buildlogic.BuildConfigValues
import dev.rrachitp.mtl.buildlogic.brand
import dev.rrachitp.mtl.buildlogic.configureAndroidCommon
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

class AndroidApplicationConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.application")
            val brand = brand()
            extensions.configure<ApplicationExtension> {
                configureAndroidCommon(this)
                defaultConfig {
                    applicationId = brand.getProperty("applicationId")
                    targetSdk = BuildConfigValues.TARGET_SDK
                    versionCode = 1
                    versionName = "0.0.1"
                    resValue("string", "app_name", brand.getProperty("appName"))
                    buildConfigField("String", "APP_NAME", "\"${brand.getProperty("appName")}\"")
                    buildConfigField("String", "LOG_FILE_PREFIX", "\"${brand.getProperty("logFilePrefix")}\"")
                    buildConfigField("String", "REPO_NAME", "\"${brand.getProperty("repoName")}\"")
                    buildConfigField("String", "GITHUB_OWNER", "\"${brand.getProperty("githubOwner")}\"")
                    // ONNX Runtime ships native code for 4 ABIs (~145 MB); phones are arm64, CI emulators x86_64 (M04).
                    ndk.abiFilters += listOf("arm64-v8a", "x86_64")
                }
                buildFeatures {
                    buildConfig = true
                    resValues = true
                }
                // A fixed debug key (config/debug.keystore, the standard public debug password "android") so every CI
                // build installs over the previous one on the phone. Without it each CI runner makes a new random key
                // and the checker's install fails with INSTALL_FAILED_UPDATE_INCOMPATIBLE (M02.fix.stable-debug-key).
                // Release signing is separate and stays out of the repo (M15).
                signingConfigs {
                    getByName("debug") {
                        storeFile = rootProject.file("config/debug.keystore")
                        storePassword = "android"
                        keyAlias = "androiddebugkey"
                        keyPassword = "android"
                    }
                }
                buildTypes {
                    getByName("release") {
                        isMinifyEnabled = true
                        isShrinkResources = true
                        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
                    }
                }
                packaging {
                    resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/LICENSE*")
                }
            }
        }
    }
}
