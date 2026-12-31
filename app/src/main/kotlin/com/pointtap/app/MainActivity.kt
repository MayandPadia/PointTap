package com.pointtap.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pointtap.app.ui.CalibrationScreen
import com.pointtap.app.ui.CameraPermissionScreen
import com.pointtap.app.ui.MilestoneTwoScreen
import com.pointtap.app.ui.PreviewBackdrop
import com.pointtap.app.ui.theme.PointTapTheme
import com.pointtap.core.model.CalibrationMapper
import com.pointtap.core.model.NormalizedPoint
import com.pointtap.filtering.OneEuroFilter2D
import com.pointtap.settings.SharedPreferencesSettingsRepository
import com.pointtap.tracking.CameraHandTracker
import kotlinx.coroutines.delay

private const val HAND_LOST_FADE_DELAY_MS = 300L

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

            val preferences by settingsRepository.preferences.collectAsStateWithLifecycle()
            var hasCameraPermission by remember { mutableStateOf(isCameraPermissionGranted()) }
            var hasRequestedOnce by rememberSaveable { mutableStateOf(false) }
            var isPermanentlyDenied by remember { mutableStateOf(false) }

            var isUserStopped by rememberSaveable { mutableStateOf(false) }
            var isCalibrating by rememberSaveable { mutableStateOf(false) }
            var isCursorMode by rememberSaveable { mutableStateOf(true) }
            var backdropName by rememberSaveable { mutableStateOf(PreviewBackdrop.DIM.name) }
            val backdrop = remember(backdropName) { PreviewBackdrop.valueOf(backdropName) }

            var previewView by remember { mutableStateOf<PreviewView?>(null) }
            var isLifecycleStarted by remember { mutableStateOf(false) }

            val cameraState by tracker.cameraState.collectAsStateWithLifecycle()
            val frame by tracker.frameFlow.collectAsStateWithLifecycle()
            val errorMessage by tracker.errorMessage.collectAsStateWithLifecycle()

            // Sync face tracking preference into the tracker.
            LaunchedEffect(preferences.showFaceOverlay) {
                tracker.setFaceTrackingEnabled(preferences.showFaceOverlay)
            }

            // One Euro cursor smoothing & calibration mapping pipeline.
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

            // Hand lost fade after 0.3 s (and reset filter so re-entry never lags across screen).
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

            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { granted ->
                hasRequestedOnce = true
                hasCameraPermission = granted
                isPermanentlyDenied = !granted &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(
                        this@MainActivity,
                        Manifest.permission.CAMERA,
                    )
            }

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START -> {
                            isLifecycleStarted = true
                            val granted = isCameraPermissionGranted()
                            hasCameraPermission = granted
                            if (granted) {
                                isPermanentlyDenied = false
                            } else if (hasRequestedOnce) {
                                isPermanentlyDenied =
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

            LaunchedEffect(hasCameraPermission, isUserStopped, isLifecycleStarted, previewView) {
                val targetView = previewView
                if (hasCameraPermission && !isUserStopped && isLifecycleStarted && targetView != null) {
                    tracker.start(lifecycleOwner, targetView)
                } else {
                    tracker.stop()
                }
            }

            PointTapTheme(darkTheme = preferences.isDarkTheme) {
                when {
                    !hasCameraPermission -> {
                        CameraPermissionScreen(
                            permanentlyDenied = isPermanentlyDenied,
                            onRequestPermission = {
                                permissionLauncher.launch(Manifest.permission.CAMERA)
                            },
                            onOpenSettings = {
                                val intent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                )
                                context.startActivity(intent)
                            },
                            isDarkTheme = preferences.isDarkTheme,
                            onToggleTheme = { settingsRepository.setDarkTheme(!preferences.isDarkTheme) },
                        )
                    }
                    isCalibrating -> {
                        CalibrationScreen(
                            frame = frame,
                            showFaceOverlay = preferences.showFaceOverlay,
                            onPreviewViewReady = { view ->
                                if (previewView !== view) previewView = view
                            },
                            onComplete = { profile ->
                                settingsRepository.saveCalibration(profile)
                                cursorFilter.reset()
                                isCalibrating = false
                                isCursorMode = true
                            },
                            onCancel = {
                                isCalibrating = false
                            },
                        )
                    }
                    else -> {
                        MilestoneTwoScreen(
                            cameraState = cameraState,
                            frame = frame,
                            cursorNormalized = cursorNormalized,
                            isCursorVisible = isCursorVisible,
                            errorMessage = errorMessage,
                            isUserStopped = isUserStopped,
                            preferences = preferences,
                            isCursorMode = isCursorMode,
                            backdrop = backdrop,
                            onPreviewViewReady = { view ->
                                if (previewView !== view) previewView = view
                            },
                            onToggleRunning = { isUserStopped = !isUserStopped },
                            onOpenCalibration = {
                                isUserStopped = false
                                isCalibrating = true
                            },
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
}
