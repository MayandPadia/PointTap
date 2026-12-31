package com.pointtap.tracking

import android.graphics.Bitmap

/**
 * Lightweight, allocation-free average luminance estimator sampled from an in-memory Bitmap.
 * Never persists or transmits image data.
 */
internal object FrameBrightnessEstimator {

    const val LOW_LIGHT_LUMA_THRESHOLD = 46f

    private const val SAMPLE_COLS = 16
    private const val SAMPLE_ROWS = 12

    fun estimateAverageLuma(bitmap: Bitmap): Float {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return 128f

        val stepX = (width / SAMPLE_COLS).coerceAtLeast(1)
        val stepY = (height / SAMPLE_ROWS).coerceAtLeast(1)

        var sum = 0.0
        var count = 0
        var y = stepY / 2
        while (y < height) {
            var x = stepX / 2
            while (x < width) {
                val pixel = bitmap.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                sum += 0.299 * r + 0.587 * g + 0.114 * b
                count++
                x += stepX
            }
            y += stepY
        }
        return if (count == 0) 128f else (sum / count).toFloat()
    }
}
