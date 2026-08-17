import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    // Since Kotlin 2.0 the Compose compiler ships with Kotlin itself and is
    // applied as this plugin. There is no composeOptions block any more.
    alias(libs.plugins.kotlin.compose)
}

/**
 * Release version, supplied by CI as `-PkioskVersionName=1.2.3`.
 *
 * The release workflow derives it from the git tag it is about to create, so the
 * versionName baked into the manifest always matches the tag the APK is published
 * under. Nothing is committed back to the repo to achieve that — the value is a
 * build input, not repo state.
 *
 * Falls back to 0.0.1 for local builds, deliberately below any real release: a
 * locally built APK should never look like an upgrade over one installed from a
 * release. Not 0.0.0 — that yields versionCode 0, which AGP rejects outright.
 */
val kioskVersionName: String =
    (providers.gradleProperty("kioskVersionName").orNull ?: "0.0.1")
        .trim()
        .removePrefix("v")

/**
 * A monotonically increasing code derived from the semver.
 *
 * Android compares versionCode, not versionName, when deciding whether an install
 * is an upgrade. Packing the parts as major*1_000_000 + minor*1_000 + patch keeps
 * ordering correct across every normal bump (1.0.9 -> 1.0.10 -> 1.1.0) while
 * staying far inside the 2100000000 ceiling. Allows up to 999 minors and patches.
 */
val kioskVersionCode: Int = run {
    val parts = kioskVersionName.split('.', '-', '+')
        .map { segment -> segment.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val major = parts.getOrElse(0) { 0 }
    val minor = parts.getOrElse(1) { 0 }.coerceAtMost(999)
    val patch = parts.getOrElse(2) { 0 }.coerceAtMost(999)
    // AGP rejects 0 outright, so the floor keeps a malformed input from failing the
    // build with a versioning error rather than an obvious one.
    ((major * 1_000_000) + (minor * 1_000) + patch).coerceAtLeast(1)
}

android {
    namespace = "com.definitelyme.tvkiosk"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.definitelyme.tvkiosk"
        // 24 rather than the spike's 21: androidx.webkit declares minSdk 24 and
        // the rest of the AndroidX baseline is at least 23. Every Google TV
        // device in the field is well above this.
        minSdk = 24
        targetSdk = 36
        versionCode = kioskVersionCode
        versionName = kioskVersionName
    }

    /**
     * Release signing, supplied entirely by CI secrets.
     *
     * Configured only when a keystore is actually present: an unconfigured
     * signingConfig would fail every local release build, and committing a keystore
     * would put a signing credential in the repo. When absent the release build is
     * left unsigned and the workflow says so rather than publishing something that
     * cannot be installed.
     *
     * The signature has to stay stable across releases or Android refuses the
     * update — see docs/RELEASING.md.
     */
    val keystorePath = providers.environmentVariable("KIOSK_KEYSTORE_FILE").orNull
    val signingReady = !keystorePath.isNullOrBlank() && file(keystorePath).exists()

    signingConfigs {
        if (signingReady) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = providers.environmentVariable("KIOSK_KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("KIOSK_KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("KIOSK_KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (signingReady) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        abortOnError = true
        // The AndroidX versions in gradle/libs.versions.toml are pinned to the
        // last line that builds against compileSdk 36 on AGP 8.x. Lint is right
        // that newer ones exist; upgrading means moving AGP, Gradle, the SDK
        // platform and all of AndroidX together, which is a deliberate decision
        // and not a per-dependency nudge.
        disable += setOf(
            "GradleDependency",
            "AndroidGradlePluginVersion",
            "NewerVersionAvailable",
        )
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // androidx.webkit gives feature-gated access to modern WebView APIs on
    // whatever WebView build the TV happens to ship, independent of its SDK.
    implementation(libs.androidx.webkit)

    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    // The TV design system, not compose.material3: it ships the focus-first
    // Button/Surface behaviour a 10-foot D-pad UI needs.
    implementation(libs.androidx.tv.material)

    debugImplementation(libs.androidx.compose.ui.tooling)

    // The logic layer carries no Android imports, so it is testable on the JVM
    // with plain JUnit. No Robolectric, no instrumentation.
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
