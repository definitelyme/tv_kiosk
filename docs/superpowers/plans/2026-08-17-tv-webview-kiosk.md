# Android TV WebView Kiosk Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a native Android TV app that renders one third-party website full-screen and makes it fully operable with the Chromecast remote.

**Architecture:** A thin `MainActivity` composes four units: `WebViewHost` (all WebView settings and callbacks), `InputRouter` (D-pad mode state and key routing), `CursorLayer` (fallback pointer that dispatches synthetic taps), and `AppConfig` (the only place the target host appears). Input defaults to FOCUS mode, which deliberately does nothing and lets Chromium's built-in spatial navigation handle the D-pad — this was measured working on the target device, including into cross-origin player iframes. CURSOR mode is the fallback for elements that refuse focus.

**Tech Stack:** Kotlin 1.9.24, AGP 8.7.1, Gradle 8.9, Java 17, plain `android.app.Activity`, framework `android.webkit.WebView`, JUnit 4.13.2. No third-party runtime dependencies.

**Spec:** `docs/superpowers/specs/2026-08-17-tv-webview-kiosk-design.md`

## Global Constraints

- Target device: Chromecast with Google TV 4K (`sabrina`), Android 14 / SDK 34, WebView 150.0.7871, 1.98 GB RAM
- `compileSdk = 35`, `targetSdk = 34`, `minSdk = 21`
- `sourceCompatibility` / `targetCompatibility` / `jvmTarget` = 17
- Package / namespace: `com.tvkiosk`
- Zero runtime dependencies. `testImplementation("junit:junit:4.13.2")` only. Deliberate: the logic layer must be JVM-testable without Robolectric, and nothing may sit between the remote and the framework WebView.
- Manifest must declare `android.software.leanback` required `true` and `android.hardware.touchscreen` required `false`. Omitting the touchscreen line hides the app from the TV launcher.
- Activity must declare `android.intent.category.LEANBACK_LAUNCHER` and an `android:banner`.
- `AppConfig.HOST` ships as `example.invalid`. No other file may reference the target site.
- All time-dependent logic takes an injected `now: () -> Long`. Never call `System.currentTimeMillis()` inside testable units.
- JAVA_HOME for builds: `/Applications/Android Studio.app/Contents/jbr/Contents/Home`

---

## File Structure

| File | Responsibility |
|---|---|
| `app/src/main/java/com/tvkiosk/AppConfig.kt` | Target host, URL, UA, all tunable constants |
| `app/src/main/java/com/tvkiosk/MainActivity.kt` | Composition + Android lifecycle only. No policy. |
| `app/src/main/java/com/tvkiosk/input/KeyPress.kt` | Framework-free key event value type + `Direction` |
| `app/src/main/java/com/tvkiosk/input/Mode.kt` | `FOCUS` / `CURSOR` |
| `app/src/main/java/com/tvkiosk/input/PageActions.kt` | Narrow interface onto the WebView; `ShellActions` for exit/toast |
| `app/src/main/java/com/tvkiosk/input/BackPolicy.kt` | History → double-tap → exit; long-press force exit |
| `app/src/main/java/com/tvkiosk/input/InputRouter.kt` | Mode state, long-press discrimination, key routing |
| `app/src/main/java/com/tvkiosk/cursor/CursorController.kt` | Pointer position math, acceleration, clamping |
| `app/src/main/java/com/tvkiosk/cursor/CursorOverlayView.kt` | Draws the pointer. No logic. |
| `app/src/main/java/com/tvkiosk/web/HostRules.kt` | Own-host matching for navigation confinement |
| `app/src/main/java/com/tvkiosk/web/RecoveryTracker.kt` | Renderer-death crash-loop guard |
| `app/src/main/java/com/tvkiosk/web/WebViewHost.kt` | WebView construction, settings, both clients, `PageActions` impl |
| `app/src/main/java/com/tvkiosk/ui/StatusView.kt` | Splash and error states with a focusable Retry button |

Tests mirror the source tree under `app/src/test/java/com/tvkiosk/`.

Splitting `input/` from `cursor/` from `web/` is deliberate: `input/` and `cursor/` contain no Android imports at all and are unit-testable on the JVM. `web/` quarantines everything untestable, which prevents policy from drifting into it.

---

## Task 1: Project scaffold, git, and leanback manifest

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `local.properties`, `.gitignore`
- Create: `app/build.gradle.kts`
- Create: `app/src/main/AndroidManifest.xml`
- Create: `app/src/main/java/com/tvkiosk/MainActivity.kt`
- Create: `app/src/main/res/values/strings.xml`, `app/src/main/res/drawable/banner.xml`
- Copy: `gradlew` and `gradle/wrapper/` from `../dpad_webview_spike/`

**Interfaces:**
- Consumes: nothing
- Produces: a buildable, installable APK; `MainActivity` class at `com.tvkiosk.MainActivity`

- [ ] **Step 1: Initialise the repository**

```bash
cd /Users/brendan/Mobile/AndroidStudioProjects/tv_kiosk
git init
```

- [ ] **Step 2: Write `.gitignore`**

```gitignore
*.iml
.gradle/
/local.properties
/.idea/
.DS_Store
/build
/captures
.externalNativeBuild
.cxx
local.properties
```

- [ ] **Step 3: Copy the Gradle wrapper from the spike**

The spike is a known-good wrapper on this machine (Gradle 8.9).

```bash
cd /Users/brendan/Mobile/AndroidStudioProjects/tv_kiosk
mkdir -p gradle/wrapper
cp ../dpad_webview_spike/gradlew .
cp ../dpad_webview_spike/gradle/wrapper/gradle-wrapper.properties gradle/wrapper/
cp ../dpad_webview_spike/gradle/wrapper/gradle-wrapper.jar gradle/wrapper/
chmod +x gradlew
echo "sdk.dir=/Users/brendan/Library/Android/sdk" > local.properties
```

- [ ] **Step 4: Write `settings.gradle.kts`**

```kotlin
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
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

rootProject.name = "tv_kiosk"
include(":app")
```

- [ ] **Step 5: Write `build.gradle.kts` and `gradle.properties`**

`build.gradle.kts`:

```kotlin
plugins {
    id("com.android.application") version "8.7.1" apply false
    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
}
```

`gradle.properties`:

```properties
org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
android.useAndroidX=true
android.nonTransitiveRClass=true
kotlin.code.style=official
```

- [ ] **Step 6: Write `app/build.gradle.kts`**

```kotlin
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tvkiosk"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tvkiosk"
        minSdk = 21
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures { buildConfig = true }
}

dependencies {
    // No runtime dependencies by design. The logic layer must be JVM-testable
    // without Robolectric, and nothing may sit between the remote and the
    // framework WebView's key handling.
    testImplementation("junit:junit:4.13.2")
}
```

- [ ] **Step 7: Write `app/src/main/AndroidManifest.xml`**

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <uses-permission android:name="android.permission.INTERNET" />

    <!-- required=false on touchscreen is mandatory: without it the TV
         launcher hides the app entirely. -->
    <uses-feature android:name="android.software.leanback" android:required="true" />
    <uses-feature android:name="android.hardware.touchscreen" android:required="false" />

    <application
        android:allowBackup="false"
        android:banner="@drawable/banner"
        android:icon="@drawable/banner"
        android:label="@string/app_name"
        android:theme="@android:style/Theme.Material.NoActionBar.Fullscreen">

        <activity
            android:name=".MainActivity"
            android:exported="true"
            android:configChanges="orientation|screenSize|keyboardHidden"
            android:label="@string/app_name">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LEANBACK_LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
```

- [ ] **Step 8: Write resources**

`app/src/main/res/values/strings.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">TV Kiosk</string>
    <string name="press_back_again">Press BACK again to exit</string>
    <string name="loading">Loading…</string>
    <string name="error_retryable">Could not load. Check your connection.</string>
    <string name="error_fatal">The page keeps crashing. Try again later.</string>
    <string name="retry">Retry</string>
</resources>
```

`app/src/main/res/drawable/banner.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<layer-list xmlns:android="http://schemas.android.com/apk/res/android">
    <item>
        <shape android:shape="rectangle">
            <solid android:color="#0D0D14" />
        </shape>
    </item>
    <item android:left="18dp" android:top="18dp" android:right="18dp" android:bottom="18dp">
        <shape android:shape="rectangle">
            <solid android:color="#22D3EE" />
            <corners android:radius="4dp" />
        </shape>
    </item>
</layer-list>
```

- [ ] **Step 9: Write a placeholder `MainActivity`**

Real wiring lands in Task 9. This exists so the scaffold builds and installs.

```kotlin
package com.tvkiosk

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "scaffold" })
    }
}
```

- [ ] **Step 10: Build and verify the APK exists**

```bash
cd /Users/brendan/Mobile/AndroidStudioProjects/tv_kiosk
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug
ls -la app/build/outputs/apk/debug/app-debug.apk
```

Expected: build succeeds, APK present.

- [ ] **Step 11: Commit**

```bash
git add -A
git commit -m "chore: scaffold Android TV project with leanback manifest"
```

---

## Task 2: AppConfig and host confinement rules

**Files:**
- Create: `app/src/main/java/com/tvkiosk/AppConfig.kt`
- Create: `app/src/main/java/com/tvkiosk/web/HostRules.kt`
- Test: `app/src/test/java/com/tvkiosk/web/HostRulesTest.kt`

**Interfaces:**
- Consumes: nothing
- Produces: `AppConfig` object with the constants listed below; `HostRules.isOwnHost(host: String, target: String): Boolean` and `HostRules.shouldBlockMainFrameNav(host: String, target: String): Boolean`

- [ ] **Step 1: Write the failing test**

`app/src/test/java/com/tvkiosk/web/HostRulesTest.kt`:

```kotlin
package com.tvkiosk.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostRulesTest {

    private val target = "example.invalid"

    @Test fun exactHostIsOwn() {
        assertTrue(HostRules.isOwnHost("example.invalid", target))
    }

    @Test fun subdomainIsOwn() {
        assertTrue(HostRules.isOwnHost("cdn.example.invalid", target))
        assertTrue(HostRules.isOwnHost("a.b.example.invalid", target))
    }

    // The bug this class exists to prevent: a bare endsWith() accepts this.
    @Test fun lookalikeHostIsNotOwn() {
        assertFalse(HostRules.isOwnHost("evilexample.invalid", target))
        assertFalse(HostRules.isOwnHost("notexample.invalid", target))
    }

    @Test fun unrelatedHostIsNotOwn() {
        assertFalse(HostRules.isOwnHost("player.other.invalid", target))
    }

    @Test fun emptyHostIsNotOwn() {
        assertFalse(HostRules.isOwnHost("", target))
    }

    @Test fun offHostMainFrameNavIsBlocked() {
        assertTrue(HostRules.shouldBlockMainFrameNav("ads.other.invalid", target))
    }

    @Test fun ownHostMainFrameNavIsAllowed() {
        assertFalse(HostRules.shouldBlockMainFrameNav("example.invalid", target))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :app:testDebugUnitTest --tests "com.tvkiosk.web.HostRulesTest"
```

Expected: FAIL — `Unresolved reference: HostRules`

- [ ] **Step 3: Write `AppConfig.kt`**

```kotlin
package com.tvkiosk

object AppConfig {

    /** Replace with the target host at build time. Nothing else references the site. */
    const val HOST = "example.invalid"
    const val TARGET_URL = "https://$HOST/home"

    /**
     * Desktop UA so the site serves its horizontal-carousel layout rather than
     * the mobile single-column one. Horizontal rows map onto a D-pad; a vertical
     * list wastes the layout that suits a 10-foot screen. Pinned deliberately:
     * it does not track the device's real WebView and does not need to.
     */
    const val DESKTOP_UA =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    const val BACK_DOUBLE_TAP_WINDOW_MS = 2_000L
    const val LOAD_TIMEOUT_MS = 20_000L
    const val SPLASH_DISMISS_PROGRESS = 80

    const val CURSOR_STEP_BASE_DP = 24f
    const val CURSOR_STEP_ACCEL_DP = 6f
    const val CURSOR_STEP_MAX_DP = 90f

    const val MAX_RECOVERIES = 3
    const val RECOVERY_WINDOW_MS = 60_000L

    /** Grows only from domains observed causing problems. Over-blocking breaks pages. */
    val BLOCKED_HOSTS: Set<String> = emptySet()
}
```

- [ ] **Step 4: Write `HostRules.kt`**

```kotlin
package com.tvkiosk.web

object HostRules {

    /**
     * Exact match or a true subdomain.
     *
     * A bare `host.endsWith(target)` would wrongly accept "evilexample.invalid"
     * for target "example.invalid", letting a lookalike domain take over the
     * main frame. The leading dot is what makes this safe.
     */
    fun isOwnHost(host: String, target: String): Boolean =
        host == target || host.endsWith(".$target")

    /**
     * Only top-level navigations are confined. Subframes must load freely —
     * the video player lives in a cross-origin iframe on a different host, and
     * blocking it would disable playback.
     */
    fun shouldBlockMainFrameNav(host: String, target: String): Boolean =
        !isOwnHost(host, target)
}
```

- [ ] **Step 5: Run test to verify it passes**

```bash
./gradlew :app:testDebugUnitTest --tests "com.tvkiosk.web.HostRulesTest"
```

Expected: PASS, 7 tests.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/tvkiosk/AppConfig.kt \
        app/src/main/java/com/tvkiosk/web/HostRules.kt \
        app/src/test/java/com/tvkiosk/web/HostRulesTest.kt
git commit -m "feat: add AppConfig and host confinement rules"
```

---

## Task 3: Renderer crash-loop guard

**Files:**
- Create: `app/src/main/java/com/tvkiosk/web/RecoveryTracker.kt`
- Test: `app/src/test/java/com/tvkiosk/web/RecoveryTrackerTest.kt`

**Interfaces:**
- Consumes: `AppConfig.MAX_RECOVERIES`, `AppConfig.RECOVERY_WINDOW_MS`
- Produces: `RecoveryTracker(maxRecoveries: Int, windowMs: Long, now: () -> Long)` with `fun recordAndShouldRetry(): Boolean`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.tvkiosk.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryTrackerTest {

    private var clock = 0L
    private fun tracker() = RecoveryTracker(
        maxRecoveries = 3,
        windowMs = 60_000L,
        now = { clock },
    )

    @Test fun firstThreeRecoveriesWithinWindowRetry() {
        val t = tracker()
        assertTrue(t.recordAndShouldRetry())
        clock += 1_000
        assertTrue(t.recordAndShouldRetry())
        clock += 1_000
        assertTrue(t.recordAndShouldRetry())
    }

    @Test fun fourthRecoveryWithinWindowGivesUp() {
        val t = tracker()
        repeat(3) { t.recordAndShouldRetry(); clock += 1_000 }
        assertFalse(t.recordAndShouldRetry())
    }

    @Test fun recoveriesSpreadBeyondWindowKeepRetrying() {
        val t = tracker()
        repeat(6) {
            assertTrue("recovery $it should retry", t.recordAndShouldRetry())
            clock += 61_000
        }
    }

    @Test fun oldEntriesAreEvictedAtTheBoundary() {
        val t = tracker()
        repeat(3) { t.recordAndShouldRetry(); clock += 1_000 }
        // Jump past the window so all three fall out, then a burst is fresh again.
        clock += 60_001
        assertTrue(t.recordAndShouldRetry())
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

```bash
./gradlew :app:testDebugUnitTest --tests "com.tvkiosk.web.RecoveryTrackerTest"
```

Expected: FAIL — `Unresolved reference: RecoveryTracker`

- [ ] **Step 3: Write the implementation**

```kotlin
package com.tvkiosk.web

/**
 * Bounds how often a dead renderer is rebuilt.
 *
 * On a 1.98 GB device a heavy SPA will occasionally get its renderer
 * OOM-killed, and rebuilding is the right response. But if a page reliably
 * kills the renderer, naive rebuilding loops forever and the app never settles.
 */
class RecoveryTracker(
    private val maxRecoveries: Int,
    private val windowMs: Long,
    private val now: () -> Long,
) {
    private val timestamps = ArrayDeque<Long>()

    /** Records a recovery. Returns true to rebuild, false to give up and show a fatal error. */
    fun recordAndShouldRetry(): Boolean {
        val t = now()
        timestamps.addLast(t)
        while (timestamps.isNotEmpty() && t - timestamps.first() > windowMs) {
            timestamps.removeFirst()
        }
        return timestamps.size <= maxRecoveries
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

```bash
./gradlew :app:testDebugUnitTest --tests "com.tvkiosk.web.RecoveryTrackerTest"
```

Expected: PASS, 4 tests.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/tvkiosk/web/RecoveryTracker.kt \
        app/src/test/java/com/tvkiosk/web/RecoveryTrackerTest.kt
git commit -m "feat: add renderer crash-loop guard"
```

---

## Task 4: Input value types and back policy

**Files:**
- Create: `app/src/main/java/com/tvkiosk/input/KeyPress.kt`
- Create: `app/src/main/java/com/tvkiosk/input/Mode.kt`
- Create: `app/src/main/java/com/tvkiosk/input/PageActions.kt`
- Create: `app/src/main/java/com/tvkiosk/input/BackPolicy.kt`
- Test: `app/src/test/java/com/tvkiosk/input/BackPolicyTest.kt`

**Interfaces:**
- Consumes: `AppConfig.BACK_DOUBLE_TAP_WINDOW_MS`
- Produces:
  - `data class KeyPress(code: Int, isDown: Boolean, eventTime: Long, repeatCount: Int = 0)`
  - `enum class Direction { UP, DOWN, LEFT, RIGHT }`
  - `enum class Mode { FOCUS, CURSOR }`
  - `interface PageActions { canGoBack(); goBack(); sendEnter(); tap(x: Float, y: Float) }`
  - `interface ShellActions { exit(); warnBeforeExit() }`
  - `BackPolicy(page, shell, doubleTapWindowMs, now)` with `onShortBack(mode: Mode): Boolean` and `onLongBack()`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.tvkiosk.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackPolicyTest {

    private class FakePage(var back: Boolean = false) : PageActions {
        var goBackCalls = 0
        var enterCalls = 0
        var taps = mutableListOf<Pair<Float, Float>>()
        override fun canGoBack() = back
        override fun goBack() { goBackCalls++ }
        override fun sendEnter() { enterCalls++ }
        override fun tap(x: Float, y: Float) { taps.add(x to y) }
    }

    private class FakeShell : ShellActions {
        var exits = 0
        var warns = 0
        override fun exit() { exits++ }
        override fun warnBeforeExit() { warns++ }
    }

    private var clock = 0L
    private val page = FakePage()
    private val shell = FakeShell()
    private fun policy() = BackPolicy(page, shell, 2_000L) { clock }

    @Test fun cursorModeReturnsToFocusWithoutExiting() {
        page.back = true
        val switchToFocus = policy().onShortBack(Mode.CURSOR)
        assertTrue(switchToFocus)
        assertEquals(0, page.goBackCalls)
        assertEquals(0, shell.exits)
    }

    @Test fun historyIsPreferredOverExiting() {
        page.back = true
        val switchToFocus = policy().onShortBack(Mode.FOCUS)
        assertFalse(switchToFocus)
        assertEquals(1, page.goBackCalls)
        assertEquals(0, shell.exits)
    }

    @Test fun firstBackAtRootWarnsOnly() {
        page.back = false
        policy().onShortBack(Mode.FOCUS)
        assertEquals(1, shell.warns)
        assertEquals(0, shell.exits)
    }

    @Test fun secondBackWithinWindowExits() {
        page.back = false
        val p = policy()
        p.onShortBack(Mode.FOCUS)
        clock += 1_500
        p.onShortBack(Mode.FOCUS)
        assertEquals(1, shell.exits)
    }

    @Test fun secondBackAfterWindowDoesNotExit() {
        page.back = false
        val p = policy()
        p.onShortBack(Mode.FOCUS)
        clock += 3_000
        p.onShortBack(Mode.FOCUS)
        assertEquals(0, shell.exits)
        assertEquals(2, shell.warns)
    }

    // Load-bearing: an SPA pushes history constantly, so canGoBack() is almost
    // always true and the double-tap rule can be unreachable in practice.
    @Test fun longBackExitsEvenWithHistoryRemaining() {
        page.back = true
        policy().onLongBack()
        assertEquals(1, shell.exits)
        assertEquals(0, page.goBackCalls)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

```bash
./gradlew :app:testDebugUnitTest --tests "com.tvkiosk.input.BackPolicyTest"
```

Expected: FAIL — unresolved references to `PageActions`, `ShellActions`, `Mode`, `BackPolicy`

- [ ] **Step 3: Write the value types**

`KeyPress.kt`:

```kotlin
package com.tvkiosk.input

/**
 * Framework-free key event. MainActivity translates android.view.KeyEvent into
 * this at the boundary so InputRouter and BackPolicy stay JVM-testable.
 */
data class KeyPress(
    val code: Int,
    val isDown: Boolean,
    val eventTime: Long,
    val repeatCount: Int = 0,
)

enum class Direction { UP, DOWN, LEFT, RIGHT }
```

`Mode.kt`:

```kotlin
package com.tvkiosk.input

enum class Mode { FOCUS, CURSOR }
```

`PageActions.kt`:

```kotlin
package com.tvkiosk.input

/** Narrow view onto the WebView, so input logic can be tested with a fake. */
interface PageActions {
    fun canGoBack(): Boolean
    fun goBack()

    /** Replays a fresh DOWN+UP Enter into the WebView. */
    fun sendEnter()

    /** Dispatches a synthetic tap at WebView-local coordinates. */
    fun tap(x: Float, y: Float)
}

/** Shell-level effects that are not the page's business. */
interface ShellActions {
    fun exit()
    fun warnBeforeExit()
}
```

- [ ] **Step 4: Write `BackPolicy.kt`**

```kotlin
package com.tvkiosk.input

class BackPolicy(
    private val page: PageActions,
    private val shell: ShellActions,
    private val doubleTapWindowMs: Long,
    private val now: () -> Long,
) {
    private var lastBackAt = Long.MIN_VALUE

    /**
     * Handles a short BACK press.
     *
     * @return true if the caller should switch to [Mode.FOCUS].
     */
    fun onShortBack(mode: Mode): Boolean {
        // Cursor mode never exits the app; BACK is its way out.
        if (mode == Mode.CURSOR) return true

        if (page.canGoBack()) {
            page.goBack()
            return false
        }

        val t = now()
        if (t - lastBackAt <= doubleTapWindowMs) {
            shell.exit()
            return false
        }
        lastBackAt = t
        shell.warnBeforeExit()
        return false
    }

    /** Force exit, regardless of remaining history. */
    fun onLongBack() = shell.exit()
}
```

- [ ] **Step 5: Run test to verify it passes**

```bash
./gradlew :app:testDebugUnitTest --tests "com.tvkiosk.input.BackPolicyTest"
```

Expected: PASS, 6 tests.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/tvkiosk/input/ app/src/test/java/com/tvkiosk/input/
git commit -m "feat: add input value types and back policy"
```

---

## Task 5: Cursor controller

**Files:**
- Create: `app/src/main/java/com/tvkiosk/cursor/CursorController.kt`
- Test: `app/src/test/java/com/tvkiosk/cursor/CursorControllerTest.kt`

**Interfaces:**
- Consumes: `PageActions`, `Direction` from Task 4; `AppConfig.CURSOR_STEP_*`
- Produces: `CursorController(page: PageActions, baseStep: Float, accelStep: Float, maxStep: Float)` with `setBounds(w: Float, h: Float)`, `move(dir: Direction, repeatCount: Int)`, `tapAtPointer()`, and read-only `x: Float` / `y: Float`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.tvkiosk.cursor

import com.tvkiosk.input.Direction
import com.tvkiosk.input.PageActions
import org.junit.Assert.assertEquals
import org.junit.Test

class CursorControllerTest {

    private class FakePage : PageActions {
        var taps = mutableListOf<Pair<Float, Float>>()
        override fun canGoBack() = false
        override fun goBack() {}
        override fun sendEnter() {}
        override fun tap(x: Float, y: Float) { taps.add(x to y) }
    }

    private val page = FakePage()

    private fun controller() = CursorController(
        page = page,
        baseStep = 24f,
        accelStep = 6f,
        maxStep = 90f,
    ).apply { setBounds(1000f, 500f) }

    @Test fun startsCentredWithinBounds() {
        val c = controller()
        assertEquals(500f, c.x, 0.01f)
        assertEquals(250f, c.y, 0.01f)
    }

    @Test fun singlePressMovesByBaseStep() {
        val c = controller()
        c.move(Direction.RIGHT, repeatCount = 0)
        assertEquals(524f, c.x, 0.01f)
    }

    @Test fun repeatsAccelerate() {
        val c = controller()
        c.move(Direction.RIGHT, repeatCount = 5)   // 24 + 5*6 = 54
        assertEquals(554f, c.x, 0.01f)
    }

    @Test fun accelerationIsCapped() {
        val c = controller()
        c.move(Direction.RIGHT, repeatCount = 50)  // would be 324, capped at 90
        assertEquals(590f, c.x, 0.01f)
    }

    @Test fun clampsAtLeftAndTopEdges() {
        val c = controller()
        repeat(60) { c.move(Direction.LEFT, 0) }
        repeat(60) { c.move(Direction.UP, 0) }
        assertEquals(0f, c.x, 0.01f)
        assertEquals(0f, c.y, 0.01f)
    }

    @Test fun clampsAtRightAndBottomEdges() {
        val c = controller()
        repeat(60) { c.move(Direction.RIGHT, 0) }
        repeat(60) { c.move(Direction.DOWN, 0) }
        assertEquals(1000f, c.x, 0.01f)
        assertEquals(500f, c.y, 0.01f)
    }

    @Test fun tapUsesCurrentPointerPosition() {
        val c = controller()
        c.move(Direction.RIGHT, 0)
        c.move(Direction.DOWN, 0)
        c.tapAtPointer()
        assertEquals(listOf(524f to 274f), page.taps)
    }

    @Test fun boundsChangeKeepsPointerInside() {
        val c = controller()
        repeat(60) { c.move(Direction.RIGHT, 0) }
        c.setBounds(300f, 200f)
        assertEquals(300f, c.x, 0.01f)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

```bash
./gradlew :app:testDebugUnitTest --tests "com.tvkiosk.cursor.CursorControllerTest"
```

Expected: FAIL — `Unresolved reference: CursorController`

- [ ] **Step 3: Write the implementation**

```kotlin
package com.tvkiosk.cursor

import com.tvkiosk.input.Direction
import com.tvkiosk.input.PageActions

/**
 * Virtual pointer for CURSOR mode.
 *
 * Exists because some elements refuse focus — notably a centre play overlay
 * implemented as a div with a click handler and no tabindex. A synthetic tap at
 * a coordinate needs neither focusability nor DOM access, so it also works
 * across the cross-origin iframe boundary where injection is impossible.
 *
 * All values are pixels in WebView-local space.
 */
class CursorController(
    private val page: PageActions,
    private val baseStep: Float,
    private val accelStep: Float,
    private val maxStep: Float,
) {
    var x: Float = 0f
        private set
    var y: Float = 0f
        private set

    private var width = 0f
    private var height = 0f
    private var centred = false

    fun setBounds(w: Float, h: Float) {
        width = w
        height = h
        if (!centred) {
            x = w / 2f
            y = h / 2f
            centred = true
        }
        clamp()
    }

    fun move(dir: Direction, repeatCount: Int) {
        val step = minOf(baseStep + repeatCount * accelStep, maxStep)
        when (dir) {
            Direction.UP -> y -= step
            Direction.DOWN -> y += step
            Direction.LEFT -> x -= step
            Direction.RIGHT -> x += step
        }
        clamp()
    }

    fun tapAtPointer() = page.tap(x, y)

    private fun clamp() {
        x = x.coerceIn(0f, width)
        y = y.coerceIn(0f, height)
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

```bash
./gradlew :app:testDebugUnitTest --tests "com.tvkiosk.cursor.CursorControllerTest"
```

Expected: PASS, 8 tests.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/tvkiosk/cursor/CursorController.kt \
        app/src/test/java/com/tvkiosk/cursor/CursorControllerTest.kt
git commit -m "feat: add cursor controller with acceleration and clamping"
```

---

## Task 6: Input router

**Files:**
- Create: `app/src/main/java/com/tvkiosk/input/InputRouter.kt`
- Test: `app/src/test/java/com/tvkiosk/input/InputRouterTest.kt`

**Interfaces:**
- Consumes: `KeyPress`, `Direction`, `Mode`, `PageActions`, `ShellActions`, `BackPolicy`, `CursorController`
- Produces: `InputRouter(cursor, page, backPolicy, longPressMs, onModeChanged: (Mode) -> Unit)` with `fun handleKey(press: KeyPress): Boolean` and read-only `mode: Mode`

Key codes are the raw Android integers so this file needs no Android import: `DPAD_UP=19`, `DPAD_DOWN=20`, `DPAD_LEFT=21`, `DPAD_RIGHT=22`, `DPAD_CENTER=23`, `BACK=4`. All five were confirmed on the target device.

- [ ] **Step 1: Write the failing test**

```kotlin
package com.tvkiosk.input

import com.tvkiosk.cursor.CursorController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputRouterTest {

    private class FakePage(var back: Boolean = false) : PageActions {
        var goBackCalls = 0
        var enterCalls = 0
        val taps = mutableListOf<Pair<Float, Float>>()
        override fun canGoBack() = back
        override fun goBack() { goBackCalls++ }
        override fun sendEnter() { enterCalls++ }
        override fun tap(x: Float, y: Float) { taps.add(x to y) }
    }

    private class FakeShell : ShellActions {
        var exits = 0
        var warns = 0
        override fun exit() { exits++ }
        override fun warnBeforeExit() { warns++ }
    }

    private val page = FakePage()
    private val shell = FakeShell()
    private var clock = 0L
    private val modes = mutableListOf<Mode>()

    private fun router(): InputRouter {
        val cursor = CursorController(page, 24f, 6f, 90f).apply { setBounds(1000f, 500f) }
        val back = BackPolicy(page, shell, 2_000L) { clock }
        return InputRouter(cursor, page, back, longPressMs = 500L) { modes.add(it) }
    }

    private fun down(code: Int, at: Long, repeat: Int = 0) =
        KeyPress(code, isDown = true, eventTime = at, repeatCount = repeat)

    private fun up(code: Int, at: Long) =
        KeyPress(code, isDown = false, eventTime = at)

    private val UP = 19; private val DOWN = 20
    private val LEFT = 21; private val RIGHT = 22
    private val CENTER = 23; private val BACK = 4

    @Test fun focusModePassesArrowsThroughUnconsumed() {
        val r = router()
        assertFalse(r.handleKey(down(RIGHT, 0)))
        assertFalse(r.handleKey(down(UP, 10)))
        assertFalse(r.handleKey(down(DOWN, 20)))
        assertFalse(r.handleKey(down(LEFT, 30)))
    }

    @Test fun shortCenterInFocusModeSendsEnter() {
        val r = router()
        r.handleKey(down(CENTER, 0))
        assertTrue(r.handleKey(up(CENTER, 100)))
        assertEquals(1, page.enterCalls)
        assertEquals(Mode.FOCUS, r.mode)
    }

    @Test fun longCenterTogglesToCursorMode() {
        val r = router()
        r.handleKey(down(CENTER, 0))
        r.handleKey(up(CENTER, 600))
        assertEquals(Mode.CURSOR, r.mode)
        assertEquals(0, page.enterCalls)
        assertEquals(listOf(Mode.CURSOR), modes)
    }

    @Test fun longCenterAgainTogglesBackToFocus() {
        val r = router()
        r.handleKey(down(CENTER, 0)); r.handleKey(up(CENTER, 600))
        r.handleKey(down(CENTER, 1000)); r.handleKey(up(CENTER, 1600))
        assertEquals(Mode.FOCUS, r.mode)
        assertEquals(listOf(Mode.CURSOR, Mode.FOCUS), modes)
    }

    @Test fun cursorModeConsumesArrowsAndMovesPointer() {
        val r = router()
        r.handleKey(down(CENTER, 0)); r.handleKey(up(CENTER, 600))
        assertTrue(r.handleKey(down(RIGHT, 700)))
        r.handleKey(down(CENTER, 800)); r.handleKey(up(CENTER, 900))
        assertEquals(listOf(524f to 250f), page.taps)
    }

    @Test fun shortCenterInCursorModeTapsInsteadOfSendingEnter() {
        val r = router()
        r.handleKey(down(CENTER, 0)); r.handleKey(up(CENTER, 600))
        r.handleKey(down(CENTER, 700)); r.handleKey(up(CENTER, 800))
        assertEquals(0, page.enterCalls)
        assertEquals(1, page.taps.size)
    }

    @Test fun exactlyAtThresholdCountsAsLongPress() {
        val r = router()
        r.handleKey(down(CENTER, 0))
        r.handleKey(up(CENTER, 500))
        assertEquals(Mode.CURSOR, r.mode)
    }

    @Test fun shortBackInCursorModeReturnsToFocusWithoutExiting() {
        val r = router()
        r.handleKey(down(CENTER, 0)); r.handleKey(up(CENTER, 600))
        r.handleKey(down(BACK, 700)); r.handleKey(up(BACK, 800))
        assertEquals(Mode.FOCUS, r.mode)
        assertEquals(0, shell.exits)
    }

    @Test fun shortBackInFocusModeUsesHistory() {
        page.back = true
        val r = router()
        r.handleKey(down(BACK, 0))
        assertTrue(r.handleKey(up(BACK, 100)))
        assertEquals(1, page.goBackCalls)
    }

    @Test fun longBackForcesExit() {
        page.back = true
        val r = router()
        r.handleKey(down(BACK, 0))
        r.handleKey(up(BACK, 600))
        assertEquals(1, shell.exits)
    }

    @Test fun unknownKeysArePassedThrough() {
        val r = router()
        assertFalse(r.handleKey(down(85, 0)))   // MEDIA_PLAY_PAUSE
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

```bash
./gradlew :app:testDebugUnitTest --tests "com.tvkiosk.input.InputRouterTest"
```

Expected: FAIL — `Unresolved reference: InputRouter`

- [ ] **Step 3: Write the implementation**

```kotlin
package com.tvkiosk.input

import com.tvkiosk.cursor.CursorController

/**
 * Routes remote key presses to either Chromium or the cursor overlay.
 *
 * FOCUS mode is mostly restraint: arrow keys return false so they fall through
 * to Chromium's built-in spatial navigation, which was measured handling the
 * site chrome and cross-origin player controls correctly. Fighting it with an
 * injected focus manager was tried and is strictly worse.
 *
 * Key codes are raw Android integers so this class needs no Android import and
 * stays JVM-testable.
 */
class InputRouter(
    private val cursor: CursorController,
    private val page: PageActions,
    private val backPolicy: BackPolicy,
    private val longPressMs: Long,
    private val onModeChanged: (Mode) -> Unit,
) {
    var mode: Mode = Mode.FOCUS
        private set

    private var centerDownAt = 0L
    private var backDownAt = 0L

    fun handleKey(press: KeyPress): Boolean = when (press.code) {
        KEY_CENTER -> handleCenter(press)
        KEY_BACK -> handleBack(press)
        KEY_UP -> handleArrow(press, Direction.UP)
        KEY_DOWN -> handleArrow(press, Direction.DOWN)
        KEY_LEFT -> handleArrow(press, Direction.LEFT)
        KEY_RIGHT -> handleArrow(press, Direction.RIGHT)
        else -> false
    }

    /**
     * A press cannot be classified as short or long until release, and passing
     * the DOWN through immediately would make a long press both activate the
     * focused element and toggle the mode. So both edges are consumed and a
     * short press is replayed into the WebView on release.
     */
    private fun handleCenter(press: KeyPress): Boolean {
        if (press.isDown) {
            if (press.repeatCount == 0) centerDownAt = press.eventTime
            return true
        }
        if (press.eventTime - centerDownAt >= longPressMs) {
            setMode(if (mode == Mode.FOCUS) Mode.CURSOR else Mode.FOCUS)
        } else if (mode == Mode.CURSOR) {
            cursor.tapAtPointer()
        } else {
            page.sendEnter()
        }
        return true
    }

    private fun handleBack(press: KeyPress): Boolean {
        if (press.isDown) {
            if (press.repeatCount == 0) backDownAt = press.eventTime
            return true
        }
        if (press.eventTime - backDownAt >= longPressMs) {
            backPolicy.onLongBack()
        } else if (backPolicy.onShortBack(mode)) {
            setMode(Mode.FOCUS)
        }
        return true
    }

    private fun handleArrow(press: KeyPress, dir: Direction): Boolean {
        if (mode == Mode.FOCUS) return false   // let Chromium do the work
        if (press.isDown) cursor.move(dir, press.repeatCount)
        return true
    }

    private fun setMode(next: Mode) {
        if (next == mode) return
        mode = next
        onModeChanged(next)
    }

    private companion object {
        const val KEY_BACK = 4
        const val KEY_UP = 19
        const val KEY_DOWN = 20
        const val KEY_LEFT = 21
        const val KEY_RIGHT = 22
        const val KEY_CENTER = 23
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

```bash
./gradlew :app:testDebugUnitTest --tests "com.tvkiosk.input.InputRouterTest"
```

Expected: PASS, 11 tests.

- [ ] **Step 5: Run the whole unit suite**

```bash
./gradlew :app:testDebugUnitTest
```

Expected: PASS, 36 tests total across the five test classes.

- [ ] **Step 6: Commit**

```bash
git add app/src/main/java/com/tvkiosk/input/InputRouter.kt \
        app/src/test/java/com/tvkiosk/input/InputRouterTest.kt
git commit -m "feat: add input router with long-press mode toggle"
```

---

## Task 7: Cursor overlay view

**Files:**
- Create: `app/src/main/java/com/tvkiosk/cursor/CursorOverlayView.kt`

**Interfaces:**
- Consumes: nothing
- Produces: `CursorOverlayView(context: Context)` with `fun showAt(x: Float, y: Float)` and `fun hide()`

No unit test: this is pure rendering with no logic worth asserting. Its correctness is visual and gets checked in Task 11.

- [ ] **Step 1: Write the view**

```kotlin
package com.tvkiosk.cursor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/**
 * Draws the CURSOR-mode pointer. Deliberately logic-free.
 *
 * isFocusable and isClickable are false and must stay false: this view sits on
 * top of the WebView, and if it could take focus it would silently steal it
 * from the page and break FOCUS mode entirely.
 */
class CursorOverlayView(context: Context) : View(context) {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 34, 211, 238)
        style = Paint.Style.FILL
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
        setShadowLayer(6f, 0f, 2f, Color.argb(160, 0, 0, 0))
    }

    private val radius = 14f * resources.displayMetrics.density
    private var px = -1f
    private var py = -1f

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        isClickable = false
        setLayerType(LAYER_TYPE_SOFTWARE, null)   // required for setShadowLayer
        visibility = GONE
    }

    fun showAt(x: Float, y: Float) {
        px = x
        py = y
        if (visibility != VISIBLE) visibility = VISIBLE
        invalidate()
    }

    fun hide() {
        visibility = GONE
    }

    override fun onDraw(canvas: Canvas) {
        if (px < 0f) return
        canvas.drawCircle(px, py, radius, fill)
        canvas.drawCircle(px, py, radius, ring)
    }
}
```

- [ ] **Step 2: Verify it compiles**

```bash
./gradlew :app:assembleDebug
```

Expected: build succeeds.

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/tvkiosk/cursor/CursorOverlayView.kt
git commit -m "feat: add cursor overlay view"
```

---

## Task 8: WebView host

**Files:**
- Create: `app/src/main/java/com/tvkiosk/web/WebViewHost.kt`

**Interfaces:**
- Consumes: `AppConfig`, `HostRules`, `RecoveryTracker`, `PageActions`
- Produces:
  - `WebViewHost(context, container, callbacks: Callbacks)` implementing `PageActions`
  - `interface Callbacks { onProgress(percent: Int); onMainFrameError(); onFatal(); onFullscreen(view: View?) }`
  - `fun load(url: String)`, `fun webView(): WebView`, `fun onPause()`, `fun onResume()`, `fun destroy()`, `fun saveState(b: Bundle)`, `fun restoreState(b: Bundle): Boolean`

No unit test: every line touches Android framework classes. Its policy was extracted into `HostRules` and `RecoveryTracker`, which are tested. Behaviour is verified in Task 11.

- [ ] **Step 1: Write the host**

```kotlin
package com.tvkiosk.web

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.tvkiosk.AppConfig
import com.tvkiosk.BuildConfig
import com.tvkiosk.input.PageActions
import android.os.SystemClock
import android.view.MotionEvent
import java.io.ByteArrayInputStream

/**
 * Owns the WebView and every Android-facing callback.
 *
 * It owns *construction*, not just a reference, because recovering from a dead
 * renderer requires discarding the corpse and building a fresh one.
 */
class WebViewHost(
    private val context: Context,
    private val container: ViewGroup,
    private val callbacks: Callbacks,
) : PageActions {

    interface Callbacks {
        fun onProgress(percent: Int)
        fun onMainFrameError()
        fun onFatal()
        /** Non-null when entering fullscreen video, null when leaving. */
        fun onFullscreen(view: View?)
    }

    private var web: WebView = build()
    private var lastKnownUrl: String = AppConfig.TARGET_URL
    private var fullscreenView: View? = null

    private val recoveries = RecoveryTracker(
        maxRecoveries = AppConfig.MAX_RECOVERIES,
        windowMs = AppConfig.RECOVERY_WINDOW_MS,
        now = { SystemClock.uptimeMillis() },
    )

    fun webView(): WebView = web

    fun load(url: String) {
        lastKnownUrl = url
        web.loadUrl(url)
    }

    // ---------- PageActions ----------

    override fun canGoBack(): Boolean = web.canGoBack()

    override fun goBack() = web.goBack()

    override fun sendEnter() {
        val t = SystemClock.uptimeMillis()
        web.dispatchKeyEvent(
            android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, 23, 0)
        )
        web.dispatchKeyEvent(
            android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_UP, 23, 0)
        )
    }

    override fun tap(x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        // ACTION_UP carries a later eventTime: a zero-duration gesture reads as
        // a blip and some handlers discard it.
        dispatchAndRecycle(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        dispatchAndRecycle(MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_UP, x, y, 0))
    }

    private fun dispatchAndRecycle(e: MotionEvent) {
        web.dispatchTouchEvent(e)
        e.recycle()
    }

    // ---------- lifecycle ----------

    fun onPause() {
        web.onPause()
        // Process-global, not per-WebView. Correct here because there is exactly
        // one WebView. Do not "fix" this to a per-instance call: without it,
        // video audio keeps playing over the launcher after HOME.
        web.pauseTimers()
    }

    fun onResume() {
        web.onResume()
        web.resumeTimers()
    }

    fun destroy() {
        container.removeView(web)   // must precede destroy() or the Activity leaks
        web.destroy()
    }

    fun saveState(b: Bundle) {
        web.saveState(b)
    }

    fun restoreState(b: Bundle): Boolean = web.restoreState(b) != null

    // ---------- construction ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun build(): WebView {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        CookieManager.getInstance().setAcceptCookie(true)

        val w = WebView(context)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // Lets the player start itself, which may make the non-focusable
            // centre play overlay irrelevant.
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
            userAgentString = AppConfig.DESKTOP_UA
            // A TV has no tab UI, so a popup is unrecoverable. Block the class.
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
        }
        w.isFocusable = true
        w.isFocusableInTouchMode = true
        w.webViewClient = client()
        w.webChromeClient = chrome()

        container.addView(
            w,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        return w
    }

    private fun client() = object : WebViewClient() {

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            // Subframes load freely. The player is a cross-origin iframe on
            // another host; blocking it would disable playback.
            if (!request.isForMainFrame) return false
            return HostRules.shouldBlockMainFrameNav(
                request.url.host.orEmpty(),
                AppConfig.HOST,
            )
        }

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            val host = request.url.host.orEmpty()
            if (host in AppConfig.BLOCKED_HOSTS) {
                return WebResourceResponse(
                    "text/plain",
                    "utf-8",
                    ByteArrayInputStream(ByteArray(0)),
                )
            }
            return null
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            // Recorded on every commit because a dead WebView cannot be queried.
            lastKnownUrl = url
        }

        override fun onPageFinished(view: WebView, url: String) {
            injectFocusVisibilityCss(view)
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            // Without this guard a single failed ad request blanks the app.
            if (!request.isForMainFrame) return
            callbacks.onMainFrameError()
        }

        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail,
        ): Boolean {
            if (!recoveries.recordAndShouldRetry()) {
                callbacks.onFatal()
                return true      // returning false crashes the app
            }
            rebuild()
            return true
        }
    }

    private fun chrome() = object : WebChromeClient() {

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            callbacks.onProgress(newProgress)
        }

        // Returning false denies the popup outright.
        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: android.os.Message?,
        ): Boolean = false

        override fun onShowCustomView(view: View, callback: CustomViewCallback?) {
            fullscreenView = view
            callbacks.onFullscreen(view)
        }

        override fun onHideCustomView() {
            fullscreenView = null
            callbacks.onFullscreen(null)
        }

        override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
            if (BuildConfig.DEBUG) {
                android.util.Log.d("KIOSK", "JS ${cm.message()}")
            }
            return true
        }
    }

    /**
     * Default focus rings are 1-2px and frequently invisible across a room.
     * This runs in the top frame regardless of its origin; cross-origin child
     * frames are unreachable and keep their own styling.
     */
    private fun injectFocusVisibilityCss(view: WebView) {
        val js = """
            (function(){
              if (document.getElementById('__kiosk_focus_css')) return;
              var s = document.createElement('style');
              s.id = '__kiosk_focus_css';
              s.textContent =
                ':focus, :focus-visible {' +
                '  outline: 4px solid #22d3ee !important;' +
                '  outline-offset: 3px !important;' +
                '}';
              document.head.appendChild(s);
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    private fun rebuild() {
        val restoreTo = lastKnownUrl
        container.removeView(web)
        web.destroy()
        web = build()
        web.loadUrl(restoreTo)
        web.requestFocus()
    }
}
```

- [ ] **Step 2: Verify it compiles**

```bash
./gradlew :app:assembleDebug
```

Expected: build succeeds.

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/tvkiosk/web/WebViewHost.kt
git commit -m "feat: add WebView host with confinement, popup denial, and renderer recovery"
```

---

## Task 9: Status view for splash and errors

**Files:**
- Create: `app/src/main/java/com/tvkiosk/ui/StatusView.kt`

**Interfaces:**
- Consumes: string resources from Task 1
- Produces: `StatusView(context)` with `fun showLoading()`, `fun showError(message: String, onRetry: () -> Unit)`, `fun hide()`

- [ ] **Step 1: Write the view**

```kotlin
package com.tvkiosk.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.tvkiosk.R

/**
 * Full-screen splash and error states.
 *
 * The Retry button must be focusable: an error screen a remote cannot reach is
 * a dead end that forces a force-quit.
 */
class StatusView(context: Context) : LinearLayout(context) {

    private val spinner = ProgressBar(context)
    private val label = TextView(context).apply {
        setTextColor(Color.WHITE)
        textSize = 20f
        gravity = Gravity.CENTER
    }
    private val retry = Button(context).apply {
        text = context.getString(R.string.retry)
        isFocusable = true
        isFocusableInTouchMode = true
        visibility = GONE
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(Color.parseColor("#0D0D14"))
        val pad = (24 * resources.displayMetrics.density).toInt()
        setPadding(pad, pad, pad, pad)
        addView(spinner)
        addView(label)
        addView(retry)
    }

    fun showLoading() {
        visibility = VISIBLE
        spinner.visibility = VISIBLE
        retry.visibility = GONE
        label.text = context.getString(R.string.loading)
    }

    fun showError(message: String, onRetry: () -> Unit) {
        visibility = VISIBLE
        spinner.visibility = GONE
        label.text = message
        retry.visibility = VISIBLE
        retry.setOnClickListener { onRetry() }
        retry.requestFocus()
    }

    fun hide() {
        visibility = View.GONE
    }
}
```

- [ ] **Step 2: Verify it compiles**

```bash
./gradlew :app:assembleDebug
```

Expected: build succeeds.

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/tvkiosk/ui/StatusView.kt
git commit -m "feat: add status view for splash and error states"
```

---

## Task 10: MainActivity wiring and lifecycle

**Files:**
- Modify: `app/src/main/java/com/tvkiosk/MainActivity.kt` (replace the Task 1 placeholder entirely)

**Interfaces:**
- Consumes: everything from Tasks 2–9
- Produces: a working app

- [ ] **Step 1: Replace MainActivity**

```kotlin
package com.tvkiosk

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import com.tvkiosk.cursor.CursorController
import com.tvkiosk.cursor.CursorOverlayView
import com.tvkiosk.input.BackPolicy
import com.tvkiosk.input.InputRouter
import com.tvkiosk.input.KeyPress
import com.tvkiosk.input.Mode
import com.tvkiosk.input.ShellActions
import com.tvkiosk.ui.StatusView
import com.tvkiosk.web.WebViewHost

class MainActivity : Activity(), WebViewHost.Callbacks, ShellActions {

    private lateinit var root: FrameLayout
    private lateinit var fullscreenHolder: FrameLayout
    private lateinit var overlay: CursorOverlayView
    private lateinit var status: StatusView
    private lateinit var host: WebViewHost
    private lateinit var cursor: CursorController
    private lateinit var router: InputRouter

    private val main = Handler(Looper.getMainLooper())
    private val loadTimeout = Runnable {
        status.showError(getString(R.string.error_retryable)) { reload() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        root = FrameLayout(this)
        setContentView(root)

        // z-order: WebView (added by host) -> fullscreen video -> cursor -> status
        host = WebViewHost(this, root, this)

        fullscreenHolder = FrameLayout(this).apply { visibility = View.GONE }
        root.addView(fullscreenHolder, matchParent())

        overlay = CursorOverlayView(this)
        root.addView(overlay, matchParent())

        status = StatusView(this)
        root.addView(status, matchParent())

        cursor = CursorController(
            page = host,
            baseStep = dp(AppConfig.CURSOR_STEP_BASE_DP),
            accelStep = dp(AppConfig.CURSOR_STEP_ACCEL_DP),
            maxStep = dp(AppConfig.CURSOR_STEP_MAX_DP),
        )
        router = InputRouter(
            cursor = cursor,
            page = host,
            backPolicy = BackPolicy(
                page = host,
                shell = this,
                doubleTapWindowMs = AppConfig.BACK_DOUBLE_TAP_WINDOW_MS,
                now = { android.os.SystemClock.uptimeMillis() },
            ),
            longPressMs = android.view.ViewConfiguration.getLongPressTimeout().toLong(),
            onModeChanged = ::onModeChanged,
        )

        root.post { cursor.setBounds(root.width.toFloat(), root.height.toFloat()) }

        status.showLoading()
        main.postDelayed(loadTimeout, AppConfig.LOAD_TIMEOUT_MS)

        val restored = savedInstanceState != null && host.restoreState(savedInstanceState)
        if (!restored) host.load(AppConfig.TARGET_URL)
    }

    private fun matchParent() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private fun reload() {
        status.showLoading()
        main.removeCallbacks(loadTimeout)
        main.postDelayed(loadTimeout, AppConfig.LOAD_TIMEOUT_MS)
        host.load(AppConfig.TARGET_URL)
    }

    private fun onModeChanged(mode: Mode) {
        if (mode == Mode.CURSOR) {
            overlay.showAt(cursor.x, cursor.y)
            Toast.makeText(this, "Cursor mode", Toast.LENGTH_SHORT).show()
        } else {
            overlay.hide()
            host.webView().requestFocus()
        }
    }

    // ---------- input ----------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val press = KeyPress(
            code = event.keyCode,
            isDown = event.action == KeyEvent.ACTION_DOWN,
            eventTime = event.eventTime,
            repeatCount = event.repeatCount,
        )
        if (router.handleKey(press)) {
            if (router.mode == Mode.CURSOR) overlay.showAt(cursor.x, cursor.y)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------- WebViewHost.Callbacks ----------

    override fun onProgress(percent: Int) {
        // Not onPageFinished: SPAs fire that late, leaving a spinner over a
        // page that is already usable.
        if (percent >= AppConfig.SPLASH_DISMISS_PROGRESS) {
            main.removeCallbacks(loadTimeout)
            status.hide()
            host.webView().requestFocus()
        }
    }

    override fun onMainFrameError() {
        main.removeCallbacks(loadTimeout)
        status.showError(getString(R.string.error_retryable)) { reload() }
    }

    override fun onFatal() {
        main.removeCallbacks(loadTimeout)
        status.showError(getString(R.string.error_fatal)) { reload() }
    }

    override fun onFullscreen(view: View?) {
        if (view == null) {
            fullscreenHolder.removeAllViews()
            fullscreenHolder.visibility = View.GONE
        } else {
            fullscreenHolder.addView(view, matchParent())
            fullscreenHolder.visibility = View.VISIBLE
            fullscreenHolder.requestFocus()
        }
    }

    // ---------- ShellActions ----------

    override fun exit() = finishAndRemoveTask()

    override fun warnBeforeExit() {
        Toast.makeText(this, R.string.press_back_again, Toast.LENGTH_SHORT).show()
    }

    // ---------- lifecycle ----------

    override fun onPause() {
        host.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        host.onResume()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        host.saveState(outState)
    }

    override fun onDestroy() {
        main.removeCallbacks(loadTimeout)
        host.destroy()
        super.onDestroy()
    }
}
```

- [ ] **Step 2: Run the full unit suite to confirm nothing regressed**

```bash
./gradlew :app:testDebugUnitTest
```

Expected: PASS, 36 tests.

- [ ] **Step 3: Build and install**

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew assembleDebug
adb connect <tv-ip>:<port>
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.tvkiosk/.MainActivity
```

Expected: app launches, splash appears, then the site loads. With `HOST` still
`example.invalid` the error view appears instead — that is correct behaviour and
proves the error path works.

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/com/tvkiosk/MainActivity.kt
git commit -m "feat: wire MainActivity with lifecycle, splash, and error handling"
```

---

## Task 11: Device verification

**Files:** none. This task produces a filled-in checklist, committed as a doc.

**Interfaces:**
- Consumes: the installed app from Task 10
- Produces: `docs/superpowers/plans/2026-08-17-device-verification.md` with results

Set `AppConfig.HOST` to the real host before starting. Method is the harness already validated during the spike.

- [ ] **Step 1: Set the real host and reinstall**

```bash
# Edit AppConfig.HOST to the real target host, then:
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am force-stop com.tvkiosk
adb logcat -c
adb shell am start -n com.tvkiosk/.MainActivity
```

- [ ] **Step 2: Verify the app appears in the TV launcher**

Press HOME on the remote and confirm "TV Kiosk" is present with its banner.
Expected: visible. If absent, `touchscreen required="false"` or the
`LEANBACK_LAUNCHER` category is wrong.

- [ ] **Step 3: Check the five deferred items from spec §11**

Drive with `adb shell input keyevent` and capture with
`adb exec-out screencap -p > shot.png`.

| Item | How | Record |
|---|---|---|
| Text legible at 10 feet | Screenshot the home grid, view at distance | Needs `textZoom`? value |
| Desktop UA layout | Confirm horizontal poster rows, not a mobile column | ok / switch to mobile UA |
| Long-press OK survives | Hold OK ~700ms, confirm "Cursor mode" toast | works / claimed by system |
| Centre play overlay | Open a title, press OK in FOCUS mode | plays / needs cursor |
| Threshold tuning | Note splash flash, cursor speed feel | adjusted values |

- [ ] **Step 4: Check focus navigation on the real site**

```bash
adb shell 'for i in 1 2 3 4 5 6 7 8; do input keyevent 22; sleep 0.6; done'
adb exec-out screencap -p > /tmp/row.png
```

Expected: the cyan focus ring steps along a poster row, one poster per press.
Record any element that traps focus or is skipped.

- [ ] **Step 5: Check the player**

Open a title, start playback, then traverse the control bar:

```bash
adb shell 'for i in 1 2 3 4 5; do input keyevent 22; sleep 0.6; done'
```

Expected: focus moves across the player's controls. Confirm OK toggles
play/pause and the seekbar responds to left/right.

- [ ] **Step 6: Check popup blocking, back, and audio**

- Trigger an ad/popup and confirm no new window appears
- Press BACK repeatedly: confirm history navigation, then the exit warning toast, then exit on a second press
- Hold BACK: confirm immediate exit
- Start playback, press HOME: **confirm audio stops** (the `pauseTimers()` check)
- Enter fullscreen video: confirm it fills the screen and BACK leaves it

- [ ] **Step 7: Write up and commit the results**

```bash
git add docs/superpowers/plans/2026-08-17-device-verification.md
git commit -m "docs: record device verification results"
```

---

## Self-Review

**Spec coverage:** §4 architecture → Tasks 2–10. §5 input layer → Tasks 4, 5, 6, 10. §6 WebView config → Task 8. §7 lifecycle/recovery → Tasks 3, 8, 9, 10. §8 configuration → Task 2. §9 manifest → Task 1. §10 testing → Tasks 2–6 (unit) and 11 (device). §11 deferred items → Task 11 Step 3. §12 risks → mitigations live in Tasks 3, 6, 8. No gaps found.

**Placeholder scan:** No TBD/TODO. `AppConfig.HOST = "example.invalid"` is an intentional documented default replaced in Task 11 Step 1, not a placeholder. `BLOCKED_HOSTS` ships empty by design.

**Type consistency:** `PageActions` has exactly `canGoBack`/`goBack`/`sendEnter`/`tap` in Task 4 and is implemented with those four in Task 8; fakes in Tasks 4, 5, 6 match. `CursorController` exposes `x`/`y`/`setBounds`/`move`/`tapAtPointer`, used consistently in Tasks 6 and 10. `InputRouter.handleKey(KeyPress): Boolean` and `mode` match across Tasks 6 and 10. `WebViewHost.Callbacks` has four methods, all four overridden in Task 10.

**Deliberate omission:** `CursorOverlayView` and `StatusView` have no unit tests. Both are pure rendering; asserting on them would test the framework, not this code. Verified visually in Task 11.
