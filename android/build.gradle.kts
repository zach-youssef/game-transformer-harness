// Versions are pinned here and in app/build.gradle.kts, each a release at least two weeks old
// (docs/development.md). The Android Gradle plugin compiles Kotlin itself ("built-in Kotlin",
// AGP 9), so there is no separate Kotlin plugin to keep in step.
plugins {
    id("com.android.application") version "9.0.0" apply false
}
