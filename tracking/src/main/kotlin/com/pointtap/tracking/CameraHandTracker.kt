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
import com.pointtap.core.model.DelegateType
import com.pointtap.core.model.DetectedHand
import com.pointtap.core.model.FaceMeshData
import com.pointtap.core.model.FrameRateMode
import com.pointtap.core.model.HandLandmarkIndex
import com.pointtap.core.model.HandTrackingFrame
import com.pointtap.core.model.NormalizedPoint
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.hypot

/**
 * Coordinates CameraX front-camera streaming with simultaneous dual-hand (up to 2 hands)
 * and face landmark detection strictly on-device.
 *
 * Uses a small pre-allocated bitmap pool with reference counting so both MediaPipe engines
 * process mirrored upright frames concurrently without tearing, blocking, or saving frames.
 */
class CameraHandTracker(
    private val context: Context,
) {
    private class BitmapSlot(
        val bitmap: Bitmap,
        val canvas: Canvas,
        val refCount: AtomicInteger = AtomicInteger(0),
    )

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
    private var activeImageAnalysis: ImageAnalysis? = null
    private var handEngine: HandLandmarkerEngine? = null
    private var faceEngine: FaceLandmarkerEngine? = null
    private var currentPreviewView: PreviewView? = null
    private var isHeadlessMode = false
    private val isStarted = AtomicBoolean(false)

    @Volatile
    private var faceTrackingEnabled = true

    @Volatile
    private var preferredHand = com.pointtap.core.model.Handedness.RIGHT

    fun setPreferredHand(hand: com.pointtap.core.model.Handedness) {
        preferredHand = hand
    }

    // Reusable in-memory buffers to avoid per-frame GC allocations.
    private var rawBitmap: Bitmap? = null
    private var rowBuffer: ByteArray? = null
    private val poolLock = Any()
    private val bitmapPool = mutableListOf<BitmapSlot>()
    private var poolWidth = 0
    private var poolHeight = 0
    private val transformMatrix = Matrix()

    // Tracking telemetry & idle power-saving state.
    private val lastHandSeenMs = AtomicLong(0L)
    private val lastSubmissionMs = AtomicLong(0L)
    private val frameCounter = AtomicLong(0L)

    private val stateLock = Any()
    private var latestHands: List<DetectedHand> = emptyList()
    private var latestFace: FaceMeshData? = null
    private var latestFrameWidth = 0
    private var latestFrameHeight = 0
    private var latestHandLatencyMs = 0L
    private var latestFaceLatencyMs = 0L
    private var latestDelegate = DelegateType.UNINITIALIZED
    private var latestTimestampMs = 0L
    private var lastPrimaryWrist: NormalizedPoint? = null

    @Volatile
    private var smoothedFps = 0f

    @Volatile
    private var lastHandResultAtMs = 0L

    @Volatile
    private var latestAverageLuma = 128f

    fun setFaceTrackingEnabled(enabled: Boolean) {
        faceTrackingEnabled = enabled
        if (!enabled) {
            synchronized(stateLock) {
                latestFace = null
                latestFaceLatencyMs = 0L
                publishCombinedFrameLocked(SystemClock.uptimeMillis())
            }
        }
    }

    fun updateTargetRotation(displayRotation: Int) {
        activeImageAnalysis?.targetRotation = displayRotation
    }

    fun start(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        if (isStarted.get() && !isHeadlessMode && currentPreviewView === previewView && _cameraState.value == TrackingCameraState.ACTIVE) {
            return
        }
        startInternal(lifecycleOwner = lifecycleOwner, previewView = previewView, headless = false)
    }

    /**
     * Binds ImageAnalysis only (no Preview surface) for running inside a camera foreground service
     * while the user interacts with other apps or the home screen.
     */
    fun startHeadless(lifecycleOwner: LifecycleOwner) {
        if (isStarted.get() && isHeadlessMode && _cameraState.value == TrackingCameraState.ACTIVE) {
            return
        }
        startInternal(lifecycleOwner = lifecycleOwner, previewView = null, headless = true)
    }

    private fun startInternal(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView?,
        headless: Boolean,
    ) {
        currentPreviewView = previewView
        isHeadlessMode = headless
        _errorMessage.value = null
        _cameraState.value = TrackingCameraState.STARTING
        isStarted.set(true)

        val now = SystemClock.uptimeMillis()
        lastHandSeenMs.set(now)
        lastHandResultAtMs = 0L
        smoothedFps = 0f

        analysisExecutor.execute {
            if (!isStarted.get()) return@execute
            if (handEngine == null) {
                val createdHand = HandLandmarkerEngine(
                    context = context.applicationContext,
                    onResult = ::onHandResult,
                    onError = { message ->
                        _errorMessage.value = message
                        _cameraState.value = TrackingCameraState.ERROR
                    },
                )
                if (!createdHand.initialize()) {
                    _errorMessage.value = "Could not load hand tracking model."
                    _cameraState.value = TrackingCameraState.ERROR
                    isStarted.set(false)
                    return@execute
                }
                handEngine = createdHand
            }

            if (faceEngine == null) {
                val createdFace = FaceLandmarkerEngine(
                    context = context.applicationContext,
                    onResult = ::onFaceResult,
                    onError = { message ->
                        Log.w(TAG, "Face tracking unavailable: $message")
                    },
                )
                if (createdFace.initialize()) {
                    faceEngine = createdFace
                } else {
                    Log.w(TAG, "Could not load face tracking model; continuing with hands only.")
                }
            }

            ContextCompat.getMainExecutor(context).execute {
                if (!isStarted.get()) return@execute
                bindCamera(lifecycleOwner, previewView)
            }
        }
    }

    private fun bindCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView?) {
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

                val imageAnalysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                    .also { useCase ->
                        useCase.setAnalyzer(analysisExecutor, ::analyzeImage)
                    }
                activeImageAnalysis = imageAnalysis

                provider.unbindAll()
                val camera = if (previewView != null) {
                    val preview = Preview.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .build()
                        .also { useCase ->
                            useCase.surfaceProvider = previewView.surfaceProvider
                        }
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        cameraSelector,
                        preview,
                        imageAnalysis,
                    )
                } else {
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        cameraSelector,
                        imageAnalysis,
                    )
                }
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
            val localHand = handEngine ?: return
            val localFace = if (faceTrackingEnabled) faceEngine else null

            val now = SystemClock.uptimeMillis()
            val idleMs = now - lastHandSeenMs.get()
            val isLowPower = idleMs >= IDLE_THROTTLE_AFTER_MS
            val minIntervalMs = if (isLowPower) LOW_POWER_INTERVAL_MS else 0L
            if (minIntervalMs > 0L && now - lastSubmissionMs.get() < minIntervalMs) {
                return
            }

            val submitHand = localHand.isIdle()
            val submitFace = localFace?.isIdle() == true
            if (!submitHand && !submitFace) {
                return
            }

            val slot = copyToPooledUprightMirroredBitmap(imageProxy) ?: return
            val expectedRefs = (if (submitHand) 1 else 0) + (if (submitFace) 1 else 0)
            slot.refCount.set(expectedRefs)

            if (frameCounter.incrementAndGet() % LUMA_SAMPLE_EVERY_N_FRAMES == 0L) {
                latestAverageLuma = FrameBrightnessEstimator.estimateAverageLuma(slot.bitmap)
            }

            var anySubmitted = false
            if (submitHand) {
                val accepted = localHand.detectAsync(slot.bitmap) {
                    releaseSlot(slot)
                }
                if (accepted) anySubmitted = true else releaseSlot(slot)
            }
            if (submitFace) {
                val accepted = localFace.detectAsync(slot.bitmap) {
                    releaseSlot(slot)
                }
                if (accepted) anySubmitted = true else releaseSlot(slot)
            }

            if (anySubmitted) {
                lastSubmissionMs.set(now)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Frame analysis error", t)
        } finally {
            imageProxy.close()
        }
    }

    private fun copyToPooledUprightMirroredBitmap(imageProxy: ImageProxy): BitmapSlot? {
        val plane = imageProxy.planes.firstOrNull() ?: return null
        val srcWidth = imageProxy.width
        val srcHeight = imageProxy.height
        if (srcWidth <= 0 || srcHeight <= 0) return null

        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        val swapDimensions = rotationDegrees == 90 || rotationDegrees == 270
        val dstWidth = if (swapDimensions) srcHeight else srcWidth
        val dstHeight = if (swapDimensions) srcWidth else srcHeight

        val slot = acquirePoolSlot(dstWidth, dstHeight) ?: return null

        val raw = ensureRawBitmap(srcWidth, srcHeight)
        copyRgbaPlaneIntoBitmap(
            buffer = plane.buffer,
            width = srcWidth,
            height = srcHeight,
            rowStride = plane.rowStride,
            pixelStride = plane.pixelStride,
            target = raw,
        )

        transformMatrix.reset()
        transformMatrix.postTranslate(-srcWidth / 2f, -srcHeight / 2f)
        transformMatrix.postRotate(rotationDegrees.toFloat())
        // Horizontally mirror front camera to match CameraX PreviewView.
        transformMatrix.postScale(-1f, 1f)
        transformMatrix.postTranslate(dstWidth / 2f, dstHeight / 2f)

        slot.canvas.drawBitmap(raw, transformMatrix, null)
        return slot
    }

    private fun acquirePoolSlot(width: Int, height: Int): BitmapSlot? = synchronized(poolLock) {
        if (width != poolWidth || height != poolHeight) {
            bitmapPool.forEach { it.bitmap.recycle() }
            bitmapPool.clear()
            poolWidth = width
            poolHeight = height
        }
        val existing = bitmapPool.firstOrNull { it.refCount.get() == 0 && !it.bitmap.isRecycled }
        if (existing != null) {
            existing.refCount.set(1)
            return existing
        }
        if (bitmapPool.size < MAX_POOL_SIZE) {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val slot = BitmapSlot(bitmap = bitmap, canvas = Canvas(bitmap), refCount = AtomicInteger(1))
            bitmapPool.add(slot)
            return slot
        }
        return null
    }

    private fun releaseSlot(slot: BitmapSlot) {
        slot.refCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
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

    private fun onHandResult(result: HandLandmarkerEngine.EngineResult) {
        val now = SystemClock.uptimeMillis()
        val prevTimestamp = lastHandResultAtMs
        lastHandResultAtMs = now
        if (prevTimestamp > 0L) {
            val dt = (now - prevTimestamp).coerceAtLeast(1L)
            val instantFps = 1000f / dt
            smoothedFps = if (smoothedFps == 0f) instantFps else smoothedFps * 0.8f + instantFps * 0.2f
        }

        if (result.hands.isNotEmpty()) {
            lastHandSeenMs.set(now)
        }

        synchronized(stateLock) {
            val primaryIdx = choosePrimaryHandIndex(result.hands)
            val detectedHands = result.hands.mapIndexed { idx, raw ->
                val pose = HandPoseClassifier.classify(raw.landmarks)
                val handSpan = HandPoseClassifier.computeHandSpan(raw.landmarks)
                val tip = if (raw.landmarks.size == HandLandmarkIndex.LANDMARK_COUNT) {
                    raw.landmarks[HandLandmarkIndex.INDEX_TIP].toNormalizedPoint()
                } else {
                    null
                }
                DetectedHand(
                    landmarks = raw.landmarks,
                    handedness = raw.handedness,
                    pose = pose,
                    indexTip = tip,
                    handSpan = handSpan,
                    isPrimary = idx == primaryIdx,
                )
            }
            // Keep primary hand first in the list for deterministic consumers.
            latestHands = detectedHands.sortedByDescending { it.isPrimary }
            latestFrameWidth = result.frameWidth
            latestFrameHeight = result.frameHeight
            latestHandLatencyMs = result.latencyMs
            latestDelegate = result.delegate
            latestTimestampMs = result.timestampMs
            publishCombinedFrameLocked(now)
        }
    }

    private fun onFaceResult(faceData: FaceMeshData?) {
        val now = SystemClock.uptimeMillis()
        synchronized(stateLock) {
            latestFace = if (faceTrackingEnabled) faceData else null
            latestFaceLatencyMs = faceData?.latencyMs ?: 0L
            if (faceData != null && latestFrameWidth == 0) {
                latestFrameWidth = faceData.frameWidth
                latestFrameHeight = faceData.frameHeight
            }
            publishCombinedFrameLocked(now)
        }
    }

    /**
     * Locks onto the first detected hand while two hands are visible by matching the wrist
     * closest to the previously tracked primary wrist.
     */
    private fun choosePrimaryHandIndex(hands: List<HandLandmarkerEngine.RawHand>): Int {
        if (hands.isEmpty()) {
            lastPrimaryWrist = null
            return -1
        }
        val prevWrist = lastPrimaryWrist
        if (hands.size == 1 || prevWrist == null) {
            val preferredIdx = if (hands.size >= 2) {
                hands.indexOfFirst { it.handedness == preferredHand }.takeIf { it >= 0 } ?: 0
            } else {
                0
            }
            val wrist = hands[preferredIdx].landmarks.getOrNull(HandLandmarkIndex.WRIST)?.toNormalizedPoint()
            lastPrimaryWrist = wrist
            return preferredIdx
        }

        var bestIdx = 0
        var bestDist = Float.MAX_VALUE
        hands.forEachIndexed { idx, hand ->
            val wrist = hand.landmarks.getOrNull(HandLandmarkIndex.WRIST) ?: return@forEachIndexed
            val dist = hypot(wrist.x - prevWrist.x, wrist.y - prevWrist.y)
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = idx
            }
        }
        val chosenIdx = if (bestDist <= PRIMARY_HAND_MATCH_THRESHOLD) bestIdx else 0
        lastPrimaryWrist = hands[chosenIdx].landmarks.getOrNull(HandLandmarkIndex.WRIST)?.toNormalizedPoint()
        return chosenIdx
    }

    private fun publishCombinedFrameLocked(nowUptimeMs: Long) {
        val idleMs = nowUptimeMs - lastHandSeenMs.get()
        val frameRateMode = if (idleMs >= IDLE_THROTTLE_AFTER_MS) {
            FrameRateMode.LOW_POWER_IDLE
        } else {
            FrameRateMode.NORMAL
        }
        val primary = latestHands.firstOrNull { it.isPrimary } ?: latestHands.firstOrNull()
        val hint = chooseHint(
            hasHand = primary?.hasValidLandmarks == true,
            twoHands = latestHands.size >= 2,
            pose = primary?.pose ?: PoseClassification.NO_HAND,
            handSpan = primary?.handSpan ?: 0f,
            averageLuma = latestAverageLuma,
            frameRateMode = frameRateMode,
        )

        _frameFlow.value = HandTrackingFrame(
            timestampMs = latestTimestampMs,
            hands = latestHands,
            face = latestFace,
            averageLuma = latestAverageLuma,
            frameWidth = latestFrameWidth,
            frameHeight = latestFrameHeight,
            fps = smoothedFps,
            inferenceLatencyMs = latestHandLatencyMs,
            faceLatencyMs = latestFaceLatencyMs,
            delegate = latestDelegate,
            frameRateMode = frameRateMode,
            hint = hint,
        )
    }

    private fun chooseHint(
        hasHand: Boolean,
        twoHands: Boolean,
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
        twoHands && pose == PoseClassification.POINTING -> TrackingHint.TWO_HANDS_USING_FIRST
        pose != PoseClassification.POINTING -> TrackingHint.POINT_WITH_INDEX
        else -> TrackingHint.NONE
    }

    fun stop() {
        if (!isStarted.getAndSet(false)) return
        currentPreviewView = null
        activeCamera = null
        activeImageAnalysis = null
        isHeadlessMode = false
        try {
            cameraProvider?.unbindAll()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to unbind CameraX", t)
        }
        cameraProvider = null
        synchronized(stateLock) {
            latestHands = emptyList()
            latestFace = null
            lastPrimaryWrist = null
        }
        _cameraState.value = TrackingCameraState.STOPPED
        _frameFlow.value = HandTrackingFrame()
    }

    fun release() {
        stop()
        analysisExecutor.execute {
            handEngine?.close()
            handEngine = null
            faceEngine?.close()
            faceEngine = null
            rawBitmap?.recycle()
            rawBitmap = null
            rowBuffer = null
            synchronized(poolLock) {
                bitmapPool.forEach { it.bitmap.recycle() }
                bitmapPool.clear()
                poolWidth = 0
                poolHeight = 0
            }
        }
        analysisExecutor.shutdown()
    }

    private companion object {
        const val TAG = "CameraHandTracker"
        val TARGET_ANALYSIS_SIZE = Size(640, 480)
        const val MAX_POOL_SIZE = 4
        const val IDLE_THROTTLE_AFTER_MS = 10_000L
        const val LOW_POWER_INTERVAL_MS = 200L
        const val LUMA_SAMPLE_EVERY_N_FRAMES = 15L
        const val PRIMARY_HAND_MATCH_THRESHOLD = 0.28f
    }
}
