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
import com.pointtap.core.model.CalibrationProfile
import com.pointtap.core.model.DelegateType
import com.pointtap.core.model.DockAction
import com.pointtap.core.model.GestureState
import com.pointtap.core.model.NormalizedPoint
import com.pointtap.core.model.PointerMode
import com.pointtap.core.model.TrackingCameraState
import com.pointtap.filtering.OneEuroFilter2D
import com.pointtap.gesture.GestureConfig
import com.pointtap.gesture.GestureEvent
import com.pointtap.gesture.GestureStateMachine
import com.pointtap.gesture.SwipeDirection
import com.pointtap.overlay.DockLayout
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
    val isUserPaused: Boolean = false,
    val cameraState: TrackingCameraState = TrackingCameraState.STOPPED,
    val gestureState: GestureState = GestureState.IDLE,
    val activeMode: PointerMode = PointerMode.TAP,
    val handsCount: Int = 0,
    val hasFace: Boolean = false,
    val fps: Float = 0f,
    val handLatencyMs: Long = 0L,
    val delegate: DelegateType = DelegateType.UNINITIALIZED,
    val stopReason: ServiceStopReason = ServiceStopReason.NONE,
    val statusMessage: String = "Ready",
    val actionsDispatched: Int = 0,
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
 * Foreground service (`foregroundServiceType="camera"`) powering full system-wide PointTap:
 * - Cursor overlay + edge Dock tab (64 dp) expanding to 2x4 grid of 72 dp buttons
 * - Tap, Long press, Scroll & repeat Swipe (edge-safe), Drag, Back, Home, Recents, Pause/Resume
 * - Persistent notification with Stop button at all times
 * - Safe handling of camera-in-use, screen lock, Accessibility disconnect, and rotation
 */
class PointTapForegroundService : Service(), LifecycleOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var tracker: CameraHandTracker
    private lateinit var settingsRepository: SharedPreferencesSettingsRepository
    private lateinit var feedbackHelper: ActionFeedbackHelper
    private lateinit var notificationManager: NotificationManager
    private lateinit var cameraManager: CameraManager
    private lateinit var displayManager: DisplayManager

    private val cursorFilter = OneEuroFilter2D()
    private val gestureMachine = GestureStateMachine()
    private var calibrationMapper = CalibrationMapper(CalibrationProfile.DEFAULT)

    private var frontCameraId: String? = null
    private var pausedForCameraInUse = false
    private var rippleCounter = 0
    private var lastRipplePoint: NormalizedPoint? = null
    private var latestFilteredCursor: NormalizedPoint? = null
    private var latestIsPointing = false
    private var lastPointingAtMs = 0L
    private var actionsDispatched = 0
    private var isStopping = false
    private var loopJob: Job? = null

    // Dock interaction state (handled over non-touchable overlay).
    private var dockExpanded = false
    private var dockHoverKey: String? = null
    private var dockHoverStartMs = 0L
    private var dockAutoCloseSinceMs = 0L
    private var dockActionCooldownUntilMs = 0L

    // Drag start coordinate for continuous path dispatch.
    private var activeDragOrigin: NormalizedPoint? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                Log.i(TAG, "Screen locked; stopping camera foreground service")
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
                pausedForCameraInUse = false
                updateNotification("PointTap is tracking", "Normal touch still works. Tap Stop anytime.")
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
                dockExpanded = false
                resetDockHover()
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
        feedbackHelper = ActionFeedbackHelper(applicationContext)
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
                alertText = "Enable PointTap in Accessibility settings to control other apps.",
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
        actionsDispatched = 0
        pausedForCameraInUse = false
        dockExpanded = false
        resetDockHover()
        activeDragOrigin = null
        isStopping = false
        gestureMachine.reset()

        TrackingServiceStatus.update {
            ServiceRuntimeStatus(
                isRunning = true,
                cameraState = TrackingCameraState.STARTING,
                statusMessage = "Starting camera…",
            )
        }

        AccessibilityServiceBridge.currentService()?.let { SystemOverlayController.attach(it) }
        tracker.setFaceTrackingEnabled(false)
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
                    tracker.setPreferredHand(prefs.preferredHand)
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
                        val isPaused = gestureMachine.state == GestureState.PAUSED
                        updateNotification(
                            if (isPaused) "PointTap paused" else "PointTap is tracking",
                            if (isPaused) {
                                "Hold pointing pose on the grey badge for 1.5 s to resume."
                            } else {
                                "Normal touch still works. Tap Stop anytime."
                            },
                        )
                        TrackingServiceStatus.update {
                            it.copy(
                                cameraState = camState,
                                isPausedForCameraInUse = false,
                                statusMessage = if (isPaused) "Paused" else "Tracking across apps",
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
                        lastPointingAtMs = now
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

            // 40 Hz gesture, dock, overlay, and dispatch loop.
            while (!isStopping) {
                if (!pausedForCameraInUse) {
                    tickOverlayAndGestures()
                }
                delay(25L)
            }
        }
    }

    private fun tickOverlayAndGestures() {
        val now = SystemClock.uptimeMillis()
        val prefs = settingsRepository.preferences.value
        val (displayW, displayH) = SystemOverlayController.getDisplayBoundsPx(this)
        val density = resources.displayMetrics.density.coerceAtLeast(0.5f)
        val widthDp = displayW / density
        val heightDp = displayH / density
        val cursor = latestFilteredCursor
        val curXDp = cursor?.let { it.x * widthDp } ?: -1f
        val curYDp = cursor?.let { it.y * heightDp } ?: -1f
        val isPointing = latestIsPointing

        // 1. Paused state: ONLY grey badge is shown; holding pointing pose on it for 1.5 s resumes.
        if (gestureMachine.state == GestureState.PAUSED) {
            val badgeRect = DockLayout.pausedBadgeRect(widthDp, heightDp, prefs.dockSide)
            val onBadge = isPointing && cursor != null && badgeRect.contains(curXDp, curYDp)
            val snap = gestureMachine.step(
                timestampMs = now,
                isPointing = isPointing,
                cursor = cursor,
                viewportWidthDp = widthDp,
                viewportHeightDp = heightDp,
                onPausedBadge = onBadge,
            )
            if (snap.events.any { it is GestureEvent.Resumed }) {
                feedbackHelper.trigger(prefs.soundEnabled, prefs.vibrationEnabled, strong = true)
                updateNotification("PointTap is tracking", "Normal touch still works. Tap Stop anytime.")
            }
            SystemOverlayController.updateCursor(
                OverlayCursorState(
                    visible = false,
                    cursor = null,
                    isPointing = isPointing,
                    cursorSizeDp = prefs.tuning.cursorSizeDp,
                    isPaused = gestureMachine.state == GestureState.PAUSED,
                    pauseResumeProgress = if (gestureMachine.state == GestureState.PAUSED) snap.holdProgress else 0f,
                    dockSide = prefs.dockSide,
                ),
            )
            TrackingServiceStatus.update {
                it.copy(
                    isUserPaused = gestureMachine.state == GestureState.PAUSED,
                    gestureState = gestureMachine.state,
                    activeMode = gestureMachine.mode,
                    statusMessage = if (gestureMachine.state == GestureState.PAUSED) "Paused" else "Tracking across apps",
                )
            }
            return
        }

        // 2. Check Dock Tab / Expanded 2x4 Grid interaction (do not steal input mid-drag or mid-scroll).
        val canInteractDock = gestureMachine.state != GestureState.DRAGGING &&
            gestureMachine.state != GestureState.SCROLLING &&
            now >= dockActionCooldownUntilMs

        var hoveredTab = false
        var hoveredAction: DockAction? = null
        var dockHoldProgress = 0f

        if (canInteractDock && isPointing && cursor != null) {
            if (dockExpanded) {
                val panel = DockLayout.panelRect(widthDp, heightDp, prefs.dockSide)
                val btnAction = DockLayout.hitTestButton(curXDp, curYDp, widthDp, heightDp, prefs.dockSide)
                if (btnAction != null) {
                    dockAutoCloseSinceMs = 0L
                    hoveredAction = btnAction
                    val key = "BTN:${btnAction.name}"
                    if (dockHoverKey != key) {
                        dockHoverKey = key
                        dockHoverStartMs = now
                    }
                    val elapsed = (now - dockHoverStartMs).coerceAtLeast(0L)
                    dockHoldProgress = (elapsed.toFloat() / prefs.holdDurationMs.toFloat()).coerceIn(0f, 1f)
                    if (elapsed >= prefs.holdDurationMs) {
                        executeDockAction(btnAction, prefs.soundEnabled, prefs.vibrationEnabled)
                        dockExpanded = false
                        resetDockHover()
                        dockActionCooldownUntilMs = now + 450L
                    }
                } else if (!panel.contains(curXDp, curYDp)) {
                    resetDockHover()
                    if (dockAutoCloseSinceMs == 0L) dockAutoCloseSinceMs = now
                    if (now - dockAutoCloseSinceMs >= 2_400L) {
                        dockExpanded = false
                        dockAutoCloseSinceMs = 0L
                    }
                } else {
                    resetDockHover()
                    dockAutoCloseSinceMs = 0L
                }
            } else {
                val tab = DockLayout.tabRect(widthDp, heightDp, prefs.dockSide)
                if (tab.contains(curXDp, curYDp)) {
                    hoveredTab = true
                    if (dockHoverKey != "TAB") {
                        dockHoverKey = "TAB"
                        dockHoverStartMs = now
                    }
                    val elapsed = (now - dockHoverStartMs).coerceAtLeast(0L)
                    dockHoldProgress = (elapsed.toFloat() / prefs.holdDurationMs.toFloat()).coerceIn(0f, 1f)
                    if (elapsed >= prefs.holdDurationMs) {
                        dockExpanded = true
                        resetDockHover()
                        dockAutoCloseSinceMs = 0L
                        dockActionCooldownUntilMs = now + 300L
                        feedbackHelper.trigger(prefs.soundEnabled, prefs.vibrationEnabled, strong = false)
                    }
                } else {
                    resetDockHover()
                }
            }
        } else {
            resetDockHover()
            if (dockExpanded && (!isPointing || cursor == null)) {
                if (lastPointingAtMs > 0L && now - lastPointingAtMs > 4_000L) {
                    dockExpanded = false
                }
            }
        }

        val pointerOverDock = hoveredTab || hoveredAction != null ||
            (dockExpanded && isPointing && cursor != null &&
                DockLayout.panelRect(widthDp, heightDp, prefs.dockSide).contains(curXDp, curYDp))

        // 3. Advance gesture state machine only when not interacting with the dock.
        val snap = gestureMachine.step(
            timestampMs = now,
            isPointing = isPointing && !pointerOverDock,
            cursor = cursor,
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
        )

        if (!isPointing && (now - lastPointingAtMs >= 300L)) {
            cursorFilter.reset()
        }

        val a11y = AccessibilityServiceBridge.currentService()
        val edgeMarginPx = 64f * density

        for (ev in snap.events) {
            when (ev) {
                is GestureEvent.Tap -> {
                    val sent = a11y?.dispatchTap(ev.point.x * displayW, ev.point.y * displayH, displayW.toFloat(), displayH.toFloat()) == true
                    if (sent) {
                        actionsDispatched++
                        rippleCounter++
                        lastRipplePoint = ev.point
                        feedbackHelper.trigger(prefs.soundEnabled, prefs.vibrationEnabled, strong = false)
                    }
                }
                is GestureEvent.LongPress -> {
                    val sent = a11y?.dispatchLongPress(ev.point.x * displayW, ev.point.y * displayH, displayW.toFloat(), displayH.toFloat()) == true
                    if (sent) {
                        actionsDispatched++
                        rippleCounter++
                        lastRipplePoint = ev.point
                        feedbackHelper.trigger(prefs.soundEnabled, prefs.vibrationEnabled, strong = true)
                    }
                }
                is GestureEvent.ScrollAnchorSet -> {
                    rippleCounter++
                    lastRipplePoint = ev.anchor
                    feedbackHelper.trigger(prefs.soundEnabled, prefs.vibrationEnabled, strong = true)
                }
                is GestureEvent.Swipe -> {
                    val (dxSign, dySign) = when (ev.direction) {
                        SwipeDirection.UP -> 0 to -1
                        SwipeDirection.DOWN -> 0 to 1
                        SwipeDirection.LEFT -> -1 to 0
                        SwipeDirection.RIGHT -> 1 to 0
                    }
                    val sent = a11y?.dispatchSwipe(dxSign, dySign, displayW.toFloat(), displayH.toFloat(), edgeMarginPx) == true
                    if (sent) {
                        actionsDispatched++
                        feedbackHelper.trigger(prefs.soundEnabled, prefs.vibrationEnabled, strong = false)
                    }
                }
                GestureEvent.ScrollExit -> {
                    feedbackHelper.trigger(prefs.soundEnabled, prefs.vibrationEnabled, strong = false)
                }
                is GestureEvent.DragStart -> {
                    activeDragOrigin = ev.point
                    rippleCounter++
                    lastRipplePoint = ev.point
                    feedbackHelper.trigger(prefs.soundEnabled, prefs.vibrationEnabled, strong = true)
                }
                is GestureEvent.DragMove -> Unit
                is GestureEvent.DragEnd -> {
                    val origin = activeDragOrigin
                    activeDragOrigin = null
                    if (origin != null) {
                        val sent = a11y?.dispatchDragSegment(
                            fromX = origin.x * displayW,
                            fromY = origin.y * displayH,
                            toX = ev.point.x * displayW,
                            toY = ev.point.y * displayH,
                            screenWidthPx = displayW.toFloat(),
                            screenHeightPx = displayH.toFloat(),
                        ) == true
                        if (sent) {
                            actionsDispatched++
                            rippleCounter++
                            lastRipplePoint = ev.point
                            feedbackHelper.trigger(prefs.soundEnabled, prefs.vibrationEnabled, strong = true)
                        }
                    }
                }
                GestureEvent.DragCancel -> {
                    activeDragOrigin = null
                }
                GestureEvent.Resumed -> Unit
            }
        }

        val showCursor = (isPointing && cursor != null) || snap.isCursorVisible
        val chipText = when {
            hoveredTab -> "Open dock"
            hoveredAction != null -> hoveredAction.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
            snap.state == GestureState.DRAGGING -> "Drag · hold to drop"
            snap.state == GestureState.SCROLLING -> "Scroll"
            snap.needsRearmMove -> "Move 24 dp"
            gestureMachine.mode == PointerMode.LONG_PRESS -> "Long press"
            gestureMachine.mode == PointerMode.SCROLL -> "Scroll"
            gestureMachine.mode == PointerMode.DRAG -> "Drag"
            else -> "Tap"
        }

        SystemOverlayController.updateCursor(
            OverlayCursorState(
                visible = showCursor,
                cursor = if (pointerOverDock) cursor else (snap.cursor ?: cursor),
                isPointing = isPointing,
                cursorSizeDp = prefs.tuning.cursorSizeDp,
                holdProgress = if (pointerOverDock) 0f else snap.holdProgress,
                needsRearmMove = !pointerOverDock && snap.needsRearmMove,
                modeChipText = chipText,
                activeMode = gestureMachine.mode,
                rippleSequence = rippleCounter,
                ripplePoint = lastRipplePoint,
                scrollAnchor = snap.scrollAnchor,
                dragOrigin = activeDragOrigin,
                isPaused = false,
                dockSide = prefs.dockSide,
                dockExpanded = dockExpanded,
                hoveredDockTab = hoveredTab,
                hoveredDockAction = hoveredAction,
                dockHoldProgress = dockHoldProgress,
            ),
        )

        TrackingServiceStatus.update {
            it.copy(
                isUserPaused = false,
                gestureState = snap.state,
                activeMode = gestureMachine.mode,
                actionsDispatched = actionsDispatched,
            )
        }
    }

    private fun executeDockAction(
        action: DockAction,
        soundEnabled: Boolean,
        vibrationEnabled: Boolean,
    ) {
        val a11y = AccessibilityServiceBridge.currentService()
        activeDragOrigin = null
        when (action) {
            DockAction.TAP -> gestureMachine.setMode(PointerMode.TAP)
            DockAction.LONG_PRESS -> gestureMachine.setMode(PointerMode.LONG_PRESS)
            DockAction.SCROLL -> gestureMachine.setMode(PointerMode.SCROLL)
            DockAction.DRAG -> gestureMachine.setMode(PointerMode.DRAG)
            DockAction.BACK -> {
                if (a11y?.performBackAction() == true) actionsDispatched++
            }
            DockAction.HOME -> {
                if (a11y?.performHomeAction() == true) actionsDispatched++
            }
            DockAction.RECENTS -> {
                if (a11y?.performRecentsAction() == true) actionsDispatched++
            }
            DockAction.PAUSE -> {
                gestureMachine.pause()
                updateNotification(
                    "PointTap paused",
                    "Hold pointing pose on the grey badge for 1.5 s to resume.",
                )
            }
        }
        feedbackHelper.trigger(soundEnabled, vibrationEnabled, strong = true)
    }

    private fun resetDockHover() {
        dockHoverKey = null
        dockHoverStartMs = 0L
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
        dockExpanded = false
        activeDragOrigin = null
        resetDockHover()
        SystemOverlayController.hideCursor()
        SystemOverlayController.detach()
        tracker.stop()

        TrackingServiceStatus.update {
            ServiceRuntimeStatus(
                isRunning = false,
                stopReason = reason,
                actionsDispatched = actionsDispatched,
                statusMessage = when (reason) {
                    ServiceStopReason.USER_STOPPED -> "Ready"
                    ServiceStopReason.SCREEN_LOCKED -> "Stopped when screen locked. Tap Start everywhere to restart."
                    ServiceStopReason.ACCESSIBILITY_TURNED_OFF -> "Accessibility turned off. Enable it to control other apps."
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
