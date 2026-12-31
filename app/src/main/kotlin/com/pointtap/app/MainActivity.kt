package com.pointtap.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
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
import com.pointtap.app.ui.CameraPermissionScreen
import com.pointtap.app.ui.LandmarkPreviewScreen
import com.pointtap.app.ui.theme.PointTapTheme
import com.pointtap.tracking.CameraHandTracker

class MainActivity : ComponentActivity() {

    private lateinit var tracker: CameraHandTracker

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        tracker = CameraHandTracker(applicationContext)

        setContent {
            val context = LocalContext.current
            val lifecycleOwner = LocalLifecycleOwner.current

            var isDarkTheme by rememberSaveable { mutableStateOf(true) }
            var hasCameraPermission by remember {
                mutableStateOf(isCameraPermissionGranted())
            }
            var hasRequestedOnce by rememberSaveable { mutableStateOf(false) }
            var isPermanentlyDenied by remember { mutableStateOf(false) }

            var isUserStopped by rememberSaveable { mutableStateOf(false) }
            var showLandmarks by rememberSaveable { mutableStateOf(true) }
            var showStats by rememberSaveable { mutableStateOf(true) }
            var previewView by remember { mutableStateOf<PreviewView?>(null) }
            var isLifecycleStarted by remember { mutableStateOf(false) }

            val cameraState by tracker.cameraState.collectAsStateWithLifecycle()
            val frame by tracker.frameFlow.collectAsStateWithLifecycle()
            val errorMessage by tracker.errorMessage.collectAsStateWithLifecycle()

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

            // Re-check permission and lifecycle visibility cleanly on start/stop/resume.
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

            // Drive CameraX start/stop strictly from permission, visibility, and explicit user toggle.
            LaunchedEffect(hasCameraPermission, isUserStopped, isLifecycleStarted, previewView) {
                val targetView = previewView
                if (hasCameraPermission && !isUserStopped && isLifecycleStarted && targetView != null) {
                    tracker.start(lifecycleOwner, targetView)
                } else {
                    tracker.stop()
                }
            }

            PointTapTheme(darkTheme = isDarkTheme) {
                if (!hasCameraPermission) {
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
                        isDarkTheme = isDarkTheme,
                        onToggleTheme = { isDarkTheme = !isDarkTheme },
                    )
                } else {
                    LandmarkPreviewScreen(
                        cameraState = cameraState,
                        frame = frame,
                        errorMessage = errorMessage,
                        isUserStopped = isUserStopped,
                        showLandmarks = showLandmarks,
                        showStats = showStats,
                        isDarkTheme = isDarkTheme,
                        onPreviewViewReady = { view ->
                            if (previewView !== view) {
                                previewView = view
                            }
                        },
                        onToggleRunning = { isUserStopped = !isUserStopped },
                        onToggleLandmarks = { showLandmarks = !showLandmarks },
                        onToggleStats = { showStats = !showStats },
                        onToggleTheme = { isDarkTheme = !isDarkTheme },
                    )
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
