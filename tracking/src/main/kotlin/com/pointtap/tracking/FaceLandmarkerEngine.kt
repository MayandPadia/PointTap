package com.pointtap.tracking

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult
import com.pointtap.core.model.DelegateType
import com.pointtap.core.model.FaceMeshData
import com.pointtap.core.model.NormalizedPoint
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Owns MediaPipe [FaceLandmarker] in [RunningMode.LIVE_STREAM] so face landmarks can run
 * concurrently with dual-hand tracking without blocking the pointer loop.
 */
internal class FaceLandmarkerEngine(
    private val context: Context,
    private val onResult: (FaceMeshData?) -> Unit,
    private val onError: (String) -> Unit,
) {
    @Volatile
    private var faceLandmarker: FaceLandmarker? = null

    @Volatile
    private var activeDelegate: DelegateType = DelegateType.UNINITIALIZED

    private val lock = Any()
    private val isClosed = AtomicBoolean(false)
    private val inFlight = AtomicBoolean(false)
    private val inFlightRelease = AtomicReference<(() -> Unit)?>(null)
    private val lastTimestampMs = AtomicLong(0L)
    private val submittedAtRealtimeMs = AtomicLong(0L)
    private val receivedAnyResult = AtomicBoolean(false)

    @Volatile
    private var lastFrameWidth: Int = 0

    @Volatile
    private var lastFrameHeight: Int = 0

    @Volatile
    private var gpuFallbackAttempted = false

    fun initialize(): Boolean = synchronized(lock) {
        if (isClosed.get()) return false
        if (faceLandmarker != null) return true

        return if (tryCreateLandmarker(Delegate.GPU)) {
            true
        } else {
            gpuFallbackAttempted = true
            tryCreateLandmarker(Delegate.CPU)
        }
    }

    private fun tryCreateLandmarker(delegate: Delegate): Boolean {
        return try {
            val baseOptions = BaseOptions.builder()
                .setModelAssetPath(MODEL_ASSET_NAME)
                .setDelegate(delegate)
                .build()

            val options = FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setNumFaces(1)
                .setMinFaceDetectionConfidence(0.5f)
                .setMinFacePresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .setOutputFaceBlendshapes(false)
                .setOutputFacialTransformationMatrixes(false)
                .setResultListener { result, input ->
                    handleResult(result, input.width, input.height)
                }
                .setErrorListener { error ->
                    handleRuntimeError(error)
                }
                .build()

            faceLandmarker = FaceLandmarker.createFromOptions(context, options)
            activeDelegate = if (delegate == Delegate.GPU) DelegateType.GPU else DelegateType.CPU
            releaseInFlightSlot()
            Log.i(TAG, "FaceLandmarker initialized with $activeDelegate delegate")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to initialize FaceLandmarker with $delegate", t)
            false
        }
    }

    fun isIdle(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (inFlight.get() && now - submittedAtRealtimeMs.get() > IN_FLIGHT_TIMEOUT_MS) {
            releaseInFlightSlot()
        }
        return !inFlight.get() && !isClosed.get() && faceLandmarker != null
    }

    fun detectAsync(bitmap: Bitmap, onRelease: () -> Unit): Boolean {
        if (isClosed.get()) return false
        val now = SystemClock.uptimeMillis()

        if (inFlight.get() && now - submittedAtRealtimeMs.get() > IN_FLIGHT_TIMEOUT_MS) {
            releaseInFlightSlot()
        }
        if (!inFlight.compareAndSet(false, true)) {
            return false
        }

        val landmarker = synchronized(lock) { faceLandmarker }
        if (landmarker == null || isClosed.get()) {
            inFlight.set(false)
            return false
        }

        inFlightRelease.set(onRelease)
        return try {
            val timestampMs = nextTimestamp(now)
            submittedAtRealtimeMs.set(now)
            lastFrameWidth = bitmap.width
            lastFrameHeight = bitmap.height
            val mpImage = BitmapImageBuilder(bitmap).build()
            landmarker.detectAsync(mpImage, timestampMs)
            true
        } catch (t: Throwable) {
            releaseInFlightSlot()
            Log.w(TAG, "face detectAsync failed", t)
            onError(t.message ?: "Face tracking error")
            false
        }
    }

    private fun releaseInFlightSlot() {
        val release = inFlightRelease.getAndSet(null)
        inFlight.set(false)
        release?.invoke()
    }

    private fun nextTimestamp(candidate: Long): Long {
        while (true) {
            val prev = lastTimestampMs.get()
            val next = if (candidate > prev) candidate else prev + 1L
            if (lastTimestampMs.compareAndSet(prev, next)) {
                return next
            }
        }
    }

    private fun handleResult(
        result: FaceLandmarkerResult,
        inputWidth: Int,
        inputHeight: Int,
    ) {
        val finishedAt = SystemClock.uptimeMillis()
        val latencyMs = (finishedAt - submittedAtRealtimeMs.get()).coerceAtLeast(0L)
        receivedAnyResult.set(true)
        releaseInFlightSlot()

        if (isClosed.get()) return

        val firstFace = result.faceLandmarks().firstOrNull()
        if (firstFace.isNullOrEmpty()) {
            onResult(null)
            return
        }

        val landmarks = firstFace.map { lm ->
            NormalizedPoint(x = lm.x(), y = lm.y(), z = lm.z())
        }
        onResult(
            FaceMeshData(
                landmarks = landmarks,
                frameWidth = if (inputWidth > 0) inputWidth else lastFrameWidth,
                frameHeight = if (inputHeight > 0) inputHeight else lastFrameHeight,
                latencyMs = latencyMs,
                delegate = activeDelegate,
            ),
        )
    }

    private fun handleRuntimeError(error: RuntimeException) {
        releaseInFlightSlot()
        Log.e(TAG, "MediaPipe face runtime error on $activeDelegate", error)
        if (!isClosed.get() && activeDelegate == DelegateType.GPU && !gpuFallbackAttempted && !receivedAnyResult.get()) {
            gpuFallbackAttempted = true
            synchronized(lock) {
                try {
                    faceLandmarker?.close()
                } catch (_: Throwable) {
                }
                faceLandmarker = null
                if (tryCreateLandmarker(Delegate.CPU)) {
                    return
                }
            }
        }
        onError(error.message ?: "Face tracking runtime error")
    }

    fun close() {
        if (!isClosed.compareAndSet(false, true)) return
        synchronized(lock) {
            try {
                faceLandmarker?.close()
            } catch (t: Throwable) {
                Log.w(TAG, "Error closing FaceLandmarker", t)
            } finally {
                faceLandmarker = null
                releaseInFlightSlot()
                activeDelegate = DelegateType.UNINITIALIZED
            }
        }
    }

    private companion object {
        const val TAG = "FaceLandmarkerEngine"
        const val MODEL_ASSET_NAME = "face_landmarker.task"
        const val IN_FLIGHT_TIMEOUT_MS = 1_500L
    }
}
