pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

// The Gradle project name comes from brand.properties, so a rename touches one file.
val brand = java.util.Properties().apply { file("brand.properties").inputStream().use { load(it) } }
rootProject.name = brand.getProperty("repoName")

include(":app")
include(":core:common")
include(":core:logging")
include(":core:model")
include(":core:designsystem")
include(":core:data")
include(":core:navigation")
include(":core:testing")
include(":core:storage")
include(":core:fixtures")
include(":core:database")
include(":feature:more")
include(":feature:settings")
include(":feature:onboarding")
include(":feature:library")
include(":feature:models")
include(":core:network")
include(":core:security")
include(":translate:api")
include(":translate:gemini")
include(":translate:ondevice")
include(":feature:translation")
include(":ml:runtime")
include(":ml:detect")
include(":ml:ocr")
include(":ml:inpaint")
include(":ml:typeset")
include(":pipeline")
include(":feature:devtools")
include(":feature:queue")
