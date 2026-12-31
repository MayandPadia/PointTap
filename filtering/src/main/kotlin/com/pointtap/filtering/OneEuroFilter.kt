package com.pointtap.filtering

import com.pointtap.core.model.NormalizedPoint
import kotlin.math.PI
import kotlin.math.abs

/**
 * 1D One Euro Filter (Casiez, Roussel, Vogel 2012) for low-jitter, low-latency pointer tracking.
 *
 * Smooths aggressively at low speeds (holding still to tap) while opening the cutoff frequency
 * at high speeds so cursor lag stays well below 150 ms.
 */
class OneEuroFilter(
    var minCutoff: Float = 1.1f,
    var beta: Float = 3.5f,
    var dCutoff: Float = 1.0f,
) {
    private var lastTimestampSec: Double? = null
    private var lastValue: Float? = null
    private var lastDerivative: Float = 0f

    fun filter(value: Float, timestampMs: Long): Float {
        val timestampSec = timestampMs / 1000.0
        val prevTime = lastTimestampSec
        val prevValue = lastValue

        if (prevTime == null || prevValue == null) {
            lastTimestampSec = timestampSec
            lastValue = value
            lastDerivative = 0f
            return value
        }

        val dt = (timestampSec - prevTime).toFloat().coerceIn(MIN_DT_SEC, MAX_DT_SEC)
        lastTimestampSec = timestampSec

        val rawDerivative = (value - prevValue) / dt
        val alphaD = smoothingFactor(dt, dCutoff.coerceAtLeast(MIN_CUTOFF))
        val filteredDerivative = exponentialSmoothing(alphaD, rawDerivative, lastDerivative)
        lastDerivative = filteredDerivative

        val cutoff = (minCutoff + beta * abs(filteredDerivative)).coerceAtLeast(MIN_CUTOFF)
        val alpha = smoothingFactor(dt, cutoff)
        val filtered = exponentialSmoothing(alpha, value, prevValue)
        lastValue = filtered
        return filtered
    }

    fun reset() {
        lastTimestampSec = null
        lastValue = null
        lastDerivative = 0f
    }

    private fun smoothingFactor(dt: Float, cutoffHz: Float): Float {
        val r = (2.0 * PI * cutoffHz * dt).toFloat()
        return r / (r + 1f)
    }

    private fun exponentialSmoothing(alpha: Float, current: Float, previous: Float): Float {
        return alpha * current + (1f - alpha) * previous
    }

    private companion object {
        const val MIN_DT_SEC = 1f / 240f
        const val MAX_DT_SEC = 0.5f
        const val MIN_CUTOFF = 0.05f
    }
}

/**
 * 2D One Euro Filter operating on normalized screen points [0, 1].
 */
class OneEuroFilter2D(
    minCutoff: Float = 1.1f,
    beta: Float = 3.5f,
    dCutoff: Float = 1.0f,
) {
    private val filterX = OneEuroFilter(minCutoff, beta, dCutoff)
    private val filterY = OneEuroFilter(minCutoff, beta, dCutoff)

    /**
     * Configures filter responsiveness from a normalized user smoothing slider [0f..1f]:
     * 0f = snappiest (higher minCutoff & beta), 1f = steadiest (lower minCutoff & gentler beta).
     * Tuned for normalized [0, 1] screen coordinate velocities.
     */
    fun applySmoothingLevel(smoothing: Float) {
        val s = smoothing.coerceIn(0f, 1f)
        val minCutoff = 2.6f - s * 2.0f         // 2.6 Hz (snappy) -> 0.6 Hz (steady)
        val beta = 8.0f - s * 6.5f              // 8.0 (instant fast move) -> 1.5 (calm)
        setParameters(minCutoff = minCutoff, beta = beta, dCutoff = 1.0f)
    }

    fun setParameters(minCutoff: Float, beta: Float, dCutoff: Float = 1.0f) {
        filterX.minCutoff = minCutoff
        filterX.beta = beta
        filterX.dCutoff = dCutoff
        filterY.minCutoff = minCutoff
        filterY.beta = beta
        filterY.dCutoff = dCutoff
    }

    fun filter(point: NormalizedPoint, timestampMs: Long): NormalizedPoint {
        return NormalizedPoint(
            x = filterX.filter(point.x, timestampMs).coerceIn(0f, 1f),
            y = filterY.filter(point.y, timestampMs).coerceIn(0f, 1f),
        )
    }

    fun reset() {
        filterX.reset()
        filterY.reset()
    }
}
