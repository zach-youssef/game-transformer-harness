// The Android play app (docs/android.md). One module: the thin Kotlin shell around
// crates/gth-android. Build it from this directory with ./gradlew (docs/android.md, "Building").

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
    }
}

rootProject.name = "gth"
include(":app")
