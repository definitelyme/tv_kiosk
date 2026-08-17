package com.definitelyme.tvkiosk.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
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
import androidx.webkit.WebResourceErrorCompat
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import com.definitelyme.tvkiosk.AppConfig
import com.definitelyme.tvkiosk.BuildConfig
import com.definitelyme.tvkiosk.input.PageActions
import java.io.ByteArrayInputStream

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

    override fun tap(x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        // ACTION_UP carries a later eventTime: a zero-duration gesture reads as
        // a blip and some handlers discard it.
        dispatchAndRecycle(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        dispatchAndRecycle(MotionEvent.obtain(t, t + TAP_DURATION_MS, MotionEvent.ACTION_UP, x, y, 0))
    }

    private fun dispatchAndRecycle(event: MotionEvent) {
        web.dispatchTouchEvent(event)
        event.recycle()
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
            Log.w(TAG, "renderer gone, crashed=${detail.didCrash()}")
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
        override fun getDefaultVideoPoster(): Bitmap? =
            Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "JS ${consoleMessage.message()}")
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

    private companion object {
        const val TAG = "TvKiosk"
        const val TAP_DURATION_MS = 50L
    }
}
