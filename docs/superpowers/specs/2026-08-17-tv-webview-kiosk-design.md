# Android TV WebView Kiosk — Design

**Date:** 2026-08-17
**Status:** Design approved, awaiting implementation plan
**Target device:** Chromecast with Google TV 4K (`sabrina`), Android 14 / SDK 34, WebView 150.0.7871, 1.98 GB RAM

---

## 1. Goal

A native Android TV application that renders a single third-party website full-screen and makes it
fully operable with the Chromecast remote, so that it reads as a native TV app rather than a browser.

The site is a streaming catalog whose structure follows this information architecture:

| Route | Content |
|---|---|
| `/home` | Hero carousel, provider chips, ~10 horizontally-scrolling poster rows |
| `/movie/{id}` | Backdrop hero, title, Play + Watchlist actions, cast row, recommendations row |
| `/tv/{id}` | As above, plus an Episodes block with season selector |
| `/search/{query}` | Search results grid |
| `/watch/...` | Player page: title header, server selector, embedded player in a cross-origin iframe |
| `/watchlist`, `/settings` | Saved items, preferences |

It is a Next.js App Router SPA served over HTTPS behind Cloudflare. Video plays via a
**cross-origin `<iframe>`** containing a third-party player with a conventional HTML5 control bar
(play, seek, time, CC, settings, fullscreen).

### Constraints

- The site cannot be modified. No cooperation from the other end is available.
- No JSON API is available. The app consumes rendered web content only.
- The target host is not recorded in this document; it lives in one constant (§8).

---

## 2. Evidence base

Every architectural decision below rests on measurements taken on the actual target device via a
throwaway diagnostic app (`~/AndroidStudioProjects/dpad_webview_spike`). This section records what
was measured, because several findings contradict the prevailing public guidance on Flutter and
Android TV WebViews, and future readers will otherwise reasonably doubt them.

| Question | Result | Evidence |
|---|---|---|
| Do D-pad keycodes reach page JavaScript? | **Yes, lossless** | 30 Android keydowns → 30 JS keydowns |
| Keycode translation | Standard | 19/20/21/22/23 → `ArrowUp`/`Down`/`Left`/`Right`/`Enter` (38/40/37/39/13) |
| Horizontal focus traversal (poster rows) | **Works** | btn1→2→3→4 and back, one press per move |
| Same-origin iframe: keys delivered inside? | **Yes** | 63 keydowns observed inside the frame |
| Cross-origin iframe: keys delivered inside? | **Yes** | `XORIGIN keydown` logged from a different host |
| Cross-origin iframe: focus reaches inner buttons? | **Yes** | focus landed on the player's play button |
| Cross-origin iframe: does OK fire click handlers? | **Yes** | handler executed and logged |
| Cross-origin iframe: full control-bar traversal? | **Yes, all six** | play → back10 → fwd10 → cc → gear → fs |
| Is `allow="spatial-navigation *"` required? | **No** | identical behaviour with and without |
| Media keys | Delivered | code 85 → `MediaPlayPause` (179) |
| Focus trap risk in cross-origin frames | None observed | focus escaped to the following element |
| Does a focused `<video>` respond to keys? | **No** | the one real limitation |

### Consequences

1. **Chromium's built-in spatial navigation is sufficient.** No injected JavaScript focus manager is
   needed. Earlier plans assumed one was mandatory; the measurements show the correct approach is to
   stay out of the browser's way. This is the single largest simplification in the design.
2. **The cross-origin boundary is not a barrier** to keys, focus, or activation. It only blocks DOM
   *inspection* from the parent.
3. **Players are driven through their control buttons, not the `<video>` element.** The video element
   accepts focus and then ignores Enter and arrows. Control buttons and range inputs behave normally.
4. Two prior conclusions were wrong and are recorded here so they are not re-derived: that D-pad
   navigation in a WebView is unworkable, and that cross-origin player frames cannot be driven.

### Known gap

Tab-order testing of the real site in desktop Chrome showed the player's controls are properly
focusable **once playback has started**, but the large centre play overlay appears **not** to be
focusable — it is most likely a `div` with a click handler and no `tabindex`. Focus navigation alone
therefore cannot start playback. §4 addresses this.

---

## 3. Non-goals

- No native rendering of catalog data. Without an API this would require scraping RSC payloads, which
  is too brittle to maintain.
- No stream extraction, URL capture, or native playback. Playback stays inside the site's own player.
- No browser affordances: no address bar, tabs, bookmarks, or history UI. Single-site kiosk only.
- No multi-site support, and no settings screen. Scope is deliberately option A: boot into the site,
  full-screen, no chrome.
- No automated UI tests against the live site (§7 explains why).

---

## 4. Architecture

```
MainActivity                  thin: composition + lifecycle only
├── AppConfig                 target URL + tunables, single source
├── WebViewHost               all WebView settings & callbacks; implements PageActions
│     ├── WebViewClient       navigation confinement, errors, renderer death
│     └── WebChromeClient     fullscreen video, popup denial, console
├── InputRouter               mode state + key routing
│     └── BackPolicy          history → double-tap → exit
└── CursorLayer
      ├── CursorController    position math + synthetic tap dispatch
      └── CursorOverlayView   draws the pointer; no logic
```

`MainActivity` wires the graph and forwards key events. It holds no policy. The spike's single-class
`MainActivity` became difficult to reason about at ~150 lines, which does not scale here.

### Testability seams

Two boundaries exist specifically so the interesting logic can be tested on the JVM without a device:

```kotlin
// Translated at the Activity boundary. InputRouter never sees an Android class.
data class KeyPress(
    val code: Int,
    val isDown: Boolean,
    val eventTime: Long,
    val repeatCount: Int,
)

// Implemented by WebViewHost; faked in tests.
interface PageActions {
    fun canGoBack(): Boolean
    fun goBack()
    fun sendEnter()
    fun tap(x: Float, y: Float)
}
```

`BackPolicy` and the crash-loop guard additionally take an injected `now: () -> Long` so tests control
time rather than sleeping.

### Input mode

```kotlin
enum class Mode { FOCUS, CURSOR }

class InputRouter(
    private val cursor: CursorController,
    private val page: PageActions,
    private val onExit: () -> Unit,
    private val now: () -> Long,
) {
    fun handleKey(press: KeyPress): Boolean  // true = consumed
}
```

**FOCUS is the default and is mostly restraint.** Arrow keys return `false` — deliberately unhandled,
so they fall through to Chromium's spatial navigation. Media keys also pass through. Only BACK and the
mode toggle are intercepted.

**CURSOR is the fallback** for elements that resist focus, primarily the centre play overlay. Arrows
move a pointer overlay; OK dispatches a synthetic tap at the pointer position via
`WebView.dispatchTouchEvent`. This is real input injected below the web layer, so it requires neither
focusability nor DOM access, and the origin boundary is irrelevant to it.

**Mode toggle: long-press OK (~500ms).** The CCwGTV remote has no menu key or spare button and the
Assistant key is claimed by the system, so a hold gesture is the only discoverable option available.

---

## 5. Input layer

### Key map (all confirmed on device)

| Android | Code | Reaches page as |
|---|---|---|
| `DPAD_UP` / `DOWN` / `LEFT` / `RIGHT` | 19–22 | `ArrowUp` / `Down` / `Left` / `Right` (38/40/37/39) |
| `DPAD_CENTER` | 23 | `Enter` (13) |
| `MEDIA_PLAY_PAUSE` | 85 | `MediaPlayPause` (179) |
| `BACK` | 4 | never forwarded to the page |

### Long-press discrimination

A press cannot be classified until release, but a *short* press must still reach the page. Passing the
first `ACTION_DOWN` through immediately is not viable: a long press would then both activate the
focused element and toggle the mode.

`DPAD_CENTER` and `BACK` are therefore **consumed on the way down and resolved on release**:

```kotlin
KEYCODE_DPAD_CENTER -> if (press.isDown) {
    centerDownAt = press.eventTime
    true
} else {
    val held = press.eventTime - centerDownAt
    when {
        held >= longPressMs -> toggleMode()
        mode == Mode.CURSOR -> cursor.tapAtPointer()
        else -> page.sendEnter()      // replay a fresh DOWN+UP into the WebView
    }
    true
}
```

`longPressMs` is `ViewConfiguration.getLongPressTimeout()` (500ms), not a literal. The replay costs
roughly 100ms on a normal press, which is within human tolerance, and the spike confirmed
`dispatchKeyEvent` produces genuine trusted events.

### Cursor movement

```
step = min(BASE + repeatCount * ACCEL, MAX)     // BASE 24dp, ACCEL 6dp, MAX 90dp
```

Acceleration off `repeatCount` gives precise single-press nudges and fast travel when held. Position
clamps to WebView bounds and persists across mode toggles, starting centred.

### Synthetic tap

```kotlin
val t = SystemClock.uptimeMillis()
dispatch(MotionEvent.obtain(t, t,      ACTION_DOWN, x, y, 0))
dispatch(MotionEvent.obtain(t, t + 50, ACTION_UP,   x, y, 0))
```

Three requirements: times come from `uptimeMillis` (not wall clock); `ACTION_UP` carries a later
`eventTime` or the gesture reads as a zero-duration blip that some handlers discard; events are
recycled after dispatch.

### Back policy

| Condition | Action |
|---|---|
| Mode is CURSOR | Return to FOCUS. Never exits from cursor mode. |
| `canGoBack()` | `goBack()` |
| Second BACK within 2s | Exit |
| Otherwise | Toast: press back again to exit; record timestamp |
| **Long-press BACK** | **Force exit immediately, regardless of history** |

Long-press BACK is load-bearing rather than a convenience. A Next.js SPA pushes history entries
continuously, so `canGoBack()` will be true almost always and the double-tap rule may be unreachable
in normal use. Long-press guarantees an escape.

### Deliberately excluded

**Edge-scrolling in cursor mode.** Cursor mode exists to press things focus cannot reach, which are on
screen by definition. Focus mode handles browsing, and Chromium scrolls focused elements into view
itself. A second scroll mechanism is speculative and can be added if evidence demands it.

---

## 6. WebView configuration

### Settings

```kotlin
javaScriptEnabled = true
domStorageEnabled = true                       // SPA state and theme persistence
mediaPlaybackRequiresUserGesture = false       // permits the player to start itself
useWideViewPort = true
loadWithOverviewMode = true
cacheMode = LOAD_DEFAULT
userAgentString = AppConfig.DESKTOP_UA
CookieManager.setAcceptCookie(true)
WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
```

`mediaPlaybackRequiresUserGesture = false` is directly relevant to the centre-play-overlay gap: if the
player can start itself, the non-focusable overlay may never need pressing.

### Desktop user agent

Overridden to a desktop UA. The default WebView UA yields the site's mobile layout — a single vertical
column. The desktop layout is horizontal poster carousels, which matches the TV paradigm and the
left/right traversal the spike proved works well. One constant to change if this proves wrong.

### Injected CSS: focus visibility

`evaluateJavascript` executes in the **top frame regardless of its origin**, so the app can style the
site's own page. Only cross-origin *child* frames are unreachable. One injection is worth making:

```css
:focus, :focus-visible {
  outline: 4px solid #22d3ee !important;
  outline-offset: 3px !important;
}
```

Default focus rings are 1–2px and frequently invisible across a room. Without this, the user often
cannot tell where focus is. This does not fight the browser; it makes the browser's own work visible.

### Popups and ad overlays: denied

```kotlin
settings.setSupportMultipleWindows(false)
settings.javaScriptCanOpenWindowsAutomatically = false
// WebChromeClient.onCreateWindow → return false
```

The site is expected to attempt popunders and interstitials. A TV has no tab UI, so there is no way to
recover from one; blocking the class outright is the only workable kiosk policy.

### Navigation confinement

```kotlin
override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
    if (!request.isForMainFrame) return false        // iframes load freely
    return !isOwnHost(request.url.host.orEmpty())    // block off-host top-level nav
}

// Exact match or a true subdomain. A bare endsWith() would wrongly accept
// "evilexample.invalid" for HOST "example.invalid".
private fun isOwnHost(host: String) =
    host == AppConfig.HOST || host.endsWith(".${AppConfig.HOST}")
```

The `isForMainFrame` guard is essential: **the player iframe is on a different host and must not be
blocked.** Only top-level navigations are confined, so an ad click cannot strand the app on a landing
page with no back affordance.

### Request filtering

A small host blocklist in `shouldInterceptRequest` returns an empty response for known ad and tracker
domains, reducing memory pressure and junk requests on a 2 GB device. The list starts near-empty and
gains entries only for domains observed causing problems, since over-blocking can break a page.

### Fullscreen video

`onShowCustomView` / `onHideCustomView` must be implemented or fullscreen silently fails. The custom
view is added to a container above the WebView. Z-order is therefore:

```
WebView  →  fullscreen video container  →  CursorOverlayView
```

The cursor must remain the topmost layer so it stays usable during fullscreen playback.

---

## 7. Lifecycle and error recovery

### Cold start

A native loading view (logo and spinner) is shown from `onCreate` and dismissed at
`onProgressChanged >= 80`, **not** at `onPageFinished` — SPAs fire that late, which would leave a
spinner covering an already-usable page. A 20s load timeout falls through to the error view so a hung
request cannot leave the splash up indefinitely.

### Pause and resume

```kotlin
override fun onPause()  { webView.onPause(); webView.pauseTimers();  super.onPause() }
override fun onResume() { super.onResume(); webView.onResume(); webView.resumeTimers() }
```

Both calls are required. `onPause()` halts rendering; `pauseTimers()` halts JS timers. Omitting either
means video audio continues playing over the launcher after HOME is pressed, which is the most
recognisable way a WebView shell reveals itself as not a native app.

`pauseTimers()` is process-global, not per-WebView. Harmless with exactly one WebView, but it warrants
a code comment so it is not "corrected" later.

`onDestroy` removes the WebView from its parent **before** calling `destroy()`, or the Activity leaks.

### Screen-on

`FLAG_KEEP_SCREEN_ON` is held for the entire resumed lifetime. Playback cannot be detected inside a
cross-origin iframe — no DOM access, and `WebChromeClient` exposes no playback callback — so gating
the flag on playback is not available. Holding it unconditionally is marginally wasteful when idle and
entirely acceptable on a mains-powered dongle; the alternative is the screen dimming mid-film.

### Renderer death

```kotlin
override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
    if (recoveries.tooManyRecently()) { showError(FATAL); return true }
    webViewHost.rebuild(restoreUrl = lastKnownUrl)
    return true                      // returning false crashes the app
}
```

On a 2 GB device running a heavy SPA the renderer will occasionally be OOM-killed. Unhandled this is a
hard crash; handled it is a reload the user reads as a hiccup. This is the highest-value defence in the
app, and the reason `WebViewHost` owns WebView construction rather than `MainActivity` holding one
instance for its lifetime.

- **Crash-loop guard:** more than 3 recoveries within 60s stops rebuilding and shows the error view.
- **`lastKnownUrl`** is recorded on every committed navigation, because a dead WebView cannot be
  queried. Next.js uses real URLs, so this restores the actual route rather than the home page.

Playback position is lost across a renderer death. This is accepted: reading a resume point from a
cross-origin player is not possible.

### Error view

A native error screen with a **focusable** Retry button. Focusability is the point — an error screen
unreachable by remote is a dead end requiring a force-quit.

```kotlin
override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
    if (!request.isForMainFrame) return    // critical
    showError(RETRYABLE)
}
```

Without that guard a single failed ad request blanks the whole app. On a site with third-party requests
failing routinely this would fire constantly. Only main-frame failures are real failures.

### State and exit

`onSaveInstanceState` calls `webView.saveState(bundle)`, restored in `onCreate`, preserving history if
the Activity is killed in the background. The manifest retains
`configChanges="orientation|screenSize|keyboardHidden"`.

Exit uses `finishAndRemoveTask()` so a force-exit leaves no stale recents entry.

### Memory

Mitigation is deliberately limited to renderer recovery plus request filtering. Cache-clearing on
`onTrimMemory` is **not** included: clearing mid-session slows the app precisely when it is already
struggling, trading a visible problem for a worse one. If on-device profiling shows a genuine need, it
can be added with evidence behind it.

---

## 8. Configuration

All site-specific and tunable values live in one file, so the target host appears exactly once:

```kotlin
object AppConfig {
    const val HOST = "example.invalid"                  // replace with the target host
    const val TARGET_URL = "https://$HOST/home"

    // Desktop UA so the site serves its horizontal-carousel layout rather than
    // the mobile single-column one. Version is pinned deliberately: it does not
    // track the device's real WebView, and does not need to.
    const val DESKTOP_UA =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    const val BACK_DOUBLE_TAP_WINDOW_MS = 2_000L
    const val LOAD_TIMEOUT_MS = 20_000L
    const val SPLASH_DISMISS_PROGRESS = 80

    const val CURSOR_STEP_BASE_DP = 24
    const val CURSOR_STEP_ACCEL_DP = 6
    const val CURSOR_STEP_MAX_DP = 90

    const val MAX_RECOVERIES = 3
    const val RECOVERY_WINDOW_MS = 60_000L

    val BLOCKED_HOSTS = setOf<String>()                 // grows only from observed problems
}
```

`HOST` ships as `example.invalid` and is replaced at build time by the operator. No other file
references the target site.

---

## 9. Manifest requirements

```xml
<uses-permission android:name="android.permission.INTERNET" />
<uses-feature android:name="android.software.leanback" android:required="true" />
<uses-feature android:name="android.hardware.touchscreen" android:required="false" />
```

The activity declares `LEANBACK_LAUNCHER` and an `android:banner` (320×180, `drawable-xhdpi`).
`touchscreen required="false"` is mandatory or the launcher hides the app. Verified working in the
spike.

---

## 10. Testing

### Unit tested (JVM, no device)

| Area | Cases |
|---|---|
| **Host confinement** | same host allow; subdomain allow; off-host main frame **block**; off-host non-main-frame **allow** |
| **Back policy** | cursor→focus; delegates to `goBack`; first back warns; second within 2s exits; second after 3s does not; long-press exits regardless |
| **Long-press** | 100ms → Enter/tap; 600ms → toggle; boundary exactly at threshold |
| **Cursor math** | acceleration at repeatCount 0 / 5 / 50 (capped); clamping at all four edges; position survives toggle |
| **Crash-loop guard** | 2-in-60s rebuilds; 4-in-60s fatal; 4 across 5 min keeps rebuilding |

The off-host-non-main-frame case is the highest-value test in the suite: breaking it disables playback,
and the symptom would present as "video stopped working" with no obvious cause.

### Verified on device (scripted checklist)

Not unit-testable, and the riskiest items:

- Chromium traversal quality against the real site's markup
- Desktop UA and 10-foot legibility
- Whether long-press OK survives the system
- Synthetic tap pressing the centre play overlay
- Popup blocking against the site's real mechanism
- Fullscreen video, renderer OOM behaviour, audio stopping on HOME

Method, already validated by the spike: `adb install`, `adb shell input keyevent` to drive the remote,
a tagged logcat for instrumentation, and `adb exec-out screencap` to confirm the screen.

### Explicitly not done

**Automated UI tests against the live site.** Espresso or UI Automator over a third-party site would
fail mostly for reasons unrelated to this code — DOM changes, CDN latency — training the operator to
ignore red. A distrusted suite is worse than none.

Optionally, later: instrumented tests against local fixture pages in `androidTest/assets`, asserting
the full keyevent → WebView → page-JS chain against markup that cannot change underneath. This is the
spike frozen as a regression test. Deferred until the app works.

---

## 11. Items to verify during implementation

Carried forward deliberately rather than guessed at:

1. **10-foot text sizing.** No `textZoom` or `setInitialScale` value is committed. Both interact badly
   with responsive layouts, and choosing a number without seeing the site on the screen would be a
   guess presented as a decision. Requires one pass on device.
2. **Desktop UA behaviour** on a TV-width viewport.
3. **Long-press OK availability** — the largest open unknown. If the system claims it, alternatives are
   thin; long-press BACK doing double duty is the likely fallback.
4. **Whether the centre play overlay needs the cursor at all**, given
   `mediaPlaybackRequiresUserGesture = false`.
5. **Threshold tuning:** splash at 80%, 20s timeout, 3-in-60s recoveries, cursor step constants.

---

## 12. Risks

| Risk | Severity | Mitigation |
|---|---|---|
| Site redesign breaks navigation | Medium | No injected focus logic to break; Chromium adapts. Only the CSS injection and blocklist are coupled. |
| Long-press OK unavailable | Medium | Fall back to long-press BACK serving both roles |
| Memory pressure / renderer death | Medium | Recovery path plus crash-loop guard; request filtering |
| Player controls not reachable on some pages | Low | Cursor mode is the general fallback |
| Popup denial breaks a legitimate flow | Low | Relax to same-WebView loading if observed |

The design's main structural strength is that it adds very little between the remote and the browser.
Most of the behaviour the app depends on is Chromium's, which was measured working rather than assumed.
