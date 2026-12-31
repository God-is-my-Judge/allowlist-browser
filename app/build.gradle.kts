import java.util.Properties

plugins {
    id("com.android.application")
}

// The public edition's signing key lives outside this repository: where it is and its alias in
// ~/.allowlist-release/signing.properties (storeFile, keyAlias), made by tools/make-release-key.sh.
// The password comes from ALLOWLIST_KEY_PASSWORD, which tools/sign-release.sh sets after asking
// for it, so it's never kept on disk (that script also turns the configuration cache off).
// A storePassword/keyPassword in the file still works, for anyone who prefers that.
// Without a key and its password the public release is left unsigned: it never falls back to
// the debug key. (ALLOWLIST_SIGNING can point to another signing.properties, for testing.)
val publicSigning = (System.getenv("ALLOWLIST_SIGNING")?.let { File(it) }
    ?: File(System.getProperty("user.home"), ".allowlist-release/signing.properties"))
    .takeIf { it.isFile }?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
val publicKeyPassword = System.getenv("ALLOWLIST_KEY_PASSWORD")?.takeIf { it.isNotEmpty() }
    ?: publicSigning?.getProperty("storePassword")

// Google Safe Browsing: the makers' own API key, also outside the repository (Google's terms keep
// keys out of open-source projects, and the engine's built-in key is Mozilla's, not ours), in
// ~/.allowlist-release/safebrowsing-key (ALLOWLIST_SAFEBROWSING_KEY overrides it, for testing).
// Without a valid key the build never offers Safe Browsing and never contacts Google for Safe Browsing.
val safeBrowsingKey = (System.getenv("ALLOWLIST_SAFEBROWSING_KEY")
    ?: File(System.getProperty("user.home"), ".allowlist-release/safebrowsing-key").takeIf { it.isFile }?.readText())
    ?.trim()?.takeIf { Regex("AIza[0-9A-Za-z_-]{35}").matches(it) } ?: ""

// True when this Gradle run builds an app bundle (for Google Play), e.g. bundlePublicRelease.
val buildingBundle = gradle.startParameter.taskNames.any { it.substringAfterLast(':').startsWith("bundle") }
val includeTabPreviews = providers.gradleProperty("includeTabPreviews").map(String::toBoolean).orElse(true)

android {
    // The code's package (unchanged); the app IDs are set per edition below.
    namespace = "com.example.allowlistbrowser"
    // 37.2 (a minor release of Android 17's SDK): required by GeckoView 160.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        minSdk = 26          // Android 8.0
        targetSdk = 37
        versionCode = 94
        versionName = "0.9.69"
        buildConfigField("String", "SAFE_BROWSING_KEY", "\"$safeBrowsingKey\"")
    }

    buildFeatures { buildConfig = true }

    sourceSets.named("main") {
        val previewSource = if (includeTabPreviews.get()) "tabPreviews" else "noTabPreviews"
        kotlin.directories += "src/$previewSource/kotlin"
    }

    // Compress the engine's native code in the APK (~3x smaller file; installs a little slower).
    packaging {
        jniLibs { useLegacyPackaging = true }
    }

    // GeckoView ships native code for every phone type. One APK per type, the same app in each:
    // arm64-v8a for most phones (Pixels), armeabi-v7a for 32-bit phones (older and Android Go
    // ones), x86_64 for the emulator. A Play bundle (bundlePublicRelease) carries the two ARM
    // types, set on the public edition below; Play gives each phone only its own.
    // Build a bundle in its own Gradle run: splits are off while one is being built.
    splits {
        abi {
            isEnable = !buildingBundle
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = false
        }
    }

    signingConfigs {
        if (publicSigning != null && publicKeyPassword != null) create("public") {
            storeFile = File(publicSigning.getProperty("storeFile"))
            storePassword = publicKeyPassword
            keyAlias = publicSigning.getProperty("keyAlias")
            // A PKCS #12 key has one password for the file and the key.
            keyPassword = System.getenv("ALLOWLIST_KEY_PASSWORD")?.takeIf { it.isNotEmpty() }
                ?: publicSigning.getProperty("keyPassword") ?: publicKeyPassword
        }
    }

    // Two editions of the same code:
    //  - personal: the maintainer's own phone. The ID and debug key it has always had, so it installs over
    //    the copy there, keeping the list, PIN and timer (no new 48-hour wait).
    //  - public: what's published (GitHub releases, Google Play). Its permanent ID and its own
    //    protected key. A different app on the phone from the personal one.
    flavorDimensions += "edition"
    productFlavors {
        create("personal") {
            dimension = "edition"
            buildConfigField("boolean", "WAIT_ON_FRESH_INSTALL", "true")
            applicationId = "com.example.allowlistbrowser"
            signingConfig = signingConfigs.getByName("debug")
        }
        create("public") {
            dimension = "edition"
            buildConfigField("boolean", "WAIT_ON_FRESH_INSTALL", "false")
            applicationId = "io.github.god_is_my_judge.allowlist"
            signingConfig = signingConfigs.findByName("public")
            // The engines phones use: 64-bit ARM, and 32-bit ARM for older and Android Go phones.
            // x86_64 (emulators, a few Chromebooks) would add ~80 MB to the upload.
            if (buildingBundle) ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        }
    }

    buildTypes {
        // Local review APK. Its list, PIN and app storage are independent of the installed browser.
        create("preview") {
            initWith(getByName("release"))
            optimization { enable = true }
            applicationIdSuffix = ".preview"
            matchingFallbacks += "release"
        }
        release {
            // R8 removes unused code, optimizes the rest and shortens its names; Google Play expects
            // it of an app with this much code (most of it libraries GeckoView needs). GeckoView brings its own
            // keep rules and the app looks nothing up by class name, so src/main/keepRules only says
            // that Play services is missing on purpose.
            optimization { enable = true }
            // Not debuggable, so no one can read or change the app's files (the list, the PIN)
            // over a USB cable. Signed per edition (above).
        }
        // The release's optimized code with the log lines tools/engine-smoke-test.sh reads
        // (src/smoke/AndroidManifest.xml). For the emulator only: always signed with the debug key.
        create("smoke") {
            initWith(getByName("release"))
            optimization { enable = true }
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }
}

// The full privacy policy, bundled so it can be read offline (and during the first 48 hours, when
// the page it's published on isn't on the list). privacy.html at the project's top is the only
// copy: the published page and the app's are always the same text.
abstract class BundlePrivacyPolicy : DefaultTask() {
    @get:InputFile abstract val policy: RegularFileProperty
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun copy() {
        val notices = outputDir.get().asFile.resolve("notices").apply { mkdirs() }
        policy.get().asFile.copyTo(notices.resolve("privacy.html"), overwrite = true)
    }
}

val bundlePrivacyPolicy = tasks.register<BundlePrivacyPolicy>("bundlePrivacyPolicy") {
    policy.set(rootProject.layout.projectDirectory.file("privacy.html"))
}

// The YouTube focus option breaks quietly whenever YouTube changes its pages, so every build checks
// it against live YouTube in a throwaway headless Chromium (src/test/js/youtube-focus.test.cjs).
// A broken option fails the build. Deliberately has no outputs: it runs even when the APK is
// up to date.
//  - Signing (tools/sign-release.sh) sets REQUIRE_LIVE_YOUTUBE=1: then a check that can't run
//    (no Node, no Chromium, offline) fails too, and a pass is recorded in
//    build/youtube-check/passed-<version>, which the release script needs before it publishes.
//  - Otherwise a check that can't run only warns, so the project builds without Node or Chromium.
//  - -PskipYouTubeCheck (tools/sign-release.sh --skip-youtube-check) skips it: for a test build
//    while YouTube is broken. Nothing is recorded, so that build can't be published.
val skipYouTubeCheck = providers.gradleProperty("skipYouTubeCheck").isPresent
val requireYouTubeCheck = System.getenv("REQUIRE_LIVE_YOUTUBE") == "1"
val nodeOnPath = (System.getenv("PATH") ?: "").split(File.pathSeparator)
    .any { File(it, "node").canExecute() || File(it, "node.exe").canExecute() }
val youTubeCheckRecord = layout.buildDirectory.file("youtube-check/passed-${android.defaultConfig.versionName}")
val checkYouTubeFocus = tasks.register<Exec>("checkYouTubeFocus") {
    // Plain values only in the conditions and actions, for the configuration cache.
    val require = requireYouTubeCheck
    val skip = skipYouTubeCheck
    val hasNode = nodeOnPath
    val record = youTubeCheckRecord.get().asFile
    onlyIf("not skipped with -PskipYouTubeCheck") { !skip }
    onlyIf("Node is installed, or signing requires the check") {
        hasNode || require || run { System.err.println("WARNING: YouTube focus check skipped: Node isn't installed."); false }
    }
    workingDir(projectDir)
    // A release build can have signing credentials in its environment. Keep them out of the probe.
    setEnvironment(environment.filterKeys { it in setOf(
        "HOME", "PATH", "TMPDIR", "TMP", "TEMP", "LANG", "LC_ALL", "USERPROFILE", "SystemRoot",
        "CHROME_BIN", "CHROME_DEVEL_SANDBOX", "REQUIRE_LIVE_YOUTUBE", "ALLOWLIST_OFFLINE"
    ) })
    commandLine("node", "src/test/js/youtube-focus.test.cjs")
    if (gradle.startParameter.isOffline) environment("ALLOWLIST_OFFLINE", "1")
    doFirst {
        record.delete()
        if (require && !hasNode) throw GradleException(
            "The YouTube focus check needs Node to sign a release. Install Node, or skip the check " +
            "for a test build with tools/sign-release.sh --skip-youtube-check.")
    }
    doLast { if (require) record.apply { parentFile.mkdirs(); writeText("live YouTube check passed\n") } }
}
tasks.named("preBuild") { dependsOn(checkYouTubeFocus) }

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(bundlePrivacyPolicy, BundlePrivacyPolicy::outputDir)
    }
}

dependencies {
    // The browser engine is built in (Mozilla's GeckoView), so the app doesn't use the
    // phone's System WebView or any browser installed on it.
    implementation("org.mozilla.geckoview:geckoview:162.0.20261218144139") {
        // GeckoConfig disables WebAuthn and passkey suggestions because this client is absent.
        exclude(group = "com.google.android.gms")
    }
    // For androidx.annotation.OptIn on GeckoView's experimental calls (FullScreenVideo.keepActive),
    // so full lint passes. Compile-time only: the engine already brings it into the app.
    compileOnly("androidx.annotation:annotation-experimental:1.6.0")
    testImplementation("junit:junit:4.13.2")
}
