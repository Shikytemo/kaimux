package com.termux.app.home

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.termux.R
import com.termux.app.TermuxActivity
import com.termux.app.TermuxService
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences
import com.termux.terminal.TerminalSession
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Foreground service that hosts the floating glass overlay (SYSTEM_ALERT_WINDOW).
 * Collapsed it is a non-focusable edge pill; expanded it becomes a focusable mini
 * window with Terminal / Agnes AI / Musik panels wired to real app services.
 */
class OverlayService : Service(), OverlayActions {

    companion object {
        private const val PREFS = "kaimux_overlay"
        private const val KEY_ENABLED = "overlay_enabled"
        private const val KEY_STARTED = "started_at"
        private const val KEY_PILL_X = "pill_x"
        private const val KEY_PILL_Y = "pill_y"
        private const val KEY_MINI_X = "mini_x"
        private const val KEY_MINI_Y = "mini_y"
        private const val KEY_TERMINAL_SESSION = "terminal_session"

        const val ACTION_START = "com.kaimux.overlay.START"
        const val ACTION_STOP = "com.kaimux.overlay.STOP"
        const val ACTION_COLLAPSE = "com.kaimux.overlay.COLLAPSE"

        private const val CHANNEL_ID = "kaimux_overlay"
        private const val NOTIFICATION_ID = 0x4b4f

        @Volatile
        private var sRunning = false

        @JvmStatic
        fun isRunning(): Boolean = sRunning

        @JvmStatic
        fun hasPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

        private fun prefs(context: Context): SharedPreferences =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        @JvmStatic
        fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

        /** Starts the overlay; returns false when permission is missing or start failed. */
        @JvmStatic
        fun start(context: Context): Boolean {
            val app = context.applicationContext
            if (!hasPermission(app)) return false
            val p = prefs(app)
            val edit = p.edit().putBoolean(KEY_ENABLED, true)
            if (p.getLong(KEY_STARTED, 0L) <= 0L) {
                edit.putLong(KEY_STARTED, System.currentTimeMillis())
            }
            edit.apply()
            return try {
                val intent = Intent(app, OverlayService::class.java).setAction(ACTION_START)
                val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    @Suppress("DEPRECATION")
                    app.startForegroundService(intent) != null
                } else {
                    @Suppress("DEPRECATION")
                    app.startService(intent) != null
                }
                sRunning = true
                ok
            } catch (e: Exception) {
                p.edit().putBoolean(KEY_ENABLED, false).remove(KEY_STARTED).apply()
                false
            }
        }

        @JvmStatic
        fun stop(context: Context) {
            val app = context.applicationContext
            prefs(app).edit().putBoolean(KEY_ENABLED, false).remove(KEY_STARTED).apply()
            val wasRunning = sRunning
            sRunning = false
            try {
                if (wasRunning) {
                    app.startService(Intent(app, OverlayService::class.java).setAction(ACTION_STOP))
                } else {
                    app.stopService(Intent(app, OverlayService::class.java))
                }
            } catch (e: Exception) {
                try {
                    app.stopService(Intent(app, OverlayService::class.java))
                } catch (_: Exception) {
                }
            }
        }

        @JvmStatic
        fun collapse(context: Context) {
            if (!sRunning) return
            try {
                val app = context.applicationContext
                app.startService(Intent(app, OverlayService::class.java).setAction(ACTION_COLLAPSE))
            } catch (_: Exception) {
            }
        }
    }

    private val mHandler = Handler(Looper.getMainLooper())
    private lateinit var mWindowManager: WindowManager
    private val mUiState = OverlayUiState()

    private var mRootView: FrameLayout? = null
    private var mComposeView: ComposeView? = null
    private var mWindowParams: WindowManager.LayoutParams? = null
    private var mOwner: OverlayLifecycleOwner? = null

    private var mPillX = -1
    private var mPillY = -1
    private var mMiniX = -1
    private var mMiniY = -1
    private var mDragRestX = 0f
    private var mDragRestY = 0f
    private var mPendingPlace = false

    // Terminal binding
    private var mTermuxService: TermuxService? = null
    private var mTermuxBinding = false
    private var mClearedTranscript: String? = null
    private var mTerminalSessionHandle = ""

    private val mTermuxConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service is TermuxService.LocalBinder) {
                mTermuxService = service.service
            }
            refreshTerminal()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            mTermuxService = null
            mTermuxBinding = false
            refreshTerminal()
        }
    }

    // Agnes one-shot worker. A cached pool keeps a cancelled request from
    // blocking the next send; each request has a CancelToken + Future that
    // disconnects its HTTP stream and interrupts the old worker.
    private val mAgnesExecutor = Executors.newCachedThreadPool()
    private var mAgnesGen = 0
    private var mAgnesToken: AiStreamClient.CancelToken? = null
    private var mAgnesFuture: Future<*>? = null

    // Local interpolation so the mini progress bar advances between
    // MusicPlayerService's own snapshot updates (it only refreshes
    // sPositionNow when the session state changes).
    private var mMusicTrackKey = ""
    private var mMusicLastPosMs = 0
    private var mMusicLastSeenMs = 0L

    private val mTicker = object : Runnable {
        override fun run() {
            updateUptime()
            if (mUiState.expanded) {
                when (mUiState.tab) {
                    0 -> refreshTerminal()
                    2 -> refreshMusic()
                }
            }
            mHandler.postDelayed(this, 1000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        mWindowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val p = prefs(this)
        mPillX = p.getInt(KEY_PILL_X, -1)
        mPillY = p.getInt(KEY_PILL_Y, -1)
        mMiniX = p.getInt(KEY_MINI_X, -1)
        mMiniY = p.getInt(KEY_MINI_Y, -1)
        mTerminalSessionHandle = p.getString(KEY_TERMINAL_SESSION, "").orEmpty()
        if (p.getLong(KEY_STARTED, 0L) <= 0L) {
            p.edit().putLong(KEY_STARTED, System.currentTimeMillis()).apply()
        }
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelfCleanly()
                return START_NOT_STICKY
            }
            ACTION_COLLAPSE -> {
                if (mUiState.expanded) collapseInternal()
                return START_STICKY
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            prefs(this).edit().putBoolean(KEY_ENABLED, false).apply()
            sRunning = false
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        sRunning = true
        prefs(this).edit().putBoolean(KEY_ENABLED, true).apply()
        startForeground(NOTIFICATION_ID, buildNotification())
        if (mRootView == null) attachOverlay()
        if (mRootView == null) {
            sRunning = false
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        mHandler.removeCallbacks(mTicker)
        mHandler.postDelayed(mTicker, 1000L)
        return START_STICKY
    }

    override fun onDestroy() {
        mHandler.removeCallbacksAndMessages(null)
        detachOverlay()
        unbindTermux()
        cancelAgnesRequest()
        mAgnesExecutor.shutdownNow()
        if (!prefs(this).getBoolean(KEY_ENABLED, false)) {
            prefs(this).edit().remove(KEY_STARTED).apply()
        }
        sRunning = false
        super.onDestroy()
    }

    private fun stopSelfCleanly() {
        cancelAgnesRequest()
        mUiState.agnesLoading = false
        prefs(this).edit().putBoolean(KEY_ENABLED, false).remove(KEY_STARTED).apply()
        sRunning = false
        stopForegroundCompat()
        stopSelf()
    }

    // ---------------------------------------------------------------- window

    private fun attachOverlay() {
        if (mRootView != null) return
        if (!hasPermission(this)) return

        val owner = OverlayLifecycleOwner()
        owner.onCreate()

        val compose = ComposeView(this)
        compose.setBackgroundColor(Color.TRANSPARENT)
        compose.setViewTreeLifecycleOwner(owner)
        compose.setViewTreeSavedStateRegistryOwner(owner)
        compose.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnDetachedFromWindow
        )
        compose.setContent {
            MaterialTheme(
                colorScheme = Kaimux2026.ColorScheme,
                typography = Kaimux2026.Typography
            ) {
                // Transparent padding root so the glass shadow is not clipped.
                Box(modifier = Modifier.padding(8.dp)) {
                    if (mUiState.expanded) {
                        OverlayMiniWindow(mUiState, this@OverlayService)
                    } else {
                        OverlayPill(mUiState, this@OverlayService)
                    }
                }
            }
        }
        val wrapper = object : FrameLayout(this) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) collapseInternal()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        wrapper.setBackgroundColor(Color.TRANSPARENT)
        wrapper.isFocusableInTouchMode = true
        wrapper.setViewTreeLifecycleOwner(owner)
        wrapper.setViewTreeSavedStateRegistryOwner(owner)
        owner.onStart()
        owner.onResume()
        wrapper.addView(
            compose,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.START
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED

        mRootView = wrapper
        mComposeView = compose
        mOwner = owner
        mWindowParams = params

        wrapper.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if ((r - l) != (or - ol) || (b - t) != (ob - ot)) {
                placeForMode()
            }
        }

        try {
            mWindowManager.addView(wrapper, params)
        } catch (e: Exception) {
            detachOverlay()
            return
        }
        mPendingPlace = true
        mHandler.postDelayed({
            if (mPendingPlace) {
                placeForMode()
                mPendingPlace = false
            }
        }, 80L)
    }

    private fun detachOverlay() {
        mRootView?.let {
            try {
                mWindowManager.removeViewImmediate(it)
            } catch (_: Exception) {
            }
        }
        // DisposeOnDetachedFromWindow normally tears the composition down in
        // removeViewImmediate; this explicit call is a guarded fallback and
        // ComposeView.disposeComposition is safe to call twice.
        try {
            mComposeView?.disposeComposition()
        } catch (_: Exception) {
        }
        mRootView = null
        mComposeView = null
        mWindowParams = null
        mOwner?.onDestroy()
        mOwner = null
    }

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun safeBounds(): Rect {
        val dm = resources.displayMetrics
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return try {
                val metrics = mWindowManager.currentWindowMetrics
                val bounds = Rect(metrics.bounds)
                val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars()
                )
                bounds.left += insets.left
                bounds.top += insets.top
                bounds.right -= insets.right
                bounds.bottom -= insets.bottom
                if (bounds.width() <= 0 || bounds.height() <= 0) {
                    Rect(0, 0, dm.widthPixels, dm.heightPixels)
                } else {
                    bounds
                }
            } catch (e: Exception) {
                Rect(0, 0, dm.widthPixels, dm.heightPixels)
            }
        }
        val size = Point()
        @Suppress("DEPRECATION")
        mWindowManager.defaultDisplay.getRealSize(size)
        val status = statusBarHeight()
        val nav = navigationBarHeight()
        return Rect(0, status, size.x, (size.y - nav).coerceAtLeast(status + 1))
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(24)
    }

    private fun navigationBarHeight(): Int {
        val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else 0
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun placeForMode() {
        val view = mRootView ?: return
        val p = mWindowParams ?: return
        if (view.width <= 0 || view.height <= 0) return
        val bounds = safeBounds()
        val expanded = mUiState.expanded
        val maxX = (bounds.right - view.width).coerceAtLeast(bounds.left)
        val maxY = (bounds.bottom - view.height).coerceAtLeast(bounds.top)
        val x0: Int
        val y0: Int
        if (expanded) {
            if (mMiniX < 0 || mMiniY < 0) {
                // Default bottom-right with ~24dp margin.
                x0 = bounds.right - view.width - dp(16)
                y0 = bounds.bottom - view.height - dp(16)
            } else {
                x0 = mMiniX
                y0 = mMiniY
            }
        } else {
            if (mPillX < 0 || mPillY < 0) {
                // Default top-right below status bar, snapped to the edge.
                x0 = bounds.right - view.width - dp(4)
                y0 = bounds.top
            } else {
                x0 = mPillX
                y0 = mPillY
            }
        }
        val x = x0.coerceIn(bounds.left, maxX)
        val y = y0.coerceIn(bounds.top, maxY)
        if (expanded) {
            mMiniX = x
            mMiniY = y
        } else {
            mPillX = x
            mPillY = y
        }
        if (p.x != x || p.y != y) {
            p.x = x
            p.y = y
            try {
                mWindowManager.updateViewLayout(view, p)
            } catch (_: Exception) {
            }
        }
    }

    private fun applyInputMode(expanded: Boolean) {
        val p = mWindowParams ?: return
        var flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (!expanded) flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (Build.VERSION.SDK_INT >= 31) {
            flags = if (expanded) {
                flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            } else {
                flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
            }
        }
        p.flags = flags
        p.softInputMode = if (expanded) {
            // Pre-API 30 behavior; on API 30+ the IME pane does not resize the window.
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
        }
        if (Build.VERSION.SDK_INT >= 31 && expanded) {
            try {
                if (mWindowManager.isCrossWindowBlurEnabled) {
                    p.blurBehindRadius = dp(14)
                }
            } catch (_: Throwable) {
            }
        }
        val view = mRootView ?: return
        try {
            mWindowManager.updateViewLayout(view, p)
            if (expanded) view.requestFocus()
        } catch (_: Exception) {
        }
    }

    private fun saveCurrentPosition() {
        val p = mWindowParams ?: return
        val edit = prefs(this).edit()
        if (mUiState.expanded) {
            mMiniX = p.x
            mMiniY = p.y
            edit.putInt(KEY_MINI_X, mMiniX).putInt(KEY_MINI_Y, mMiniY)
        } else {
            mPillX = p.x
            mPillY = p.y
            edit.putInt(KEY_PILL_X, mPillX).putInt(KEY_PILL_Y, mPillY)
        }
        edit.apply()
    }

    private fun saveAspectPosition(expanded: Boolean) {
        val edit = prefs(this).edit()
        if (expanded) {
            edit.putInt(KEY_MINI_X, mMiniX).putInt(KEY_MINI_Y, mMiniY)
        } else {
            edit.putInt(KEY_PILL_X, mPillX).putInt(KEY_PILL_Y, mPillY)
        }
        edit.apply()
    }

    private fun hideKeyboard() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(mComposeView?.windowToken, 0)
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- actions

    override fun onExpand() {
        if (mUiState.expanded || mRootView == null) return
        mPendingPlace = true
        mUiState.expanded = true
        applyInputMode(true)
        when (mUiState.tab) {
            0 -> {
                ensureTermuxBound()
                refreshTerminal()
            }
            1 -> refreshAgnesConfigured()
            2 -> refreshMusic()
        }
        mHandler.postDelayed({
            if (mPendingPlace) {
                placeForMode()
                mPendingPlace = false
            }
        }, 80L)
    }

    override fun onCollapse() {
        collapseInternal()
    }

    private fun collapseInternal() {
        if (!mUiState.expanded) return
        saveCurrentPosition()
        hideKeyboard()
        mPendingPlace = true
        mUiState.expanded = false
        mUiState.terminalSessionPickerOpen = false
        applyInputMode(false)
        mHandler.postDelayed({
            if (mPendingPlace) {
                placeForMode()
                mPendingPlace = false
            }
        }, 80L)
    }

    override fun onTab(index: Int) {
        if (mUiState.tab == index) return
        mUiState.tab = index
        mUiState.terminalSessionPickerOpen = false
        when (index) {
            0 -> {
                ensureTermuxBound()
                refreshTerminal()
            }
            1 -> refreshAgnesConfigured()
            2 -> refreshMusic()
        }
    }

    override fun onDrag(dx: Float, dy: Float) {
        val view = mRootView ?: return
        val p = mWindowParams ?: return
        val totalX = dx + mDragRestX
        val stepX = totalX.toInt()
        mDragRestX = totalX - stepX
        val totalY = dy + mDragRestY
        val stepY = totalY.toInt()
        mDragRestY = totalY - stepY
        if (stepX == 0 && stepY == 0) return
        val bounds = safeBounds()
        val maxX = (bounds.right - view.width).coerceAtLeast(bounds.left)
        val maxY = (bounds.bottom - view.height).coerceAtLeast(bounds.top)
        val x = (p.x + stepX).coerceIn(bounds.left, maxX)
        val y = (p.y + stepY).coerceIn(bounds.top, maxY)
        if (x == p.x && y == p.y) return
        p.x = x
        p.y = y
        try {
            mWindowManager.updateViewLayout(view, p)
        } catch (_: Exception) {
            return
        }
        if (mUiState.expanded) {
            mMiniX = x
            mMiniY = y
        } else {
            mPillX = x
            mPillY = y
        }
    }

    override fun onDragEnd() {
        mDragRestX = 0f
        mDragRestY = 0f
        saveAspectPosition(mUiState.expanded)
    }

    // ---------------------------------------------------------------- terminal

    private fun ensureTermuxBound() {
        if (mTermuxBinding || mTermuxService != null) return
        mTermuxBinding = true
        try {
            val ok = applicationContext.bindService(
                Intent(applicationContext, TermuxService::class.java),
                mTermuxConnection,
                Context.BIND_AUTO_CREATE
            )
            if (!ok) {
                mTermuxBinding = false
                mTermuxService = null
            }
        } catch (e: Exception) {
            mTermuxBinding = false
            mTermuxService = null
        }
    }

    private fun unbindTermux() {
        if (mTermuxBinding) {
            try {
                applicationContext.unbindService(mTermuxConnection)
            } catch (_: Exception) {
            }
        }
        mTermuxBinding = false
        mTermuxService = null
    }

    private fun activeSession(): TerminalSession? {
        val service = mTermuxService ?: return null
        return try {
            val sessions = service.termuxSessions
            var session: TerminalSession? = null
            if (mTerminalSessionHandle.isNotEmpty()) {
                session = service.getTerminalSessionForHandle(mTerminalSessionHandle)
            }
            if (session == null) {
                val prefHandle = try {
                    TermuxAppSharedPreferences.build(this, false)?.currentSession
                } catch (e: Exception) {
                    null
                }
                if (!prefHandle.isNullOrEmpty()) {
                    session = service.getTerminalSessionForHandle(prefHandle)
                }
            }
            if (session == null) session = sessions.lastOrNull()?.terminalSession
            session
        } catch (e: Exception) {
            null
        }
    }

    private fun markTerminalUnavailable() {
        mUiState.terminalAvailable = false
        mUiState.terminalCleared = false
        mUiState.terminalSessionPickerOpen = false
        if (mUiState.terminalLines.isNotEmpty()) mUiState.terminalLines = emptyList()
    }

    private fun terminalSessionTitle(session: TerminalSession, index: Int): String {
        val name = try {
            session.mSessionName
        } catch (e: Exception) {
            null
        }
        val title = try {
            session.title
        } catch (e: Exception) {
            null
        }
        val raw = name?.takeIf { it.isNotBlank() }
            ?: title?.takeIf { it.isNotBlank() }
            ?: "Sesi ${index + 1}"
        return raw.trim().replace('\n', ' ').take(32)
    }

    private fun resolveSelectedHandle(sessions: List<OverlayTerminalSession>): String {
        if (sessions.isEmpty()) return ""
        fun has(handle: String?): Boolean =
            !handle.isNullOrEmpty() && sessions.any { it.handle == handle }
        if (has(mTerminalSessionHandle)) return mTerminalSessionHandle
        if (has(mUiState.terminalSessionHandle)) return mUiState.terminalSessionHandle
        val prefHandle = try {
            TermuxAppSharedPreferences.build(this, false)?.currentSession
        } catch (e: Exception) {
            null
        }
        if (has(prefHandle) && prefHandle != null) return prefHandle
        return sessions.last().handle
    }

    private fun refreshTerminal() {
        ensureTermuxBound()
        val service = mTermuxService
        if (service == null) {
            if (mUiState.terminalSessions.isNotEmpty()) mUiState.terminalSessions = emptyList()
            markTerminalUnavailable()
            return
        }
        val list = ArrayList<OverlayTerminalSession>()
        try {
            val rawSessions = ArrayList(service.termuxSessions)
            for (i in rawSessions.indices) {
                val ts = try {
                    rawSessions[i].terminalSession
                } catch (e: Exception) {
                    null
                } ?: continue
                val handle = try {
                    ts.mHandle
                } catch (e: Exception) {
                    ""
                }
                if (handle.isEmpty()) continue
                list.add(OverlayTerminalSession(handle, terminalSessionTitle(ts, i)))
            }
        } catch (e: Exception) {
        }
        if (mUiState.terminalSessions != list) mUiState.terminalSessions = list
        val handle = resolveSelectedHandle(list)
        if (mUiState.terminalSessionHandle != handle) mUiState.terminalSessionHandle = handle
        if (handle.isNotEmpty() && mTerminalSessionHandle != handle) {
            mTerminalSessionHandle = handle
            prefs(this).edit().putString(KEY_TERMINAL_SESSION, handle).apply()
        }
        if (list.isEmpty() && mUiState.terminalSessionPickerOpen) {
            mUiState.terminalSessionPickerOpen = false
        }
        val session = if (handle.isNotEmpty()) {
            try {
                service.getTerminalSessionForHandle(handle)
            } catch (e: Exception) {
                null
            }
        } else null
        if (session == null) {
            markTerminalUnavailable()
            return
        }
        mUiState.terminalAvailable = true
        val transcript = try {
            session.emulator?.screen?.transcriptText.orEmpty()
        } catch (e: Exception) {
            ""
        }
        val clearedSnapshot = mClearedTranscript
        var text = transcript
        var cleared = false
        if (clearedSnapshot != null) {
            when {
                transcript == clearedSnapshot -> {
                    cleared = true
                    text = ""
                }
                transcript.startsWith(clearedSnapshot) -> {
                    text = transcript.substring(clearedSnapshot.length)
                }
                else -> {
                    // Session was restarted or scrolled; stop masking.
                    mClearedTranscript = null
                }
            }
        }
        val lines = parseTerminalLines(text)
        if (mUiState.terminalLines != lines) mUiState.terminalLines = lines
        mUiState.terminalCleared = cleared && lines.isEmpty()
    }

    private fun parseTerminalLines(text: String): List<OverlayTerminalLine> {
        if (text.isEmpty()) return emptyList()
        val result = ArrayList<OverlayTerminalLine>(3)
        val rawLines = text.split('\n')
        for (i in rawLines.indices.reversed()) {
            val cleaned = cleanTerminalLine(rawLines[i])
            if (cleaned.isEmpty()) continue
            val trimmed = cleaned.trimStart()
            val prompt = trimmed.startsWith("\$ ") || trimmed == "\$" ||
                trimmed.startsWith("# ") || trimmed.startsWith("> ")
            result.add(OverlayTerminalLine(cleaned, prompt))
            if (result.size >= 3) break
        }
        result.reverse()
        return result
    }

    private fun cleanTerminalLine(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            if (ch == '\r') continue
            if (ch < ' ' && ch != '\t') continue
            sb.append(ch)
        }
        var line = sb.toString().trimEnd()
        if (line.length > 240) line = line.take(240)
        return line
    }

    override fun onTerminalCtrlC() {
        val session = activeSession() ?: return
        try {
            session.write(byteArrayOf(3), 0, 1)
        } catch (_: Exception) {
            return
        }
        mHandler.postDelayed({ refreshTerminal() }, 200L)
    }

    override fun onTerminalClear() {
        val session = activeSession()
        mClearedTranscript = if (session != null) {
            try {
                session.emulator?.screen?.transcriptText.orEmpty()
            } catch (e: Exception) {
                ""
            }
        } else null
        mUiState.terminalLines = emptyList()
        mUiState.terminalCleared = mUiState.terminalAvailable
    }

    override fun onTerminalOpen() {
        collapseInternal()
        openActivity(Intent(this, TermuxActivity::class.java))
    }

    override fun onTerminalInput(value: String) {
        mUiState.terminalInput = value
    }

    override fun onTerminalSend() {
        val session = activeSession()
        if (session == null) {
            mUiState.terminalAvailable = false
            return
        }
        val payload = mUiState.terminalInput + "\n"
        try {
            val bytes = payload.toByteArray(Charsets.UTF_8)
            session.write(bytes, 0, bytes.size)
        } catch (e: Exception) {
            return
        }
        mUiState.terminalInput = ""
        mHandler.postDelayed({ refreshTerminal() }, 150L)
        mHandler.postDelayed({ refreshTerminal() }, 450L)
    }

    override fun onTerminalSessionPicker(open: Boolean) {
        if (open) refreshTerminal()
        mUiState.terminalSessionPickerOpen = open && mUiState.terminalSessions.isNotEmpty()
    }

    override fun onTerminalSessionSelect(handle: String) {
        val session = try {
            mTermuxService?.getTerminalSessionForHandle(handle)
        } catch (e: Exception) {
            null
        }
        if (session == null) {
            mUiState.terminalSessionPickerOpen = false
            refreshTerminal()
            return
        }
        mTerminalSessionHandle = handle
        prefs(this).edit().putString(KEY_TERMINAL_SESSION, handle).apply()
        mUiState.terminalSessionHandle = handle
        mUiState.terminalSessionPickerOpen = false
        mClearedTranscript = null
        mUiState.terminalCleared = false
        refreshTerminal()
    }

    // ---------------------------------------------------------------- Agnes

    private fun cancelAgnesRequest() {
        mAgnesToken?.cancel()
        mAgnesToken = null
        mAgnesFuture?.cancel(true)
        mAgnesFuture = null
        ++mAgnesGen
    }

    private fun refreshAgnesConfigured() {
        mUiState.agnesConfigured = try {
            AiProviderStore.active(this).isConfigured()
        } catch (e: Exception) {
            false
        }
    }

    override fun onAgnesInput(value: String) {
        mUiState.agnesInput = value
    }

    override fun onAgnesSend() {
        val prompt = mUiState.agnesInput.trim()
        if (prompt.isEmpty() || mUiState.agnesLoading) return
        refreshAgnesConfigured()
        if (!mUiState.agnesConfigured) {
            mUiState.agnesError = getString(R.string.kaimux_overlay_ai_unconfigured)
            mUiState.agnesReply = ""
            mUiState.agnesCommand = ""
            return
        }
        val gen = ++mAgnesGen
        mUiState.agnesInput = ""
        mUiState.agnesLoading = true
        mUiState.agnesError = ""
        mUiState.agnesReply = ""
        mUiState.agnesCommand = ""
        val token = AiStreamClient.CancelToken()
        mAgnesToken = token
        val app = applicationContext
        val future = try {
            mAgnesExecutor.submit(Runnable {
                var reply: String? = null
                var error: String? = null
                try {
                    val agentName = AgentSettings.agentName(app)
                    val system = "Kamu $agentName di dalam Kaimux, terminal Android. Jawab ringkas " +
                        "dalam Bahasa Indonesia. Jika pengguna meminta perintah terminal, tulis " +
                        "perintah tepatnya di dalam satu blok kode markdown di awal jawaban."
                    reply = AgnesAgent.chatStandalone(
                        app,
                        system,
                        ArrayList<String>(),
                        prompt,
                        null,
                        token
                    )
                } catch (e: Exception) {
                    error = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                }
                mHandler.post {
                    if (gen != mAgnesGen) return@post
                    if (mAgnesToken === token) mAgnesToken = null
                    mAgnesFuture = null
                    mUiState.agnesLoading = false
                    if (error != null) {
                        mUiState.agnesError = "Gagal: $error"
                        mUiState.agnesReply = ""
                        mUiState.agnesCommand = ""
                    } else {
                        val text = reply?.trim().orEmpty()
                        mUiState.agnesError = ""
                        mUiState.agnesReply = text
                        mUiState.agnesCommand = extractCommand(text)
                    }
                }
            })
        } catch (e: Exception) {
            if (gen == mAgnesGen) {
                mAgnesToken = null
                mAgnesFuture = null
                mUiState.agnesLoading = false
                mUiState.agnesError = "Gagal: " + (e.message ?: e.javaClass.simpleName)
            }
            return
        }
        mAgnesFuture = future
    }

    override fun onAgnesCancel() {
        if (!mUiState.agnesLoading) return
        cancelAgnesRequest()
        mUiState.agnesLoading = false
        mUiState.agnesError = "Dibatalkan"
        mUiState.agnesReply = ""
        mUiState.agnesCommand = ""
    }

    override fun onAgnesPaste() {
        val command = mUiState.agnesCommand
        if (command.isEmpty()) return
        val session = activeSession()
        if (session == null) {
            Toast.makeText(this, R.string.kaimux_overlay_no_terminal, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val bytes = command.toByteArray(Charsets.UTF_8)
            session.write(bytes, 0, bytes.size)
            Toast.makeText(this, getString(R.string.kaimux_overlay_pasted), Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(
                this,
                getString(R.string.kaimux_overlay_paste_failed, e.message ?: "?"),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onAgnesOpen() {
        collapseInternal()
        refreshAgnesConfigured()
        val intent = Intent(this, AiActivity::class.java)
        if (!mUiState.agnesConfigured) {
            intent.putExtra(AiActivity.EXTRA_OPEN_PANEL, "profiles")
        }
        openActivity(intent)
    }

    private fun extractCommand(reply: String): String {
        if (reply.isBlank()) return ""
        val fence = Regex("```[^\\n]*\\n([\\s\\S]*?)```")
        val block = fence.find(reply)?.groupValues?.getOrNull(1)?.trim()
        if (!block.isNullOrEmpty()) return block
        val inline = Regex("`([^`\\n]+)`").find(reply)?.groupValues?.getOrNull(1)?.trim()
        return inline.orEmpty()
    }

    // ---------------------------------------------------------------- music

    private fun refreshMusic() {
        val track = try {
            MusicPlayerService.currentTrackNow()
        } catch (e: Exception) {
            null
        }
        val playing = try {
            MusicPlayerService.isPlayingNow()
        } catch (e: Exception) {
            false
        }
        // MusicPlayerService only updates sPositionNow when the session state
        // changes (play/pause/seek). Between those updates the mini progress
        // bar would freeze, so advance the position locally by real elapsed
        // time while the track is actively playing. A seek bumps the service
        // snapshot; when it deviates from our interpolation we resync.
        val key = track?.stableKey() ?: ""
        val now = System.currentTimeMillis()
        val servicePos = try {
            MusicPlayerService.positionNow()
        } catch (e: Exception) {
            0
        }
        val position: Int
        if (key == mMusicTrackKey && playing) {
            val elapsed = (now - mMusicLastSeenMs).toInt()
            val interpolated = mMusicLastPosMs + elapsed
            position = if (servicePos > 0 && Math.abs(servicePos - interpolated) > 1500) {
                servicePos
            } else {
                interpolated
            }
        } else {
            position = servicePos
            mMusicTrackKey = key
        }
        val duration = try {
            val d = MusicPlayerService.durationNow()
            if (d > 0) d else (track?.durationMs ?: 0L).toInt()
        } catch (e: Exception) {
            0
        }
        val clampedPos = if (duration > 0) {
            position.coerceIn(0, duration)
        } else {
            position.coerceIn(0, 10_000_000)
        }
        mUiState.musicPositionMs = clampedPos
        mMusicLastPosMs = clampedPos
        mMusicLastSeenMs = now
        mUiState.musicHasTrack = track != null
        mUiState.musicTitle = if (track != null) track.displayTitle() else ""
        val artist = if (track != null) track.displayArtist() else ""
        mUiState.musicArtist = artist.ifBlank {
            if (track != null) track.displayAlbum() else ""
        }
        mUiState.musicPlaying = playing
        mUiState.musicDurationMs = duration.coerceAtLeast(0)
        if (key != mUiState.musicArtKey) {
            mUiState.musicArtKey = key
            mUiState.musicArtwork = null
            if (track != null) {
                val cached = try {
                    ArtworkLoader.getCached(track)
                } catch (e: Exception) {
                    null
                }
                if (cached != null) {
                    mUiState.musicArtwork = cached
                } else {
                    try {
                        ArtworkLoader.load(this, track) { bitmap ->
                            if (mUiState.musicArtKey == key) mUiState.musicArtwork = bitmap
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun refreshMusicSoon() {
        mHandler.postDelayed({ refreshMusic() }, 150L)
        mHandler.postDelayed({ refreshMusic() }, 500L)
    }

    override fun onMusicPrev() {
        MusicPlayerService.command(this, MusicPlayerService.ACTION_PREVIOUS)
        refreshMusicSoon()
    }

    override fun onMusicToggle() {
        MusicPlayerService.command(this, MusicPlayerService.ACTION_TOGGLE)
        refreshMusicSoon()
    }

    override fun onMusicNext() {
        MusicPlayerService.command(this, MusicPlayerService.ACTION_NEXT)
        refreshMusicSoon()
    }

    override fun onMusicOpen() {
        collapseInternal()
        val hasTrack = try {
            MusicPlayerService.currentTrackNow() != null
        } catch (e: Exception) {
            false
        }
        val target = if (hasTrack) MusicPlayerActivity::class.java else MusicActivity::class.java
        openActivity(Intent(this, target))
    }

    private fun openActivity(intent: Intent) {
        try {
            intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal membuka: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------------------------------------------------------- uptime

    private fun updateUptime() {
        val started = prefs(this).getLong(KEY_STARTED, 0L)
        if (started <= 0L) return
        val seconds = ((System.currentTimeMillis() - started) / 1000L).coerceAtLeast(0L)
        val formatted = formatUptime(seconds)
        if (mUiState.uptime != formatted) mUiState.uptime = formatted
    }

    private fun formatUptime(totalSeconds: Long): String {
        val s = totalSeconds.coerceAtLeast(0L)
        val hours = s / 3600
        val minutes = (s % 3600) / 60
        val seconds = s % 60
        return if (hours > 0) {
            String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    // ---------------------------------------------------------------- notification

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.kaimux_overlay_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.kaimux_overlay_subtitle)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, com.termux.app.activities.SettingsActivity::class.java),
            flags
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            flags
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        var base = builder
            .setSmallIcon(R.drawable.ic_kaimux_overlay)
            .setContentTitle(getString(R.string.kaimux_overlay_notification_title))
            .setContentText(getString(R.string.kaimux_overlay_notification_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
        @Suppress("DEPRECATION")
        base = base.addAction(0, getString(R.string.kaimux_overlay_notification_stop), stop)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            base.setShowWhen(false).build()
        } else {
            base.build()
        }
    }

    private fun stopForegroundCompat() {
        @Suppress("DEPRECATION")
        stopForeground(true)
    }

    /**
     * Minimal lifecycle + saved-state host for the overlay [ComposeView].
     * The view is attached to a WindowManager window rather than an Activity,
     * so the owner is driven manually by attach/detach.
     */
    private class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val savedStateController =
            SavedStateRegistryController.create(this)
        private var mCreated = false
        private var mDestroyed = false

        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry
            get() = savedStateController.savedStateRegistry

        fun onCreate() {
            if (mCreated) return
            mCreated = true
            savedStateController.performRestore(null)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        }

        fun onStart() {
            if (mDestroyed) return
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        }

        fun onResume() {
            if (mDestroyed) return
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun onDestroy() {
            if (mDestroyed || !mCreated) return
            mDestroyed = true
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
    }
}
