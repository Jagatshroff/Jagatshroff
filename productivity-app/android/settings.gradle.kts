pluginManagement {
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
        // The embedded Expo screen, built by ascend-expo/scripts/build-android.sh.
        maven {
            name = "ascendExpo"
            url = uri("../ascend-expo/build/maven")
            content {
                includeGroup("app.ascend")
                includeGroupByRegex("host\\.exp\\.exponent.*")
                includeGroupByRegex("expo\\.modules.*")
            }
        }
    }
}
rootProject.name = "Ascend"
include(":app")
