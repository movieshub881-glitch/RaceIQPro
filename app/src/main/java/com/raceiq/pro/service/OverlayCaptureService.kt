package com.raceiq.pro.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.raceiq.pro.MainActivity
import com.raceiq.pro.R
import com.raceiq.pro.RaceIQApplication
import com.raceiq.pro.data.EnginePreferencesRepository
import com.raceiq.pro.engine.Vehicle
import com.raceiq.pro.ocr.BitmapPreprocessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Chamet Race গেমের উপর ভাসমান HUD চালায়, সরাসরি র‍্যামে স্ক্রিন ক্যাপচার করে ML Kit OCR +
 * PodiumWinnerMatcher চালায়, অটো-প্রেডিকশন দেখায় ও ফলাফল সেভ করে।
 */
class OverlayCaptureService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val saveMutex = Mutex()
    private val coordinatorLock = Any()
    private val isCaptureBusy = AtomicBoolean(false)

    private lateinit var app: RaceIQApplication
    private lateinit var prefs: SharedPreferences
    private lateinit var windowManager: WindowManager
    private lateinit var windowParams: WindowManager.LayoutParams
    private lateinit var screenCaptureController: ScreenCaptureController
    private lateinit var coordinator: RaceAutoSessionCoordinator
    private lateinit var hudHolder: OverlayHudViewHolder

    private var autoLoopJob: Job? = null
    private var overlayAttached: Boolean = false
    private var autoCaptureEnabled: Boolean = true
    private var foregroundStartedType: Int = -1
    private var currentHudScale: Float = 1.0f

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        app = application as RaceIQApplication
        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        currentHudScale = prefs.getFloat(KEY_HUD_SCALE, 1.0f)
            .coerceIn(OverlayHudViewHolder.MIN_HUD_SCALE, OverlayHudViewHolder.MAX_HUD_SCALE)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        coordinator = RaceAutoSessionCoordinator(app.engine)
        serviceScope.launch {
            app.repository.dataFlow.collect { saved ->
                synchronized(coordinatorLock) {
                    coordinator.syncHistory(saved.history)
                }
            }
        }
        screenCaptureController = ScreenCaptureController(applicationContext) {
            onProjectionRevoked()
        }

        hudHolder = OverlayHudViewHolder(
            context = this,
            onDragMove = { dx, dy -> moveOverlayBy(dx, dy) },
            onDragEnd = { snapOverlayToNearestEdge() },
            onCycleTrack = {
                serviceScope.launch {
                    val u = synchronized(coordinatorLock) {
                        coordinator.cycleTrack(
                            isOverlayRunning = overlayAttached,
                            hasProjection = screenCaptureController.isActive,
                            isAutoCaptureEnabled = autoCaptureEnabled
                        )
                    }
                    applyCoordinatorUpdate(u)
                }
            },
            onCycleSlot = {
                serviceScope.launch {
                    val u = synchronized(coordinatorLock) {
                        coordinator.cycleSlot(
                            isOverlayRunning = overlayAttached,
                            hasProjection = screenCaptureController.isActive,
                            isAutoCaptureEnabled = autoCaptureEnabled
                        )
                    }
                    applyCoordinatorUpdate(u)
                }
            },
            onCycleVehicle = { slotIdx ->
                serviceScope.launch {
                    val u = synchronized(coordinatorLock) {
                        coordinator.cycleVehicle(
                            slotIdx,
                            isOverlayRunning = overlayAttached,
                            hasProjection = screenCaptureController.isActive,
                            isAutoCaptureEnabled = autoCaptureEnabled
                        )
                    }
                    applyCoordinatorUpdate(u)
                }
            },
            onQuickWinner = { winner ->
                serviceScope.launch {
                    val u = synchronized(coordinatorLock) {
                        coordinator.logQuickWinner(
                            winner,
                            isOverlayRunning = overlayAttached,
                            hasProjection = screenCaptureController.isActive,
                            isAutoCaptureEnabled = autoCaptureEnabled
                        )
                    }
                    applyCoordinatorUpdate(u)
                }
            },
            onScanNow = { triggerManualOrPermissionCapture() },
            onToggleAutoCapture = { enabled -> setAutoCaptureState(enabled) },
            onOpenApp = { openMainApp() },
            onStopOverlay = { stopSelfCleanly() },
            initialScale = currentHudScale,
            onScalePreview = { scale ->
                currentHudScale = scale
                clampOverlayPosition()
            },
            onScaleCommit = { scale -> saveAndPublishHudScale(scale) }
        )

        attachOverlayWindowIfPermitted()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_WITH_PROJECTION -> {
                startForegroundCompat(useMediaProjection = true)
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
                val resultData = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
                autoCaptureEnabled = intent.getBooleanExtra(EXTRA_AUTO_CAPTURE, true)
                if (resultCode != Int.MIN_VALUE && resultData != null) {
                    val started = screenCaptureController.start(resultCode, resultData)
                    if (!started) {
                        Toast.makeText(this, "স্ক্রিন ক্যাপচার শুরু করা যায়নি", Toast.LENGTH_SHORT).show()
                    }
                }
                publishIdleState()
                updateNotification()
                if (screenCaptureController.isActive && autoCaptureEnabled) {
                    startAutoCaptureLoop()
                }
            }

            ACTION_START_OVERLAY_ONLY -> {
                startForegroundCompat(useMediaProjection = false)
                autoCaptureEnabled = false
                publishIdleState()
                updateNotification()
            }

            ACTION_CAPTURE_NOW -> {
                startForegroundCompat(useMediaProjection = screenCaptureController.isActive)
                triggerManualOrPermissionCapture()
            }

            ACTION_SET_AUTO_CAPTURE -> {
                val requested = intent.getBooleanExtra(EXTRA_AUTO_CAPTURE, true)
                startForegroundCompat(useMediaProjection = screenCaptureController.isActive)
                setAutoCaptureState(requested)
            }

            ACTION_SET_HUD_SCALE -> {
                val requested = intent.getFloatExtra(EXTRA_HUD_SCALE, currentHudScale)
                    .coerceIn(OverlayHudViewHolder.MIN_HUD_SCALE, OverlayHudViewHolder.MAX_HUD_SCALE)
                startForegroundCompat(useMediaProjection = screenCaptureController.isActive)
                mainHandler.post {
                    hudHolder.applyHudScale(requested)
                    saveAndPublishHudScale(requested)
                }
            }

            ACTION_STOP_SERVICE -> {
                stopSelfCleanly()
            }

            else -> {
                startForegroundCompat(useMediaProjection = screenCaptureController.isActive)
                publishIdleState()
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        screenCaptureController.updateDisplayMetrics()
        clampOverlayPosition()
    }

    override fun onDestroy() {
        autoLoopJob?.cancel()
        screenCaptureController.stop()
        detachOverlayWindow()
        LiveOverlayBus.update {
            it.copy(
                isOverlayRunning = false,
                hasProjection = false,
                isScanning = false,
                statusMessage = "ওভারলে বন্ধ রয়েছে"
            )
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat(useMediaProjection: Boolean) {
        val targetType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (useMediaProjection) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
        } else {
            0
        }

        val notification = buildNotification()
        if (foregroundStartedType == targetType && foregroundStartedType != -1) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            nm.notify(NOTIFICATION_ID, notification)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && targetType != 0) {
            startForeground(NOTIFICATION_ID, notification, targetType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        foregroundStartedType = targetType
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            101,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val scanIntent = PendingIntent.getService(
            this,
            102,
            Intent(this, OverlayCaptureService::class.java).apply { action = ACTION_CAPTURE_NOW },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            103,
            Intent(this, OverlayCaptureService::class.java).apply { action = ACTION_STOP_SERVICE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val currentState = LiveOverlayBus.state.value
        val contentTitle = if (screenCaptureController.isActive) {
            "RaceIQ Live অটো-লগার চালু"
        } else {
            "RaceIQ ফ্লোটিং HUD প্রস্তুত"
        }
        val contentText = currentState.statusMessage

        return NotificationCompat.Builder(this, RaceIQApplication.CHANNEL_ID_OVERLAY)
            .setSmallIcon(R.drawable.ic_overlay_race)
            .setContentTitle(contentTitle)
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .addAction(0, "স্ক্যান", scanIntent)
            .addAction(0, "বন্ধ", stopIntent)
            .build()
    }

    private fun attachOverlayWindowIfPermitted() {
        if (overlayAttached || !Settings.canDrawOverlays(this)) return

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val savedX = prefs.getInt(KEY_OVERLAY_X, 18)
        val savedY = prefs.getInt(KEY_OVERLAY_Y, 160)

        windowParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX
            y = savedY
        }

        runCatching {
            windowManager.addView(hudHolder.rootView, windowParams)
            overlayAttached = true
            clampOverlayPosition()
        }.onFailure {
            overlayAttached = false
        }
    }

    private fun detachOverlayWindow() {
        if (!overlayAttached) return
        runCatching { windowManager.removeView(hudHolder.rootView) }
        overlayAttached = false
    }

    private fun moveOverlayBy(dx: Int, dy: Int) {
        if (!overlayAttached) return
        val metrics = resources.displayMetrics
        val maxX = (metrics.widthPixels - hudHolder.rootView.width.coerceAtLeast(100)).coerceAtLeast(0)
        val maxY = (metrics.heightPixels - hudHolder.rootView.height.coerceAtLeast(100)).coerceAtLeast(0)
        windowParams.x = (windowParams.x + dx).coerceIn(0, maxX)
        windowParams.y = (windowParams.y + dy).coerceIn(0, maxY)
        runCatching { windowManager.updateViewLayout(hudHolder.rootView, windowParams) }
    }

    private fun snapOverlayToNearestEdge() {
        if (!overlayAttached) return
        val screenW = resources.displayMetrics.widthPixels
        val viewW = hudHolder.rootView.width.coerceAtLeast(100)
        if (!hudHolder.isHudExpanded()) {
            val center = windowParams.x + viewW / 2
            windowParams.x = if (center < screenW / 2) 12 else (screenW - viewW - 12).coerceAtLeast(12)
        }
        clampOverlayPosition()
        prefs.edit()
            .putInt(KEY_OVERLAY_X, windowParams.x)
            .putInt(KEY_OVERLAY_Y, windowParams.y)
            .apply()
    }

    private fun clampOverlayPosition() {
        if (!overlayAttached) return
        val metrics = resources.displayMetrics
        val maxX = (metrics.widthPixels - hudHolder.rootView.width.coerceAtLeast(100)).coerceAtLeast(0)
        val maxY = (metrics.heightPixels - hudHolder.rootView.height.coerceAtLeast(100)).coerceAtLeast(0)
        windowParams.x = windowParams.x.coerceIn(0, maxX)
        windowParams.y = windowParams.y.coerceIn(0, maxY)
        runCatching { windowManager.updateViewLayout(hudHolder.rootView, windowParams) }
    }

    private fun setAutoCaptureState(enabled: Boolean) {
        autoCaptureEnabled = enabled
        if (enabled) {
            if (!screenCaptureController.isActive) {
                startActivity(MediaProjectionPermissionActivity.createIntent(this, autoCapture = true))
            } else {
                startAutoCaptureLoop()
            }
        } else {
            autoLoopJob?.cancel()
            autoLoopJob = null
        }
        publishIdleState()
    }

    private fun startAutoCaptureLoop() {
        autoLoopJob?.cancel()
        autoLoopJob = serviceScope.launch {
            // ওভারলে চালু হওয়ার সাথে সাথে প্রথম স্ক্যান
            delay(350L)
            while (isActive && autoCaptureEnabled && screenCaptureController.isActive) {
                performCaptureAndAnalyze()
                val state = LiveOverlayBus.state.value
                val intervalMs = if ((state.prediction != null || state.cards.size == 3) && !state.isOutcomeLogged) {
                    ACTIVE_RACE_POLL_MS
                } else {
                    IDLE_AUTO_POLL_MS
                }
                delay(intervalMs)
            }
        }
    }

    private fun triggerManualOrPermissionCapture() {
        if (!screenCaptureController.isActive) {
            startActivity(MediaProjectionPermissionActivity.createIntent(this, autoCapture = autoCaptureEnabled))
            return
        }
        serviceScope.launch {
            performCaptureAndAnalyze()
        }
    }

    private suspend fun performCaptureAndAnalyze() {
        if (!screenCaptureController.isActive) return
        if (!isCaptureBusy.compareAndSet(false, true)) return

        try {
            withContext(Dispatchers.Main) {
                LiveOverlayBus.update { it.copy(isScanning = true) }
                hudHolder.render(LiveOverlayBus.state.value)
            }

            val overlayRect = getVisibleOverlayScreenRect()
            val rawBitmap = screenCaptureController.captureBitmap(timeoutMs = 850L)
            if (rawBitmap == null) {
                publishIdleState("ফ্রেম পাওয়া যায়নি — গেম স্ক্রিন চালিয়ে রাখুন")
                return
            }

            val prepared = try {
                BitmapPreprocessor.prepareFrameBitmaps(
                    source = rawBitmap,
                    cropSystemBars = true,
                    enhanceContrast = true,
                    overlayBoundsInScreen = overlayRect
                )
            } finally {
                if (!rawBitmap.isRecycled) rawBitmap.recycle()
            }

            val parsed = try {
                app.screenshotReader.analyzeLiveBitmaps(
                    ocrBitmap = prepared.ocrBitmap,
                    colorBitmap = prepared.colorBitmap,
                    maskedBounds = prepared.maskedOutputBounds
                )
            } finally {
                if (prepared.ocrBitmap !== prepared.colorBitmap && !prepared.ocrBitmap.isRecycled) {
                    prepared.ocrBitmap.recycle()
                }
                if (!prepared.colorBitmap.isRecycled) {
                    prepared.colorBitmap.recycle()
                }
            }

            val update = synchronized(coordinatorLock) {
                coordinator.onScanResult(
                    parsed = parsed,
                    nowMillis = System.currentTimeMillis(),
                    isOverlayRunning = overlayAttached,
                    hasProjection = screenCaptureController.isActive,
                    isAutoCaptureEnabled = autoCaptureEnabled
                )
            }
            applyCoordinatorUpdate(update)
        } catch (_: Throwable) {
            publishIdleState("স্ক্যান প্রক্রিয়ায় ত্রুটি — আবার চেষ্টা হচ্ছে")
        } finally {
            isCaptureBusy.set(false)
        }
    }

    private fun applyCoordinatorUpdate(update: SessionUpdate) {
        val prev = LiveOverlayBus.state.value
        val enrichedState = update.overlayState.copy(
            hudScale = currentHudScale,
            activeAiJudgeLabel = prev.activeAiJudgeLabel
        )
        LiveOverlayBus.publish(enrichedState)
        mainHandler.post {
            hudHolder.render(enrichedState)
            updateNotification()
        }

        val updatedSnapshot = update.updatedSnapshot
        val newHistoryEntry = update.newHistoryEntry
        if (updatedSnapshot != null) {
            serviceScope.launch {
                saveMutex.withLock {
                    val current = app.repository.dataFlow.first()
                    val nextHistory = if (newHistoryEntry != null) {
                        (listOf(newHistoryEntry) + current.history)
                            .take(EnginePreferencesRepository.MAX_HISTORY_ITEMS)
                    } else {
                        current.history
                    }
                    app.repository.save(updatedSnapshot, nextHistory)
                }
            }
        }
    }

    private fun publishIdleState(statusOverride: String? = null) {
        val prev = LiveOverlayBus.state.value
        val state = synchronized(coordinatorLock) {
            coordinator.currentState(
                isOverlayRunning = overlayAttached,
                hasProjection = screenCaptureController.isActive,
                isAutoCaptureEnabled = autoCaptureEnabled,
                isScanning = false,
                statusOverride = statusOverride
            )
        }.copy(
            hudScale = currentHudScale,
            activeAiJudgeLabel = prev.activeAiJudgeLabel
        )
        LiveOverlayBus.publish(state)
        mainHandler.post {
            hudHolder.render(state)
            updateNotification()
        }
    }

    private fun onProjectionRevoked() {
        autoLoopJob?.cancel()
        autoCaptureEnabled = false
        startForegroundCompat(useMediaProjection = false)
        publishIdleState("স্ক্রিন ক্যাপচার অনুমোদন বন্ধ হয়েছে")
    }

    private fun getVisibleOverlayScreenRect(): Rect? {
        if (!overlayAttached) return null
        var rect: Rect? = null
        val latch = CountDownLatch(1)
        mainHandler.post {
            runCatching {
                val root = hudHolder.rootView
                if (root.isShown && root.width > 0 && root.height > 0) {
                    val loc = IntArray(2)
                    root.getLocationOnScreen(loc)
                    rect = Rect(loc[0], loc[1], loc[0] + root.width, loc[1] + root.height)
                }
            }
            latch.countDown()
        }
        runCatching { latch.await(120L, TimeUnit.MILLISECONDS) }
        return rect
    }

    private fun openMainApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(intent)
    }

    private fun saveAndPublishHudScale(scale: Float) {
        val clamped = scale.coerceIn(OverlayHudViewHolder.MIN_HUD_SCALE, OverlayHudViewHolder.MAX_HUD_SCALE)
        currentHudScale = clamped
        prefs.edit().putFloat(KEY_HUD_SCALE, clamped).apply()
        LiveOverlayBus.update { it.copy(hudScale = clamped) }
        clampOverlayPosition()
    }

    private fun stopSelfCleanly() {
        autoLoopJob?.cancel()
        screenCaptureController.stop()
        detachOverlayWindow()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val PREFS_NAME = "raceiq_overlay_prefs"
        private const val KEY_OVERLAY_X = "overlay_x"
        private const val KEY_OVERLAY_Y = "overlay_y"
        private const val KEY_HUD_SCALE = "hud_scale"

        private const val NOTIFICATION_ID = 4109
        private const val IDLE_AUTO_POLL_MS = 3_000L
        private const val ACTIVE_RACE_POLL_MS = 1_200L

        const val ACTION_START_OVERLAY_ONLY = "com.raceiq.pro.action.START_OVERLAY_ONLY"
        const val ACTION_START_WITH_PROJECTION = "com.raceiq.pro.action.START_WITH_PROJECTION"
        const val ACTION_CAPTURE_NOW = "com.raceiq.pro.action.CAPTURE_NOW"
        const val ACTION_SET_AUTO_CAPTURE = "com.raceiq.pro.action.SET_AUTO_CAPTURE"
        const val ACTION_SET_HUD_SCALE = "com.raceiq.pro.action.SET_HUD_SCALE"
        const val ACTION_STOP_SERVICE = "com.raceiq.pro.action.STOP_SERVICE"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_AUTO_CAPTURE = "extra_auto_capture"
        const val EXTRA_HUD_SCALE = "extra_hud_scale"

        fun loadPreferredHudScale(context: Context): Float {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getFloat(KEY_HUD_SCALE, 1.0f)
                .coerceIn(OverlayHudViewHolder.MIN_HUD_SCALE, OverlayHudViewHolder.MAX_HUD_SCALE)
        }

        fun savePreferredHudScale(context: Context, scale: Float) {
            val clamped = scale.coerceIn(OverlayHudViewHolder.MIN_HUD_SCALE, OverlayHudViewHolder.MAX_HUD_SCALE)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putFloat(KEY_HUD_SCALE, clamped)
                .apply()
            LiveOverlayBus.update { it.copy(hudScale = clamped) }
        }

        fun setHudScale(context: Context, scale: Float) {
            val clamped = scale.coerceIn(OverlayHudViewHolder.MIN_HUD_SCALE, OverlayHudViewHolder.MAX_HUD_SCALE)
            savePreferredHudScale(context, clamped)
            if (LiveOverlayBus.state.value.isOverlayRunning) {
                val intent = Intent(context, OverlayCaptureService::class.java).apply {
                    action = ACTION_SET_HUD_SCALE
                    putExtra(EXTRA_HUD_SCALE, clamped)
                }
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun startOverlayOnly(context: Context) {
            val intent = Intent(context, OverlayCaptureService::class.java).apply {
                action = ACTION_START_OVERLAY_ONLY
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startWithProjection(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            autoCapture: Boolean = true
        ) {
            val intent = Intent(context, OverlayCaptureService::class.java).apply {
                action = ACTION_START_WITH_PROJECTION
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
                putExtra(EXTRA_AUTO_CAPTURE, autoCapture)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun requestCaptureNow(context: Context) {
            val intent = Intent(context, OverlayCaptureService::class.java).apply {
                action = ACTION_CAPTURE_NOW
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun setAutoCapture(context: Context, enabled: Boolean) {
            val intent = Intent(context, OverlayCaptureService::class.java).apply {
                action = ACTION_SET_AUTO_CAPTURE
                putExtra(EXTRA_AUTO_CAPTURE, enabled)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopService(context: Context) {
            val intent = Intent(context, OverlayCaptureService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            context.startService(intent)
        }
    }
}
