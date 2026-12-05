// The app module (docs/android.md, "Building"). What Gradle adds to the Kotlin sources:
//
// - `cargoNdk`: builds crates/gth-android for arm64 into build/generated/gth/jniLibs
//   (libgth_android.so). Skipped with -Pgth.native=skip, for a job that only compiles Kotlin.
// - `syncGthAssets`: copies the repo's games/*/game.toml and cores.lock into the APK's assets,
//   so the app and the Mac never disagree about a game config by hand.
// - `bundleCores`: with -Pgth.coresDir=DIR, packages DIR's <name>_libretro.so core builds as
//   lib<name>_libretro.so. Without it the APK has no cores: CI builds it that way and never
//   uploads an APK; a core-bundled APK is built on the Mac only and never distributed (plan
//   decision D4; docs/android.md, "Cores and licences"). No core binary is ever in git.

plugins {
    id("com.android.application")
}

val repoRoot = rootDir.parentFile
val generated = layout.buildDirectory.dir("generated/gth")

android {
    namespace = "io.github.zoeyyoussef.gth"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.zoeyyoussef.gth"
        minSdk = 26 // AAudio; the cores are built for API 26 (.github/actions/android-ndk)
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk {
            abiFilters += "arm64-v8a" // the only target the cores are built for
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            // Extracted to disk at install: a core is dlopen'ed by path, through a symlink in
            // the app's files (Storage.kt), which needs a real file in nativeLibraryDir.
            useLegacyPackaging = true
        }
    }

    sourceSets {
        getByName("main") {
            // Plain paths, not providers: AGP 9 refuses a Provider here, and `srcDir` is
            // deprecated for `directories`. The tasks that fill these directories run
            // before `preBuild` (below), which is what orders them before packaging.
            assets.directories += generated.get().dir("assets").asFile.path
            jniLibs.directories += generated.get().dir("jniLibs").asFile.path
        }
    }

    // TODO(B3): signing. A stable debug key (repo secret ANDROID_DEBUG_KEYSTORE in CI, a
    // local file on the Mac) so installs update in place without wiping recordings; write
    // the exact keytool and `gh secret set` commands in docs/android.md, "Signing".
}

dependencies {
    // The upload queue (B5). AndroidX core comes with it; nothing else is needed: the
    // screens are plain Views, HTTP is HttpsURLConnection, JSON is org.json.
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    testImplementation("junit:junit:4.13.2")
    // Android's org.json is a stub in JVM unit tests; this is the same API for them.
    testImplementation("org.json:json:20240303")
}

val syncGthAssets by tasks.registering(Sync::class) {
    description = "Copies games/*/game.toml and cores.lock from the repo into the APK's assets."
    from(repoRoot) {
        include("games/*/game.toml")
        include("cores.lock")
    }
    into(generated.map { it.dir("assets") })
}

val cargoNdk by tasks.registering(Exec::class) {
    description = "Builds libgth_android.so for arm64 with cargo-ndk."
    // TODO(B3): pin cargo-ndk's version where it is installed (the CI job and
    // docs/android.md, "Building"), and declare inputs/outputs so Gradle skips this when
    // no Rust source changed (cargo's own check takes a few seconds otherwise).
    workingDir = repoRoot
    commandLine(
        "cargo", "ndk", "-t", "arm64-v8a",
        "-o", generated.get().dir("jniLibs").asFile.path,
        "build", "--release", "--locked", "-p", "gth-android",
    )
    onlyIf { providers.gradleProperty("gth.native").orNull != "skip" }
}

val bundleCores by tasks.registering(Copy::class) {
    description = "Packages the android core builds in -Pgth.coresDir as lib<name>_libretro.so."
    val coresDir = providers.gradleProperty("gth.coresDir")
    onlyIf { coresDir.isPresent }
    // TODO(B3): fail when a core cores.lock pins for aarch64-linux-android is missing from
    // the directory or has another SHA-256, so a locally built APK can only hold pinned
    // builds (`gth cores fetch` lays the directory out; B1 adds the android target to it).
    from(coresDir.orElse("no-cores")) {
        include("*_libretro.so")
        rename { "lib$it" } // only lib*.so is packaged and extracted
    }
    into(generated.map { it.dir("jniLibs/arm64-v8a") })
}

tasks.named("preBuild") {
    dependsOn(syncGthAssets, cargoNdk, bundleCores)
}
