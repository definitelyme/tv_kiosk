import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    // Since Kotlin 2.0 the Compose compiler ships with Kotlin itself and is
    // applied as this plugin. There is no composeOptions block any more.
    alias(libs.plugins.kotlin.compose)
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
        versionCode = 1
        versionName = "1.0"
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
