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
import java.util.concurrent.atomic.AtomicReference

/**
 * Owns MediaPipe [HandLandmarker] in [RunningMode.LIVE_STREAM] tracking up to two hands
 * simultaneously. Attempts GPU acceleration first and falls back cleanly to CPU.
 */
internal class HandLandmarkerEngine(
    private val context: Context,
    private val onResult: (EngineResult) -> Unit,
    private val onError: (String) -> Unit,
) {
    data class RawHand(
        val landmarks: List<HandLandmark>,
        val handedness: Handedness,
    )

    data class EngineResult(
        val hands: List<RawHand>,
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
                .setNumHands(MAX_HANDS)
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
            releaseInFlightSlot()
            Log.i(TAG, "HandLandmarker initialized with $activeDelegate delegate (numHands=$MAX_HANDS)")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to initialize HandLandmarker with $delegate", t)
            false
        }
    }

    fun isIdle(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (inFlight.get() && now - submittedAtRealtimeMs.get() > IN_FLIGHT_TIMEOUT_MS) {
            releaseInFlightSlot()
        }
        return !inFlight.get() && !isClosed.get() && handLandmarker != null
    }

    /**
     * Submits an upright, horizontally mirrored ARGB_8888 bitmap for async inference.
     * When this returns true, [onRelease] will be invoked once native code finishes reading the bitmap.
     */
    fun detectAsync(bitmap: Bitmap, onRelease: () -> Unit): Boolean {
        if (isClosed.get()) return false
        val now = SystemClock.uptimeMillis()

        if (inFlight.get() && now - submittedAtRealtimeMs.get() > IN_FLIGHT_TIMEOUT_MS) {
            releaseInFlightSlot()
        }
        if (!inFlight.compareAndSet(false, true)) {
            return false
        }

        val landmarker = synchronized(lock) { handLandmarker }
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
            Log.w(TAG, "detectAsync failed", t)
            onError(t.message ?: "Hand tracking error")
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
        result: HandLandmarkerResult,
        inputWidth: Int,
        inputHeight: Int,
    ) {
        val finishedAt = SystemClock.uptimeMillis()
        val latencyMs = (finishedAt - submittedAtRealtimeMs.get()).coerceAtLeast(0L)
        receivedAnyResult.set(true)
        releaseInFlightSlot()

        if (isClosed.get()) return

        val allLandmarks = result.landmarks()
        val allHandedness = result.handedness()
        val hands = allLandmarks.mapIndexed { handIdx, handPoints ->
            val landmarks = handPoints.mapIndexed { lmIdx, lm ->
                HandLandmark(index = lmIdx, x = lm.x(), y = lm.y(), z = lm.z())
            }
            val rawCategory = allHandedness
                .getOrNull(handIdx)
                ?.firstOrNull()
                ?.categoryName()
            // Input is horizontally mirrored to match PreviewView, so swap Left/Right labels.
            val handedness = when (rawCategory) {
                "Left" -> Handedness.RIGHT
                "Right" -> Handedness.LEFT
                else -> Handedness.UNKNOWN
            }
            RawHand(landmarks = landmarks, handedness = handedness)
        }

        onResult(
            EngineResult(
                hands = hands,
                frameWidth = if (inputWidth > 0) inputWidth else lastFrameWidth,
                frameHeight = if (inputHeight > 0) inputHeight else lastFrameHeight,
                timestampMs = result.timestampMs(),
                latencyMs = latencyMs,
                delegate = activeDelegate,
            ),
        )
    }

    private fun handleRuntimeError(error: RuntimeException) {
        releaseInFlightSlot()
        Log.e(TAG, "MediaPipe hand runtime error on $activeDelegate", error)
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
                releaseInFlightSlot()
                activeDelegate = DelegateType.UNINITIALIZED
            }
        }
    }

    private companion object {
        const val TAG = "HandLandmarkerEngine"
        const val MODEL_ASSET_NAME = "hand_landmarker.task"
        const val MAX_HANDS = 2
        const val IN_FLIGHT_TIMEOUT_MS = 1_500L
    }
}
