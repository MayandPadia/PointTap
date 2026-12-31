package com.pointtap.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Surface
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.pointtap.actions.AccessibilityServiceBridge
import com.pointtap.app.MainActivity
import com.pointtap.app.R
import com.pointtap.core.model.CalibrationMapper
import com.pointtap.core.model.DelegateType
import com.pointtap.core.model.GestureState
import com.pointtap.core.model.TrackingCameraState
import com.pointtap.filtering.OneEuroFilter2D
import com.pointtap.gesture.GestureConfig
import com.pointtap.gesture.GestureEvent
import com.pointtap.gesture.GestureStateMachine
import com.pointtap.overlay.OverlayCursorState
import com.pointtap.overlay.SystemOverlayController
import com.pointtap.settings.SharedPreferencesSettingsRepository
import com.pointtap.tracking.CameraHandTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ServiceStopReason {
    NONE,
    USER_STOPPED,
    SCREEN_LOCKED,
    ACCESSIBILITY_TURNED_OFF,
    CAMERA_ERROR,
}

data class ServiceRuntimeStatus(
    val isRunning: Boolean = false,
    val isPausedForCameraInUse: Boolean = false,
    val cameraState: TrackingCameraState = TrackingCameraState.STOPPED,
    val gestureState: GestureState = GestureState.IDLE,
    val handsCount: Int = 0,
    val hasFace: Boolean = false,
    val fps: Float = 0f,
    val handLatencyMs: Long = 0L,
    val delegate: DelegateType = DelegateType.UNINITIALIZED,
    val stopReason: ServiceStopReason = ServiceStopReason.NONE,
    val statusMessage: String = "Ready",
    val tapsDispatched: Int = 0,
)

object TrackingServiceStatus {
    private val _status = MutableStateFlow(ServiceRuntimeStatus())
    val status: StateFlow<ServiceRuntimeStatus> = _status.asStateFlow()

    internal fun update(transform: (ServiceRuntimeStatus) -> ServiceRuntimeStatus) {
        _status.update(transform)
    }

    fun clearStopReason() {
        _status.update { it.copy(stopReason = ServiceStopReason.NONE) }
    }
}

/**
 * Foreground service (`foregroundServiceType="camera"`) running headless hand tracking
 * while the user operates other apps and the home screen.
 *
 * Handles:
 * - Persistent notification with a working Stop action button
 * - Non-touchable `TYPE_ACCESSIBILITY_OVERLAY` cursor + ripple updates
 * - System-wide `dispatchGesture` taps via [PointTapAccessibilityService]
 * - Camera-in-use pause & auto-resume via [CameraManager.AvailabilityCallback]
 * - Screen-off/lock clean shutdown (user restarts from app)
 * - Accessibility-disabled clean shutdown with alert notification
 * - Display rotation updates so coordinates stay aligned
 */
class PointTapForegroundService : Service(), LifecycleOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var tracker: CameraHandTracker
    private lateinit var settingsRepository: SharedPreferencesSettingsRepository
    private lateinit var notificationManager: NotificationManager
    private lateinit var cameraManager: CameraManager
    private lateinit var displayManager: DisplayManager

    private val cursorFilter = OneEuroFilter2D()
    private val gestureMachine = GestureStateMachine()
    private var calibrationMapper = CalibrationMapper(com.pointtap.core.model.CalibrationProfile.DEFAULT)

    private var frontCameraId: String? = null
    private var pausedForCameraInUse = false
    private var rippleCounter = 0
    private var lastRipplePoint: com.pointtap.core.model.NormalizedPoint? = null
    private var latestFilteredCursor: com.pointtap.core.model.NormalizedPoint? = null
    private var latestIsPointing = false
    private var tapsDispatched = 0
    private var isStopping = false
    private var loopJob: Job? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                Log.i(TAG, "Screen turned off; stopping camera foreground service cleanly")
                stopWithReason(
                    reason = ServiceStopReason.SCREEN_LOCKED,
                    alertTitle = "PointTap stopped",
                    alertText = "Camera stopped when the screen locked. Open PointTap to restart.",
                )
            }
        }
    }

    private val cameraAvailabilityCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) {
            if (cameraId == frontCameraId && pausedForCameraInUse && !isStopping) {
                Log.i(TAG, "Front camera free again; resuming headless tracking")
                pausedForCameraInUse = false
                updateNotification("PointTap is tracking", "Hold your index finger still to tap. Tap Stop anytime.")
                TrackingServiceStatus.update {
                    it.copy(
                        isPausedForCameraInUse = false,
                        statusMessage = "Tracking across apps",
                    )
                }
                tracker.startHeadless(this@PointTapForegroundService)
                updateDisplayRotation()
            }
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) {
                updateDisplayRotation()
                SystemOverlayController.refreshBounds()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        createNotificationChannels()

        settingsRepository = SharedPreferencesSettingsRepository(applicationContext)
        tracker = CameraHandTracker(applicationContext)
        frontCameraId = findFrontCameraId()

        AccessibilityServiceBridge.registerOverlayHost(SystemOverlayController)
        AccessibilityServiceBridge.setOnDisconnectedListener {
            Handler(Looper.getMainLooper()).post {
                if (!isStopping) {
                    stopWithReason(
                        reason = ServiceStopReason.ACCESSIBILITY_TURNED_OFF,
                        alertTitle = "PointTap stopped",
                        alertText = "Accessibility service was turned off. Open PointTap to turn it back on.",
                    )
                }
            }
        }

        registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        cameraManager.registerAvailabilityCallback(cameraAvailabilityCallback, Handler(Looper.getMainLooper()))
        displayManager.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopWithReason(ServiceStopReason.USER_STOPPED, alertTitle = null, alertText = null)
            return START_NOT_STICKY
        }

        if (!AccessibilityServiceBridge.isConnected.value) {
            stopWithReason(
                reason = ServiceStopReason.ACCESSIBILITY_TURNED_OFF,
                alertTitle = "PointTap needs Accessibility",
                alertText = "Enable PointTap in Accessibility settings to tap in other apps.",
            )
            return START_NOT_STICKY
        }

        startForegroundSafely(
            buildTrackingNotification(
                title = "PointTap is tracking",
                text = "Normal touch still works. Tap Stop anytime.",
            ),
        )

        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        tapsDispatched = 0
        pausedForCameraInUse = false
        isStopping = false
        TrackingServiceStatus.update {
            ServiceRuntimeStatus(
                isRunning = true,
                cameraState = TrackingCameraState.STARTING,
                statusMessage = "Starting camera…",
            )
        }

        // Attach overlay if AccessibilityService is already alive.
        AccessibilityServiceBridge.currentService()?.let { SystemOverlayController.attach(it) }

        // Keep tracker running headless & observe preferences/state.
        tracker.setFaceTrackingEnabled(false) // Headless mode skips face mesh to maximize FPS and battery life.
        tracker.startHeadless(this)
        updateDisplayRotation()
        startObserversAndLoop()

        return START_NOT_STICKY
    }

    private fun startObserversAndLoop() {
        loopJob?.cancel()
        loopJob = serviceScope.launch {
            launch {
                settingsRepository.preferences.collect { prefs ->
                    calibrationMapper = CalibrationMapper(prefs.calibration)
                    cursorFilter.applySmoothingLevel(prefs.tuning.smoothing)
                    gestureMachine.updateConfig(GestureConfig(holdDurationMs = prefs.holdDurationMs))
                }
            }

            launch {
                tracker.cameraState.collect { camState ->
                    if (camState == TrackingCameraState.CAMERA_IN_USE && !isStopping) {
                        pausedForCameraInUse = true
                        SystemOverlayController.hideCursor()
                        updateNotification(
                            "PointTap paused",
                            "Another app is using the camera. Resumes when free.",
                        )
                        TrackingServiceStatus.update {
                            it.copy(
                                cameraState = camState,
                                isPausedForCameraInUse = true,
                                statusMessage = "Paused — another app is using the camera",
                            )
                        }
                    } else if (camState == TrackingCameraState.ACTIVE && !isStopping) {
                        pausedForCameraInUse = false
                        updateNotification(
                            "PointTap is tracking",
                            "Normal touch still works. Tap Stop anytime.",
                        )
                        TrackingServiceStatus.update {
                            it.copy(
                                cameraState = camState,
                                isPausedForCameraInUse = false,
                                statusMessage = "Tracking across apps",
                            )
                        }
                    } else if (camState == TrackingCameraState.ERROR && !isStopping) {
                        stopWithReason(
                            reason = ServiceStopReason.CAMERA_ERROR,
                            alertTitle = "PointTap camera error",
                            alertText = tracker.errorMessage.value ?: "Could not access the front camera.",
                        )
                    }
                }
            }

            launch {
                tracker.frameFlow.collect { frame ->
                    val now = SystemClock.uptimeMillis()
                    val prefs = settingsRepository.preferences.value
                    val tip = frame.indexTip
                    latestIsPointing = frame.isPointing
                    if (frame.isPointing && tip != null) {
                        val mapped = calibrationMapper.mapToScreen(
                            rawPoint = tip,
                            sensitivity = prefs.tuning.sensitivity,
                        )
                        latestFilteredCursor = cursorFilter.filter(mapped, now)
                    } else if (!frame.hasHand) {
                        // Reset only after state machine fades out.
                    }

                    TrackingServiceStatus.update {
                        it.copy(
                            handsCount = frame.hands.size,
                            hasFace = frame.hasFace,
                            fps = frame.fps,
                            handLatencyMs = frame.inferenceLatencyMs,
                            delegate = frame.delegate,
                        )
                    }
                }
            }

            // 40 Hz gesture + overlay + dispatch loop.
            while (!isStopping) {
                if (!pausedForCameraInUse) {
                    val prefs = settingsRepository.preferences.value
                    val (displayW, displayH) = SystemOverlayController.getDisplayBoundsPx(this@PointTapForegroundService)
                    val density = resources.displayMetrics.density.coerceAtLeast(0.5f)
                    val widthDp = displayW / density
                    val heightDp = displayH / density

                    val snap = gestureMachine.step(
                        timestampMs = SystemClock.uptimeMillis(),
                        isPointing = latestIsPointing,
                        cursor = latestFilteredCursor,
                        viewportWidthDp = widthDp,
                        viewportHeightDp = heightDp,
                    )

                    if (!snap.isCursorVisible) {
                        cursorFilter.reset()
                    }

                    for (ev in snap.events) {
                        if (ev is GestureEvent.Tap) {
                            val a11y = AccessibilityServiceBridge.currentService()
                            if (a11y != null) {
                                val tx = ev.point.x * displayW
                                val ty = ev.point.y * displayH
                                val sent = a11y.dispatchTap(tx, ty, displayW.toFloat(), displayH.toFloat())
                                if (sent) {
                                    tapsDispatched++
                                    rippleCounter++
                                    lastRipplePoint = ev.point
                                }
                            }
                        }
                    }

                    val chip = when {
                        snap.needsRearmMove -> "Move 24 dp"
                        snap.state == GestureState.HOLDING -> "Tap…"
                        else -> "Tap"
                    }
                    SystemOverlayController.updateCursor(
                        OverlayCursorState(
                            visible = snap.isCursorVisible,
                            cursor = snap.cursor,
                            isPointing = latestIsPointing,
                            cursorSizeDp = prefs.tuning.cursorSizeDp,
                            holdProgress = snap.holdProgress,
                            needsRearmMove = snap.needsRearmMove,
                            modeChipText = chip,
                            rippleSequence = rippleCounter,
                            ripplePoint = lastRipplePoint,
                        ),
                    )
                    TrackingServiceStatus.update {
                        it.copy(
                            gestureState = snap.state,
                            tapsDispatched = tapsDispatched,
                        )
                    }
                }
                delay(25L)
            }
        }
    }

    private fun updateDisplayRotation() {
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val rotation = display?.rotation ?: Surface.ROTATION_0
        tracker.updateTargetRotation(rotation)
    }

    private fun stopWithReason(
        reason: ServiceStopReason,
        alertTitle: String?,
        alertText: String?,
    ) {
        if (isStopping) return
        isStopping = true
        loopJob?.cancel()
        SystemOverlayController.hideCursor()
        SystemOverlayController.detach()
        tracker.stop()

        TrackingServiceStatus.update {
            ServiceRuntimeStatus(
                isRunning = false,
                stopReason = reason,
                tapsDispatched = tapsDispatched,
                statusMessage = when (reason) {
                    ServiceStopReason.USER_STOPPED -> "Ready"
                    ServiceStopReason.SCREEN_LOCKED -> "Stopped when screen locked. Tap Start everywhere to restart."
                    ServiceStopReason.ACCESSIBILITY_TURNED_OFF -> "Accessibility turned off. Enable it to tap in other apps."
                    ServiceStopReason.CAMERA_ERROR -> "Camera error — check permissions and retry."
                    ServiceStopReason.NONE -> "Ready"
                },
            )
        }

        if (alertTitle != null && alertText != null) {
            postAlertNotification(alertTitle, alertText)
        }

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun findFrontCameraId(): String? {
        return try {
            cameraManager.cameraIdList.firstOrNull { id ->
                val facing = cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING)
                facing == CameraCharacteristics.LENS_FACING_FRONT
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun startForegroundSafely(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(title: String, text: String) {
        notificationManager.notify(NOTIFICATION_ID, buildTrackingNotification(title, text))
    }

    private fun buildTrackingNotification(title: String, text: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, PointTapForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_TRACKING)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "Stop", stopPi)
            .build()
    }

    private fun postAlertNotification(title: String, text: String) {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            this,
            2,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val alert = NotificationCompat.Builder(this, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(contentPi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        notificationManager.notify(ALERT_NOTIFICATION_ID, alert)
    }

    private fun createNotificationChannels() {
        val trackingChannel = NotificationChannel(
            CHANNEL_TRACKING,
            "Active hand tracking",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Shown while PointTap is tracking your index finger, with a quick Stop button."
            setShowBadge(false)
        }
        val alertChannel = NotificationChannel(
            CHANNEL_ALERTS,
            "Tracking alerts",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Alerts when PointTap stops because of screen lock, camera conflict, or Accessibility."
        }
        notificationManager.createNotificationChannel(trackingChannel)
        notificationManager.createNotificationChannel(alertChannel)
    }

    override fun onDestroy() {
        isStopping = true
        loopJob?.cancel()
        AccessibilityServiceBridge.setOnDisconnectedListener(null)
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Throwable) {
        }
        try {
            cameraManager.unregisterAvailabilityCallback(cameraAvailabilityCallback)
        } catch (_: Throwable) {
        }
        try {
            displayManager.unregisterDisplayListener(displayListener)
        } catch (_: Throwable) {
        }
        SystemOverlayController.hideCursor()
        SystemOverlayController.detach()
        tracker.release()
        serviceScope.cancel()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "PointTapFGS"
        private const val CHANNEL_TRACKING = "pointtap_tracking"
        private const val CHANNEL_ALERTS = "pointtap_alerts"
        private const val NOTIFICATION_ID = 4101
        private const val ALERT_NOTIFICATION_ID = 4102
        const val ACTION_START = "com.pointtap.app.ACTION_START_TRACKING"
        const val ACTION_STOP = "com.pointtap.app.ACTION_STOP_TRACKING"

        fun start(context: Context) {
            val intent = Intent(context, PointTapForegroundService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, PointTapForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
