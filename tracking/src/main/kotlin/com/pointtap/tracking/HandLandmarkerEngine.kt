package com.pointtap.tracking

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import com.pointtap.core.model.DelegateType
import com.pointtap.core.model.HandLandmark
import com.pointtap.core.model.Handedness
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Owns MediaPipe [HandLandmarker] in [RunningMode.LIVE_STREAM] with single-hand tracking.
 * Attempts GPU acceleration first and falls back cleanly to CPU if unsupported.
 */
internal class HandLandmarkerEngine(
    private val context: Context,
    private val onResult: (EngineResult) -> Unit,
    private val onError: (String) -> Unit,
) {
    data class EngineResult(
        val landmarks: List<HandLandmark>,
        val handedness: Handedness,
        val frameWidth: Int,
        val frameHeight: Int,
        val timestampMs: Long,
        val latencyMs: Long,
        val delegate: DelegateType,
    )

    @Volatile
    private var handLandmarker: HandLandmarker? = null

    @Volatile
    private var activeDelegate: DelegateType = DelegateType.UNINITIALIZED

    private val lock = Any()
    private val isClosed = AtomicBoolean(false)
    private val inFlight = AtomicBoolean(false)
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
        if (handLandmarker != null) return true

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

            val options = HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(baseOptions)
                .setRunningMode(RunningMode.LIVE_STREAM)
                .setNumHands(1)
                .setMinHandDetectionConfidence(0.55f)
                .setMinHandPresenceConfidence(0.55f)
                .setMinTrackingConfidence(0.5f)
                .setResultListener { result, input ->
                    handleResult(result, input.width, input.height)
                }
                .setErrorListener { error ->
                    handleRuntimeError(error)
                }
                .build()

            handLandmarker = HandLandmarker.createFromOptions(context, options)
            activeDelegate = if (delegate == Delegate.GPU) DelegateType.GPU else DelegateType.CPU
            inFlight.set(false)
            Log.i(TAG, "HandLandmarker initialized with $activeDelegate delegate")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to initialize HandLandmarker with $delegate", t)
            false
        }
    }

    /**
     * Submits an upright, already horizontally mirrored ARGB_8888 bitmap for async inference.
     * Drops frames whenever a previous inference is still in flight to keep lag minimal and
     * avoid mutating the shared bitmap while native code reads it.
     */
    fun detectAsync(bitmap: Bitmap): Boolean {
        if (isClosed.get()) return false
        val now = SystemClock.uptimeMillis()

        // Guard against a wedged native callback so tracking recovers automatically.
        if (inFlight.get() && now - submittedAtRealtimeMs.get() > IN_FLIGHT_TIMEOUT_MS) {
            inFlight.set(false)
        }
        if (!inFlight.compareAndSet(false, true)) {
            return false
        }

        val landmarker = synchronized(lock) { handLandmarker }
        if (landmarker == null || isClosed.get()) {
            inFlight.set(false)
            return false
        }

        return try {
            val timestampMs = nextTimestamp(now)
            submittedAtRealtimeMs.set(now)
            lastFrameWidth = bitmap.width
            lastFrameHeight = bitmap.height
            val mpImage = BitmapImageBuilder(bitmap).build()
            landmarker.detectAsync(mpImage, timestampMs)
            true
        } catch (t: Throwable) {
            inFlight.set(false)
            Log.w(TAG, "detectAsync failed", t)
            onError(t.message ?: "Hand tracking error")
            false
        }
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
        result: HandLandmarkerResult,
        inputWidth: Int,
        inputHeight: Int,
    ) {
        val finishedAt = SystemClock.uptimeMillis()
        val latencyMs = (finishedAt - submittedAtRealtimeMs.get()).coerceAtLeast(0L)
        receivedAnyResult.set(true)
        inFlight.set(false)

        if (isClosed.get()) return

        val firstHand = result.landmarks().firstOrNull()
        val landmarks = firstHand?.mapIndexed { index, lm ->
            HandLandmark(index = index, x = lm.x(), y = lm.y(), z = lm.z())
        } ?: emptyList()

        // Input is horizontally mirrored to match the front camera PreviewView, so swap label.
        val rawCategory = result.handedness()
            .firstOrNull()
            ?.firstOrNull()
            ?.categoryName()
        val handedness = when (rawCategory) {
            "Left" -> Handedness.RIGHT
            "Right" -> Handedness.LEFT
            else -> Handedness.UNKNOWN
        }

        onResult(
            EngineResult(
                landmarks = landmarks,
                handedness = handedness,
                frameWidth = if (inputWidth > 0) inputWidth else lastFrameWidth,
                frameHeight = if (inputHeight > 0) inputHeight else lastFrameHeight,
                timestampMs = result.timestampMs(),
                latencyMs = latencyMs,
                delegate = activeDelegate,
            ),
        )
    }

    private fun handleRuntimeError(error: RuntimeException) {
        inFlight.set(false)
        Log.e(TAG, "MediaPipe runtime error on $activeDelegate", error)
        if (!isClosed.get() && activeDelegate == DelegateType.GPU && !gpuFallbackAttempted && !receivedAnyResult.get()) {
            gpuFallbackAttempted = true
            synchronized(lock) {
                try {
                    handLandmarker?.close()
                } catch (_: Throwable) {
                }
                handLandmarker = null
                if (tryCreateLandmarker(Delegate.CPU)) {
                    return
                }
            }
        }
        onError(error.message ?: "Hand tracking runtime error")
    }

    fun close() {
        if (!isClosed.compareAndSet(false, true)) return
        synchronized(lock) {
            try {
                handLandmarker?.close()
            } catch (t: Throwable) {
                Log.w(TAG, "Error closing HandLandmarker", t)
            } finally {
                handLandmarker = null
                inFlight.set(false)
                activeDelegate = DelegateType.UNINITIALIZED
            }
        }
    }

    private companion object {
        const val TAG = "HandLandmarkerEngine"
        const val MODEL_ASSET_NAME = "hand_landmarker.task"
        const val IN_FLIGHT_TIMEOUT_MS = 1_500L
    }
}
