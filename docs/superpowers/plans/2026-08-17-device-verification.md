# Device verification — 2026-08-17

Target device: Chromecast with Google TV 4K (`sabrina`), Android 14 / SDK 34,
WebView 150.0.7871.181, 1920x1080 at density 2.0 (1dp = 2px).

Host under test: `vidbox.vc` — a Next.js / RSC app behind Cloudflare, poster art
proxied through `wsrv.nl` and `image.tmdb.org`, playback in a cross-origin
iframe.

## Deviations from the plan

The plan is followed in structure and in its whole logic layer. Four decisions
changed, three of them because the device disagreed with the plan's premises.

### 1. Compose + AndroidX instead of zero dependencies

Requested by the user. The plan's framework-free core survives intact —
`InputRouter`, `BackPolicy`, `CursorController`, `HostRules` and
`RecoveryTracker` still carry no Android imports and still run on the JVM under
plain JUnit. What changed is the shell: `ComponentActivity`, a `KioskViewModel`
holding all UI state, `androidx.tv-material` for the design system, and
`androidx.webkit` for `WebViewClientCompat`.

### 2. Toolchain is pinned to the June 2026 line

`compileSdk`/`targetSdk` 36, AGP 8.13.2, Gradle 9.1, Kotlin 2.3.0, Compose BOM
2026.06.01. This is a ceiling, not a preference: the August line (Compose
1.12.x, core 1.19.x, lifecycle 2.11.x) requires **AGP 9.1+ and compileSdk 37**,
and AGP 9 drops the standalone Kotlin plugin for built-in Kotlin and needs a
2026.x IDE. Moving up means moving all four together. `minSdk` is 24 rather
than 21 because `androidx.webkit` declares 24.

### 3. The app starts in CURSOR mode, not FOCUS

**The plan's central premise did not hold.** It assumed Chromium's spatial
navigation handles this site well. On the real page it walks every poster in
every carousel, including off-screen ones, so reaching a specific control costs
a dozen presses. Confirmed by the user on the device.

FOCUS mode is still there and still correct for the hero buttons — hold OK for
it. But a pointer is the better default here, and it is the only thing that can
reach the play overlay inside the player's cross-origin iframe.

### 4. Clicks are touch events; hover is a mouse event

The plan dispatched a synthetic tap. That was extended and then partly reverted,
for a measured reason — see below.

## Bugs found and fixed

| Bug | Evidence | Fix |
|---|---|---|
| BACK exited the app on the **first** press | `BackPolicyTest` failed 3/6 | `lastBackAt` was `Long.MIN_VALUE`; `now() - lastBackAt` overflows negative, which satisfies the double-tap window. Now nullable. |
| Links never navigated in cursor mode | DOM showed `:hover`/`:active` but no `click` event | A mouse `ACTION_DOWN`/`UP` pair renders the press states but Chromium does not reliably complete it into a DOM click. Clicks are now a touch pair; hover stays a real `SOURCE_MOUSE` move. |
| Pointer could not reach anything below the fold | Pointer clamped at the screen edge | Overshoot past an edge now emits wheel events at the pointer. A wheel also drives the site's horizontal carousels, which `WebView.scrollBy` cannot. |
| Scrolling was ~40 CSS px per press | Measured via injected `scrollY` logging | Chromium applies a **fixed** distance per wheel event on Android and ignores the axis magnitude. Distance now comes from the number of events. Measured 0 → 1156 in three presses. |
| Error screen was unreachable by remote | Code review | `dispatchKeyEvent` yields the remote entirely when `uiState is Failed`; otherwise the router swallowed the keys needed to reach Retry. |
| `RestrictedApi` lint error in the IDE | User screenshot | `androidx.core` marks its own `dispatchKeyEvent` override `@RestrictTo`. Suppressed with rationale; `onKeyDown`/`onKeyUp` cannot substitute because the WebView consumes D-pad keys first. |

## Verified on device

| Item | Result |
|---|---|
| Appears in the leanback launcher with banner | PASS |
| Loads `vidbox.vc/home` full-screen, no system bars | PASS |
| Desktop UA serves the horizontal-carousel layout | PASS — wide rows, not a mobile column |
| Text legible at 10 feet | PASS — no `textZoom` needed |
| Splash dismisses on progress, not `onPageFinished` | PASS |
| Pointer visible at boot, centred | PASS |
| Cursor step | PASS — exactly 64px per press at density 2.0 |
| Mouse hover reaches the DOM | PASS — hero button showed its hover state |
| Click reaches the DOM and navigates | PASS — `click at 128,796` → `KIOSKDIAG click tag=BUTTON at=64,398` → `nav allowed: /watch/tv` → `history -> /watch/tv` |
| Device-pixel to CSS-pixel mapping | PASS — 128,796 device → 64,398 CSS at DPR 2.0 |
| Edge scrolling | PASS — ~385 CSS px per press |
| Host confinement allows own-host navigation | PASS |
| Renderer stayed alive across a full session | PASS — no `onRenderProcessGone` |
| Unit suite | PASS — 57 tests |
| Lint | PASS — 0 findings |
| R8 release build | PASS — 896 KB |

## Not yet verified

- **Playback itself.** The `/watch/tv` player iframe span showed a spinner and
  never started a decoder. The site's own banner on that page reads "Please
  switch to other servers if default server doesn't work", so this looks like a
  dead default source rather than a client problem — but it is unconfirmed
  either way. Needs a retest via the page's own "Select a server" control.
- Everything downstream of playback: fullscreen enter/exit, BACK leaving
  fullscreen, and **audio stopping on HOME** (the `pauseTimers()` check).
- Renderer-death recovery and the fatal path after `MAX_RECOVERIES`. Never
  triggered naturally; would need a forced kill of the renderer process.
- Popup/ad blocking. No popup was encountered.
- Long-press OK and long-press BACK with the **physical** remote. `adb shell
  input keyevent` cannot hold a key, so both were exercised only through unit
  tests. The threshold was raised from ViewConfiguration's 500ms to an explicit
  700ms because a press misread as long silently swaps the input mode.
