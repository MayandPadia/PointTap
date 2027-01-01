package com.pointtap.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pointtap.actions.AccessibilityServiceBridge
import com.pointtap.app.service.PointTapForegroundService
import com.pointtap.app.service.TrackingServiceStatus
import com.pointtap.app.ui.CURSOR_TEST_TARGETS
import com.pointtap.app.ui.CalibrationScreen
import com.pointtap.app.ui.HomeScreen
import com.pointtap.app.ui.MilestoneTwoScreen
import com.pointtap.app.ui.PermissionsScreen
import com.pointtap.app.ui.PracticeScreen
import com.pointtap.app.ui.PreviewBackdrop
import com.pointtap.app.ui.SettingsScreen
import com.pointtap.app.ui.WelcomeScreen
import com.pointtap.app.ui.theme.PointTapTheme
import com.pointtap.core.model.CalibrationMapper
import com.pointtap.core.model.NormalizedPoint
import com.pointtap.filtering.OneEuroFilter2D
import com.pointtap.gesture.GestureConfig
import com.pointtap.gesture.GestureEvent
import com.pointtap.gesture.GestureSnapshot
import com.pointtap.gesture.GestureStateMachine
import com.pointtap.settings.SharedPreferencesSettingsRepository
import com.pointtap.tracking.CameraHandTracker
import kotlinx.coroutines.delay
import kotlin.math.hypot

private const val HAND_LOST_FADE_DELAY_MS = 300L

private enum class AppRoute {
    WELCOME,
    PERMISSIONS,
    CALIBRATE,
    PRACTICE,
    HOME,
    SETTINGS,
    PREVIEW,
}

class MainActivity : ComponentActivity() {

    private lateinit var tracker: CameraHandTracker
    private lateinit var settingsRepository: SharedPreferencesSettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        tracker = CameraHandTracker(applicationContext)
        settingsRepository = SharedPreferencesSettingsRepository(applicationContext)

        setContent {
            val context = LocalContext.current
            val lifecycleOwner = LocalLifecycleOwner.current
            val haptics = LocalHapticFeedback.current
            val configuration = LocalConfiguration.current
            val screenWidthDp = configuration.screenWidthDp.toFloat().coerceAtLeast(320f)
            val screenHeightDp = configuration.screenHeightDp.toFloat().coerceAtLeast(480f)

            val preferences by settingsRepository.preferences.collectAsStateWithLifecycle()
            val serviceStatus by TrackingServiceStatus.status.collectAsStateWithLifecycle()
            val isAccessibilityConnected by AccessibilityServiceBridge.isConnected.collectAsStateWithLifecycle()

            var hasCameraPermission by remember { mutableStateOf(isCameraPermissionGranted()) }
            var hasNotificationPermission by remember { mutableStateOf(isNotificationPermissionGranted()) }
            var hasRequestedCameraOnce by rememberSaveable { mutableStateOf(false) }
            var isCameraPermanentlyDenied by remember { mutableStateOf(false) }

            val initialRoute = if (preferences.hasCompletedOnboarding) AppRoute.HOME else AppRoute.WELCOME
            var routeName by rememberSaveable { mutableStateOf(initialRoute.name) }
            var onboardingFlowActive by rememberSaveable { mutableStateOf(!preferences.hasCompletedOnboarding) }
            val route = remember(routeName) { AppRoute.valueOf(routeName) }

            var isPreviewStopped by rememberSaveable { mutableStateOf(false) }
            var isCursorMode by rememberSaveable { mutableStateOf(true) }
            var backdropName by rememberSaveable { mutableStateOf(PreviewBackdrop.DIM.name) }
            val backdrop = remember(backdropName) { PreviewBackdrop.valueOf(backdropName) }

            var previewView by remember { mutableStateOf<PreviewView?>(null) }
            var isLifecycleStarted by remember { mutableStateOf(false) }

            val cameraState by tracker.cameraState.collectAsStateWithLifecycle()
            val frame by tracker.frameFlow.collectAsStateWithLifecycle()
            val errorMessage by tracker.errorMessage.collectAsStateWithLifecycle()

            val needsInAppCamera = route == AppRoute.PREVIEW || route == AppRoute.CALIBRATE || route == AppRoute.PRACTICE

            LaunchedEffect(preferences.showFaceOverlay) {
                tracker.setFaceTrackingEnabled(preferences.showFaceOverlay)
            }
            LaunchedEffect(preferences.preferredHand) {
                tracker.setPreferredHand(preferences.preferredHand)
            }

            // One Euro smoothing + homography calibration mapping (used inside Preview/Calibrate/Practice).
            val cursorFilter = remember { OneEuroFilter2D() }
            LaunchedEffect(preferences.tuning.smoothing) {
                cursorFilter.applySmoothingLevel(preferences.tuning.smoothing)
            }
            val calibrationMapper = remember(preferences.calibration) {
                CalibrationMapper(preferences.calibration)
            }

            var cursorNormalized by remember { mutableStateOf<NormalizedPoint?>(null) }
            var lastPointingAtMs by remember { mutableLongStateOf(0L) }
            var isCursorVisible by remember { mutableStateOf(false) }

            LaunchedEffect(frame.timestampMs, frame.isPointing, frame.indexTip, preferences.calibration, preferences.tuning.sensitivity) {
                val now = SystemClock.uptimeMillis()
                val tip = frame.indexTip
                if (frame.isPointing && tip != null) {
                    val mapped = calibrationMapper.mapToScreen(
                        rawPoint = tip,
                        sensitivity = preferences.tuning.sensitivity,
                    )
                    cursorNormalized = cursorFilter.filter(mapped, now)
                    lastPointingAtMs = now
                    isCursorVisible = true
                }
            }

            LaunchedEffect(lastPointingAtMs, isCursorVisible, frame.isPointing) {
                if (!isCursorVisible) return@LaunchedEffect
                if (!frame.isPointing) {
                    val elapsed = (SystemClock.uptimeMillis() - lastPointingAtMs).coerceAtLeast(0L)
                    val remaining = (HAND_LOST_FADE_DELAY_MS - elapsed).coerceAtLeast(0L)
                    delay(remaining)
                    if (SystemClock.uptimeMillis() - lastPointingAtMs >= HAND_LOST_FADE_DELAY_MS) {
                        isCursorVisible = false
                        cursorFilter.reset()
                    }
                }
            }

            // In-app hold-to-tap engine for the 5 test rings on Preview screen.
            val mainGestureMachine = remember {
                GestureStateMachine(GestureConfig(holdDurationMs = preferences.holdDurationMs))
            }
            LaunchedEffect(preferences.holdDurationMs) {
                mainGestureMachine.updateConfig(GestureConfig(holdDurationMs = preferences.holdDurationMs))
            }
            var mainGestureSnapshot by remember { mutableStateOf(GestureSnapshot()) }
            var mainRippleCounter by remember { mutableIntStateOf(0) }
            var mainRipplePoint by remember { mutableStateOf<NormalizedPoint?>(null) }
            var mainTappedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

            val latestFrame by rememberUpdatedState(frame)
            val latestCursor by rememberUpdatedState(cursorNormalized)
            val latestRoute by rememberUpdatedState(route)
            val latestIsCursorMode by rememberUpdatedState(isCursorMode)
            val latestStopped by rememberUpdatedState(isPreviewStopped)

            LaunchedEffect(screenWidthDp, screenHeightDp) {
                while (true) {
                    if (latestRoute == AppRoute.PREVIEW && latestIsCursorMode && !latestStopped) {
                        val snap = mainGestureMachine.step(
                            timestampMs = SystemClock.uptimeMillis(),
                            isPointing = latestFrame.isPointing,
                            cursor = latestCursor,
                            viewportWidthDp = screenWidthDp,
                            viewportHeightDp = screenHeightDp,
                        )
                        mainGestureSnapshot = snap
                        for (ev in snap.events) {
                            if (ev is GestureEvent.Tap) {
                                mainRipplePoint = ev.point
                                mainRippleCounter++
                                if (preferences.vibrationEnabled) {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                                val hit = CURSOR_TEST_TARGETS.firstOrNull { (_, pt) ->
                                    hypot(
                                        (ev.point.x - pt.x) * screenWidthDp,
                                        (ev.point.y - pt.y) * screenHeightDp,
                                    ) <= 38f
                                }
                                if (hit != null) {
                                    val updated = mainTappedIds + hit.first
                                    mainTappedIds = if (updated.size == CURSOR_TEST_TARGETS.size) emptySet() else updated
                                }
                            }
                        }
                    } else {
                        mainGestureSnapshot = GestureSnapshot()
                    }
                    delay(25L)
                }
            }

            val cameraPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { granted ->
                hasRequestedCameraOnce = true
                hasCameraPermission = granted
                isCameraPermanentlyDenied = !granted &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(
                        this@MainActivity,
                        Manifest.permission.CAMERA,
                    )
            }

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { granted ->
                hasNotificationPermission = granted
            }

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START -> {
                            isLifecycleStarted = true
                            hasCameraPermission = isCameraPermissionGranted()
                            hasNotificationPermission = isNotificationPermissionGranted()
                            if (hasCameraPermission) {
                                isCameraPermanentlyDenied = false
                            } else if (hasRequestedCameraOnce) {
                                isCameraPermanentlyDenied =
                                    !ActivityCompat.shouldShowRequestPermissionRationale(
                                        this@MainActivity,
                                        Manifest.permission.CAMERA,
                                    )
                            }
                        }
                        Lifecycle.Event.ON_STOP -> {
                            isLifecycleStarted = false
                            tracker.stop()
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                isLifecycleStarted = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                    tracker.stop()
                }
            }

            // Local CameraX tracker runs only inside Preview/Calibrate/Practice and stops on Home/Permissions/Settings
            // so PointTapForegroundService exclusively owns the camera during system-wide tracking.
            LaunchedEffect(needsInAppCamera, hasCameraPermission, isPreviewStopped, isLifecycleStarted, previewView, serviceStatus.isRunning) {
                val targetView = previewView
                if (needsInAppCamera &&
                    !serviceStatus.isRunning &&
                    hasCameraPermission &&
                    !isPreviewStopped &&
                    isLifecycleStarted &&
                    targetView != null
                ) {
                    tracker.start(lifecycleOwner, targetView)
                } else {
                    tracker.stop()
                }
            }

            fun openCameraRoute(target: AppRoute) {
                if (serviceStatus.isRunning) {
                    PointTapForegroundService.stop(context)
                }
                if (!hasCameraPermission) {
                    routeName = AppRoute.PERMISSIONS.name
                } else {
                    isPreviewStopped = false
                    routeName = target.name
                }
            }

            fun finishOnboardingToHome() {
                onboardingFlowActive = false
                settingsRepository.setOnboardingCompleted(true)
                routeName = AppRoute.HOME.name
            }

            fun openAppInfo() {
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                )
                context.startActivity(intent)
            }

            BackHandler(enabled = route != AppRoute.HOME && route != AppRoute.WELCOME) {
                routeName = if (onboardingFlowActive) {
                    when (route) {
                        AppRoute.PERMISSIONS -> AppRoute.WELCOME.name
                        AppRoute.CALIBRATE -> AppRoute.PERMISSIONS.name
                        AppRoute.PRACTICE -> AppRoute.CALIBRATE.name
                        else -> AppRoute.HOME.name
                    }
                } else {
                    AppRoute.HOME.name
                }
            }

            PointTapTheme(darkTheme = preferences.isDarkTheme) {
                when (route) {
                    AppRoute.WELCOME -> {
                        WelcomeScreen(
                            onSetUp = {
                                onboardingFlowActive = true
                                routeName = AppRoute.PERMISSIONS.name
                            },
                        )
                    }

                    AppRoute.PERMISSIONS -> {
                        PermissionsScreen(
                            hasCamera = hasCameraPermission,
                            hasNotifications = hasNotificationPermission,
                            hasAccessibility = isAccessibilityConnected,
                            cameraPermanentlyDenied = isCameraPermanentlyDenied,
                            onRequestCamera = {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            },
                            onRequestNotifications = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onOpenAccessibilitySettings = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            },
                            onOpenAppInfo = { openAppInfo() },
                            onContinue = {
                                if (onboardingFlowActive) {
                                    if (hasCameraPermission) {
                                        isPreviewStopped = false
                                        routeName = AppRoute.CALIBRATE.name
                                    } else {
                                        finishOnboardingToHome()
                                    }
                                } else {
                                    routeName = AppRoute.HOME.name
                                }
                            },
                        )
                    }

                    AppRoute.CALIBRATE -> {
                        CalibrationScreen(
                            frame = frame,
                            showFaceOverlay = preferences.showFaceOverlay,
                            onPreviewViewReady = { view ->
                                if (previewView !== view) previewView = view
                            },
                            onComplete = { profile ->
                                settingsRepository.saveCalibration(profile)
                                cursorFilter.reset()
                                routeName = if (onboardingFlowActive) {
                                    AppRoute.PRACTICE.name
                                } else {
                                    AppRoute.HOME.name
                                }
                            },
                            onCancel = {
                                routeName = if (onboardingFlowActive) {
                                    AppRoute.PRACTICE.name
                                } else {
                                    AppRoute.HOME.name
                                }
                            },
                        )
                    }

                    AppRoute.PRACTICE -> {
                        PracticeScreen(
                            frame = frame,
                            cursorNormalized = cursorNormalized,
                            preferences = preferences,
                            onPreviewViewReady = { view ->
                                if (previewView !== view) previewView = view
                            },
                            onFinish = {
                                if (onboardingFlowActive) {
                                    finishOnboardingToHome()
                                } else {
                                    routeName = AppRoute.HOME.name
                                }
                            },
                            onSkip = {
                                if (onboardingFlowActive) {
                                    finishOnboardingToHome()
                                } else {
                                    routeName = AppRoute.HOME.name
                                }
                            },
                        )
                    }

                    AppRoute.HOME -> {
                        HomeScreen(
                            serviceStatus = serviceStatus,
                            hasCamera = hasCameraPermission,
                            hasNotifications = hasNotificationPermission,
                            hasAccessibility = isAccessibilityConnected,
                            isCalibrated = preferences.calibration.isCustomCalibrated,
                            isDarkTheme = preferences.isDarkTheme,
                            onToggleTracking = {
                                if (serviceStatus.isRunning) {
                                    PointTapForegroundService.stop(context)
                                } else {
                                    tracker.stop()
                                    TrackingServiceStatus.clearStopReason()
                                    PointTapForegroundService.start(context)
                                }
                            },
                            onOpenPermissions = { routeName = AppRoute.PERMISSIONS.name },
                            onOpenCalibrate = { openCameraRoute(AppRoute.CALIBRATE) },
                            onOpenPractice = { openCameraRoute(AppRoute.PRACTICE) },
                            onOpenSettings = { routeName = AppRoute.SETTINGS.name },
                            onOpenPreview = { openCameraRoute(AppRoute.PREVIEW) },
                            onToggleTheme = { settingsRepository.setDarkTheme(!preferences.isDarkTheme) },
                        )
                    }

                    AppRoute.SETTINGS -> {
                        SettingsScreen(
                            preferences = preferences,
                            onUpdateHoldDurationMs = { settingsRepository.setHoldDurationMs(it) },
                            onUpdateTuning = { settingsRepository.updateTuning(it) },
                            onSetPreferredHand = { settingsRepository.setPreferredHand(it) },
                            onSetDockSide = { settingsRepository.setDockSide(it) },
                            onSetSoundEnabled = { settingsRepository.setSoundEnabled(it) },
                            onSetVibrationEnabled = { settingsRepository.setVibrationEnabled(it) },
                            onSetDarkTheme = { settingsRepository.setDarkTheme(it) },
                            onSetShowFaceOverlay = { settingsRepository.setShowFaceOverlay(it) },
                            onSetShowLandmarks = { settingsRepository.setShowLandmarks(it) },
                            onSetShowStats = { settingsRepository.setShowStats(it) },
                            onResetCalibration = { settingsRepository.resetCalibration() },
                            onReplayOnboarding = {
                                onboardingFlowActive = true
                                routeName = AppRoute.WELCOME.name
                            },
                            onBack = { routeName = AppRoute.HOME.name },
                        )
                    }

                    AppRoute.PREVIEW -> {
                        MilestoneTwoScreen(
                            cameraState = cameraState,
                            frame = frame,
                            cursorNormalized = cursorNormalized,
                            isCursorVisible = isCursorVisible,
                            holdProgress = mainGestureSnapshot.holdProgress,
                            needsRearmMove = mainGestureSnapshot.needsRearmMove,
                            rippleCounter = mainRippleCounter,
                            ripplePoint = mainRipplePoint,
                            tappedTargetIds = mainTappedIds,
                            errorMessage = errorMessage,
                            isUserStopped = isPreviewStopped,
                            preferences = preferences,
                            isCursorMode = isCursorMode,
                            backdrop = backdrop,
                            onPreviewViewReady = { view ->
                                if (previewView !== view) previewView = view
                            },
                            onToggleRunning = { isPreviewStopped = !isPreviewStopped },
                            onOpenCalibration = { routeName = AppRoute.CALIBRATE.name },
                            onOpenPractice = { routeName = AppRoute.PRACTICE.name },
                            onToggleCursorMode = { isCursorMode = !isCursorMode },
                            onCycleBackdrop = {
                                val next = when (backdrop) {
                                    PreviewBackdrop.DIM -> PreviewBackdrop.FULL
                                    PreviewBackdrop.FULL -> PreviewBackdrop.HIDDEN
                                    PreviewBackdrop.HIDDEN -> PreviewBackdrop.DIM
                                }
                                backdropName = next.name
                            },
                            onUpdateTuning = { settingsRepository.updateTuning(it) },
                            onUpdateHoldDurationMs = { settingsRepository.setHoldDurationMs(it) },
                            onResetCalibration = { settingsRepository.resetCalibration() },
                            onToggleFace = { settingsRepository.setShowFaceOverlay(it) },
                            onToggleLandmarks = { settingsRepository.setShowLandmarks(it) },
                            onToggleStats = { settingsRepository.setShowStats(it) },
                            onToggleTheme = { settingsRepository.setDarkTheme(it) },
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::tracker.isInitialized) {
            tracker.release()
        }
    }

    private fun isCameraPermissionGranted(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun isNotificationPermissionGranted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
}
