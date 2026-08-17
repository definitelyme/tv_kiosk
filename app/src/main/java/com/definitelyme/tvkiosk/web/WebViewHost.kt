package com.definitelyme.tvkiosk.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebResourceErrorCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.definitelyme.tvkiosk.AppConfig
import com.definitelyme.tvkiosk.BuildConfig
import com.definitelyme.tvkiosk.input.PageActions
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign

/**
 * Owns the WebView and every Android-facing callback.
 *
 * It owns *construction*, not just a reference, because recovering from a dead
 * renderer requires discarding the corpse and building a fresh one.
 *
 * There is no unit test here: every line touches a framework class. The policy
 * that is worth testing was extracted into [HostRules] and [RecoveryTracker],
 * which are. What is left is configuration and delegation.
 */
class WebViewHost(
    private val context: Context,
    private val container: ViewGroup,
    private val callbacks: Callbacks,
) : PageActions {

    interface Callbacks {
        fun onProgress(percent: Int)

        /** A new main-frame document has begun loading. */
        fun onNavigationStarted()

        /** That document committed, so history now points at it. */
        fun onNavigationCommitted()

        /** A client-side route change has finished rendering. */
        fun onRouteRendered()

        fun onMainFrameError()

        fun onFatal()

        /** Non-null when entering fullscreen video, null when leaving. */
        fun onFullscreen(view: View?)
    }

    // Declared before `web`, because build() installs the client whose
    // onPageFinished reads both. The callback only fires long after construction,
    // but relying on that is a trap for whoever reorders these next.
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private var purgeChecked = false

    /** When a load was last cancelled on purpose, so its abort is not called a failure. */
    private var stoppedLoadAt = 0L

    private var web: WebView = build()

    /** Last URL the WebView committed to, successful or not. */
    private var committedUrl: String = AppConfig.TARGET_URL

    /**
     * Last URL that actually loaded, which is the only safe thing to restore
     * after a renderer death. Promoting every commit here meant a URL that failed
     * immediately afterwards became the recovery target, so a crash restored the
     * broken page instead of the last working one.
     */
    private var lastGoodUrl: String = AppConfig.TARGET_URL

    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    init {
        installServiceWorkerInterception()
    }

    private val recoveries = RecoveryTracker(
        maxRecoveries = AppConfig.MAX_RECOVERIES,
        windowMs = AppConfig.RECOVERY_WINDOW_MS,
        now = { SystemClock.uptimeMillis() },
    )

    fun load(url: String) {
        committedUrl = url
        web.loadUrl(url)
    }

    /** Abandons the in-flight load, leaving whatever is rendered in place. */
    fun stopLoading() {
        stoppedLoadAt = SystemClock.uptimeMillis()
        web.stopLoading()
    }

    /**
     * Queues work on the WebView's own message loop.
     *
     * For callers that need to navigate in response to a WebViewClient callback,
     * which cannot be done from inside the callback itself.
     */
    fun webViewPost(action: () -> Unit) {
        web.post(action)
    }

    fun requestPageFocus() {
        web.requestFocus()
    }

    /**
     * Leaves fullscreen video. Returns false if nothing was fullscreen.
     *
     * Invoking the player's own callback rather than tearing the view out
     * ourselves is what lets the page update its state; ripping the view out
     * leaves the player believing it is still fullscreen.
     */
    fun exitFullscreen(): Boolean {
        val callback = customViewCallback ?: return false
        callback.onCustomViewHidden()
        return true
    }

    // ---------- PageActions ----------

    override fun canGoBack(): Boolean = web.canGoBack()

    override fun goBack() {
        web.goBack()
        nudgeRedraw()
    }

    override fun sendEnter() {
        val t = SystemClock.uptimeMillis()
        web.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0))
        web.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0))
    }

    override fun hover(x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        val event = mouseEvent(MotionEvent.ACTION_HOVER_MOVE, x, y, t, t, buttonState = 0)
        web.dispatchGenericMotionEvent(event)
        event.recycle()
    }

    /**
     * Hover with a mouse, press with a finger.
     *
     * A mouse button press alone is not enough: Chromium renders the :hover and
     * :active states from it but does not always complete it into a DOM click,
     * so links never navigate. A touch pair is the path Blink reliably turns
     * into a click, and sending the mouse move first still leaves the page's
     * hover affordances up.
     */
    override fun click(x: Float, y: Float) {
        hover(x, y)

        // Captured after the hover so the sequence is monotonic. Timestamps that
        // run backwards get dropped.
        val downTime = SystemClock.uptimeMillis()
        if (BuildConfig.DEBUG) Log.d(TAG, "click at $x,$y")

        val down = touchEvent(MotionEvent.ACTION_DOWN, x, y, downTime, downTime)
        web.dispatchTouchEvent(down)
        down.recycle()

        // ACTION_UP carries a later eventTime: a zero-duration gesture reads as
        // a blip and some handlers discard it.
        val up = touchEvent(
            MotionEvent.ACTION_UP, x, y, downTime, downTime + CLICK_DURATION_MS,
        )
        web.dispatchTouchEvent(up)
        up.recycle()
    }

    private fun touchEvent(
        action: Int,
        x: Float,
        y: Float,
        downTime: Long,
        eventTime: Long,
    ): MotionEvent = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)

    /**
     * A wheel event at the pointer, not WebView.scrollBy.
     *
     * The wheel scrolls whichever container is under the pointer, so it also
     * drives the site's horizontal carousels; scrollBy only ever moves the
     * document.
     */
    /**
     * Measured on the target device: Chromium moves a fixed ~40 CSS px per wheel
     * event on Android and ignores the axis magnitude entirely. Scaling the axis
     * value therefore does nothing, and the distance has to come from the number
     * of events dispatched.
     */
    override fun scrollBy(dx: Float, dy: Float) {
        // Wheel axes are inverted relative to content movement: a negative
        // vscroll pushes the page toward its end.
        val stepX = -sign(dx)
        val stepY = -sign(dy)
        val notches = ScrollRules.notches(
            overshootPx = max(abs(dx), abs(dy)),
            pxPerNotch = AppConfig.SCROLL_OVERSHOOT_PX_PER_NOTCH,
            maxNotches = AppConfig.MAX_SCROLL_NOTCHES,
        )

        repeat(notches) {
            val t = SystemClock.uptimeMillis()
            val event = mouseEvent(
                action = MotionEvent.ACTION_SCROLL,
                x = lastHoverX,
                y = lastHoverY,
                downTime = t,
                eventTime = t,
                buttonState = 0,
            ) {
                setAxisValue(MotionEvent.AXIS_VSCROLL, stepY)
                setAxisValue(MotionEvent.AXIS_HSCROLL, stepX)
            }
            web.dispatchGenericMotionEvent(event)
            event.recycle()
        }
    }

    private var lastHoverX = 0f
    private var lastHoverY = 0f

    /**
     * Builds a genuine mouse event.
     *
     * TOOL_TYPE_MOUSE and SOURCE_MOUSE are the load-bearing part: with the
     * default touch tooling Chromium routes these as touch input and every
     * hover-driven affordance on the page stays hidden.
     */
    private fun mouseEvent(
        action: Int,
        x: Float,
        y: Float,
        downTime: Long,
        eventTime: Long,
        buttonState: Int,
        configureCoords: MotionEvent.PointerCoords.() -> Unit = {},
    ): MotionEvent {
        lastHoverX = x
        lastHoverY = y

        val properties = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            },
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                pressure = 1f
                size = 1f
                configureCoords()
            },
        )
        return MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            properties,
            coords,
            0,
            buttonState,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_MOUSE,
            0,
        )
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
        // The service worker client is process-global and closes over this host,
        // so it has to be dropped or it keeps the Activity alive.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)
        ) {
            ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(null)
        }
        container.removeView(web) // must precede destroy() or the Activity leaks
        web.destroy()
    }

    fun saveState(bundle: Bundle) {
        web.saveState(bundle)
    }

    fun restoreState(bundle: Bundle): Boolean = web.restoreState(bundle) != null

    // ---------- construction ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun build(): WebView {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)

        val w = WebView(context)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true

            // Lets the player start itself, which may make a non-focusable
            // centre play overlay irrelevant.
            mediaPlaybackRequiresUserGesture = false

            useWideViewPort = true
            loadWithOverviewMode = true
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = AppConfig.DESKTOP_UA

            // A TV has no tab UI, so a popup is unrecoverable. Block the class.
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false

            // Third-party video CDNs still serve the odd http segment or
            // subtitle track. The default (NEVER_ALLOW) silently drops those and
            // playback stalls with no error anywhere.
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE

            // Nothing here should ever read the filesystem.
            allowFileAccess = false
            allowContentAccess = false
        }

        // WebView ships with the back/forward cache OFF, which is why BACK felt
        // broken: the site does full document navigations, so a BACK re-ran the
        // whole Next.js client render and took ~1.5s to repaint — long enough
        // that a viewer reads it as a dead button and presses again. With bfcache
        // on, a page already visited is restored from memory instead.
        //
        // Feature-gated because it is the WebView build that decides, not the SDK
        // level: calling the setter unguarded throws UnsupportedOperationException.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.BACK_FORWARD_CACHE)) {
            WebSettingsCompat.setBackForwardCacheEnabled(w.settings, true)
            tuneBackForwardCache(w)
        } else if (BuildConfig.DEBUG) {
            Log.d(TAG, "bfcache UNSUPPORTED by this WebView build")
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            // The player is a cross-origin iframe; without third-party cookies
            // it cannot keep a session and often refuses to start.
            setAcceptThirdPartyCookies(w, true)
        }

        w.isFocusable = true
        w.isFocusableInTouchMode = true
        w.setBackgroundColor(Color.BLACK)
        w.webViewClient = client()
        w.webChromeClient = chrome()

        container.addView(
            w,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )

        if (BuildConfig.DEBUG) {
            val pkg = WebViewCompat.getCurrentWebViewPackage(context)
            Log.d(TAG, "WebView ${pkg?.packageName} ${pkg?.versionName}")
        }
        return w
    }

    /**
     * Deepens the back/forward cache.
     *
     * The default depth is shallow enough that going a few titles deep evicts the
     * home page, so the last BACK — the one that still felt broken — re-rendered
     * the heaviest page in the app from scratch. Separately feature-gated from
     * [WebViewFeature.BACK_FORWARD_CACHE]: a WebView can support the cache without
     * exposing its settings.
     *
     * WrongConstant is suppressed because androidx.webkit 1.16.0 is inconsistent
     * here: the settings getters carry
     * `@RequiresFeature(BACK_FORWARD_CACHE_SETTINGS_EXPERIMENTAL_V3)`, but that
     * constant — and `BACK_FORWARD_CACHE_SETTINGS` alongside it — is missing from
     * `isFeatureSupported`'s own `@StringDef`, which lists only
     * `BACK_FORWARD_CACHE`. The name the annotations demand is the one checked
     * here; lint is objecting to the library's omission, not to this call.
     */
    @androidx.annotation.OptIn(WebSettingsCompat.ExperimentalBackForwardCacheSettings::class)
    @SuppressLint("WrongConstant")
    private fun tuneBackForwardCache(w: WebView) {
        // Positive form, not an early return: lint's RequiresFeature check only
        // recognises the guard when the calls sit inside the if.
        if (WebViewFeature.isFeatureSupported(
                WebViewFeature.BACK_FORWARD_CACHE_SETTINGS_EXPERIMENTAL_V3,
            )
        ) {
            WebSettingsCompat.getBackForwardCacheSettings(w.settings).apply {
                maxPagesInCache = AppConfig.BFCACHE_MAX_PAGES
                timeoutSeconds = AppConfig.BFCACHE_TIMEOUT_SECONDS
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "bfcache on, maxPages=$maxPagesInCache timeout=${timeoutSeconds}s")
                }
            }
        } else if (BuildConfig.DEBUG) {
            Log.d(TAG, "bfcache on, settings UNSUPPORTED (default depth)")
        }
    }

    /**
     * Forces the WebView to draw after a history move.
     *
     * Reported on device: a BACK sometimes left the previous screen up "until I
     * interact again with the remote". The navigation itself commits in ~30ms, so
     * what is missing is a draw pass — the next arbitrary input event was
     * supplying it. Invalidating directly, and again shortly after, gives the
     * compositor the frames it was waiting for instead.
     */
    private fun nudgeRedraw() {
        val target = web
        target.invalidate()
        target.postDelayed({ target.invalidate() }, REDRAW_NUDGE_MS)
    }

    private fun client() = object : WebViewClientCompat() {

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            // Subframes load freely. The player is a cross-origin iframe on
            // another host; blocking it would disable playback.
            if (!request.isForMainFrame) return false
            val blocked = HostRules.shouldBlockMainFrameNav(
                request.url.host.orEmpty(),
                AppConfig.HOST,
            )
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "mainframe nav ${if (blocked) "BLOCKED" else "allowed"}: ${request.url}")
            }
            return blocked
        }

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? = interceptRequest(request)

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (BuildConfig.DEBUG) Log.d(TAG, "nav started: $url")
            callbacks.onNavigationStarted()
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            // Recorded on every commit because a dead WebView cannot be queried.
            // Committed, NOT yet known-good: this fires for a URL that is about to
            // fail too, and recovery must never restore a broken page.
            committedUrl = url
            callbacks.onNavigationCommitted()
            if (BuildConfig.DEBUG) Log.d(TAG, "history -> $url")
        }

        override fun onPageFinished(view: WebView, url: String) {
            injectFocusVisibilityCss(view)
            injectRouteReadyReporter(view)
            purgeImageCachesIfDue(view)
            if (BuildConfig.DEBUG) injectInputDiagnostics(view)
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceErrorCompat,
        ) {
            // Without this guard a single failed ad or analytics request blanks
            // the whole app.
            if (!request.isForMainFrame) return

            // A load we cancelled ourselves is not a failure. BACK-to-cancel calls
            // stopLoading(), and Chromium reports the aborted main frame through
            // this callback — which would answer a deliberate action with "Could
            // not load. Check your connection."
            val sinceStop = SystemClock.uptimeMillis() - stoppedLoadAt
            if (stoppedLoadAt != 0L && sinceStop < ABORT_GRACE_MS) {
                Log.d(TAG, "ignoring main-frame error ${sinceStop}ms after a deliberate stop")
                return
            }

            // Logged unconditionally, not behind DEBUG. This is the one callback
            // that decides to show the error screen, and it used to discard every
            // detail — leaving "Could not load" with no way to tell a DNS failure
            // from a timeout from a blocked navigation.
            //
            // Both getters are feature-gated and throw on WebViews that predate
            // them, which is why they are read defensively rather than inlined.
            val code = if (
                WebViewFeature.isFeatureSupported(WebViewFeature.WEB_RESOURCE_ERROR_GET_CODE)
            ) {
                error.errorCode.toString()
            } else {
                "?"
            }
            val description = if (
                WebViewFeature.isFeatureSupported(WebViewFeature.WEB_RESOURCE_ERROR_GET_DESCRIPTION)
            ) {
                error.description.toString()
            } else {
                "?"
            }
            Log.w(TAG, "main-frame error $code ($description) on ${request.url}")

            callbacks.onMainFrameError()
        }

        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail,
        ): Boolean {
            // didCrash() is API 26+, and so is this callback — the framework
            // never invokes it below that. The guard is for lint's benefit.
            val cause = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (detail.didCrash()) "crashed" else "killed for memory"
            } else {
                "unknown"
            }
            Log.w(TAG, "renderer gone: $cause")
            if (!recoveries.recordAndShouldRetry()) {
                callbacks.onFatal()
                return true // returning false rethrows and kills the app
            }
            rebuild()
            return true
        }
    }

    private fun chrome() = object : WebChromeClient() {

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            if (BuildConfig.DEBUG) Log.d(TAG, "progress $newProgress")
            callbacks.onProgress(newProgress)
            // Progress, not onPageFinished. Hanging the purge on "finished"
            // measured as it being skipped altogether on a launch: this is a
            // Next.js app and that callback arrives many seconds late, or not at
            // all. Progress at this threshold already means a live document, which
            // is all evaluateJavascript needs. onPageFinished stays as a backstop
            // and purgeChecked keeps it to one run either way.
            if (newProgress >= AppConfig.SPLASH_DISMISS_PROGRESS) {
                // The page got far enough to be worth restoring after a crash.
                lastGoodUrl = committedUrl
                purgeImageCachesIfDue(view)
            }
        }

        // Returning false denies the popup outright.
        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: android.os.Message?,
        ): Boolean = false

        override fun onShowCustomView(view: View, callback: CustomViewCallback?) {
            customViewCallback = callback
            callbacks.onFullscreen(view)
        }

        override fun onHideCustomView() {
            customViewCallback = null
            callbacks.onFullscreen(null)
        }

        /**
         * Encrypted-media playback asks for PROTECTED_MEDIA_ID through this
         * callback. Denying it does not degrade to unencrypted playback — it
         * fails outright — so it is granted and everything else is refused.
         */
        override fun onPermissionRequest(request: PermissionRequest) {
            val media = request.resources
                .filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
                .toTypedArray()
            if (media.isNotEmpty()) request.grant(media) else request.deny()
        }

        override fun onGeolocationPermissionsShowPrompt(
            origin: String?,
            callback: GeolocationPermissions.Callback?,
        ) {
            callback?.invoke(origin, false, false)
        }

        /** Suppresses the grey placeholder frame the default poster paints. */
        override fun getDefaultVideoPoster(): Bitmap? = createBitmap(1, 1)

        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            // Control flow, not logging: this is how a client-side route change
            // reports that it has finished rendering. Handled before the DEBUG
            // filter below, because the loader depends on it in release too.
            if (consoleMessage.message().startsWith(ROUTE_READY_MARKER)) {
                if (BuildConfig.DEBUG) Log.d(TAG, consoleMessage.message())
                callbacks.onRouteRendered()
                return true
            }

            // The target emits hundreds of preload warnings per load, which
            // drown out anything worth reading. Errors and our own diagnostics
            // only.
            if (BuildConfig.DEBUG) {
                val message = consoleMessage.message()
                val worthReading = message.startsWith("KIOSKDIAG") ||
                    consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR
                if (worthReading) Log.d(TAG, "JS $message")
            }
            return true
        }
    }

    /**
     * Host blocking and the image cap, for requests from any origin inside the app.
     *
     * Shared by the page's [WebViewClientCompat] and the process-wide service
     * worker client, because the target's worker routes a large share of its own
     * image traffic. Measured: 70 of 235 image requests were served by the worker,
     * including all 34 of the 3840x2160 backdrops. Those never reach the page
     * client at all, so capping only there left the worst offenders untouched.
     */
    private fun interceptRequest(request: WebResourceRequest): WebResourceResponse? {
        val host = request.url.host.orEmpty()
        if (host in AppConfig.BLOCKED_HOSTS) {
            if (BuildConfig.DEBUG) Log.d(TAG, "blocked host: ${request.url}")
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                ByteArrayInputStream(ByteArray(0)),
            )
        }
        return downscaledImage(request)
    }

    /**
     * Applies [interceptRequest] to fetches the service worker makes itself.
     *
     * The controller is process-global rather than per-WebView, so this installs
     * once and is cleared in [destroy] — the client closes over this host, and
     * leaving it registered would outlive the Activity.
     */
    private fun installServiceWorkerInterception() {
        // Both features, and checked inline: getInstance() is gated by BASIC_USAGE
        // and the client setter by SHOULD_INTERCEPT_REQUEST.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)
        ) {
            ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(
                object : ServiceWorkerClientCompat() {
                    override fun shouldInterceptRequest(
                        request: WebResourceRequest,
                    ): WebResourceResponse? = interceptRequest(request)
                },
            )
            if (BuildConfig.DEBUG) Log.d(TAG, "service-worker interception installed")
        } else if (BuildConfig.DEBUG) {
            Log.d(TAG, "service-worker interception UNSUPPORTED")
        }
    }

    /**
     * Throws away cached copies of the site's images when the schedule says so.
     *
     * Needed because [ImageRules] only reaches requests that hit the network.
     * The target registers a service worker, and a hit in its Cache Storage never
     * reaches `shouldInterceptRequest` — so pre-cap full-size images survive
     * there indefinitely. Script is the only way to reach Cache Storage, which is
     * why this runs from `onPageFinished` rather than at construction.
     *
     * Runs at most once per WebView. The page that triggers it keeps whatever it
     * already loaded; the cap takes hold from the next navigation.
     */
    private fun purgeImageCachesIfDue(view: WebView) {
        if (purgeChecked) return
        purgeChecked = true

        val stored = prefs.getLong(KEY_LAST_PURGE, NEVER)
        val now = System.currentTimeMillis()
        val due = CachePurgeRules.shouldPurge(
            nowMs = now,
            lastPurgeMs = stored.takeIf { it != NEVER },
            intervalMs = AppConfig.IMAGE_CACHE_PURGE_INTERVAL_MS,
        )
        if (!due) return

        prefs.edit { putLong(KEY_LAST_PURGE, now) }
        // The HTTP cache is reachable from here; Cache Storage is not.
        view.clearCache(true)
        view.evaluateJavascript(PURGE_IMAGE_CACHES_JS, null)
        if (BuildConfig.DEBUG) Log.d(TAG, "purged image caches (last=$stored now=$now)")
    }

    /**
     * Refetches an oversized proxy image at a capped width.
     *
     * The bytes are streamed through this process rather than redirected: the
     * framework explicitly does not support returning a 3xx from
     * `shouldInterceptRequest`, so a redirect is not available. This runs on a
     * WebView background thread, where blocking IO is legal — never move it to
     * the main thread.
     *
     * Every failure path returns null, which makes Chromium load the original
     * itself. A broken proxy costs memory, not images.
     */
    private fun downscaledImage(request: WebResourceRequest): WebResourceResponse? {
        if (!request.method.equals("GET", ignoreCase = true)) return null
        val capped = ImageRules.cappedImageUrl(
            request.url.toString(),
            AppConfig.MAX_IMAGE_WIDTH_PX,
        ) ?: return null

        if (BuildConfig.DEBUG) Log.d(TAG, "capping image ${request.url.toString().takeLast(72)}")

        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(capped).openConnection() as HttpURLConnection).apply {
                connectTimeout = AppConfig.IMAGE_FETCH_TIMEOUT_MS
                readTimeout = AppConfig.IMAGE_FETCH_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", AppConfig.DESKTOP_UA)
                setRequestProperty("Accept", "image/webp,image/*,*/*;q=0.8")
            }
            val status = connection.responseCode
            if (status !in 200..299) {
                connection.disconnect()
                null
            } else {
                WebResourceResponse(
                    // Strip any "; charset=" the proxy appends; WebView wants the
                    // bare MIME type here.
                    connection.contentType?.substringBefore(';')?.trim() ?: "image/webp",
                    // Character encoding, not content encoding. Meaningless for an
                    // image, and HttpURLConnection already un-gzips the stream.
                    null,
                    status,
                    connection.responseMessage?.takeIf { it.isNotBlank() } ?: "OK",
                    // Let Chromium cache these, or a scroll refetches through us
                    // on every pass.
                    mapOf(
                        "Cache-Control" to "public, max-age=86400",
                        "Access-Control-Allow-Origin" to "*",
                    ),
                    connection.inputStream,
                )
            }
        } catch (e: IOException) {
            connection?.disconnect()
            if (BuildConfig.DEBUG) Log.d(TAG, "image cap failed, passing through: $e")
            null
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
              // onPageFinished can land while the document is being replaced, and
              // head is null then. Measured as "Cannot read properties of null
              // (reading 'appendChild')" on the device, which silently cost the
              // focus ring for that load.
              var head = document.head || document.getElementsByTagName('head')[0];
              if (!head) return;
              var s = document.createElement('style');
              s.id = '__kiosk_focus_css';
              s.textContent =
                ':focus, :focus-visible {' +
                '  outline: 4px solid #22d3ee !important;' +
                '  outline-offset: 3px !important;' +
                '}';
              head.appendChild(s);
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    /**
     * Reports from inside the page when a route change has finished rendering.
     *
     * Not debug-only, and not decoration: this is the signal that dismisses the
     * navigation loader. Nothing the WebView itself offers works here. The target
     * routes client-side, so `onPageStarted`/`onPageFinished` never fire for a card
     * click or a BACK, `onProgressChanged` was measured emitting nothing at all for
     * a popstate, and `postVisualStateCallback` reports on the DOM as it stands
     * when called — which is the *old* route, before the framework re-renders.
     *
     * So the page is asked instead. Three consecutive animation frames with a
     * stable element count means the framework has stopped mutating the DOM, which
     * on this site lands within a frame or two of the content actually appearing.
     * Reported over the console channel because it needs no JavaScript bridge, and
     * a bridge is an injection surface this app has no other reason to open.
     */
    private fun injectRouteReadyReporter(view: WebView) {
        val js = """
            (function(){
              if (window.__kioskRouteReady) return;
              window.__kioskRouteReady = true;
              var pending = 0;
              function settle(tag){
                var token = ++pending;
                var last = -1, stable = 0, frames = 0;
                function tick(){
                  if (token !== pending) return;           // superseded by a newer move
                  if (++frames > 900) { report(tag, 'frame-cap'); return; }
                  var n = document.getElementsByTagName('*').length;
                  if (n === last) stable++; else { stable = 0; last = n; }
                  if (stable >= 3) { report(tag, n); return; }
                  requestAnimationFrame(tick);
                }
                requestAnimationFrame(tick);
              }
              function report(tag, detail){
                console.log('KIOSKREADY ' + tag + ' ' + location.pathname + ' ' + detail);
              }
              window.addEventListener('popstate', function(){ settle('popstate'); });
              ['pushState','replaceState'].forEach(function(fn){
                var orig = history[fn];
                if (typeof orig !== 'function') return;
                history[fn] = function(){
                  var r = orig.apply(history, arguments);
                  settle(fn);
                  return r;
                };
              });
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    /**
     * Debug-only. Reports what the synthetic pointer actually lands on, which is
     * the only way to tell "the click never reached the DOM" apart from "the
     * click landed on something that does not navigate".
     */
    private fun injectInputDiagnostics(view: WebView) {
        val js = """
            (function(){
              if (window.__kioskDiag) return;
              window.__kioskDiag = true;
              var d = function(e, kind){
                var t = e.target;
                var a = t.closest ? t.closest('a') : null;
                console.log('KIOSKDIAG ' + kind +
                  ' tag=' + (t.tagName || '?') +
                  ' cls=' + String(t.className || '').slice(0, 60) +
                  ' href=' + (a ? a.getAttribute('href') : 'none') +
                  ' at=' + Math.round(e.clientX) + ',' + Math.round(e.clientY) +
                  ' scrollY=' + Math.round(window.scrollY));
              };
              ['pointerdown','click'].forEach(function(k){
                document.addEventListener(k, function(e){ d(e, k); }, true);
              });
              document.addEventListener('scroll', function(){
                console.log('KIOSKDIAG scroll scrollY=' + Math.round(window.scrollY));
              }, true);
            })();
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    private fun rebuild() {
        val restoreTo = lastGoodUrl
        container.removeView(web)
        web.destroy()
        web = build()
        web.loadUrl(restoreTo)
        web.requestFocus()
    }

    private companion object {
        const val TAG = "TvKiosk"
        const val CLICK_DURATION_MS = 50L

        const val REDRAW_NUDGE_MS = 150L

        /** Window in which an aborted main frame is attributed to our own stopLoading(). */
        const val ABORT_GRACE_MS = 3_000L
        const val ROUTE_READY_MARKER = "KIOSKREADY"

        const val PREFS = "tv_kiosk"
        const val KEY_LAST_PURGE = "last_image_cache_purge_ms"
        const val NEVER = -1L

        /**
         * Deletes only the image-proxy entries. The worker's other caches hold the
         * app shell and route payloads; dropping those would cost a cold start of
         * the whole site for no memory benefit.
         */
        val PURGE_IMAGE_CACHES_JS = """
            (function(){
              if (!window.caches) return;
              caches.keys().then(function(names){
                names.forEach(function(n){
                  caches.open(n).then(function(c){
                    c.keys().then(function(reqs){
                      reqs.forEach(function(r){
                        if (r.url.indexOf('wsrv.nl') !== -1) c.delete(r);
                      });
                    });
                  });
                });
              });
            })();
        """.trimIndent()
    }
}
