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
import androidx.core.graphics.createBitmap
import androidx.webkit.WebResourceErrorCompat
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import com.definitelyme.tvkiosk.AppConfig
import com.definitelyme.tvkiosk.BuildConfig
import com.definitelyme.tvkiosk.input.PageActions
import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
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

        fun onMainFrameError()

        fun onFatal()

        /** Non-null when entering fullscreen video, null when leaving. */
        fun onFullscreen(view: View?)
    }

    private var web: WebView = build()
    private var lastKnownUrl: String = AppConfig.TARGET_URL
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val recoveries = RecoveryTracker(
        maxRecoveries = AppConfig.MAX_RECOVERIES,
        windowMs = AppConfig.RECOVERY_WINDOW_MS,
        now = { SystemClock.uptimeMillis() },
    )

    fun load(url: String) {
        lastKnownUrl = url
        web.loadUrl(url)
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

    override fun goBack() = web.goBack()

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
        val overshoot = max(abs(dx), abs(dy))
        val notches = (overshoot / AppConfig.SCROLL_OVERSHOOT_PX_PER_NOTCH)
            .roundToInt()
            .coerceIn(1, AppConfig.MAX_SCROLL_NOTCHES)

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
            if (BuildConfig.DEBUG) Log.d(TAG, "history -> $url")
        }

        override fun onPageFinished(view: WebView, url: String) {
            injectFocusVisibilityCss(view)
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
        val restoreTo = lastKnownUrl
        container.removeView(web)
        web.destroy()
        web = build()
        web.loadUrl(restoreTo)
        web.requestFocus()
    }

    private companion object {
        const val TAG = "TvKiosk"
        const val CLICK_DURATION_MS = 50L
    }
}
