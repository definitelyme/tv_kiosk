package com.definitelyme.tvkiosk

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.definitelyme.tvkiosk.cursor.CursorController
import com.definitelyme.tvkiosk.input.BackPolicy
import com.definitelyme.tvkiosk.input.InputRouter
import com.definitelyme.tvkiosk.input.KeyPress
import com.definitelyme.tvkiosk.input.Mode
import com.definitelyme.tvkiosk.input.ShellActions
import com.definitelyme.tvkiosk.ui.KioskScreen
import com.definitelyme.tvkiosk.ui.KioskUiState
import com.definitelyme.tvkiosk.ui.KioskViewModel
import com.definitelyme.tvkiosk.ui.theme.TvKioskTheme
import com.definitelyme.tvkiosk.web.WebViewHost

/**
 * Composition root and Android lifecycle owner. Holds no policy of its own:
 * every decision belongs to [InputRouter], [BackPolicy] or [KioskViewModel],
 * all of which are unit-tested without a device.
 */
class MainActivity : ComponentActivity(), WebViewHost.Callbacks, ShellActions {

    private val viewModel: KioskViewModel by viewModels {
        viewModelFactory { initializer { KioskViewModel() } }
    }

    private lateinit var webContainer: FrameLayout
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var host: WebViewHost
    private lateinit var cursor: CursorController
    private lateinit var router: InputRouter

    /** Focus is handed to the page once per load, not on every progress tick. */
    private var pageFocused = false

    /** Swallows the loader for the next navigation, when we caused it ourselves. */
    private var suppressLoaderOnce = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        goImmersive()

        webContainer = FrameLayout(this)
        fullscreenContainer = FrameLayout(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.BLACK)
        }

        host = WebViewHost(this, webContainer, this)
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
                now = { SystemClock.uptimeMillis() },
            ),
            longPressMs = AppConfig.LONG_PRESS_MS,
            initialMode = AppConfig.START_MODE,
            // The press is the trigger, not any WebView callback. A card click is
            // a same-document SPA navigation here: onPageStarted never fires, and
            // the commit arrives 3-39s later. Waiting for either would leave the
            // press unacknowledged for exactly the window that gets rage-tapped.
            onActivated = viewModel::onNavigationStarted,
            onModeChanged = ::onModeChanged,
        )

        setContent {
            TvKioskTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                val mode by viewModel.mode.collectAsStateWithLifecycle()
                val cursorPoint by viewModel.cursor.collectAsStateWithLifecycle()
                val hintVisible by viewModel.hint.collectAsStateWithLifecycle()

                KioskScreen(
                    uiState = uiState,
                    mode = mode,
                    cursor = cursorPoint,
                    hintVisible = hintVisible,
                    webContainer = webContainer,
                    fullscreenContainer = fullscreenContainer,
                    onViewportChanged = { width, height ->
                        cursor.setBounds(width.toFloat(), height.toFloat())
                        viewModel.onCursorMoved(cursor.point())
                        if (BuildConfig.DEBUG) {
                            Log.d(
                                TAG,
                                "viewport=${width}x$height density=${resources.displayMetrics.density} " +
                                    "baseStep=${dp(AppConfig.CURSOR_STEP_BASE_DP)}",
                            )
                        }
                    },
                    onRetry = ::reload,
                )
            }
        }

        // Every path to the error screen says why, in release too. Its cause used
        // to be invisible, which is what made it look like a connection problem.
        viewModel.onFailure = { reason -> Log.w(TAG, "error screen shown: $reason") }

        viewModel.onLoadStarted()
        val restored = savedInstanceState != null && host.restoreState(savedInstanceState)
        if (!restored) host.load(AppConfig.TARGET_URL)
    }

    private fun dp(value: Float) = value * resources.displayMetrics.density

    /** One deliberate press worth of scroll, matching a normal cursor-edge nudge. */
    private fun navScrollStep() = dp(AppConfig.CURSOR_STEP_BASE_DP)

    private fun reload() {
        pageFocused = false
        viewModel.onLoadStarted()
        host.load(AppConfig.TARGET_URL)
    }

    /**
     * A TV has no system bars worth showing. Re-applied on focus gain because
     * returning from the launcher or a volume dialog brings them back.
     */
    private fun goImmersive() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) goImmersive()
    }

    /**
     * BACK during the loader abandons the load.
     *
     * Stop first, then decide: if the new page already committed, staying would
     * leave the viewer on a half-rendered page they tried to back out of, so
     * history steps back too. If it had not committed, they never left the page
     * they were on and it is already correct.
     */
    private fun cancelNavigation() {
        host.stopLoading()
        if (viewModel.cancelNavigation()) host.goBack()
    }

    private fun onModeChanged(mode: Mode) {
        viewModel.onModeChanged(mode)
        viewModel.onCursorMoved(cursor.point())
        when (mode) {
            Mode.FOCUS -> host.requestPageFocus()
            Mode.CURSOR -> cursor.syncHover()
        }
        Toast.makeText(
            this,
            if (mode == Mode.CURSOR) R.string.cursor_mode_on else R.string.cursor_mode_off,
            Toast.LENGTH_SHORT,
        ).show()
    }

    // ---------- input ----------

    /**
     * dispatchKeyEvent, not onKeyDown/onKeyUp: the WebView consumes D-pad keys
     * before they would ever bubble back up to the Activity, and CURSOR mode
     * has to see both edges of a press to tell a click from a mode toggle.
     *
     * The suppression is for androidx.core marking its own override
     * @RestrictTo(LIBRARY_GROUP_PREFIX). Calling super is still correct and
     * required — the restriction is about the annotation's scope, not about
     * this being unsafe.
     *
     * GestureBackNavigation is suppressed for the same reason this method exists.
     * Lint wants BACK routed through OnBackPressedDispatcher, which is right for a
     * handset with a back gesture. This is a leanback app driven by a remote with a
     * physical BACK key, and BACK has to be classified as short or long against the
     * same press timeline as OK — which the dispatcher cannot see. The WebView also
     * consumes these keys before they would reach it.
     */
    @SuppressLint("RestrictedApi", "GestureBackNavigation")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // While an error overlay is up it owns the remote. Routing keys into a
        // page that failed to load would swallow them and strand the viewer on
        // a Retry button they cannot reach.
        if (viewModel.uiState.value is KioskUiState.Failed) return super.dispatchKeyEvent(event)

        // BACK leaves fullscreen video rather than navigating history, which is
        // what every other video app on the platform does.
        if (viewModel.fullscreen.value && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) host.exitFullscreen()
            return true
        }

        // The navigation loader owns the remote while it is up, with two
        // exceptions. Queueing clicks into a page that is still arriving is what
        // turns one impatient tap into a burst landing on whatever finally
        // renders — so OK and pointer movement are swallowed. Scrolling is not
        // destructive and reading while you wait is reasonable, so UP/DOWN drive
        // the page directly: a wheel at the pointer's existing position, which
        // moves neither the cursor nor the hover.
        if (viewModel.uiState.value is KioskUiState.Navigating) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BACK ->
                    if (event.action == KeyEvent.ACTION_UP) cancelNavigation()

                KeyEvent.KEYCODE_DPAD_UP ->
                    if (event.action == KeyEvent.ACTION_DOWN) host.scrollBy(0f, -navScrollStep())

                KeyEvent.KEYCODE_DPAD_DOWN ->
                    if (event.action == KeyEvent.ACTION_DOWN) host.scrollBy(0f, navScrollStep())
            }
            return true
        }

        if (BuildConfig.DEBUG && event.action == KeyEvent.ACTION_DOWN) {
            Log.d(
                TAG,
                "KEY code=${event.keyCode} repeat=${event.repeatCount} " +
                    "mode=${router.mode} state=${viewModel.uiState.value} " +
                    "fs=${viewModel.fullscreen.value} cursor=${cursor.x},${cursor.y}",
            )
        }

        val press = KeyPress(
            code = event.keyCode,
            isDown = event.action == KeyEvent.ACTION_DOWN,
            eventTime = event.eventTime,
            repeatCount = event.repeatCount,
        )
        if (router.handleKey(press)) {
            if (router.mode == Mode.CURSOR) viewModel.onCursorMoved(cursor.point())
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------- WebViewHost.Callbacks ----------

    override fun onProgress(percent: Int) {
        viewModel.onProgress(percent)
        if (percent >= AppConfig.SPLASH_DISMISS_PROGRESS && !pageFocused) {
            pageFocused = true
            host.requestPageFocus()
            // A fresh document has no pointer until one moves. Without this the
            // first press hovers, and only the second one can click.
            if (router.mode == Mode.CURSOR) cursor.syncHover()
        }
    }

    override fun onNavigationStarted() {
        // A back we issued ourselves is not a press the viewer is waiting on, and
        // showing the loader for it made the overlay reappear right after being
        // cancelled — reported from the device.
        if (suppressLoaderOnce) {
            suppressLoaderOnce = false
            return
        }
        viewModel.onNavigationStarted()
    }

    override fun onNavigationCommitted() {
        // True when the viewer cancelled this navigation before it committed and it
        // landed anyway, which a client-side route change always does.
        if (!viewModel.onNavigationCommitted()) return

        suppressLoaderOnce = true
        // Posted, not called here. This runs inside the WebView's own commit
        // callback, and navigating from within it re-enters the navigation
        // machinery: on device the back was swallowed and the viewer ended up on
        // the page they had just cancelled.
        host.webViewPost { host.goBack() }
    }

    override fun onRouteRendered() {
        viewModel.onRouteRendered()
    }

    override fun onMainFrameError() {
        viewModel.onMainFrameError()
    }

    override fun onFatal() {
        viewModel.onFatal()
    }

    override fun onFullscreen(view: View?) {
        if (view == null) {
            fullscreenContainer.removeAllViews()
            fullscreenContainer.visibility = View.GONE
            viewModel.onFullscreenChanged(false)
            host.requestPageFocus()
        } else {
            fullscreenContainer.addView(
                view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            fullscreenContainer.visibility = View.VISIBLE
            viewModel.onFullscreenChanged(true)
            view.requestFocus()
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
        host.destroy()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "TvKiosk"
    }
}
