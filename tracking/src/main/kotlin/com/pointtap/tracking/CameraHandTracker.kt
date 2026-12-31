package com.pointtap.tracking

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.pointtap.core.model.FrameRateMode
import com.pointtap.core.model.HandLandmarkIndex
import com.pointtap.core.model.HandTrackingFrame
import com.pointtap.core.model.PoseClassification
import com.pointtap.core.model.TrackingCameraState
import com.pointtap.core.model.TrackingHint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates CameraX front-camera streaming with on-device MediaPipe hand tracking.
 *
 * - Keeps all processing strictly in memory; no frames are ever saved or sent anywhere.
 * - Mirrors front-camera frames horizontally to align with CameraX PreviewView.
 * - Drops analysis rate to ~5 fps after 10 s with no hand detected to save battery.
 */
class CameraHandTracker(
    private val context: Context,
) {
    private val _cameraState = MutableStateFlow(TrackingCameraState.STOPPED)
    val cameraState: StateFlow<TrackingCameraState> = _cameraState.asStateFlow()

    private val _frameFlow = MutableStateFlow(HandTrackingFrame())
    val frameFlow: StateFlow<HandTrackingFrame> = _frameFlow.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "PointTap-HandAnalysis").apply {
            isDaemon = true
        }
    }

    private var cameraProvider: ProcessCameraProvider? = null
    private var activeCamera: Camera? = null
    private var engine: HandLandmarkerEngine? = null
    private var currentPreviewView: PreviewView? = null
    private var isStarted = AtomicBoolean(false)

    // Reusable in-memory buffers to avoid per-frame allocations.
    private var rawBitmap: Bitmap? = null
    private var uprightBitmap: Bitmap? = null
    private var rowBuffer: ByteArray? = null
    private var uprightCanvas: Canvas? = null
    private val transformMatrix = Matrix()

    // Tracking telemetry & idle power-saving state.
    private val lastHandSeenMs = AtomicLong(0L)
    private val lastSubmissionMs = AtomicLong(0L)
    private val frameCounter = AtomicLong(0L)

    @Volatile
    private var smoothedFps = 0f

    @Volatile
    private var lastResultTimestampMs = 0L

    @Volatile
    private var latestAverageLuma = 128f

    fun start(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        if (isStarted.get() && currentPreviewView === previewView && _cameraState.value == TrackingCameraState.ACTIVE) {
            return
        }
        currentPreviewView = previewView
        _errorMessage.value = null
        _cameraState.value = TrackingCameraState.STARTING
        isStarted.set(true)

        val now = SystemClock.uptimeMillis()
        lastHandSeenMs.set(now)
        lastResultTimestampMs = 0L
        smoothedFps = 0f

        analysisExecutor.execute {
            if (!isStarted.get()) return@execute
            if (engine == null) {
                val created = HandLandmarkerEngine(
                    context = context.applicationContext,
                    onResult = ::onEngineResult,
                    onError = { message ->
                        _errorMessage.value = message
                        _cameraState.value = TrackingCameraState.ERROR
                    },
                )
                if (!created.initialize()) {
                    _errorMessage.value = "Could not load hand tracking model."
                    _cameraState.value = TrackingCameraState.ERROR
                    isStarted.set(false)
                    return@execute
                }
                engine = created
            }

            ContextCompat.getMainExecutor(context).execute {
                if (!isStarted.get()) return@execute
                bindCamera(lifecycleOwner, previewView)
            }
        }
    }

    private fun bindCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            if (!isStarted.get()) return@addListener
            try {
                val provider = providerFuture.get()
                cameraProvider = provider

                val cameraSelector = if (provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    _errorMessage.value = "No front camera found on this device."
                    _cameraState.value = TrackingCameraState.ERROR
                    isStarted.set(false)
                    return@addListener
                }

                val resolutionSelector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            TARGET_ANALYSIS_SIZE,
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        ),
                    )
                    .build()

                val preview = Preview.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .build()
                    .also { useCase ->
                        useCase.surfaceProvider = previewView.surfaceProvider
                    }

                val imageAnalysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                    .also { useCase ->
                        useCase.setAnalyzer(analysisExecutor, ::analyzeImage)
                    }

                provider.unbindAll()
                val camera = provider.bindToLifecycle(
                    lifecycleOwner,
                    cameraSelector,
                    preview,
                    imageAnalysis,
                )
                activeCamera = camera
                observeCameraState(lifecycleOwner, camera)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to bind CameraX use cases", t)
                _errorMessage.value = t.message ?: "Could not start camera."
                _cameraState.value = TrackingCameraState.ERROR
                isStarted.set(false)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun observeCameraState(lifecycleOwner: LifecycleOwner, camera: Camera) {
        camera.cameraInfo.cameraState.observe(lifecycleOwner) { state ->
            when (state.type) {
                CameraState.Type.OPEN -> {
                    _errorMessage.value = null
                    _cameraState.value = TrackingCameraState.ACTIVE
                }
                CameraState.Type.PENDING_OPEN,
                CameraState.Type.OPENING,
                -> {
                    if (isStarted.get()) {
                        _cameraState.value = TrackingCameraState.STARTING
                    }
                }
                CameraState.Type.CLOSING,
                CameraState.Type.CLOSED,
                -> {
                    val error = state.error
                    if (error != null) {
                        when (error.code) {
                            CameraState.ERROR_CAMERA_IN_USE,
                            CameraState.ERROR_MAX_CAMERAS_IN_USE,
                            -> {
                                _errorMessage.value = "Another app is using the camera."
                                _cameraState.value = TrackingCameraState.CAMERA_IN_USE
                            }
                            CameraState.ERROR_CAMERA_DISABLED,
                            CameraState.ERROR_CAMERA_FATAL_ERROR,
                            CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED,
                            -> {
                                _errorMessage.value = "Camera is unavailable right now."
                                _cameraState.value = TrackingCameraState.ERROR
                            }
                            else -> {
                                _cameraState.value = TrackingCameraState.ERROR
                            }
                        }
                    } else if (!isStarted.get()) {
                        _cameraState.value = TrackingCameraState.STOPPED
                    }
                }
            }
        }
    }

    private fun analyzeImage(imageProxy: ImageProxy) {
        try {
            if (!isStarted.get()) return
            val localEngine = engine ?: return

            val now = SystemClock.uptimeMillis()
            val idleMs = now - lastHandSeenMs.get()
            val isLowPower = idleMs >= IDLE_THROTTLE_AFTER_MS
            val minIntervalMs = if (isLowPower) LOW_POWER_INTERVAL_MS else 0L
            if (minIntervalMs > 0L && now - lastSubmissionMs.get() < minIntervalMs) {
                return
            }

            val bitmap = copyToUprightMirroredBitmap(imageProxy) ?: return

            if (frameCounter.incrementAndGet() % LUMA_SAMPLE_EVERY_N_FRAMES == 0L) {
                latestAverageLuma = FrameBrightnessEstimator.estimateAverageLuma(bitmap)
            }

            if (localEngine.detectAsync(bitmap)) {
                lastSubmissionMs.set(now)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Frame analysis error", t)
        } finally {
            imageProxy.close()
        }
    }

    private fun copyToUprightMirroredBitmap(imageProxy: ImageProxy): Bitmap? {
        val plane = imageProxy.planes.firstOrNull() ?: return null
        val srcWidth = imageProxy.width
        val srcHeight = imageProxy.height
        if (srcWidth <= 0 || srcHeight <= 0) return null

        val raw = ensureRawBitmap(srcWidth, srcHeight)
        copyRgbaPlaneIntoBitmap(
            buffer = plane.buffer,
            width = srcWidth,
            height = srcHeight,
            rowStride = plane.rowStride,
            pixelStride = plane.pixelStride,
            target = raw,
        )

        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        val swapDimensions = rotationDegrees == 90 || rotationDegrees == 270
        val dstWidth = if (swapDimensions) srcHeight else srcWidth
        val dstHeight = if (swapDimensions) srcWidth else srcHeight

        val upright = ensureUprightBitmap(dstWidth, dstHeight)
        val canvas = uprightCanvas ?: Canvas(upright).also { uprightCanvas = it }

        transformMatrix.reset()
        transformMatrix.postTranslate(-srcWidth / 2f, -srcHeight / 2f)
        transformMatrix.postRotate(rotationDegrees.toFloat())
        // Horizontally mirror front camera to match CameraX PreviewView.
        transformMatrix.postScale(-1f, 1f)
        transformMatrix.postTranslate(dstWidth / 2f, dstHeight / 2f)

        canvas.drawBitmap(raw, transformMatrix, null)
        return upright
    }

    private fun copyRgbaPlaneIntoBitmap(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        target: Bitmap,
    ) {
        val expectedRowBytes = width * pixelStride
        buffer.rewind()
        if (rowStride == expectedRowBytes && pixelStride == 4) {
            target.copyPixelsFromBuffer(buffer)
            return
        }

        // Some devices pad RGBA rows; strip row padding before uploading to the Bitmap.
        val requiredSize = expectedRowBytes * height
        val packed = rowBuffer?.takeIf { it.size >= requiredSize }
            ?: ByteArray(requiredSize).also { rowBuffer = it }

        for (row in 0 until height) {
            buffer.position(row * rowStride)
            buffer.get(packed, row * expectedRowBytes, expectedRowBytes)
        }
        val packedBuffer = ByteBuffer.wrap(packed, 0, requiredSize)
        target.copyPixelsFromBuffer(packedBuffer)
    }

    private fun ensureRawBitmap(width: Int, height: Int): Bitmap {
        val existing = rawBitmap
        if (existing != null && existing.width == width && existing.height == height && !existing.isRecycled) {
            return existing
        }
        existing?.recycle()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            rawBitmap = it
        }
    }

    private fun ensureUprightBitmap(width: Int, height: Int): Bitmap {
        val existing = uprightBitmap
        if (existing != null && existing.width == width && existing.height == height && !existing.isRecycled) {
            return existing
        }
        existing?.recycle()
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            uprightBitmap = it
            uprightCanvas = Canvas(it)
        }
    }

    private fun onEngineResult(result: HandLandmarkerEngine.EngineResult) {
        val now = SystemClock.uptimeMillis()
        val prevTimestamp = lastResultTimestampMs
        lastResultTimestampMs = now
        if (prevTimestamp > 0L) {
            val dt = (now - prevTimestamp).coerceAtLeast(1L)
            val instantFps = 1000f / dt
            smoothedFps = if (smoothedFps == 0f) instantFps else smoothedFps * 0.8f + instantFps * 0.2f
        }

        val hasHand = result.landmarks.size == HandLandmarkIndex.LANDMARK_COUNT
        if (hasHand) {
            lastHandSeenMs.set(now)
        }

        val idleMs = now - lastHandSeenMs.get()
        val frameRateMode = if (idleMs >= IDLE_THROTTLE_AFTER_MS) {
            FrameRateMode.LOW_POWER_IDLE
        } else {
            FrameRateMode.NORMAL
        }

        val pose = HandPoseClassifier.classify(result.landmarks)
        val handSpan = HandPoseClassifier.computeHandSpan(result.landmarks)
        val indexTip = if (hasHand) {
            result.landmarks[HandLandmarkIndex.INDEX_TIP].toNormalizedPoint()
        } else {
            null
        }

        val hint = chooseHint(
            hasHand = hasHand,
            pose = pose,
            handSpan = handSpan,
            averageLuma = latestAverageLuma,
            frameRateMode = frameRateMode,
        )

        _frameFlow.value = HandTrackingFrame(
            timestampMs = result.timestampMs,
            landmarks = result.landmarks,
            handedness = result.handedness,
            pose = pose,
            indexTip = indexTip,
            handSpan = handSpan,
            averageLuma = latestAverageLuma,
            frameWidth = result.frameWidth,
            frameHeight = result.frameHeight,
            fps = smoothedFps,
            inferenceLatencyMs = result.latencyMs,
            delegate = result.delegate,
            frameRateMode = frameRateMode,
            hint = hint,
        )
    }

    private fun chooseHint(
        hasHand: Boolean,
        pose: PoseClassification,
        handSpan: Float,
        averageLuma: Float,
        frameRateMode: FrameRateMode,
    ): TrackingHint = when {
        averageLuma < FrameBrightnessEstimator.LOW_LIGHT_LUMA_THRESHOLD -> TrackingHint.MORE_LIGHT
        !hasHand && frameRateMode == FrameRateMode.LOW_POWER_IDLE -> TrackingHint.LOW_POWER_IDLE
        !hasHand -> TrackingHint.SHOW_HAND
        handSpan < HandPoseClassifier.MIN_RECOMMENDED_HAND_SPAN -> TrackingHint.MOVE_CLOSER
        handSpan > HandPoseClassifier.MAX_RECOMMENDED_HAND_SPAN -> TrackingHint.MOVE_BACK
        pose != PoseClassification.POINTING -> TrackingHint.POINT_WITH_INDEX
        else -> TrackingHint.NONE
    }

    fun stop() {
        if (!isStarted.getAndSet(false)) return
        currentPreviewView = null
        activeCamera = null
        try {
            cameraProvider?.unbindAll()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to unbind CameraX", t)
        }
        cameraProvider = null
        _cameraState.value = TrackingCameraState.STOPPED
        _frameFlow.value = HandTrackingFrame()
    }

    fun release() {
        stop()
        analysisExecutor.execute {
            engine?.close()
            engine = null
            rawBitmap?.recycle()
            rawBitmap = null
            uprightBitmap?.recycle()
            uprightBitmap = null
            uprightCanvas = null
            rowBuffer = null
        }
        analysisExecutor.shutdown()
    }

    private companion object {
        const val TAG = "CameraHandTracker"
        val TARGET_ANALYSIS_SIZE = Size(640, 480)
        const val IDLE_THROTTLE_AFTER_MS = 10_000L
        const val LOW_POWER_INTERVAL_MS = 200L
        const val LUMA_SAMPLE_EVERY_N_FRAMES = 15L
    }
}
